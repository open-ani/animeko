/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.episode

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.him188.ani.app.data.models.preference.VideoScaffoldConfig
import me.him188.ani.app.domain.cast.CastDevice
import me.him188.ani.app.domain.cast.CastMediaOptions
import me.him188.ani.app.domain.cast.CastMediampPlayer
import me.him188.ani.app.domain.cast.DlnaService
import me.him188.ani.app.domain.media.TestMediaList
import me.him188.ani.app.domain.media.hls.HlsPlaybackPreparer
import me.him188.ani.app.domain.media.hls.NoopHlsPlaybackPreparer
import me.him188.ani.app.domain.media.player.data.MediaDataProvider
import me.him188.ani.app.domain.media.resolver.EpisodeMetadata
import me.him188.ani.app.domain.media.resolver.MediaResolver
import me.him188.ani.app.domain.mediasource.instance.GetMediaSourceInstancesUseCase
import me.him188.ani.app.domain.mediasource.instance.MediaSourceInstance
import me.him188.ani.app.domain.player.VideoLoadingState
import me.him188.ani.app.domain.settings.GetVideoScaffoldConfigUseCase
import me.him188.ani.app.videoplayer.RoutedMediampPlayer
import me.him188.ani.datasources.api.EpisodeSort
import me.him188.ani.datasources.api.Media
import org.koin.core.Koin
import org.koin.dsl.module
import org.openani.mediamp.InternalForInheritanceMediampApi
import org.openani.mediamp.MediaStatus
import org.openani.mediamp.MediampPlayer
import org.openani.mediamp.io.SeekableInput
import org.openani.mediamp.source.MediaData
import org.openani.mediamp.source.MediaExtraFiles
import org.openani.mediamp.source.SeekableInputMediaData
import org.openani.mediamp.source.UriMediaData
import org.openani.mediamp.test.TestMediampPlayer
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * [PlayerSession.loadMedia] 的打开期限 ([PlayerOpenDeadline]).
 *
 * 加载在 backgroundScope 里进行 (有的用例让它一直挂起). advanceUntilIdle 不等后台任务, 所以用 advanceTimeBy 与 runCurrent 推进.
 */
class PlayerSessionOpenDeadlineTest {
    private val timeout = 30.seconds
    private val giveUp = PlayerOpenDeadline(timeout) { true }
    private val keepWaiting = PlayerOpenDeadline(timeout) { false }

    @Test
    fun `network media not opened within the deadline fails with OpenTimedOut and stops the player`() = runTest {
        val case = createCase(UriMediaData("https://example.com/v.mp4"))
        val hold = case.holdOpen()

        val load = case.load(giveUp)
        advanceTimeBy(timeout - 1.milliseconds)
        runCurrent()
        assertIs<VideoLoadingState.DecodingData>(case.loadingState)
        assertEquals(MediaStatus.Opening, case.player.state.value.mediaStatus)

        advanceTimeBy(2.milliseconds)
        runCurrent()
        assertIs<VideoLoadingState.OpenTimedOut>(case.loadingState)
        assertTrue(load.isCompleted)
        assertEquals(MediaStatus.Idle, case.player.state.value.mediaStatus)
        assertNull(case.player.mediaData.value)
        assertEquals(listOf("failed SET_MEDIA_DATA OpenTimedOut"), case.listener.events)

        // 被放弃的打开之后才完成, 也不能留下一个在后台播放的播放器
        hold.release()
        runCurrent()
        assertIs<VideoLoadingState.OpenTimedOut>(case.loadingState)
        assertEquals(MediaStatus.Idle, case.player.state.value.mediaStatus)
    }

    @Test
    fun `network media opened just before the deadline plays`() = runTest {
        val case = createCase(UriMediaData("https://example.com/v.mp4"))
        val hold = case.holdOpen()

        case.load(giveUp)
        advanceTimeBy(timeout - 1.milliseconds)
        hold.release()
        runCurrent()

        assertIs<VideoLoadingState.Succeed>(case.loadingState)
        assertEquals(MediaStatus.Ready, case.player.state.value.mediaStatus)
        assertEquals(listOf("ready"), case.listener.events)
    }

    @Test
    fun `open completing at the same moment as the deadline leaves a consistent state`() = runTest {
        val case = createCase(UriMediaData("https://example.com/v.mp4"))
        val hold = case.holdOpen()
        // 与期限同一时刻完成打开 (FILE_LOADED)
        backgroundScope.launch {
            delay(timeout)
            hold.release()
        }

        val load = case.load(giveUp)
        advanceTimeBy(timeout + 1.seconds)
        runCurrent()

        assertTrue(load.isCompleted)
        when (val state = case.loadingState) {
            is VideoLoadingState.Succeed -> assertEquals(MediaStatus.Ready, case.player.state.value.mediaStatus)
            is VideoLoadingState.OpenTimedOut -> {
                assertEquals(MediaStatus.Idle, case.player.state.value.mediaStatus)
                assertNull(case.player.mediaData.value)
            }

            else -> error("Unexpected loading state $state")
        }
        assertEquals(1, case.listener.events.size)
    }

    @Test
    fun `a deadline that keeps waiting marks the open as slow and plays once opened`() = runTest {
        val case = createCase(UriMediaData("https://example.com/v.mp4"))
        val hold = case.holdOpen()

        val load = case.load(keepWaiting)
        advanceTimeBy(timeout - 1.milliseconds)
        runCurrent()
        assertEquals(VideoLoadingState.DecodingData(engineKey = null, slowOpen = false), case.loadingState)

        advanceTimeBy(2.milliseconds)
        runCurrent()
        assertEquals(VideoLoadingState.DecodingData(engineKey = null, slowOpen = true), case.loadingState)
        assertEquals(MediaStatus.Opening, case.player.state.value.mediaStatus)

        advanceTimeBy(10.minutes)
        runCurrent()
        assertFalse(load.isCompleted)
        assertEquals(MediaStatus.Opening, case.player.state.value.mediaStatus)

        hold.release()
        runCurrent()
        assertIs<VideoLoadingState.Succeed>(case.loadingState)
        assertEquals(MediaStatus.Ready, case.player.state.value.mediaStatus)
        assertEquals(listOf("ready"), case.listener.events)
    }

    @Test
    fun `whether to give up is asked once when the deadline expires`() = runTest {
        val case = createCase(UriMediaData("https://example.com/v.mp4"))
        case.holdOpen()
        val askedAt = mutableListOf<Long>()
        var giveUpNow = false
        val start = testScheduler.currentTime

        case.load(
            PlayerOpenDeadline(timeout) {
                askedAt += testScheduler.currentTime - start
                giveUpNow
            },
        )
        advanceTimeBy(timeout - 1.milliseconds)
        runCurrent()
        assertEquals(emptyList<Long>(), askedAt)

        // 开始加载时还不能放弃, 到期时可以了: 按到期时的回答
        giveUpNow = true
        advanceTimeBy(2.milliseconds)
        runCurrent()
        assertEquals(listOf(timeout.inWholeMilliseconds), askedAt)
        assertIs<VideoLoadingState.OpenTimedOut>(case.loadingState)
        assertEquals(MediaStatus.Idle, case.player.state.value.mediaStatus)
    }

    @Test
    fun `an open that completes while the decision is pending plays`() = runTest {
        val case = createCase(UriMediaData("https://example.com/v.mp4"))
        val hold = case.holdOpen()
        val decision = CompletableDeferred<Boolean>()

        val load = case.load(PlayerOpenDeadline(timeout) { decision.await() })
        advanceTimeBy(timeout + 1.milliseconds)
        runCurrent()
        assertEquals(VideoLoadingState.DecodingData(engineKey = null, slowOpen = true), case.loadingState)

        hold.release()
        runCurrent()
        assertTrue(load.isCompleted)
        assertIs<VideoLoadingState.Succeed>(case.loadingState)
        assertEquals(MediaStatus.Ready, case.player.state.value.mediaStatus)
        assertEquals(listOf("ready"), case.listener.events)

        // 回答来得太晚, 不再有影响
        decision.complete(true)
        runCurrent()
        assertIs<VideoLoadingState.Succeed>(case.loadingState)
        assertEquals(MediaStatus.Ready, case.player.state.value.mediaStatus)
    }

    @Test
    fun `a decision that fails keeps waiting`() = runTest {
        val case = createCase(UriMediaData("https://example.com/v.mp4"))
        val hold = case.holdOpen()

        val load = case.load(PlayerOpenDeadline(timeout) { throw IllegalStateException("no answer") })
        advanceTimeBy(timeout + 1.milliseconds)
        runCurrent()
        assertFalse(load.isCompleted)
        assertEquals(VideoLoadingState.DecodingData(engineKey = null, slowOpen = true), case.loadingState)
        assertEquals(MediaStatus.Opening, case.player.state.value.mediaStatus)

        hold.release()
        runCurrent()
        assertIs<VideoLoadingState.Succeed>(case.loadingState)
    }

    @Test
    fun `without a deadline the open waits indefinitely`() = runTest {
        val case = createCase(UriMediaData("https://example.com/v.mp4"))
        case.holdOpen()

        val load = case.load(openDeadline = null)
        advanceTimeBy(10.minutes)
        runCurrent()

        assertFalse(load.isCompleted)
        assertEquals(VideoLoadingState.DecodingData(engineKey = null, slowOpen = false), case.loadingState)
        assertEquals(MediaStatus.Opening, case.player.state.value.mediaStatus)
    }

    @Test
    fun `local hls proxy counts as network media`() = runTest {
        val case = createCase(UriMediaData("http://127.0.0.1:18080/proxied.m3u8"))
        case.holdOpen()

        case.load(giveUp)
        advanceTimeBy(timeout + 1.milliseconds)
        runCurrent()

        assertIs<VideoLoadingState.OpenTimedOut>(case.loadingState)
    }

    @Test
    fun `local files are not subject to the deadline`() = runTest {
        assertNotSubjectToDeadline(createCase(UriMediaData("file:///videos/episode-01.mkv")))
    }

    @Test
    fun `seekable input media such as BT is not subject to the deadline`() = runTest {
        assertNotSubjectToDeadline(createCase(FakeSeekableInputMediaData("http://127.0.0.1:18080/torrent/episode-01.mkv")))
    }

    @Test
    fun `casting is not subject to the deadline`() = runTest {
        val local = TestMediampPlayer(StandardTestDispatcher(testScheduler))
        val cast = FakeCastPlayer(TestMediampPlayer(StandardTestDispatcher(testScheduler)))
        val routed = RoutedMediampPlayer(local)
        routed.routeTo(cast)
        val case = createCase(UriMediaData("https://example.com/v.mp4"), routed)
        cast.backend.openBehavior = TestMediampPlayer.OpenBehavior.Hold()

        val load = case.load(giveUp)
        advanceTimeBy(10.minutes)
        runCurrent()

        assertFalse(load.isCompleted)
        assertIs<VideoLoadingState.DecodingData>(case.loadingState)
        assertEquals(MediaStatus.Opening, cast.backend.state.value.mediaStatus)
    }

    @Test
    fun `consecutive timeouts are distinct failures`() = runTest {
        val case = createCase(UriMediaData("https://example.com/v.mp4"))

        case.holdOpen()
        case.load(giveUp)
        advanceTimeBy(timeout + 1.milliseconds)
        runCurrent()
        val first = assertIs<VideoLoadingState.OpenTimedOut>(case.loadingState)

        case.holdOpen()
        case.load(giveUp)
        advanceTimeBy(timeout + 1.milliseconds)
        runCurrent()
        val second = assertIs<VideoLoadingState.OpenTimedOut>(case.loadingState)

        // StateFlow 按 equals 合并相同的值; 两次超时是两次失败, 观察者要能分别看到
        assertNotEquals<VideoLoadingState>(first, second)
    }

    private fun TestScope.assertNotSubjectToDeadline(case: Case) {
        case.holdOpen()

        val load = case.load(giveUp)
        advanceTimeBy(10.minutes)
        runCurrent()

        assertFalse(load.isCompleted)
        assertEquals(VideoLoadingState.DecodingData(engineKey = null, slowOpen = false), case.loadingState)
        assertEquals(MediaStatus.Opening, case.player.state.value.mediaStatus)
    }

    private class Case(
        private val scope: TestScope,
        val session: PlayerSession,
        /** 实际承载打开的播放器: 本机播放时就是本机播放器. */
        val player: TestMediampPlayer,
    ) {
        val listener = RecordingMediaLoadListener()
        val loadingState: VideoLoadingState get() = session.videoLoadingState.value

        fun holdOpen(): TestMediampPlayer.OpenBehavior.Hold =
            TestMediampPlayer.OpenBehavior.Hold().also { player.openBehavior = it }

        fun load(openDeadline: PlayerOpenDeadline?): Job = scope.backgroundScope.launch {
            session.loadMedia(TestMediaList.first(), EPISODE, listener = listener, openDeadline = openDeadline)
        }

        companion object {
            private val EPISODE = EpisodeMetadata(title = "EP1", ep = EpisodeSort(1), sort = EpisodeSort(1))
        }
    }

    private fun TestScope.createCase(
        data: MediaData,
        routedPlayer: RoutedMediampPlayer? = null,
    ): Case {
        val koin = Koin()
        koin.loadModules(
            listOf(
                module {
                    single<MediaResolver> { StaticMediaResolver(data) }
                    single<GetVideoScaffoldConfigUseCase> {
                        GetVideoScaffoldConfigUseCase { flowOf(VideoScaffoldConfig.AllDisabled) }
                    }
                    single<GetMediaSourceInstancesUseCase> {
                        object : GetMediaSourceInstancesUseCase {
                            override fun invoke(): Flow<List<MediaSourceInstance>> = flowOf(emptyList())
                        }
                    }
                    single<HlsPlaybackPreparer> { NoopHlsPlaybackPreparer }
                },
            ),
        )
        val player: MediampPlayer = routedPlayer ?: TestMediampPlayer(StandardTestDispatcher(testScheduler))
        val session = PlayerSession(player, koin, backgroundScope, mainDispatcher = EmptyCoroutineContext)
        val opening = (routedPlayer?.remote?.value as? FakeCastPlayer)?.backend
            ?: (routedPlayer?.local ?: player) as TestMediampPlayer
        return Case(this, session, opening)
    }

    private class StaticMediaResolver(private val data: MediaData) : MediaResolver {
        override fun supports(media: Media): Boolean = true

        override suspend fun resolve(media: Media, episode: EpisodeMetadata): MediaDataProvider<*> {
            return object : MediaDataProvider<MediaData> {
                override val extraFiles: MediaExtraFiles = MediaExtraFiles.EMPTY
                override suspend fun open(scopeForCleanup: CoroutineScope): MediaData = data
            }
        }
    }

    class RecordingMediaLoadListener : MediaLoadListener {
        val events = mutableListOf<String>()

        override fun onReady(elapsed: Duration) {
            events += "ready"
        }

        override fun onFailed(phase: MediaLoadPhase, state: VideoLoadingState.Failed, elapsed: Duration) {
            events += "failed $phase $state"
        }

        override fun onCancelled(phase: MediaLoadPhase, elapsed: Duration) {
            events += "cancelled $phase"
        }
    }

    private class FakeSeekableInputMediaData(override val uri: String) : SeekableInputMediaData {
        override val extraFiles: MediaExtraFiles get() = MediaExtraFiles.EMPTY
        override val options: List<String> get() = emptyList()
        override fun fileLength(): Long? = null
        override suspend fun createInput(coroutineContext: CoroutineContext): SeekableInput =
            throw UnsupportedOperationException("Not opened in tests")

        override fun close() {}
    }

    @OptIn(InternalForInheritanceMediampApi::class)
    private class FakeCastPlayer(
        val backend: TestMediampPlayer,
    ) : CastMediampPlayer, MediampPlayer by backend {
        override val device: CastDevice = CastDevice(
            id = "uuid:tv",
            name = "Living room TV",
            model = null,
            host = "192.168.1.50",
            avTransport = DlnaService("urn:schemas-upnp-org:service:AVTransport:1", "http://192.168.1.50/avt"),
            renderingControl = null,
        )
        override var mediaOptions: CastMediaOptions = CastMediaOptions()
        override val isRelaying = MutableStateFlow(false)
        override val hasDanmaku = MutableStateFlow(false)
        override val volume = MutableStateFlow<Int?>(null)
        override fun setVolume(volume: Int) {}
    }
}
