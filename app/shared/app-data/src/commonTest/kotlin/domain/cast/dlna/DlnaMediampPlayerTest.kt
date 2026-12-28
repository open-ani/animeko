/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.dlna

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.him188.ani.app.domain.cast.CastMediaOptions
import me.him188.ani.app.domain.cast.CastMediaPublisher
import me.him188.ani.app.domain.cast.isCastDeviceUnreachable
import me.him188.ani.app.domain.media.hls.NoopHlsPlaybackPreparer
import me.him188.ani.utils.ktor.asScopedHttpClient
import org.openani.mediamp.MediaStatus
import org.openani.mediamp.PlaybackEvent
import org.openani.mediamp.PlaybackException
import org.openani.mediamp.errorOrNull
import org.openani.mediamp.source.UriMediaData
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * [DlnaMediampPlayer] 对一台模拟设备 ([FakeDlnaRenderer]) 的行为, 全程在虚拟时间上运行.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DlnaMediampPlayerTest {
    private class Fixture(scope: TestScope) {
        val dispatcher: CoroutineDispatcher = StandardTestDispatcher(scope.testScheduler)
        val renderer = FakeDlnaRenderer(now = { scope.currentTime }, dispatcher)
        val player = DlnaMediampPlayer(
            DlnaRendererClient(renderer.client, renderer.device),
            CastMediaPublisher(
                relayClient = renderer.client.asScopedHttpClient(),
                probeClient = renderer.client.asScopedHttpClient(),
                hlsPlaybackPreparer = NoopHlsPlaybackPreparer,
            ),
            parentCoroutineContext = scope.backgroundScope.coroutineContext,
            mainDispatcher = dispatcher,
            ioDispatcher = dispatcher,
            resolveLocalAddress = { "192.168.1.2" },
        )
        val events = ArrayList<PlaybackEvent>()

        init {
            scope.backgroundScope.launch(dispatcher, start = CoroutineStart.UNDISPATCHED) {
                player.events.collect { events += it }
            }
        }
    }

    private fun runPlayerTest(block: suspend Fixture.(TestScope) -> Unit) = runTest {
        Fixture(this).block(this)
    }

    private val media get() = UriMediaData("http://example.com/videos/ep1.mp4?a=1&b=2")

    @Test
    fun `open loads the uri on the device and starts playing`() = runPlayerTest {
        player.mediaOptions = CastMediaOptions(title = "Frieren <28>")
        player.setMediaData(media, playWhenReady = true)

        assertEquals(listOf("Stop", "SetAVTransportURI", "Play"), renderer.actions)
        assertEquals("http://example.com/videos/ep1.mp4?a=1&b=2", renderer.uri)
        assertTrue("<dc:title>Frieren &lt;28&gt;</dc:title>" in renderer.metadata!!, renderer.metadata)
        assertTrue("http-get:*:video/mp4:*" in renderer.metadata!!, renderer.metadata)
        assertEquals(DlnaTransportState.PLAYING, renderer.transportState)

        assertEquals(MediaStatus.Ready, player.state.value.mediaStatus)
        assertTrue(player.state.value.isPlaying)
        assertEquals(renderer.durationMillis, player.mediaProperties.value?.durationMillis)
        assertEquals("Frieren <28>", player.mediaProperties.value?.title)
        assertFalse(player.isRelaying.value)
    }

    @Test
    fun `open at a start position seeks the device`() = runPlayerTest {
        player.setMediaData(media, playWhenReady = true, startPositionMillis = 605_000)

        assertEquals("Seek(00:10:05)", renderer.actions.last())
        assertEquals(605_000, player.currentPositionMillis.value)
        assertTrue(renderer.positionMillis >= 605_000)
    }

    @Test
    fun `open at a start position seeks a compliant device once`() = runPlayerTest { scope ->
        player.setMediaData(media, playWhenReady = true, startPositionMillis = 605_000)
        scope.advanceTimeBy(8_000)

        assertEquals(1, renderer.actions.count { it.startsWith("Seek") }, renderer.actions.toString())
        assertTrue(player.currentPositionMillis.value in 611_000..614_000, "${player.currentPositionMillis.value}")
    }

    @Test
    fun `start position is restored when the device drops a seek received while loading`() = runPlayerTest { scope ->
        renderer.eagerPlayingState = true
        renderer.loadMillis = 1_500

        player.setMediaData(media, playWhenReady = true, startPositionMillis = 605_000)
        val positions = ArrayList<Long>()
        scope.backgroundScope.launch(dispatcher, start = CoroutineStart.UNDISPATCHED) {
            player.currentPositionMillis.collect { positions += it }
        }
        scope.advanceTimeBy(8_000)

        // 加载完成后设备从头播放, 被发现后再跳一次
        assertEquals(listOf("Seek(00:10:05)", "Seek(00:10:05)"), renderer.actions.filter { it.startsWith("Seek") })
        assertTrue(renderer.positionMillis >= 605_000, "${renderer.positionMillis}")
        // 进度条没有跳回开头
        assertTrue(positions.all { it >= 605_000 }, positions.toString())
        assertTrue(positions.last() > 605_000, positions.toString())
        assertTrue(player.state.value.isPlaying)
    }

    @Test
    fun `start position is restored once a slowly loading device starts playing`() = runPlayerTest { scope ->
        renderer.eagerPlayingState = true
        renderer.echoDroppedSeek = false
        renderer.loadMillis = 12_000

        player.setMediaData(media, playWhenReady = true, startPositionMillis = 605_000)
        scope.advanceTimeBy(11_000)
        // 媒体还在加载: 这时再跳也会被丢掉, 所以不重试
        assertEquals(1, renderer.actions.count { it.startsWith("Seek") }, renderer.actions.toString())
        assertEquals(605_000, player.currentPositionMillis.value)

        scope.advanceTimeBy(6_000)
        assertEquals(2, renderer.actions.count { it.startsWith("Seek") }, renderer.actions.toString())
        assertTrue(renderer.positionMillis >= 605_000, "${renderer.positionMillis}")
        assertTrue(player.currentPositionMillis.value > 605_000, "${player.currentPositionMillis.value}")
    }

    @Test
    fun `start position is given up when the device cannot seek`() = runPlayerTest { scope ->
        renderer.rejectSeek = true

        player.setMediaData(media, playWhenReady = true, startPositionMillis = 605_000)
        scope.advanceTimeBy(10_000)

        assertEquals(3, renderer.actions.count { it.startsWith("Seek") }, renderer.actions.toString())
        // 之后跟随设备实际的位置
        assertTrue(player.currentPositionMillis.value in 5_000..11_000, "${player.currentPositionMillis.value}")
        assertTrue(player.state.value.isPlaying)
    }

    @Test
    fun `seeking by the user cancels the pending start position`() = runPlayerTest { scope ->
        renderer.eagerPlayingState = true
        renderer.loadMillis = 500
        player.setMediaData(media, playWhenReady = true, startPositionMillis = 605_000)
        scope.advanceTimeBy(600)

        player.seekTo(60_000)
        scope.advanceTimeBy(8_000)

        assertEquals(listOf("Seek(00:10:05)", "Seek(00:01:00)"), renderer.actions.filter { it.startsWith("Seek") })
        assertTrue(player.currentPositionMillis.value in 60_000..70_000, "${player.currentPositionMillis.value}")
    }

    @Test
    fun `open without play intent leaves the device paused`() = runPlayerTest {
        player.setMediaData(media, playWhenReady = false)

        assertEquals(DlnaTransportState.PAUSED, renderer.transportState)
        assertEquals(MediaStatus.Ready, player.state.value.mediaStatus)
        assertFalse(player.state.value.playWhenReady)
    }

    @Test
    fun `position follows the device`() = runPlayerTest { scope ->
        player.setMediaData(media, playWhenReady = true)
        scope.advanceTimeBy(10_000)
        scope.runCurrent()

        val position = player.currentPositionMillis.value
        assertTrue(position in 8_000..11_000, "position=$position")
    }

    @Test
    fun `pause and play are sent to the device`() = runPlayerTest { scope ->
        player.setMediaData(media, playWhenReady = true)
        renderer.actions.clear()

        player.pause()
        assertFalse(player.state.value.playWhenReady)
        scope.advanceTimeBy(100)
        assertEquals(listOf("Pause"), renderer.actions)
        assertEquals(DlnaTransportState.PAUSED, renderer.transportState)

        player.play()
        scope.advanceTimeBy(100)
        assertEquals(listOf("Pause", "Play"), renderer.actions)
        assertEquals(DlnaTransportState.PLAYING, renderer.transportState)
        assertTrue(player.state.value.isPlaying)
    }

    @Test
    fun `seek is sent to the device and completes there`() = runPlayerTest { scope ->
        player.setMediaData(media, playWhenReady = true)
        renderer.actions.clear()

        player.seekTo(600_000)
        assertEquals(600_000, player.currentPositionMillis.value) // optimistic
        scope.advanceTimeBy(1_000)

        assertEquals(listOf("Seek(00:10:00)"), renderer.actions)
        assertTrue(events.any { it is PlaybackEvent.SeekCompleted }, events.toString())
        scope.advanceTimeBy(5_000)
        val position = player.currentPositionMillis.value
        assertTrue(position in 604_000..607_000, "position=$position")
        assertTrue(player.state.value.isPlaying)
    }

    @Test
    fun `seek is sent again when the device dropped it while loading`() = runPlayerTest { scope ->
        renderer.eagerPlayingState = true
        renderer.echoDroppedSeek = false
        renderer.loadMillis = 2_000
        player.setMediaData(media, playWhenReady = true)

        player.seekTo(600_000)
        scope.advanceTimeBy(10_000)

        assertEquals(listOf("Seek(00:10:00)", "Seek(00:10:00)"), renderer.actions.filter { it.startsWith("Seek") })
        assertEquals(1, events.count { it is PlaybackEvent.SeekCompleted })
        assertTrue(player.currentPositionMillis.value in 600_000..610_000, "${player.currentPositionMillis.value}")
    }

    @Test
    fun `consecutive seeks only send the last one`() = runPlayerTest { scope ->
        player.setMediaData(media, playWhenReady = true)
        renderer.actions.clear()

        player.seekTo(100_000)
        player.seekTo(200_000)
        player.seekTo(300_000)
        scope.advanceTimeBy(1_000)

        assertEquals(listOf("Seek(00:05:00)"), renderer.actions)
        assertEquals(1, events.count { it is PlaybackEvent.SeekCompleted })
    }

    @Test
    fun `rejected seek completes at the current position`() = runPlayerTest { scope ->
        player.setMediaData(media, playWhenReady = true)
        scope.advanceTimeBy(5_000)
        renderer.rejectSeek = true

        player.seekTo(600_000)
        scope.advanceTimeBy(2_000)

        assertTrue(events.any { it is PlaybackEvent.SeekCompleted }, events.toString())
        val position = player.currentPositionMillis.value
        assertTrue(position < 10_000, "position=$position")
        assertTrue(player.state.value.isPlaying)
    }

    @Test
    fun `pause from the device remote is adopted`() = runPlayerTest { scope ->
        player.setMediaData(media, playWhenReady = true)
        scope.advanceTimeBy(3_000)

        renderer.pauseFromRemote()
        scope.advanceTimeBy(2_000)

        assertEquals(MediaStatus.Ready, player.state.value.mediaStatus)
        assertFalse(player.state.value.playWhenReady)
        assertTrue(PlaybackEvent.ExternalPlayWhenReadyChanged(false) in events, events.toString())
    }

    @Test
    fun `reaching the end of media ends playback`() = runPlayerTest { scope ->
        player.setMediaData(media, playWhenReady = true)
        scope.advanceTimeBy(2_000)
        renderer.jumpTo(renderer.durationMillis - 3_500)
        scope.advanceTimeBy(6_000)

        assertEquals(DlnaTransportState.STOPPED, renderer.transportState)
        assertEquals(MediaStatus.Ended, player.state.value.mediaStatus)
        val ended = events.filterIsInstance<PlaybackEvent.MediaEnded>().single()
        assertEquals(renderer.durationMillis, ended.durationMillis)
        assertEquals(renderer.durationMillis, ended.finalPositionMillis)
    }

    @Test
    fun `play after the end replays from the beginning`() = runPlayerTest { scope ->
        player.setMediaData(media, playWhenReady = true)
        scope.advanceTimeBy(2_000)
        renderer.jumpTo(renderer.durationMillis - 3_500)
        scope.advanceTimeBy(6_000)
        assertEquals(MediaStatus.Ended, player.state.value.mediaStatus)
        renderer.actions.clear()

        player.play()
        scope.advanceTimeBy(5_000)

        assertEquals(listOf("Stop", "SetAVTransportURI", "Play"), renderer.actions)
        assertEquals(DlnaTransportState.PLAYING, renderer.transportState)
        assertTrue(player.state.value.isPlaying)
        assertTrue(player.currentPositionMillis.value < 6_000, "position=${player.currentPositionMillis.value}")
    }

    @Test
    fun `playback stopped on the device appears paused and resumes where it stopped`() = runPlayerTest { scope ->
        player.setMediaData(media, playWhenReady = true)
        scope.advanceTimeBy(2_000)
        renderer.jumpTo(300_000)
        scope.advanceTimeBy(2_000)

        renderer.stopFromRemote()
        scope.advanceTimeBy(2_000)
        assertEquals(MediaStatus.Ready, player.state.value.mediaStatus)
        assertFalse(player.state.value.playWhenReady)
        assertTrue(events.none { it is PlaybackEvent.MediaEnded })
        renderer.actions.clear()

        player.play()
        scope.advanceTimeBy(5_000)

        assertEquals(listOf("Stop", "SetAVTransportURI", "Play"), renderer.actions.take(3))
        assertTrue(renderer.actions[3].startsWith("Seek(00:05:0"), renderer.actions.toString())
        assertEquals(DlnaTransportState.PLAYING, renderer.transportState)
        assertTrue(player.state.value.isPlaying)
        assertTrue(renderer.positionMillis >= 300_000)
    }

    @Test
    fun `device going offline during playback reports an unreachable error`() = runPlayerTest { scope ->
        player.setMediaData(media, playWhenReady = true)
        scope.advanceTimeBy(2_000)

        renderer.unreachable = true
        scope.advanceTimeBy(10_000)

        val error = assertNotNull(player.state.value.errorOrNull)
        assertTrue(error.isCastDeviceUnreachable)
        assertTrue(events.any { it is PlaybackEvent.ErrorOccurred })
    }

    @Test
    fun `a transient failure does not end playback`() = runPlayerTest { scope ->
        player.setMediaData(media, playWhenReady = true)
        scope.advanceTimeBy(2_000)

        renderer.unreachable = true
        scope.advanceTimeBy(1_500)
        renderer.unreachable = false
        scope.advanceTimeBy(10_000)

        assertTrue(player.state.value.isPlaying)
    }

    @Test
    fun `open fails when the device cannot play the media`() = runPlayerTest {
        renderer.failToPlay = true

        val exception = assertFailsWith<PlaybackException> { player.setMediaData(media, playWhenReady = true) }

        assertFalse(exception.isCastDeviceUnreachable)
        assertIs<MediaStatus.Error>(player.state.value.mediaStatus)
    }

    @Test
    fun `media that fails after the device reported playing is an error`() = runPlayerTest { scope ->
        renderer.eagerPlayingState = true
        renderer.failToPlay = true
        renderer.reportErrorStatus = true

        // 设备一收到 Play 就上报播放, 打开因此成功
        player.setMediaData(media, playWhenReady = true)
        assertEquals(MediaStatus.Ready, player.state.value.mediaStatus)
        scope.advanceTimeBy(3_000)

        val error = assertNotNull(player.state.value.errorOrNull)
        assertFalse(error.isCastDeviceUnreachable)
        assertIs<MediaStatus.Error>(player.state.value.mediaStatus)
    }

    @Test
    fun `media that never played is an error even when the device reports no error status`() = runPlayerTest { scope ->
        renderer.eagerPlayingState = true
        renderer.failToPlay = true
        // 设备还报着上一个媒体的时长, 位置看上去就在结尾附近
        renderer.staleDurationMillis = 3_000

        player.setMediaData(media, playWhenReady = true)
        scope.advanceTimeBy(3_000)

        assertIs<MediaStatus.Error>(player.state.value.mediaStatus)
        assertTrue(events.none { it is PlaybackEvent.MediaEnded }, events.toString())
    }

    @Test
    fun `a device that keeps reporting playing without ever playing is an error`() = runPlayerTest { scope ->
        renderer.eagerPlayingState = true
        renderer.failToPlay = true
        renderer.hangOnFailure = true

        player.setMediaData(media, playWhenReady = true)
        scope.advanceTimeBy(40_000)
        assertEquals(MediaStatus.Ready, player.state.value.mediaStatus)

        scope.advanceTimeBy(10_000)
        val error = assertNotNull(player.state.value.errorOrNull)
        assertFalse(error.isCastDeviceUnreachable)
    }

    @Test
    fun `a device that starts playing late is not an error`() = runPlayerTest { scope ->
        renderer.eagerPlayingState = true
        renderer.loadMillis = 30_000

        player.setMediaData(media, playWhenReady = true)
        scope.advanceTimeBy(60_000)

        assertEquals(MediaStatus.Ready, player.state.value.mediaStatus)
        assertTrue(player.state.value.isPlaying)
        assertTrue(player.currentPositionMillis.value in 25_000..31_000, "${player.currentPositionMillis.value}")
    }

    @Test
    fun `an error on the device during playback is reported`() = runPlayerTest { scope ->
        player.setMediaData(media, playWhenReady = true)
        scope.advanceTimeBy(5_000)
        assertTrue(player.state.value.isPlaying)

        renderer.failFromDevice()
        scope.advanceTimeBy(2_000)

        val error = assertNotNull(player.state.value.errorOrNull)
        assertFalse(error.isCastDeviceUnreachable)
        assertTrue(events.none { it is PlaybackEvent.MediaEnded }, events.toString())
    }

    @Test
    fun `open fails as unreachable when the device does not respond`() = runPlayerTest {
        renderer.unreachable = true

        val exception = assertFailsWith<PlaybackException> { player.setMediaData(media, playWhenReady = true) }

        assertTrue(exception.isCastDeviceUnreachable)
    }

    @Test
    fun `metadata is dropped when the device rejects it`() = runPlayerTest {
        renderer.rejectMetadata = true

        player.setMediaData(media, playWhenReady = true)

        assertEquals("", renderer.metadata)
        assertEquals(media.uri, renderer.uri)
        assertTrue(player.state.value.isPlaying)
    }

    @Test
    fun `stopPlayback stops the device`() = runPlayerTest { scope ->
        player.setMediaData(media, playWhenReady = true)
        renderer.actions.clear()

        player.stopPlayback()
        scope.advanceTimeBy(1_000)

        assertEquals(listOf("Stop"), renderer.actions)
        assertEquals(DlnaTransportState.STOPPED, renderer.transportState)
        assertEquals(MediaStatus.Idle, player.state.value.mediaStatus)

        // 没有加载媒体时不再打扰设备
        player.stopPlayback()
        scope.advanceTimeBy(1_000)
        assertEquals(listOf("Stop"), renderer.actions)
    }

    @Test
    fun `switching media stops the previous one before loading the next`() = runPlayerTest { scope ->
        player.setMediaData(media, playWhenReady = true)
        scope.advanceTimeBy(5_000)
        renderer.actions.clear()

        val next = UriMediaData("http://example.com/videos/ep2.mp4")
        player.setMediaData(next, playWhenReady = true)
        scope.advanceTimeBy(3_000)

        // 卸载上一个媒体的 Stop 先到, 之后才是新媒体的加载
        assertEquals(listOf("Stop", "Stop", "SetAVTransportURI", "Play"), renderer.actions)
        assertEquals(next.uri, renderer.uri)
        assertEquals(DlnaTransportState.PLAYING, renderer.transportState)
        assertTrue(player.state.value.isPlaying)
    }

    @Test
    fun `close stops the device`() = runPlayerTest { scope ->
        player.setMediaData(media, playWhenReady = true)
        renderer.actions.clear()

        player.close()
        scope.advanceTimeBy(1_000)

        assertEquals(listOf("Stop"), renderer.actions)
        assertEquals(MediaStatus.Released, player.state.value.mediaStatus)
    }

    @Test
    fun `volume is read from and written to the device`() = runPlayerTest { scope ->
        player.setMediaData(media, playWhenReady = true)
        assertEquals(30, player.volume.value)

        player.setVolume(45)
        assertEquals(45, player.volume.value)
        scope.advanceTimeBy(100)
        assertEquals(45, renderer.volume)

        // 用户用遥控器调了音量
        renderer.volume = 12
        scope.advanceTimeBy(10_000)
        assertEquals(12, player.volume.value)

        player.setVolume(1000)
        assertEquals(100, player.volume.value)
    }
}
