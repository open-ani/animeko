/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.files.Path
import me.him188.ani.app.domain.cast.dlna.DlnaDeviceDescription
import me.him188.ani.app.domain.foundation.DefaultHttpClientProvider
import me.him188.ani.app.domain.media.hls.HlsFixtureOrigin
import me.him188.ani.app.domain.media.hls.PlatformHlsPlaybackPreparer
import me.him188.ani.app.domain.media.player.data.AniSystemFileMediaData
import me.him188.ani.app.domain.settings.NoProxyProvider
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.openani.mediamp.MediaStatus
import org.openani.mediamp.source.MediaExtraFiles
import org.openani.mediamp.source.SystemFileMediaData
import org.openani.mediamp.source.UriMediaData
import org.w3c.dom.Document
import org.xml.sax.InputSource
import java.io.StringReader
import java.nio.file.Files
import java.util.concurrent.Executors
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * 投屏的整条链路, 全部走真实的 socket: 被测的是应用里实际使用的 [DlnaCastService],
 * 对端是 [SocketDlnaRenderer], 它像电视一样应答搜索, 解析控制请求, 并自己去取媒体.
 */
class DlnaCastEndToEndTest {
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

    private class Fixture(
        val renderer: SocketDlnaRenderer,
        val service: DlnaCastService,
        val scope: CoroutineScope,
    ) {
        /** 不经过搜索, 直接从渲染器的描述文档得到设备. */
        fun describeDevice(): CastDevice {
            val location = renderer.descriptionUrl("127.0.0.1")
            val xml = renderer.fetch(location, range = null).body.decodeToString()
            return assertNotNull(DlnaDeviceDescription.parse(xml, location))
        }

        fun castPlayer(device: CastDevice): CastMediampPlayer =
            service.playerFactory.create(device, scope.coroutineContext)
    }

    private fun withFixture(
        renderer: SocketDlnaRenderer = SocketDlnaRenderer(),
        block: suspend Fixture.() -> Unit,
    ) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = DefaultHttpClientProvider(NoProxyProvider, scope)
        try {
            withTimeout(60.seconds) {
                Fixture(renderer, DlnaCastService(provider, PlatformHlsPlaybackPreparer(provider), scope), scope).block()
            }
            assertEquals(emptyList(), renderer.protocolErrors.toList())
        } finally {
            provider.forceReleaseAll()
            scope.cancel()
            renderer.close()
        }
    }

    private suspend fun awaitUntil(what: String, timeout: Duration = 10.seconds, condition: () -> Boolean) {
        withTimeoutOrNull(timeout) {
            while (!condition()) delay(50)
        } ?: error("Timed out waiting for $what")
    }

    /** 播放器的命令要在它的主线程上调用, 和界面上的调用一样. */
    private suspend fun onMain(block: () -> Unit) = withContext(Dispatchers.Main) { block() }

    private fun parseXml(xml: String): Document =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(InputSource(StringReader(xml)))

    @Test
    fun `casts a local file by relaying it and controls the renderer`() {
        val file = Files.createTempFile("cast-e2e", ".mkv")
        val bytes = Random(3).nextBytes(400_000)
        Files.write(file, bytes)
        try {
            withFixture {
                val device = describeDevice()
                assertEquals(renderer.udn, device.id)
                assertEquals(renderer.friendlyName, device.name)

                val player = castPlayer(device)
                player.mediaOptions = CastMediaOptions(title = "Frieren & <Friends> 01")
                player.setMediaData(
                    AniSystemFileMediaData(SystemFileMediaData(Path(file.toString()), MediaExtraFiles.EMPTY)),
                    playWhenReady = true,
                    startPositionMillis = 0,
                )

                // 设备已经在播放
                assertEquals(MediaStatus.Ready, player.state.value.mediaStatus)
                assertTrue(player.state.value.playWhenReady)
                assertEquals("PLAYING", renderer.state)
                assertTrue(player.isRelaying.value)

                // 渲染器拿到的是本机的地址, 并且凭它取到了完整的文件
                val uri = assertNotNull(renderer.uri)
                assertTrue(uri.startsWith("http://127.0.0.1:"), uri)
                assertTrue(uri.endsWith("/video.mkv"), uri)
                val whole = renderer.fetched.single()
                assertEquals(200, whole.status)
                assertContentEquals(bytes, whole.body)
                assertEquals("video/x-matroska", whole.headers["content-type"])
                // 电视拖动进度时用 Range 取
                val part = renderer.fetch(uri, range = "bytes=390000-")
                assertEquals(206, part.status)
                assertContentEquals(bytes.copyOfRange(390_000, 400_000), part.body)

                // 元数据是一份合法的 DIDL-Lite, 标题里的特殊字符没有破坏它
                val didl = parseXml(assertNotNull(renderer.metadata))
                assertEquals("DIDL-Lite", didl.documentElement.localName)
                assertEquals(
                    "Frieren & <Friends> 01",
                    didl.getElementsByTagNameNS("http://purl.org/dc/elements/1.1/", "title").item(0).textContent,
                )
                val resource = didl.getElementsByTagNameNS("*", "res").item(0)
                assertEquals(uri, resource.textContent)
                assertEquals(
                    "http-get:*:video/x-matroska:*",
                    resource.attributes.getNamedItem("protocolInfo").nodeValue,
                )

                // 进度与时长来自设备
                awaitUntil("position to advance") { player.currentPositionMillis.value > 0 }
                awaitUntil("duration") { player.mediaProperties.value?.durationMillis == renderer.durationMillis }

                onMain { player.pause() }
                awaitUntil("renderer to pause") { renderer.state == "PAUSED_PLAYBACK" }
                assertFalse(player.state.value.playWhenReady)

                onMain { player.seekTo(65_000) }
                awaitUntil("renderer to seek") { renderer.positionMillis == 65_000L }
                assertEquals("00:01:05", renderer.callsOf("Seek").last().arguments["Target"])
                awaitUntil("position after seek") { player.currentPositionMillis.value == 65_000L }

                onMain { player.play() }
                awaitUntil("renderer to resume") { renderer.state == "PLAYING" }

                awaitUntil("volume to be read") { player.volume.value == 25 }
                onMain { player.setVolume(40) }
                awaitUntil("renderer volume") { renderer.volume == 40 }
                awaitUntil("volume to be reported") { player.volume.value == 40 }

                onMain { player.stopPlayback() }
                awaitUntil("renderer to stop") { renderer.state == "STOPPED" }
                // 停止后不再提供这个文件
                awaitUntil("relay to shut down") {
                    runCatching { renderer.fetch(uri, range = "bytes=0-0") }.isFailure
                }
                assertFalse(player.isRelaying.value)

                onMain { player.close() }
            }
        } finally {
            Files.deleteIfExists(file)
        }
    }

    @Test
    fun `casts an http video by handing its address to the renderer`() {
        HlsFixtureOrigin().use { origin ->
            val bytes = Random(4).nextBytes(100_000)
            origin.extraBodies["/video/ep1.mp4"] = bytes
            withFixture {
                val player = castPlayer(describeDevice())
                player.mediaOptions = CastMediaOptions(title = "Episode 1")

                player.setMediaData(UriMediaData(origin.url("/video/ep1.mp4")), playWhenReady = true, 30_000)

                // 渲染器自己从源站取, 本机不经手
                assertEquals(origin.url("/video/ep1.mp4"), renderer.uri)
                assertFalse(player.isRelaying.value)
                assertContentEquals(bytes, renderer.fetched.single().body)
                assertEquals("SocketDlnaRenderer/1.0", origin.lastHeaders("/video/ep1.mp4")?.get("user-agent"))

                // 从指定位置起播
                assertEquals("00:00:30", renderer.callsOf("Seek").single().arguments["Target"])
                awaitUntil("start position") { player.currentPositionMillis.value >= 30_000 }
                assertEquals("PLAYING", renderer.state)

                onMain { player.close() }
                awaitUntil("renderer to stop") { renderer.state == "STOPPED" }
            }
        }
    }

    @Test
    fun `casts an http video that requires headers by relaying it`() {
        HlsFixtureOrigin().use { origin ->
            val bytes = Random(5).nextBytes(100_000)
            origin.extraBodies["/video/ep1.mp4"] = bytes
            origin.requiredHeaders["referer"] = "https://site.example/play"
            withFixture {
                val player = castPlayer(describeDevice())

                player.setMediaData(
                    UriMediaData(origin.url("/video/ep1.mp4"), mapOf("Referer" to "https://site.example/play")),
                    playWhenReady = true,
                    startPositionMillis = 0,
                )

                // 渲染器带不上 Referer, 所以由本机带着它去取再转给渲染器
                val uri = assertNotNull(renderer.uri)
                assertTrue(uri.startsWith("http://127.0.0.1:"), uri)
                assertTrue(player.isRelaying.value)
                assertEquals("PLAYING", renderer.state)
                assertContentEquals(bytes, renderer.fetched.single().body)

                onMain { player.close() }
            }
        }
    }

    @Test
    fun `controls a renderer whose control urls have a colon in the first segment`() {
        // 一类自称 Windows Media Player 的接收端这样写控制地址. 它不是合法的相对 URI, 通用的 URI 解析处理不了
        val renderer = SocketDlnaRenderer(
            avTransportControlUrl = "_urn:schemas-upnp-org:service:AVTransport_control",
            renderingControlUrl = "_urn:schemas-upnp-org:service:RenderingControl_control",
        )
        HlsFixtureOrigin().use { origin ->
            origin.extraBodies["/video/ep1.mp4"] = Random(7).nextBytes(50_000)
            withFixture(renderer) {
                val device = describeDevice()
                assertEquals(
                    "http://127.0.0.1:${renderer.port}/upnp/_urn:schemas-upnp-org:service:AVTransport_control",
                    device.avTransport.controlUrl,
                )
                val player = castPlayer(device)

                player.setMediaData(UriMediaData(origin.url("/video/ep1.mp4")), playWhenReady = true, 0)

                assertEquals("PLAYING", renderer.state)
                assertEquals(origin.url("/video/ep1.mp4"), renderer.uri)
                // RenderingControl 的请求也到了
                awaitUntil("volume to be read") { player.volume.value == 25 }
                onMain { player.setVolume(40) }
                awaitUntil("renderer volume") { renderer.volume == 40 }

                onMain { player.close() }
                awaitUntil("renderer to stop") { renderer.state == "STOPPED" }
            }
        }
    }

    @Test
    fun `discovers a renderer that answers SSDP searches`() = withFixture {
        val addresses = renderer.startSsdpResponder()
        // 没有可用的网卡, 或 1900 端口被别的程序独占时, 这台机器上测不了组播
        assumeTrue(addresses.isNotEmpty(), "SSDP multicast is not available on this machine")

        val found = withTimeoutOrNull(15.seconds) {
            service.discovery.devices.first { devices -> devices.any { it.id == renderer.udn } }
        }
        // 有的环境 (容器, 防火墙) 会丢弃组播报文; 那时也无从验证
        assumeTrue(found != null, "SSDP multicast datagrams are not delivered on this machine")

        val device = found!!.single { it.id == renderer.udn }
        assertEquals(renderer.friendlyName, device.name)
        assertTrue(device.host in addresses, "${device.host} should be one of $addresses")
        // 渲染器就在本机上, 它应答到的正是它自己所在的那个地址
        assertEquals(device.host, device.localAddress)
        assertEquals("http://${device.host}:${renderer.port}/upnp/control/avt", device.avTransport.controlUrl)
        assertEquals("http://${device.host}:${renderer.port}/upnp/control/rc", device.renderingControl?.controlUrl)

        // 搜到的设备可以直接用来投屏
        val player = castPlayer(device)
        val file = Files.createTempFile("cast-e2e", ".mp4")
        try {
            val bytes = Random(6).nextBytes(50_000)
            Files.write(file, bytes)
            player.setMediaData(
                AniSystemFileMediaData(SystemFileMediaData(Path(file.toString()), MediaExtraFiles.EMPTY)),
                playWhenReady = true,
                startPositionMillis = 0,
            )
            // 给渲染器的是本机在那个网络上的地址, 而不是回环地址
            assertTrue(renderer.uri!!.startsWith("http://${device.host}:"), renderer.uri)
            assertContentEquals(bytes, renderer.fetched.single().body)
        } finally {
            onMain { player.close() }
            // Windows 上文件还被占用时删不掉, 稍等再试
            awaitUntil("the file to be released") { runCatching { Files.deleteIfExists(file) }.isSuccess }
        }
    }
}
