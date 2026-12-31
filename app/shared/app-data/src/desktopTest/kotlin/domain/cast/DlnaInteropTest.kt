/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.files.Path
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import me.him188.ani.app.domain.cast.danmaku.CastDanmaku
import me.him188.ani.app.domain.cast.danmaku.CastDanmakuStyle
import me.him188.ani.app.domain.cast.dlna.DlnaRendererClient
import me.him188.ani.app.domain.cast.dlna.DlnaTransportState
import me.him188.ani.app.domain.cast.dlna.JvmSsdpTransport
import me.him188.ani.app.domain.cast.dlna.localAddressFor
import me.him188.ani.app.domain.foundation.DefaultHttpClientProvider
import me.him188.ani.app.domain.media.hls.PlatformHlsPlaybackPreparer
import me.him188.ani.app.domain.media.player.data.AniSystemFileMediaData
import me.him188.ani.app.domain.settings.NoProxyProvider
import me.him188.ani.danmaku.api.DanmakuContent
import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.DanmakuLocation
import me.him188.ani.danmaku.api.DanmakuServiceId
import me.him188.ani.danmaku.ui.DanmakuConfig
import me.him188.ani.utils.ktor.createDefaultHttpClient
import me.him188.ani.utils.ktor.engineDirectConnection
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.openani.mediamp.MediaStatus
import org.openani.mediamp.PlaybackException
import org.openani.mediamp.errorOrNull
import org.openani.mediamp.ffmpeg.FFmpegKit
import org.openani.mediamp.source.MediaExtraFiles
import org.openani.mediamp.source.SystemFileMediaData
import org.openani.mediamp.source.UriMediaData
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * 对着一台别人实现的 DLNA 设备跑投屏的整条链路: 电视, 盒子, 或电脑上的 DLNA 接收软件.
 *
 * [DlnaCastEndToEndTest] 的对端是本仓库自己写的 `SocketDlnaRenderer`, 它与被测代码出自同一份对协议的理解;
 * 这里的对端是独立的实现, 用来发现两者理解不一致的地方, 以及真实播放器取媒体时的行为.
 *
 * 默认跳过. 设置这些环境变量后运行:
 *
 * - `ANI_CAST_INTEROP_DEVICE`: 设备名称或其中的一段. 设备要与本机在同一个局域网, 测试用 SSDP 找到它.
 * - `ANI_CAST_INTEROP_MEDIA`: 一个目录, 里面有时长一致且不短于 45 秒的 `clip.mp4`, `clip.mkv` 和 `hls/index.m3u8`.
 *   可以再放一份 `hls-ad/index.m3u8`: 同样的内容, 在第 28 秒处用 `#EXT-X-DISCONTINUITY` 插入一段另行编码的广告.
 * - `ANI_CAST_INTEROP_MPV_SOCKET` (可选): 设备用 mpv 播放时 (例如 Macast), mpv 的 IPC socket 路径.
 *   给出后测试直接向播放器核对播放位置与暂停状态, 而不只是相信设备经 UPnP 上报的值.
 * - `ANI_CAST_INTEROP_SCREENSHOTS` (可选): 一个目录. 给出了它和 mpv 的 socket 时, 把弹幕画进画面的用例把 mpv 的画面存到这里,
 *   供人查看弹幕画得对不对.
 *
 * 测试会让设备实际播放这些片段, 所以不要对着别人正在看的电视运行.
 */
class DlnaInteropTest {
    private lateinit var mainDispatcher: ExecutorCoroutineDispatcher

    @BeforeTest
    fun installMainDispatcher() {
        mainDispatcher = Executors.newSingleThreadExecutor { Thread(it, "test-main").apply { isDaemon = true } }
            .asCoroutineDispatcher()
        Dispatchers.setMain(mainDispatcher)
    }

    @AfterTest
    fun resetMainDispatcher() {
        Dispatchers.resetMain()
        mainDispatcher.close()
    }

    @Test
    fun `finds the device without multicast`() = withInterop {
        // 路由器不转发组播, 或系统不让应用发组播时, 靠逐个询问网段内的地址找到设备
        val lanClient = createDefaultHttpClient(bare = true) {
            engineDirectConnection()
            expectSuccess = false
        }
        val searchScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val discovery = DlnaCastDeviceDiscovery(
                { lanClient }, searchScope,
                transport = JvmSsdpTransport(multicast = false),
            )

            val startedAt = TimeSource.Monotonic.markNow()
            val found = withTimeoutOrNull(20.seconds) {
                discovery.devices.mapNotNull { devices -> devices.firstOrNull { it.id == device.id } }.first()
            }
            log("search without multicast took ${startedAt.elapsedNow()}")

            // 有几张网卡的设备可能从另一个地址应答, 所以只比对它的标识
            assertEquals(device.id, found?.id)
        } finally {
            searchScope.cancel()
            lanClient.close()
        }
    }

    @Test
    fun `plays an http video from the start position without relaying`() = withInterop {
        val url = origin.url("/clip.mp4")
        val player = newPlayer()
        player.mediaOptions = CastMediaOptions(title = "Interop direct")

        player.setMediaData(UriMediaData(url), playWhenReady = true, startPositionMillis = 20_000)
        trace(player)

        assertEquals(MediaStatus.Ready, player.state.value.mediaStatus)
        assertFalse(player.isRelaying.value)
        assertEquals(url, remote.getPositionInfo().trackUri)
        mpv?.let { ipc -> awaitUntil("mpv to open the address", player) { ipc.path() == url } }

        // 设备从接续的位置开始播, 而不是从头
        awaitUntil("playback to advance from the start position", player) {
            player.currentPositionMillis.value >= 22_000
        }
        delay(3.seconds)
        assertPositionWithin(player, 22_000L..45_000L)
        assertTrue(player.state.value.playWhenReady)
        assertTrue(assertNotNull(player.mediaProperties.value?.durationMillis) >= 45_000)

        closeAndAwaitStopped(player)
    }

    @Test
    fun `pauses resumes and seeks on the device`() = withInterop {
        val player = newPlayer()
        player.setMediaData(UriMediaData(origin.url("/clip.mp4")), playWhenReady = true, startPositionMillis = 0)
        trace(player)
        awaitUntil("playback to start", player) { player.currentPositionMillis.value >= 1_000 }

        onMain { player.pause() }
        awaitUntil("device to pause", player) { remote.getTransportState() == DlnaTransportState.PAUSED }
        assertFalse(player.state.value.playWhenReady)
        mpv?.let { assertEquals(true, it.paused()) }
        val pausedAt = player.currentPositionMillis.value
        delay(3.seconds)
        assertTrue(player.currentPositionMillis.value - pausedAt <= 1_000, "position advanced while paused")

        onMain { player.seekTo(30_000) }
        awaitUntil("device to land on the seek target", player) { devicePositionMillis() in 29_000L..33_000L }
        // 暂停时跳转不会让设备开始播放
        delay(2.seconds)
        assertFalse(player.state.value.playWhenReady)
        assertEquals(DlnaTransportState.PAUSED, remote.getTransportState())
        assertPositionWithin(player, 29_000L..33_000L)

        onMain { player.play() }
        awaitUntil("device to resume", player) { remote.getTransportState() == DlnaTransportState.PLAYING }
        awaitUntil("playback to advance after resuming", player) { player.currentPositionMillis.value >= 33_000 }
        assertTrue(player.state.value.playWhenReady)

        // 播放中跳转, 向后也可以
        onMain { player.seekTo(10_000) }
        awaitUntil("device to land on the backward seek target", player) { devicePositionMillis() in 9_000L..14_000L }
        delay(3.seconds)
        assertPositionWithin(player, 11_000L..20_000L)

        closeAndAwaitStopped(player)
    }

    @Test
    fun `seeks right after opening`() = withInterop {
        val player = newPlayer()
        player.setMediaData(UriMediaData(origin.url("/clip.mp4")), playWhenReady = true, startPositionMillis = 0)
        trace(player)

        // 设备这时多半还没加载完媒体
        onMain { player.seekTo(40_000) }

        awaitUntil("device to land on the seek target", player) { devicePositionMillis() in 39_000L..50_000L }
        delay(3.seconds)
        assertPositionWithin(player, 41_000L..58_000L)

        closeAndAwaitStopped(player)
    }

    @Test
    fun `reads and sets the device volume`() = withInterop {
        assumeTrue(device.renderingControl != null, "The device has no RenderingControl service")
        val player = newPlayer()
        player.setMediaData(UriMediaData(origin.url("/clip.mp4")), playWhenReady = true, startPositionMillis = 0)

        val initial = assertNotNull(player.volume.value, "volume should be read when the media is opened")
        val target = if (initial >= 50) initial - 20 else initial + 20
        try {
            onMain { player.setVolume(target) }
            awaitUntil("device volume to change", player) { remote.getVolume() == target }
            mpv?.let { ipc ->
                awaitUntil("mpv volume to change", player) {
                    ipc.property("volume")?.toDoubleOrNull()?.toInt() == target
                }
            }

            // 别处 (电视遥控器) 调了音量, 也会反映出来
            remote.setVolume(initial)
            awaitUntil("volume change made on the device to be reported", player, timeout = 15.seconds) {
                player.volume.value == initial
            }
        } finally {
            runCatching { remote.setVolume(initial) }
        }
        closeAndAwaitStopped(player)
    }

    @Test
    fun `follows playback changes made on the device`() = withInterop {
        val player = newPlayer()
        player.setMediaData(UriMediaData(origin.url("/clip.mp4")), playWhenReady = true, startPositionMillis = 0)
        trace(player)
        awaitUntil("playback to start", player) { player.currentPositionMillis.value >= 1_000 }

        // 用户用电视遥控器暂停, 再继续
        pauseOnDevice()
        awaitUntil("pause on the device to be reported", player) { !player.state.value.playWhenReady }
        assertEquals(MediaStatus.Ready, player.state.value.mediaStatus)

        resumeOnDevice()
        awaitUntil("resume on the device to be reported", player) { player.state.value.playWhenReady }

        // 用户在电视上拖动了进度
        remote.seek(35_000)
        awaitUntil("seek on the device to be reported", player) { player.currentPositionMillis.value >= 35_000 }

        closeAndAwaitStopped(player)
    }

    @Test
    fun `resumes from where the device stopped`() = withInterop {
        val player = newPlayer()
        player.setMediaData(UriMediaData(origin.url("/clip.mp4")), playWhenReady = true, startPositionMillis = 15_000)
        trace(player)
        awaitUntil("playback to advance", player) { player.currentPositionMillis.value >= 18_000 }

        // 用户退出了电视上的播放界面
        remote.stop()
        awaitUntil("stop on the device to be reported as paused", player) { !player.state.value.playWhenReady }
        assertEquals(MediaStatus.Ready, player.state.value.mediaStatus)
        val stoppedAt = player.currentPositionMillis.value
        assertTrue(stoppedAt >= 18_000, "position should stay where the device stopped, was $stoppedAt")

        onMain { player.play() }
        awaitUntil("device to play again", player) { remote.getTransportState() == DlnaTransportState.PLAYING }
        awaitUntil("playback to continue from where it stopped", player) {
            player.currentPositionMillis.value >= stoppedAt + 2_000
        }
        mpv?.let { assertTrue(assertNotNull(it.timePos()) >= stoppedAt / 1000.0, "mpv is at ${it.timePos()}") }
        assertTrue(player.state.value.playWhenReady)

        closeAndAwaitStopped(player)
    }

    @Test
    fun `reports the end of the media`() = withInterop {
        val player = newPlayer()
        player.setMediaData(UriMediaData(origin.url("/clip.mp4")), playWhenReady = true, startPositionMillis = 0)
        trace(player)
        awaitUntil("playback to start", player) { player.currentPositionMillis.value >= 1_000 }
        val duration = awaitDuration(player)

        onMain { player.seekTo(duration - 8_000) }
        awaitUntil("media to end", player, timeout = 30.seconds) {
            player.state.value.mediaStatus == MediaStatus.Ended
        }
        assertEquals(null, player.state.value.errorOrNull)

        closeAndAwaitStopped(player)
    }

    @Test
    fun `relays a local mp4 file`() = withInterop {
        val player = newPlayer()
        player.mediaOptions = CastMediaOptions(title = "Interop relay mp4")

        player.setMediaData(fileMedia("clip.mp4"), playWhenReady = true, startPositionMillis = 25_000)
        trace(player)

        assertRelayedPlayback(player, extension = "mp4")
        awaitUntil("playback to advance from the start position", player) {
            player.currentPositionMillis.value >= 27_000
        }
        delay(3.seconds)
        assertPositionWithin(player, 27_000L..50_000L)
        assertTrue(assertNotNull(player.mediaProperties.value?.durationMillis) >= 45_000)

        // 经转发的媒体同样可以跳转
        onMain { player.seekTo(5_000) }
        awaitUntil("device to land on the seek target", player) { devicePositionMillis() in 4_000L..9_000L }
        delay(3.seconds)
        assertPositionWithin(player, 6_000L..15_000L)

        closeAndAwaitStopped(player)
    }

    @Test
    fun `relays a local mkv file`() = withInterop {
        val player = newPlayer()

        player.setMediaData(fileMedia("clip.mkv"), playWhenReady = true, startPositionMillis = 0)
        trace(player)

        assertRelayedPlayback(player, extension = "mkv")
        awaitUntil("playback to advance", player) { player.currentPositionMillis.value >= 2_000 }
        onMain { player.seekTo(30_000) }
        awaitUntil("device to land on the seek target", player) { devicePositionMillis() in 29_000L..34_000L }
        delay(3.seconds)
        assertPositionWithin(player, 31_000L..40_000L)

        closeAndAwaitStopped(player)
    }

    @Test
    fun `relays an http video that requires headers`() = withInterop {
        origin.requiredHeaders["referer"] = "https://site.example/play"
        val player = newPlayer()

        player.setMediaData(
            UriMediaData(origin.url("/clip.mp4"), mapOf("Referer" to "https://site.example/play")),
            playWhenReady = true,
            startPositionMillis = 20_000,
        )
        trace(player)

        assertRelayedPlayback(player, extension = "mp4")
        awaitUntil("playback to advance from the start position", player) {
            player.currentPositionMillis.value >= 22_000
        }
        delay(3.seconds)
        assertPositionWithin(player, 22_000L..45_000L)

        closeAndAwaitStopped(player)
    }

    @Test
    fun `plays an HLS stream directly`() = withInterop {
        val url = origin.url("/hls/index.m3u8")
        val player = newPlayer()

        player.setMediaData(UriMediaData(url), playWhenReady = true, startPositionMillis = 20_000)
        trace(player)

        assertFalse(player.isRelaying.value)
        assertEquals(url, remote.getPositionInfo().trackUri)
        awaitUntil("playback to advance from the start position", player) {
            player.currentPositionMillis.value >= 22_000
        }
        delay(3.seconds)
        assertPositionWithin(player, 22_000L..45_000L)
        assertTrue(assertNotNull(player.mediaProperties.value?.durationMillis) >= 45_000)

        closeAndAwaitStopped(player)
    }

    @Test
    fun `relays an HLS stream that requires headers`() = withInterop {
        origin.requiredHeaders["referer"] = "https://site.example/play"
        val player = newPlayer()

        player.setMediaData(
            UriMediaData(origin.url("/hls/index.m3u8"), mapOf("Referer" to "https://site.example/play")),
            playWhenReady = true,
            startPositionMillis = 20_000,
        )
        trace(player)

        assertTrue(player.isRelaying.value)
        val uri = assertNotNull(remote.getPositionInfo().trackUri)
        assertTrue(uri.startsWith("http://${origin.host}:"), "the device should fetch from this machine, got $uri")
        awaitUntil("playback to advance from the start position", player) {
            player.currentPositionMillis.value >= 22_000
        }
        delay(3.seconds)
        assertPositionWithin(player, 22_000L..45_000L)
        assertTrue(assertNotNull(player.mediaProperties.value?.durationMillis) >= 45_000)

        onMain { player.seekTo(40_000) }
        awaitUntil("device to land on the seek target", player) { devicePositionMillis() in 39_000L..44_000L }

        closeAndAwaitStopped(player)
    }

    @Test
    fun `plays an HLS stream with its ad break removed`() = withInterop {
        assumeTrue(hasMedia("hls-ad/index.m3u8"), "The media directory has no hls-ad/index.m3u8")
        val contentDuration = playlistDurationMillis("hls/index.m3u8")
        val adBreakStart = 28_000L
        check(playlistDurationMillis("hls-ad/index.m3u8") > contentDuration + 2_000) { "hls-ad has no ad break" }
        val player = newPlayer()
        player.mediaOptions = CastMediaOptions(filterHlsAds = true)

        // 从广告之前不远处起播, 一路播过原先插着广告的位置
        player.setMediaData(
            UriMediaData(origin.url("/hls-ad/index.m3u8")),
            playWhenReady = true,
            startPositionMillis = adBreakStart - 6_000,
        )
        trace(player)

        // 有广告可移除的播放列表由本机提供
        assertTrue(player.isRelaying.value)
        awaitUntil("playback to advance from the start position", player) {
            player.currentPositionMillis.value >= adBreakStart - 4_000
        }
        // 设备看到的是去掉广告之后的时长
        val duration = assertNotNull(player.mediaProperties.value?.durationMillis)
        assertTrue(duration in contentDuration - 3_000..contentDuration + 3_000, "duration=$duration")

        // 接缝处不卡住, 位置也不跳变
        val positions = ArrayList<Long>()
        repeat(12) {
            positions += assertNotNull(devicePositionMillis(), "the device stopped playing. ${describe(player)}")
            delay(1.seconds)
        }
        log("positions across the removed ad break: $positions")
        assertTrue(positions.zipWithNext().all { (a, b) -> b - a in 0L..3_000L }, positions.toString())
        assertTrue(positions.last() >= adBreakStart + 3_000, positions.toString())
        assertEquals(MediaStatus.Ready, player.state.value.mediaStatus)

        closeAndAwaitStopped(player)
    }

    @Test
    fun `reports a media the device cannot play as an error`() = withInterop {
        val broken = Files.createTempFile("cast-interop-broken", ".mp4")
        Files.writeString(broken, "this is not a video\n".repeat(2000))
        val player = newPlayer()
        try {
            val openFailure = runCatching {
                player.setMediaData(
                    AniSystemFileMediaData(SystemFileMediaData(Path(broken.toString()), MediaExtraFiles.EMPTY)),
                    playWhenReady = true,
                    startPositionMillis = 0,
                )
            }.exceptionOrNull()
            trace(player)

            if (openFailure != null) {
                assertIs<PlaybackException>(openFailure)
            } else {
                // 设备先接受了地址, 取到数据后才发现播不了. 有的设备这时既不停止也不报错, 要等到超时
                awaitUntil("playback error to be reported", player, timeout = 70.seconds) {
                    player.state.value.mediaStatus is MediaStatus.Error
                }
            }
            val error = assertNotNull(player.state.value.errorOrNull)
            assertFalse(error.isCastDeviceUnreachable, "the device is reachable, it is the media that is bad")
        } finally {
            onMain { player.close() }
            Files.deleteIfExists(broken)
        }
    }

    @Test
    fun `switches to another media`() = withInterop {
        val player = newPlayer()
        player.setMediaData(UriMediaData(origin.url("/clip.mp4")), playWhenReady = true, startPositionMillis = 30_000)
        trace(player)
        awaitUntil("first media to play", player) { player.currentPositionMillis.value >= 31_000 }

        // 换源: 紧接着加载另一个媒体
        player.setMediaData(fileMedia("clip.mkv"), playWhenReady = true, startPositionMillis = 5_000)

        assertRelayedPlayback(player, extension = "mkv")
        awaitUntil("second media to play from its start position", player) {
            player.currentPositionMillis.value in 7_000L..25_000L
        }
        assertEquals(DlnaTransportState.PLAYING, remote.getTransportState())

        closeAndAwaitStopped(player)
    }

    @Test
    fun `draws danmaku into the video`() = withInterop {
        assumeTrue(danmakuSupported, "This machine cannot draw danmaku into the video")
        val player = newPlayer()
        player.mediaOptions = CastMediaOptions(title = "Interop danmaku", danmaku = flowOf(interopDanmaku()))

        player.setMediaData(fileMedia("clip.mkv"), playWhenReady = true, startPositionMillis = 20_000)
        trace(player)

        assertEquals(MediaStatus.Ready, player.state.value.mediaStatus)
        assertTrue(player.hasDanmaku.value)
        assertTrue(player.isRelaying.value)
        val uri = assertNotNull(remote.getPositionInfo().trackUri)
        assertTrue(uri.startsWith("http://${origin.host}:"), "the device should fetch from this machine, got $uri")
        assertTrue(uri.endsWith("/video.m3u8"), uri)
        mpv?.let { ipc -> awaitUntil("mpv to open the transcoded address", player) { ipc.path() == uri } }

        // 设备拿到的是列出了全部分片的播放列表: 它知道总时长, 并从接续的位置开始播
        awaitUntil("playback to advance from the start position", player, timeout = 30.seconds) {
            player.currentPositionMillis.value >= 22_000
        }
        assertTrue(awaitDuration(player) >= 45_000)
        delay(3.seconds)
        assertPositionWithin(player, 22_000L..45_000L)
        saveScreenshot("danmaku-playing")

        // 往后跳到还没有转码的地方, 再跳回已经丢弃的地方
        onMain { player.seekTo(40_000) }
        awaitUntil("device to land on the forward seek target", player, timeout = 30.seconds) {
            devicePositionMillis() in 39_000L..46_000L
        }
        onMain { player.seekTo(5_000) }
        awaitUntil("device to land on the backward seek target", player, timeout = 30.seconds) {
            devicePositionMillis() in 4_000L..10_000L
        }
        delay(3.seconds)
        assertPositionWithin(player, 6_000L..18_000L)
        saveScreenshot("danmaku-after-seeking")

        closeAndAwaitStopped(player)
    }

    @Test
    fun `plays a transcoded video to the end`() = withInterop {
        assumeTrue(danmakuSupported, "This machine cannot draw danmaku into the video")
        val player = newPlayer()
        player.mediaOptions = CastMediaOptions(danmaku = flowOf(interopDanmaku()))

        player.setMediaData(fileMedia("clip.mkv"), playWhenReady = true, startPositionMillis = 0)
        trace(player)
        val duration = awaitDuration(player)
        awaitUntil("playback to start", player, timeout = 30.seconds) { player.currentPositionMillis.value >= 1_000 }

        onMain { player.seekTo(duration - 8_000) }

        // 最后一个分片比别的短, 设备照样播到结尾并停下
        awaitUntil("media to end", player, timeout = 40.seconds) {
            player.state.value.mediaStatus == MediaStatus.Ended
        }
        assertEquals(null, player.state.value.errorOrNull)

        closeAndAwaitStopped(player)
    }

    // region fixture

    private class Interop(
        val device: CastDevice,
        val origin: FileOrigin,
        /** 独立于被测播放器的另一个控制端, 相当于电视遥控器或另一个投屏应用. */
        val remote: DlnaRendererClient,
        val mpv: MpvIpc?,
        /** 本机能否把弹幕画进视频. */
        val danmakuSupported: Boolean,
        private val mediaDirectory: File,
        private val screenshotDirectory: File?,
        private val service: DlnaCastService,
        private val scope: CoroutineScope,
    ) {
        private val startedAt = TimeSource.Monotonic.markNow()

        fun newPlayer(): CastMediampPlayer = service.playerFactory.create(device, scope.coroutineContext)

        fun hasMedia(name: String): Boolean = File(mediaDirectory, name).isFile

        /** 播放列表里各分片时长之和. */
        fun playlistDurationMillis(name: String): Long = File(mediaDirectory, name).readLines()
            .filter { it.startsWith("#EXTINF:") }
            .sumOf { (it.removePrefix("#EXTINF:").substringBefore(',').toDouble() * 1000).toLong() }

        fun fileMedia(name: String): AniSystemFileMediaData = AniSystemFileMediaData(
            SystemFileMediaData(Path(File(mediaDirectory, name).path), MediaExtraFiles.EMPTY),
        )

        fun log(message: String) {
            println("[interop +${startedAt.elapsedNow().inWholeMilliseconds}ms] $message")
        }

        /** 一批铺满前一分钟的弹幕. */
        fun interopDanmaku(): CastDanmaku {
            val texts = listOf("哈哈哈哈", "前方高能", "这也太好看了吧", "awsl", "2333333", "名场面", "完结撒花~")
            val colors = listOf(0xFFFFFF, 0xFFFFFF, 0xFF3333, 0x66CCFF, 0xFFFF00)
            val items = List(240) { index ->
                DanmakuInfo(
                    id = "interop-$index",
                    serviceId = DanmakuServiceId.Animeko,
                    senderId = "interop",
                    content = DanmakuContent(
                        playTimeMillis = index * 250L,
                        color = colors[index % colors.size],
                        text = texts[index % texts.size],
                        location = if (index % 12 == 0) DanmakuLocation.TOP else DanmakuLocation.NORMAL,
                    ),
                )
            }
            return CastDanmaku(items, CastDanmakuStyle.from(DanmakuConfig.Default))
        }

        /** 设备用 mpv 播放并且指定了存放截图的目录时, 把它此刻的画面存下来, 供人查看弹幕画得对不对. */
        fun saveScreenshot(name: String) {
            val file = File(screenshotDirectory ?: return, "$name.png")
            mpv?.screenshot(file) ?: return
            log("screenshot: $file")
        }

        /** 每秒记录一次播放器与设备的状态, 失败时用来还原经过. */
        fun trace(player: CastMediampPlayer) {
            scope.launch {
                while (true) {
                    log(describe(player))
                    delay(1.seconds)
                }
            }
        }

        fun describe(player: CastMediampPlayer): String = buildString {
            val state = player.state.value
            append("player: ${state.mediaStatus} playWhenReady=${state.playWhenReady}")
            append(" position=${player.currentPositionMillis.value}")
            append(" duration=${player.mediaProperties.value?.durationMillis}")
            append(" relaying=${player.isRelaying.value}")
            state.errorOrNull?.let { append(" error=${it.message}") }
            mpv?.let {
                append(" | mpv: time-pos=${it.property("time-pos")} pause=${it.property("pause")}")
                append(" idle=${it.property("idle-active")}")
            }
        }

        /** 设备实际的播放位置: 有 mpv 时问 mpv, 否则是设备经 UPnP 上报的. 位置的写入方与被测播放器无关. */
        suspend fun devicePositionMillis(): Long? =
            if (mpv != null) mpv.timePos()?.let { (it * 1000).toLong() } else remote.getPositionInfo().positionMillis

        suspend fun pauseOnDevice() {
            if (mpv != null) mpv.setProperty("pause", true) else remote.pause()
        }

        suspend fun resumeOnDevice() {
            if (mpv != null) mpv.setProperty("pause", false) else remote.play()
        }
    }

    private fun withInterop(timeout: Duration = 150.seconds, block: suspend Interop.() -> Unit) {
        val deviceName = System.getenv("ANI_CAST_INTEROP_DEVICE")
        val mediaPath = System.getenv("ANI_CAST_INTEROP_MEDIA")
        assumeTrue(
            !deviceName.isNullOrBlank() && !mediaPath.isNullOrBlank(),
            "Set ANI_CAST_INTEROP_DEVICE and ANI_CAST_INTEROP_MEDIA to run against a real DLNA device",
        )
        val mediaDirectory = File(mediaPath)
        for (name in listOf("clip.mp4", "clip.mkv", "hls/index.m3u8")) {
            assertTrue(File(mediaDirectory, name).isFile, "$mediaPath should contain $name")
        }
        val mpv = System.getenv("ANI_CAST_INTEROP_MPV_SOCKET")?.takeIf { it.isNotBlank() }?.let(::MpvIpc)
        val screenshotDirectory = System.getenv("ANI_CAST_INTEROP_SCREENSHOTS")?.takeIf { it.isNotBlank() }
            ?.let { File(it).apply { mkdirs() } }

        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val provider = DefaultHttpClientProvider(NoProxyProvider, scope)
            val lanClient = createDefaultHttpClient(bare = true) {
                engineDirectConnection()
                expectSuccess = false
            }
            try {
                // 应用启动时做的事: 让内置的 FFmpeg 找到它的运行库
                FFmpegKit.useDefaultRuntimeLibraryDirectory()
                val service = DlnaCastService(provider, PlatformHlsPlaybackPreparer(provider), scope)
                val device = withTimeoutOrNull(20.seconds) {
                    service.discovery.devices
                        .mapNotNull { devices -> devices.firstOrNull { it.name.contains(deviceName, ignoreCase = true) } }
                        .first()
                } ?: fail("No DLNA device named like \"$deviceName\" answered the search")
                val localAddress = assertNotNull(localAddressFor(device), "no route to ${device.host}")
                val remote = DlnaRendererClient(lanClient, device)

                FileOrigin(mediaDirectory, localAddress).use { origin ->
                    val interop = Interop(
                        device, origin, remote, mpv,
                        danmakuSupported = service.danmakuSupport.isSupported(),
                        mediaDirectory, screenshotDirectory, service, scope,
                    )
                    interop.log("device: $device")
                    try {
                        withTimeout(timeout) { interop.block() }
                    } finally {
                        // 不论成败, 不把片段留在设备上循环播放
                        runCatching { remote.stop() }
                    }
                }
            } finally {
                provider.forceReleaseAll()
                lanClient.close()
                scope.cancel()
            }
        }
    }

    private suspend fun Interop.awaitUntil(
        what: String,
        player: CastMediampPlayer,
        timeout: Duration = 12.seconds,
        condition: suspend () -> Boolean,
    ) {
        withTimeoutOrNull(timeout) {
            while (!condition()) delay(100)
        } ?: fail("Timed out waiting for $what. ${describe(player)}")
        log("ok: $what")
    }

    private suspend fun Interop.awaitDuration(player: CastMediampPlayer): Long {
        awaitUntil("duration to be reported", player) { player.mediaProperties.value?.durationMillis != null }
        return assertNotNull(player.mediaProperties.value?.durationMillis)
    }

    /** 播放器上报的位置在 [range] 内; 设备用 mpv 播放时, mpv 的实际位置也在. */
    private fun Interop.assertPositionWithin(player: CastMediampPlayer, range: LongRange) {
        val position = player.currentPositionMillis.value
        assertTrue(position in range, "position should be within $range. ${describe(player)}")
        mpv?.let {
            val actual = (assertNotNull(it.timePos(), "mpv is not playing") * 1000).toLong()
            assertTrue(actual in range, "mpv should be within $range. ${describe(player)}")
        }
    }

    /** 设备播放的是本机转发的地址, 而且真的在播. */
    private suspend fun Interop.assertRelayedPlayback(player: CastMediampPlayer, extension: String) {
        assertEquals(MediaStatus.Ready, player.state.value.mediaStatus)
        assertTrue(player.isRelaying.value)
        val uri = assertNotNull(remote.getPositionInfo().trackUri)
        assertTrue(uri.startsWith("http://${origin.host}:"), "the device should fetch from this machine, got $uri")
        assertTrue(uri.endsWith("/video.$extension"), uri)
        mpv?.let { ipc -> awaitUntil("mpv to open the relayed address", player) { ipc.path() == uri } }
    }

    private suspend fun Interop.closeAndAwaitStopped(player: CastMediampPlayer) {
        onMain { player.close() }
        awaitUntil("device to stop after the player is closed", player) {
            remote.getTransportState().let { it == DlnaTransportState.STOPPED || it == DlnaTransportState.NO_MEDIA }
        }
        mpv?.let { ipc -> awaitUntil("mpv to become idle", player) { ipc.property("idle-active") == "true" } }
    }

    /** 播放器的命令要在它的主线程上调用, 和界面上的调用一样. */
    private suspend fun onMain(block: () -> Unit) = withContext(Dispatchers.Main) { block() }

    // endregion
}

/**
 * 把一个目录作为 HTTP 源站提供给设备, 支持 Range. 相当于数据源解析出的视频地址所在的服务器.
 *
 * @param host 本机在设备所在网络上的地址, 用来组成给设备的地址.
 */
private class FileOrigin(private val root: File, val host: String) : AutoCloseable {
    class Request(val method: String, val path: String, val headers: Map<String, String>)

    /** 缺少其中任何一个请求头的请求得到 403, 模拟校验 Referer 的源站. */
    val requiredHeaders: MutableMap<String, String> = ConcurrentHashMap()
    val requests = ConcurrentLinkedQueue<Request>()

    private val executor = Executors.newCachedThreadPool { Thread(it, "interop-origin").apply { isDaemon = true } }
    private val server = HttpServer.create(InetSocketAddress(0), 64).apply {
        createContext("/", ::handle)
        executor = this@FileOrigin.executor
        start()
    }

    fun url(path: String): String = "http://$host:${server.address.port}$path"

    private fun handle(exchange: HttpExchange) {
        exchange.use {
            val headers = exchange.requestHeaders.entries.associate { (k, v) -> k.lowercase() to v.joinToString(",") }
            val path = exchange.requestURI.path
            requests += Request(exchange.requestMethod, path, headers)
            val file = File(root, path.removePrefix("/"))
            val status = when {
                requiredHeaders.any { (name, value) -> headers[name] != value } -> 403
                !file.canonicalPath.startsWith(root.canonicalPath) || !file.isFile -> 404
                else -> 200
            }
            if (status != 200) {
                exchange.sendResponseHeaders(status, -1)
                return
            }
            val length = file.length()
            val range = headers["range"]?.let { parseRange(it, length) }
            exchange.responseHeaders.add("Content-Type", contentTypeOf(file.extension))
            exchange.responseHeaders.add("Accept-Ranges", "bytes")
            val (start, end) = range ?: (0L to length - 1)
            if (range != null) exchange.responseHeaders.add("Content-Range", "bytes $start-$end/$length")
            if (exchange.requestMethod == "HEAD") {
                exchange.sendResponseHeaders(if (range != null) 206 else 200, -1)
                return
            }
            exchange.sendResponseHeaders(if (range != null) 206 else 200, end - start + 1)
            try {
                RandomAccessFile(file, "r").use { input ->
                    input.seek(start)
                    val buffer = ByteArray(64 * 1024)
                    var remaining = end - start + 1
                    while (remaining > 0) {
                        val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                        if (read < 0) break
                        exchange.responseBody.write(buffer, 0, read)
                        remaining -= read
                    }
                }
            } catch (_: IOException) {
                // 播放器跳转时会直接断开正在下载的连接
            }
        }
    }

    private fun parseRange(header: String, length: Long): Pair<Long, Long>? {
        val spec = header.removePrefix("bytes=").substringBefore(',')
        val from = spec.substringBefore('-')
        val to = spec.substringAfter('-')
        return when {
            from.isEmpty() -> (length - (to.toLongOrNull() ?: return null)).coerceAtLeast(0) to length - 1
            else -> (from.toLongOrNull() ?: return null) to (to.toLongOrNull() ?: (length - 1)).coerceAtMost(length - 1)
        }.takeIf { it.first <= it.second }
    }

    private fun contentTypeOf(extension: String): String = when (extension.lowercase()) {
        "mp4" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "m3u8" -> "application/vnd.apple.mpegurl"
        "ts" -> "video/mp2t"
        else -> "application/octet-stream"
    }

    override fun close() {
        server.stop(0)
        executor.shutdownNow()
    }
}

/**
 * 经 mpv 的 JSON IPC 直接询问或操作设备上的播放器. 每次调用新开一个连接.
 */
private class MpvIpc(private val socketPath: String) {
    /** 属性的值; mpv 当前没有这个属性 (例如空闲时的 `time-pos`) 时为 `null`. */
    fun property(name: String): String? {
        val reply = request("""{"command":["get_property","$name"],"request_id":7}""")
        return when (val data = reply["data"]) {
            null, JsonNull -> null
            is JsonPrimitive -> data.content
            else -> data.toString()
        }
    }

    fun setProperty(name: String, value: Boolean) {
        request("""{"command":["set_property","$name",$value],"request_id":7}""")
    }

    fun timePos(): Double? = property("time-pos")?.toDoubleOrNull()

    /** 把正在显示的那一帧存到 [file]. */
    fun screenshot(file: File) {
        request("""{"command":["screenshot-to-file",${JsonPrimitive(file.path)},"video"],"request_id":7}""")
    }
    fun paused(): Boolean? = property("pause")?.toBooleanStrictOrNull()
    fun path(): String? = property("path")

    private fun request(json: String): JsonObject {
        SocketChannel.open(StandardProtocolFamily.UNIX).use { channel ->
            channel.connect(UnixDomainSocketAddress.of(socketPath))
            channel.write(ByteBuffer.wrap("$json\n".toByteArray()))
            val reader = Channels.newReader(channel, Charsets.UTF_8).buffered()
            while (true) {
                // 同一个连接上还会收到 mpv 的事件, 跳过它们
                val line = reader.readLine() ?: throw IOException("mpv closed the IPC connection")
                val reply = Json.parseToJsonElement(line).jsonObject
                if ("request_id" in reply) return reply
            }
        }
    }
}
