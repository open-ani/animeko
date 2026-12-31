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

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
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
import org.openani.mediamp.source.MediaExtraFiles
import org.openani.mediamp.source.UriMediaData
import org.openani.mediamp.test.TestMediampPlayer
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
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
        val first: Media,
        val second: Media,
    ) {
        val player: TestMediampPlayer get() = suite.player
        val loadingState: VideoLoadingState get() = state.playerSession.videoLoadingState.value

        fun holdOpen(): TestMediampPlayer.OpenBehavior.Hold =
            TestMediampPlayer.OpenBehavior.Hold().also { player.openBehavior = it }
    }

    /**
     * 两个在线源各有一个资源, 解析出 https 地址. 页面装有 [SwitchMediaOnPlayerErrorExtension].
     */
    private suspend fun TestScope.createCase(
        preferKind: MediaSourceKind? = MediaSourceKind.WEB,
        autoSwitch: Boolean = true,
        playerOpenTimeout: () -> Duration? = { timeout },
    ): Case {
        val scope = childScope()
        val suite = EpisodePlayerTestSuite(this, scope)
        val builder = suite.mediaSelectorTestBuilder
        val first = builder.createMedia("a")
        val second = builder.createMedia("b")
        builder.delayedMediaSource("a").complete(listOf(first))
        builder.delayedMediaSource("b").complete(listOf(second))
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
        selector.filteredCandidatesMedia.first { it.size == 2 }
        return Case(scope, suite, state, selector, first, second)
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
    fun `a replacement that does not open in time is replaced again`() = runTest {
        val case = createCase()
        case.holdOpen()

        case.selector.selectAutomatically(case.first, expectedSelection = null, SelectTrigger.AUTO_STARTUP)
        advanceTimeBy(timeout + 1.milliseconds)
        runCurrent()
        assertIs<VideoLoadingState.OpenTimedOut>(case.loadingState)

        // 换上的资源同样打不开: 再次超时, 再次换源. 两个资源都试过后没有可换的了, 停在第二次超时
        case.holdOpen()
        advanceTimeBy(5.seconds)
        runCurrent()
        assertEquals(case.second, case.selector.selected.value)
        assertIs<VideoLoadingState.DecodingData>(case.loadingState)

        advanceTimeBy(timeout)
        runCurrent()
        assertIs<VideoLoadingState.OpenTimedOut>(case.loadingState)
        assertEquals(MediaStatus.Idle, case.player.state.value.mediaStatus)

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
