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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import me.him188.ani.app.data.models.preference.HlsAdFilteringMode
import me.him188.ani.app.data.models.preference.VideoScaffoldConfig
import me.him188.ani.app.data.repository.player.EpisodePlayHistoryRepository
import me.him188.ani.app.domain.cast.CastDevice
import me.him188.ani.app.domain.cast.CastDeviceUnreachableException
import me.him188.ani.app.domain.cast.CastMediaOptions
import me.him188.ani.app.domain.cast.CastMediampPlayer
import me.him188.ani.app.domain.cast.CastPlayerFactory
import me.him188.ani.app.domain.cast.DlnaService
import me.him188.ani.app.domain.cast.danmaku.CastDanmaku
import me.him188.ani.app.domain.media.TestMediaList
import me.him188.ani.app.domain.media.hls.HlsPlaybackOptions
import me.him188.ani.app.domain.media.hls.HlsPlaybackPreparer
import me.him188.ani.app.domain.media.hls.HlsPlaybackPreparerResult
import me.him188.ani.app.domain.media.resolver.EpisodeMetadata
import me.him188.ani.app.domain.media.resolver.MediaResolver
import me.him188.ani.app.domain.media.resolver.TestMediaDataProvider
import me.him188.ani.app.domain.player.VideoLoadingState
import me.him188.ani.app.domain.player.analytics.PlayFlowRecorder
import me.him188.ani.app.domain.player.extension.AbstractPlayerExtensionTest
import me.him188.ani.app.domain.settings.GetVideoScaffoldConfigUseCase
import me.him188.ani.app.videoplayer.RoutedMediampPlayer
import me.him188.ani.datasources.api.Media
import me.him188.ani.utils.coroutines.childScope
import org.openani.mediamp.InternalForInheritanceMediampApi
import org.openani.mediamp.MediaStatus
import org.openani.mediamp.MediampPlayer
import org.openani.mediamp.PlaybackErrorCode
import org.openani.mediamp.PlaybackException
import org.openani.mediamp.source.UriMediaData
import org.openani.mediamp.test.TestMediampPlayer
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * 投屏时播放路由的切换.
 *
 * @see EpisodeFetchSelectPlayState.castTo
 */
class EpisodeCastRoutingTest : AbstractPlayerExtensionTest() {
    @OptIn(InternalForInheritanceMediampApi::class)
    private class FakeCastPlayer(
        override val device: CastDevice,
        val backend: TestMediampPlayer,
    ) : CastMediampPlayer, MediampPlayer by backend {
        override var mediaOptions: CastMediaOptions = CastMediaOptions()
        override val isRelaying = MutableStateFlow(false)
        override val hasDanmaku = MutableStateFlow(false)
        override val volume = MutableStateFlow<Int?>(null)
        override fun setVolume(volume: Int) {}
    }

    private class CountingMediaResolver : MediaResolver {
        var resolveCount = 0
        override fun supports(media: Media): Boolean = true
        override suspend fun resolve(media: Media, episode: EpisodeMetadata): TestMediaDataProvider {
            resolveCount++
            return TestMediaDataProvider()
        }
    }

    private class RecordingHlsPlaybackPreparer : HlsPlaybackPreparer {
        var prepareCount = 0
        override suspend fun prepare(
            data: UriMediaData,
            options: HlsPlaybackOptions,
            startPositionHintMillis: Long?,
        ): HlsPlaybackPreparerResult {
            prepareCount++
            return HlsPlaybackPreparerResult(data, session = null)
        }
    }

    private class Case(
        val scope: CoroutineScope,
        val suite: EpisodePlayerTestSuite,
        val state: EpisodeFetchSelectPlayState,
        val player: RoutedMediampPlayer,
        val resolver: CountingMediaResolver,
        val hlsPreparer: RecordingHlsPlaybackPreparer,
        /** 每次投屏创建的播放器, 按创建顺序. */
        val castPlayers: List<FakeCastPlayer>,
    ) {
        val local: TestMediampPlayer get() = suite.player
        val remote: FakeCastPlayer get() = castPlayers.last()

        suspend fun select(media: Media) {
            val source = suite.mediaSelectorTestBuilder.delayedMediaSource("1")
            source.complete(TestMediaList)
            state.mediaSelectorFlow.filterNotNull().first().select(media)
        }
    }

    private val tv = CastDevice(
        id = "uuid:tv",
        name = "Living room TV",
        model = null,
        host = "192.168.1.50",
        avTransport = DlnaService("urn:schemas-upnp-org:service:AVTransport:1", "http://192.168.1.50/avt"),
        renderingControl = null,
    )
    private val box = tv.copy(id = "uuid:box", name = "Bedroom box", host = "192.168.1.60")

    /**
     * @param configureCastPlayer 在投屏的播放器创建后, 开始加载媒体之前调用.
     */
    private fun TestScope.createCase(
        routed: Boolean = true,
        config: VideoScaffoldConfig = VideoScaffoldConfig.AllDisabled,
        configureCastPlayer: (TestMediampPlayer) -> Unit = {},
    ): Case {
        val testScope = this.childScope()
        val suite = EpisodePlayerTestSuite(this, testScope)
        val resolver = CountingMediaResolver()
        val hlsPreparer = RecordingHlsPlaybackPreparer()
        val castPlayers = ArrayList<FakeCastPlayer>()
        suite.registerComponent<MediaResolver> { resolver }
        suite.registerComponent<HlsPlaybackPreparer> { hlsPreparer }
        suite.registerComponent<GetVideoScaffoldConfigUseCase> { GetVideoScaffoldConfigUseCase { flowOf(config) } }
        suite.registerComponent<CastPlayerFactory> {
            CastPlayerFactory { device, _ ->
                val backend = TestMediampPlayer(StandardTestDispatcher(testScheduler))
                configureCastPlayer(backend)
                FakeCastPlayer(device, backend).also { castPlayers += it }
            }
        }

        val player = RoutedMediampPlayer(suite.player)
        val state = EpisodeFetchSelectPlayState(
            subjectId,
            initialEpisodeId,
            if (routed) player else suite.player,
            suite.backgroundScope,
            extensions = listOf(),
            suite.koin,
            mainDispatcher = EmptyCoroutineContext,
            playFlow = PlayFlowRecorder(subjectId),
        )
        state.onUIReady()
        advanceUntilIdle()
        return Case(testScope, suite, state, player, resolver, hlsPreparer, castPlayers)
    }

    @Test
    fun `casting moves the playing media to the device at the current position`() = runTest {
        val case = createCase()
        case.select(TestMediaList[0])
        advanceUntilIdle()
        assertEquals(MediaStatus.Ready, case.local.state.value.mediaStatus)
        case.local.injectPosition(42_000)
        advanceUntilIdle()

        case.state.castTo(tv)
        // 界面立即得知正在投屏到哪台设备, 不等设备开始播放
        assertEquals(tv, case.state.castDeviceFlow.value)
        advanceUntilIdle()

        assertEquals(MediaStatus.Idle, case.local.state.value.mediaStatus)
        assertEquals(tv, case.remote.device)
        assertSame(case.remote, case.player.remote.value)
        assertEquals(MediaStatus.Ready, case.remote.backend.state.value.mediaStatus)
        assertTrue(case.remote.backend.state.value.playWhenReady)
        assertEquals(42_000, case.remote.backend.currentPositionMillis.value)
        assertEquals(42_000, case.player.currentPositionMillis.value)
        assertIs<VideoLoadingState.Succeed>(case.state.playerSession.videoLoadingState.value)

        case.scope.cancel()
    }

    @Test
    fun `changing the route reuses the resolved media`() = runTest {
        val case = createCase()
        case.select(TestMediaList[0])
        advanceUntilIdle()
        assertEquals(1, case.resolver.resolveCount)

        case.state.castTo(tv)
        advanceUntilIdle()
        case.state.castTo(null)
        advanceUntilIdle()

        // 网页资源的解析要重新加载页面; 换路由播放的是同一个地址, 不需要再解析
        assertEquals(1, case.resolver.resolveCount)
        assertEquals(MediaStatus.Ready, case.local.state.value.mediaStatus)

        case.scope.cancel()
    }

    @Test
    fun `stopping casting resumes on this device at the position the device reached`() = runTest {
        val case = createCase()
        case.select(TestMediaList[0])
        advanceUntilIdle()
        case.state.castTo(tv)
        advanceUntilIdle()
        val remote = case.remote
        remote.backend.injectPosition(60_000)
        advanceUntilIdle()

        case.state.castTo(null)
        assertNull(case.state.castDeviceFlow.value)
        advanceUntilIdle()

        assertNull(case.player.remote.value)
        assertEquals(MediaStatus.Released, remote.backend.state.value.mediaStatus)
        assertEquals(MediaStatus.Ready, case.local.state.value.mediaStatus)
        assertTrue(case.local.state.value.playWhenReady)
        assertEquals(60_000, case.local.currentPositionMillis.value)

        case.scope.cancel()
    }

    @Test
    fun `media selected while casting is loaded on the device`() = runTest {
        val case = createCase()
        case.select(TestMediaList[0])
        advanceUntilIdle()
        case.state.castTo(tv)
        advanceUntilIdle()
        case.remote.backend.injectPosition(42_000)
        advanceUntilIdle()

        case.state.mediaSelectorFlow.filterNotNull().first().select(TestMediaList[1])
        advanceUntilIdle()

        assertEquals(1, case.castPlayers.size)
        assertEquals(2, case.remote.backend.openCallCount)
        assertEquals(MediaStatus.Idle, case.local.state.value.mediaStatus)
        assertEquals(2, case.resolver.resolveCount)

        case.scope.cancel()
    }

    @Test
    fun `casting before a media is selected sends the first load to the device`() = runTest {
        val case = createCase()
        case.suite.koin.get<EpisodePlayHistoryRepository>().saveOrUpdate(initialEpisodeId, 30_000)

        case.state.castTo(tv)
        advanceUntilIdle()
        assertEquals(tv, case.state.castDeviceFlow.value)

        case.select(TestMediaList[0])
        advanceUntilIdle()

        assertEquals(0, case.local.openCallCount)
        assertEquals(MediaStatus.Ready, case.remote.backend.state.value.mediaStatus)
        // 没有正在播放的位置可以接续, 从记忆的进度开始
        assertEquals(30_000, case.remote.backend.currentPositionMillis.value)

        case.scope.cancel()
    }

    @Test
    fun `casting to another device moves playback there`() = runTest {
        val case = createCase()
        case.select(TestMediaList[0])
        advanceUntilIdle()
        case.state.castTo(tv)
        advanceUntilIdle()
        val first = case.remote
        first.backend.injectPosition(90_000)
        advanceUntilIdle()

        case.state.castTo(box)
        advanceUntilIdle()

        assertEquals(2, case.castPlayers.size)
        assertEquals(box, case.remote.device)
        assertEquals(box, case.state.castDeviceFlow.value)
        assertEquals(MediaStatus.Released, first.backend.state.value.mediaStatus)
        assertEquals(MediaStatus.Ready, case.remote.backend.state.value.mediaStatus)
        assertEquals(90_000, case.remote.backend.currentPositionMillis.value)

        case.scope.cancel()
    }

    @Test
    fun `casting again to the same device reconnects it`() = runTest {
        val case = createCase()
        case.select(TestMediaList[0])
        advanceUntilIdle()
        case.state.castTo(tv)
        advanceUntilIdle()
        val first = case.remote

        case.state.castTo(tv)
        advanceUntilIdle()

        assertEquals(2, case.castPlayers.size)
        assertNotSame(first, case.remote)
        assertEquals(MediaStatus.Released, first.backend.state.value.mediaStatus)
        assertEquals(MediaStatus.Ready, case.remote.backend.state.value.mediaStatus)

        case.scope.cancel()
    }

    @Test
    fun `the device receives the title and playback options`() = runTest {
        val case = createCase(
            config = VideoScaffoldConfig.AllDisabled.copy(
                hlsAdFilteringMode = HlsAdFilteringMode.ALL,
                castAlwaysRelay = true,
            ),
        )
        case.select(TestMediaList[0])
        advanceUntilIdle()
        val localPrepareCount = case.hlsPreparer.prepareCount
        assertEquals(1, localPrepareCount)

        case.state.castTo(tv)
        advanceUntilIdle()

        val options = case.remote.mediaOptions
        assertTrue(options.filterHlsAds)
        assertTrue(options.alwaysRelay)
        assertFalse(options.title.isNullOrBlank())
        // 设备访问不到只监听本机回环地址的 HLS 代理, 所以交给投屏播放器的是原始数据
        assertEquals(localPrepareCount, case.hlsPreparer.prepareCount)
        assertEquals("https://example.com", assertIs<UriMediaData>(case.remote.backend.mediaData.value).uri)

        case.scope.cancel()
    }

    @Test
    fun `danmaku chosen before casting are given to the device`() = runTest {
        val case = createCase()
        case.select(TestMediaList[0])
        advanceUntilIdle()
        val danmaku = flowOf<CastDanmaku>()

        case.state.setCastDanmaku(danmaku)
        advanceUntilIdle()
        // 在本机播放时与弹幕无关, 不重新加载
        assertEquals(1, case.resolver.resolveCount)
        assertEquals(MediaStatus.Ready, case.local.state.value.mediaStatus)

        case.state.castTo(tv)
        advanceUntilIdle()
        assertSame(danmaku, case.remote.mediaOptions.danmaku)

        case.scope.cancel()
    }

    @Test
    fun `turning danmaku on or off while casting reloads the media at the same position`() = runTest {
        val case = createCase()
        case.select(TestMediaList[0])
        advanceUntilIdle()
        case.state.castTo(tv)
        advanceUntilIdle()
        assertNull(case.remote.mediaOptions.danmaku)
        case.remote.backend.injectPosition(42_000)
        advanceUntilIdle()

        val danmaku = flowOf<CastDanmaku>()
        case.state.setCastDanmaku(danmaku)
        advanceUntilIdle()

        // 设备拿到的地址变了: 在同一台设备上重新加载, 接着原来的位置
        assertEquals(2, case.castPlayers.size)
        assertEquals(tv, case.remote.device)
        assertSame(danmaku, case.remote.mediaOptions.danmaku)
        assertEquals(MediaStatus.Ready, case.remote.backend.state.value.mediaStatus)
        assertEquals(42_000, case.remote.backend.currentPositionMillis.value)
        assertEquals(1, case.resolver.resolveCount)

        case.remote.backend.injectPosition(50_000)
        advanceUntilIdle()
        case.state.setCastDanmaku(null)
        advanceUntilIdle()

        assertEquals(3, case.castPlayers.size)
        assertNull(case.remote.mediaOptions.danmaku)
        assertEquals(50_000, case.remote.backend.currentPositionMillis.value)

        case.scope.cancel()
    }

    @Test
    fun `setting the same danmaku again does not reload`() = runTest {
        val case = createCase()
        case.select(TestMediaList[0])
        advanceUntilIdle()
        val danmaku = flowOf<CastDanmaku>()
        case.state.setCastDanmaku(danmaku)
        case.state.castTo(tv)
        advanceUntilIdle()

        case.state.setCastDanmaku(danmaku)
        advanceUntilIdle()

        assertEquals(1, case.castPlayers.size)

        case.scope.cancel()
    }

    @Test
    fun `an unreachable device is reported and the route stays on it`() = runTest {
        val unreachable = PlaybackException(
            PlaybackErrorCode.IO,
            "Cast device is not responding",
            CastDeviceUnreachableException("timed out"),
        )
        val case = createCase(
            configureCastPlayer = { it.openBehavior = TestMediampPlayer.OpenBehavior.Fail(unreachable) },
        )
        case.select(TestMediaList[0])
        advanceUntilIdle()
        case.local.injectPosition(42_000)
        advanceUntilIdle()

        case.state.castTo(tv)
        advanceUntilIdle()

        assertEquals(VideoLoadingState.CastDeviceUnreachable, case.state.playerSession.videoLoadingState.value)
        // 由用户决定重试还是退出投屏, 不自动回到本机播放
        assertEquals(tv, case.state.castDeviceFlow.value)
        assertEquals(MediaStatus.Idle, case.local.state.value.mediaStatus)

        case.scope.cancel()
    }

    @Test
    fun `a device that rejects the media reports an ordinary failure`() = runTest {
        val rejected = PlaybackException(PlaybackErrorCode.UNSUPPORTED_FORMAT, "The device rejected the media")
        val case = createCase(
            configureCastPlayer = { it.openBehavior = TestMediampPlayer.OpenBehavior.Fail(rejected) },
        )
        case.select(TestMediaList[0])
        advanceUntilIdle()

        case.state.castTo(tv)
        advanceUntilIdle()

        assertIs<VideoLoadingState.UnknownError>(case.state.playerSession.videoLoadingState.value)

        case.scope.cancel()
    }

    @Test
    fun `stopping casting when not casting does nothing`() = runTest {
        val case = createCase()
        case.select(TestMediaList[0])
        advanceUntilIdle()

        case.state.castTo(null)
        advanceUntilIdle()

        assertEquals(1, case.local.openCallCount)
        assertEquals(1, case.resolver.resolveCount)

        case.scope.cancel()
    }

    @Test
    fun `casting is unavailable without a routed player`() = runTest {
        val case = createCase(routed = false)
        case.select(TestMediaList[0])
        advanceUntilIdle()
        assertFalse(case.state.isCastSupported)

        case.state.castTo(tv)
        advanceUntilIdle()

        assertNull(case.state.castDeviceFlow.value)
        assertTrue(case.castPlayers.isEmpty())
        assertEquals(MediaStatus.Ready, case.local.state.value.mediaStatus)

        case.scope.cancel()
    }
}
