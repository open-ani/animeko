/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

@file:OptIn(UnsafeEpisodeSessionApi::class)

package me.him188.ani.app.domain.episode

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.him188.ani.app.data.models.preference.MediaSelectorSettings
import me.him188.ani.app.data.models.preference.VideoScaffoldConfig
import me.him188.ani.app.domain.media.player.data.MediaDataProvider
import me.him188.ani.app.domain.media.resolver.EpisodeMetadata
import me.him188.ani.app.domain.media.resolver.MediaResolver
import me.him188.ani.app.domain.media.selector.MediaSelector
import me.him188.ani.app.domain.media.selector.MediaSelectorSourceTiers
import me.him188.ani.app.domain.media.selector.SelectTrigger
import me.him188.ani.app.domain.mediasource.GetMediaSelectorSourceTiersUseCase
import me.him188.ani.app.domain.player.VideoLoadingState
import me.him188.ani.app.domain.player.analytics.PlayFlowRecorder
import me.him188.ani.app.domain.player.extension.AbstractPlayerExtensionTest
import me.him188.ani.app.domain.player.extension.SwitchMediaOnPlayerErrorExtension
import me.him188.ani.app.domain.settings.GetMediaSelectorSettingsFlowUseCase
import me.him188.ani.app.domain.settings.GetVideoScaffoldConfigUseCase
import me.him188.ani.datasources.api.Media
import me.him188.ani.datasources.api.source.MediaSourceKind
import me.him188.ani.utils.coroutines.childScope
import org.openani.mediamp.MediaStatus
import org.openani.mediamp.PlaybackErrorCode
import org.openani.mediamp.PlaybackException
import org.openani.mediamp.source.MediaExtraFiles
import org.openani.mediamp.source.UriMediaData
import org.openani.mediamp.test.TestMediampPlayer
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * 加载资源时的打开期限: 什么时候放弃并换源, 什么时候只提示连接较慢.
 *
 * @see EpisodeFetchSelectPlayState
 * @see PlayerOpenDeadline
 */
class EpisodePlayerOpenDeadlineTest : AbstractPlayerExtensionTest() {
    private val timeout = 30.seconds

    private class Case(
        val scope: CoroutineScope,
        val suite: EpisodePlayerTestSuite,
        val state: EpisodeFetchSelectPlayState,
        val selector: MediaSelector,
        /** 每个在线源一个资源, 按 [createCase] 的 `sources` 顺序. */
        val media: List<Media>,
        private val pendingResults: Map<String, CompletableDeferred<List<Media>>>,
    ) {
        /** 还在查询的源 [mediaSourceId] 返回它的资源. */
        fun completeSource(mediaSourceId: String) {
            pendingResults.getValue(mediaSourceId).complete(media.filter { it.mediaSourceId == mediaSourceId })
        }

        val first: Media get() = media[0]
        val second: Media get() = media[1]
        val player: TestMediampPlayer get() = suite.player
        val loadingState: VideoLoadingState get() = state.playerSession.videoLoadingState.value

        fun holdOpen(): TestMediampPlayer.OpenBehavior.Hold =
            TestMediampPlayer.OpenBehavior.Hold().also { player.openBehavior = it }
    }

    /**
     * 每个在线源 ([sources]) 各有一个资源, 解析出 https 地址. 页面装有 [SwitchMediaOnPlayerErrorExtension].
     * [pendingSources] 是还在查询的源, 由用例调用 [Case.completeSource] 返回结果.
     */
    private suspend fun TestScope.createCase(
        preferKind: MediaSourceKind? = MediaSourceKind.WEB,
        autoSwitch: Boolean = true,
        playerOpenTimeout: () -> Duration? = { timeout },
        sources: List<String> = listOf("a", "b"),
        pendingSources: Set<String> = emptySet(),
    ): Case {
        val scope = childScope()
        val suite = EpisodePlayerTestSuite(this, scope)
        val builder = suite.mediaSelectorTestBuilder
        val media = sources.map { builder.createMedia(it) }
        val pendingResults = media.associate { m ->
            val result = builder.delayedMediaSource(m.mediaSourceId)
            if (m.mediaSourceId !in pendingSources) result.complete(listOf(m))
            m.mediaSourceId to result
        }.filterKeys { it in pendingSources }
        suite.registerComponent<MediaResolver> { HttpsMediaResolver }
        suite.registerComponent<GetVideoScaffoldConfigUseCase> {
            GetVideoScaffoldConfigUseCase {
                flowOf(VideoScaffoldConfig.AllDisabled.copy(autoSwitchMediaOnPlayerError = autoSwitch))
            }
        }
        suite.registerComponent<GetMediaSelectorSettingsFlowUseCase> {
            GetMediaSelectorSettingsFlowUseCase { flowOf(MediaSelectorSettings.Default.copy(preferKind = preferKind)) }
        }
        suite.registerComponent<GetMediaSelectorSourceTiersUseCase> {
            GetMediaSelectorSourceTiersUseCase { flowOf(MediaSelectorSourceTiers.Empty) }
        }

        val state = EpisodeFetchSelectPlayState(
            subjectId,
            initialEpisodeId,
            suite.player,
            suite.backgroundScope,
            extensions = listOf(SwitchMediaOnPlayerErrorExtension),
            suite.koin,
            mainDispatcher = EmptyCoroutineContext,
            playFlow = PlayFlowRecorder(subjectId),
            playerOpenTimeout = playerOpenTimeout,
        )
        state.onUIReady()
        advanceUntilIdle()
        val selector = state.mediaSelectorFlow.filterNotNull().first()
        selector.filteredCandidatesMedia.first { it.size == sources.size - pendingSources.size }
        if (pendingSources.isNotEmpty()) {
            // 像界面一样一直观察候选: 查询要有观察者才会进行, 没有观察者时会被中止
            scope.launch { selector.filteredCandidatesMedia.collect {} }
        }
        return Case(scope, suite, state, selector, media, pendingResults)
    }

    @Test
    fun `automatically selected media that does not open in time is replaced by the next one`() = runTest {
        val case = createCase()
        case.holdOpen()

        case.selector.selectAutomatically(case.first, expectedSelection = null, SelectTrigger.AUTO_STARTUP)
        advanceTimeBy(timeout - 1.milliseconds)
        runCurrent()
        assertIs<VideoLoadingState.DecodingData>(case.loadingState)

        advanceTimeBy(2.milliseconds)
        runCurrent()
        assertIs<VideoLoadingState.OpenTimedOut>(case.loadingState)
        assertEquals(MediaStatus.Idle, case.player.state.value.mediaStatus)

        // 下一个资源能正常打开
        case.player.openBehavior = TestMediampPlayer.OpenBehavior.Immediate
        advanceTimeBy(10.seconds)
        runCurrent()
        assertEquals(case.second, case.selector.selected.value)
        assertIs<VideoLoadingState.Succeed>(case.loadingState)
        assertEquals(MediaStatus.Ready, case.player.state.value.mediaStatus)

        case.scope.cancel()
    }

    @Test
    fun `the only automatically selected media keeps waiting and plays once it opens`() = runTest {
        // 没有可换的资源: 放弃只会让一个再等等就能播放的资源变成报错
        val case = createCase(sources = listOf("a"))
        val hold = case.holdOpen()

        case.selector.selectAutomatically(case.first, expectedSelection = null, SelectTrigger.AUTO_STARTUP)
        advanceTimeBy(timeout + 1.milliseconds)
        runCurrent()
        assertEquals(VideoLoadingState.DecodingData(engineKey = null, slowOpen = true), case.loadingState)
        assertEquals(MediaStatus.Opening, case.player.state.value.mediaStatus)

        // 服务器在期限过后 20 秒才回应
        advanceTimeBy(20.seconds)
        hold.release()
        runCurrent()
        assertIs<VideoLoadingState.Succeed>(case.loadingState)
        assertEquals(MediaStatus.Ready, case.player.state.value.mediaStatus)
        assertEquals(case.first, case.selector.selected.value)
        assertEquals(1, case.player.openCallCount)

        case.scope.cancel()
    }

    @Test
    fun `media already tried in this episode do not count as a switch target`() = runTest {
        val case = createCase()
        case.holdOpen()

        // 先选了 b, 再换到 a (b 进入换源的黑名单). a 打不开时没有没试过的资源了
        case.selector.selectAutomatically(case.second, expectedSelection = null, SelectTrigger.AUTO_STARTUP)
        runCurrent()
        case.holdOpen()
        case.selector.selectAutomatically(case.first, expectedSelection = case.second, SelectTrigger.AUTO_ERROR_SWITCH)
        advanceTimeBy(timeout + 1.milliseconds)
        runCurrent()

        assertEquals(VideoLoadingState.DecodingData(engineKey = null, slowOpen = true), case.loadingState)
        advanceTimeBy(10.minutes)
        runCurrent()
        assertEquals(case.first, case.selector.selected.value)
        assertEquals(MediaStatus.Opening, case.player.state.value.mediaStatus)

        case.scope.cancel()
    }

    @Test
    fun `whether to give up is decided when the deadline expires`() = runTest {
        // 开始加载时 b 还在查询, 没有可换的资源; 到期前 b 返回了结果, 到期时就放弃 a 换到 b
        val case = createCase(pendingSources = setOf("b"))
        case.holdOpen()

        case.selector.selectAutomatically(case.first, expectedSelection = null, SelectTrigger.AUTO_STARTUP)
        advanceTimeBy(timeout / 2)
        runCurrent()
        case.completeSource("b")
        advanceTimeBy(timeout / 2 + 1.milliseconds)
        runCurrent()
        assertIs<VideoLoadingState.OpenTimedOut>(case.loadingState)

        case.player.openBehavior = TestMediampPlayer.OpenBehavior.Immediate
        advanceTimeBy(10.seconds)
        runCurrent()
        assertEquals(case.second, case.selector.selected.value)
        assertIs<VideoLoadingState.Succeed>(case.loadingState)

        case.scope.cancel()
    }

    @Test
    fun `on a uniformly slow network the media after a timeout is kept and plays`() = runTest {
        // 每个资源都要 40 秒才打开, 期限 30 秒. 第一个在期限时被放弃, 换上的第二个不再放弃
        val case = createCase()
        val opens = openEverythingAfter(case, 40.seconds)

        case.selector.selectAutomatically(case.first, expectedSelection = null, SelectTrigger.AUTO_STARTUP)
        advanceTimeBy(timeout + 1.milliseconds)
        runCurrent()
        assertIs<VideoLoadingState.OpenTimedOut>(case.loadingState)

        advanceTimeBy(5.seconds)
        runCurrent()
        assertEquals(case.second, case.selector.selected.value)
        assertEquals(VideoLoadingState.DecodingData(engineKey = null, slowOpen = false), case.loadingState)

        // b 的期限过了: 只提示, 不放弃
        advanceTimeBy(timeout)
        runCurrent()
        assertEquals(case.second, case.selector.selected.value)
        assertEquals(VideoLoadingState.DecodingData(engineKey = null, slowOpen = true), case.loadingState)

        // b 开始打开 40 秒后打开了
        advanceTimeBy(10.seconds)
        runCurrent()
        assertIs<VideoLoadingState.Succeed>(case.loadingState)
        assertEquals(MediaStatus.Ready, case.player.state.value.mediaStatus)
        assertEquals(case.second, case.selector.selected.value)
        assertEquals(2, opens.size)

        case.scope.cancel()
    }

    @Test
    fun `consecutive timeouts in an episode give up only once even when more media are left`() = runTest {
        val case = createCase(sources = listOf("a", "b", "c"))
        case.holdOpen()

        case.selector.selectAutomatically(case.first, expectedSelection = null, SelectTrigger.AUTO_STARTUP)
        advanceTimeBy(timeout + 1.milliseconds)
        runCurrent()
        assertIs<VideoLoadingState.OpenTimedOut>(case.loadingState)

        // 换上的 b 也打不开. 还有 c 可换, 但连续两个资源都打不开更可能是网络慢, 不再放弃
        case.holdOpen()
        advanceTimeBy(5.seconds)
        runCurrent()
        assertEquals(case.second, case.selector.selected.value)
        advanceTimeBy(timeout)
        runCurrent()
        assertEquals(VideoLoadingState.DecodingData(engineKey = null, slowOpen = true), case.loadingState)

        advanceTimeBy(10.minutes)
        runCurrent()
        assertEquals(case.second, case.selector.selected.value)
        assertEquals(MediaStatus.Opening, case.player.state.value.mediaStatus)
        assertEquals(2, case.player.openCallCount)

        case.scope.cancel()
    }

    @Test
    fun `a timeout after media that opened can switch again`() = runTest {
        val case = createCase(sources = listOf("a", "b", "c"))

        // a 正常打开, 播放中出错, 自动换到 b
        case.selector.selectAutomatically(case.first, expectedSelection = null, SelectTrigger.AUTO_STARTUP)
        runCurrent()
        assertIs<VideoLoadingState.Succeed>(case.loadingState)
        case.holdOpen()
        case.player.injectError(PlaybackException(PlaybackErrorCode.IO, "connection reset"))
        advanceTimeBy(5.seconds)
        runCurrent()
        assertEquals(case.second, case.selector.selected.value)
        assertIs<VideoLoadingState.DecodingData>(case.loadingState)
        val states = mutableListOf<VideoLoadingState>()
        case.scope.launch { case.state.playerSession.videoLoadingState.collect { states += it } }
        case.player.openBehavior = TestMediampPlayer.OpenBehavior.Immediate // 之后的 c 能打开

        // b 打不开. 上一个资源不是打开超时, 并且还有 c, 所以放弃 b
        advanceTimeBy(timeout)
        runCurrent()
        assertEquals(case.media[2], case.selector.selected.value)
        assertIs<VideoLoadingState.Succeed>(case.loadingState)
        assertTrue(states.any { it is VideoLoadingState.OpenTimedOut }, states.toString())
        assertEquals(3, case.player.openCallCount)

        case.scope.cancel()
    }

    @Test
    fun `a timeout after a load that opened is given up even when an earlier load of the episode timed out`() = runTest {
        // 只有连续的超时才不放弃: a 超时被放弃, b 正常打开并播放, 播放中出错换到 c, c 超时时还有 d, 要放弃 c
        val case = createCase(sources = listOf("a", "b", "c", "d"))
        case.holdOpen()
        case.selector.selectAutomatically(case.first, expectedSelection = null, SelectTrigger.AUTO_STARTUP)
        advanceTimeBy(timeout + 1.milliseconds)
        runCurrent()
        assertIs<VideoLoadingState.OpenTimedOut>(case.loadingState)

        case.player.openBehavior = TestMediampPlayer.OpenBehavior.Immediate
        advanceTimeBy(5.seconds)
        runCurrent()
        assertEquals(case.second, case.selector.selected.value)
        assertIs<VideoLoadingState.Succeed>(case.loadingState)

        case.holdOpen()
        case.player.injectError(PlaybackException(PlaybackErrorCode.IO, "connection reset"))
        advanceTimeBy(5.seconds)
        runCurrent()
        assertEquals(case.media[2], case.selector.selected.value)

        case.player.openBehavior = TestMediampPlayer.OpenBehavior.Immediate
        advanceTimeBy(timeout)
        runCurrent()
        assertEquals(case.media[3], case.selector.selected.value)
        assertIs<VideoLoadingState.Succeed>(case.loadingState)

        case.scope.cancel()
    }

    @Test
    fun `manually selected media keeps waiting and only shows that the connection is slow`() = runTest {
        val case = createCase()
        case.holdOpen()

        case.selector.select(case.first, SelectTrigger.MANUAL_AUTO_PAGE)
        assertWaitsWithSlowHint(case)

        case.scope.cancel()
    }

    @Test
    fun `media replayed from browse memory keeps waiting`() = runTest {
        val case = createCase()
        case.holdOpen()

        case.selector.select(case.first, SelectTrigger.BROWSE_MEMORY_REPLAY)
        assertWaitsWithSlowHint(case)

        case.scope.cancel()
    }

    @Test
    fun `without a preferred kind automatic switching does not happen so the open keeps waiting`() = runTest {
        // 旧用户没有偏好类型
        val case = createCase(preferKind = null)
        case.holdOpen()

        case.selector.selectAutomatically(case.first, expectedSelection = null, SelectTrigger.AUTO_STARTUP)
        assertWaitsWithSlowHint(case)

        case.scope.cancel()
    }

    @Test
    fun `preferring BT keeps waiting`() = runTest {
        val case = createCase(preferKind = MediaSourceKind.BitTorrent)
        case.holdOpen()

        case.selector.selectAutomatically(case.first, expectedSelection = null, SelectTrigger.AUTO_STARTUP)
        assertWaitsWithSlowHint(case)

        case.scope.cancel()
    }

    @Test
    fun `with automatic switching turned off the open keeps waiting`() = runTest {
        val case = createCase(autoSwitch = false)
        case.holdOpen()

        case.selector.selectAutomatically(case.first, expectedSelection = null, SelectTrigger.AUTO_STARTUP)
        assertWaitsWithSlowHint(case)

        case.scope.cancel()
    }

    @Test
    fun `players without an open timeout wait without any hint`() = runTest {
        // Android 与 iOS 的播放器不设期限 (EpisodeViewModel 只为 mpv 传入 playerOpenTimeout)
        val case = createCase(playerOpenTimeout = { null })
        case.holdOpen()

        case.selector.selectAutomatically(case.first, expectedSelection = null, SelectTrigger.AUTO_STARTUP)
        advanceTimeBy(10.minutes)
        runCurrent()

        assertEquals(VideoLoadingState.DecodingData(engineKey = null, slowOpen = false), case.loadingState)
        assertEquals(MediaStatus.Opening, case.player.state.value.mediaStatus)
        assertEquals(case.first, case.selector.selected.value)

        case.scope.cancel()
    }

    @Test
    fun `the timeout is read for every load`() = runTest {
        var configured: Duration? = null
        val case = createCase(playerOpenTimeout = { configured })
        case.holdOpen()
        configured = 5.seconds

        case.selector.selectAutomatically(case.first, expectedSelection = null, SelectTrigger.AUTO_STARTUP)
        advanceTimeBy(5.seconds + 1.milliseconds)
        runCurrent()

        assertIs<VideoLoadingState.OpenTimedOut>(case.loadingState)

        case.scope.cancel()
    }

    /**
     * 让之后每次打开都在开始 [duration] 后才完成, 返回每次打开开始的时刻.
     */
    private fun TestScope.openEverythingAfter(case: Case, duration: Duration): List<Long> {
        val opens = mutableListOf<Long>()
        var current = case.holdOpen()
        var seen = case.player.openCallCount
        case.scope.launch {
            while (true) {
                delay(10.milliseconds)
                if (case.player.openCallCount == seen) continue
                seen = case.player.openCallCount
                // 打开时读取了 openBehavior, 这次打开用的是 current. 换一个新的给下一次打开
                val started = current
                current = case.holdOpen()
                opens += testScheduler.currentTime
                case.scope.launch {
                    delay(duration)
                    started.release()
                }
            }
        }
        return opens
    }

    private fun TestScope.assertWaitsWithSlowHint(case: Case) {
        advanceTimeBy(timeout - 1.milliseconds)
        runCurrent()
        assertEquals(VideoLoadingState.DecodingData(engineKey = null, slowOpen = false), case.loadingState)

        advanceTimeBy(2.milliseconds)
        runCurrent()
        assertEquals(VideoLoadingState.DecodingData(engineKey = null, slowOpen = true), case.loadingState)

        advanceTimeBy(10.minutes)
        runCurrent()
        assertEquals(VideoLoadingState.DecodingData(engineKey = null, slowOpen = true), case.loadingState)
        assertEquals(MediaStatus.Opening, case.player.state.value.mediaStatus)
        assertEquals(case.first, case.selector.selected.value)
    }

    private object HttpsMediaResolver : MediaResolver {
        override fun supports(media: Media): Boolean = true

        override suspend fun resolve(media: Media, episode: EpisodeMetadata): MediaDataProvider<*> {
            return object : MediaDataProvider<UriMediaData> {
                override val extraFiles: MediaExtraFiles = MediaExtraFiles.EMPTY
                override suspend fun open(scopeForCleanup: CoroutineScope): UriMediaData =
                    UriMediaData("https://cdn.example.com/${media.mediaId}.mp4")
            }
        }
    }
}
