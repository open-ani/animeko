/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.files.Path
import me.him188.ani.app.domain.cast.dlna.DlnaRendererClient
import me.him188.ani.app.domain.cast.dlna.DlnaTransportState
import me.him188.ani.app.domain.cast.dlna.Ipv4Network
import me.him188.ani.app.domain.cast.dlna.KtorNetworkSsdpTransport
import me.him188.ani.app.domain.cast.dlna.localAddressFor
import me.him188.ani.app.domain.cast.dlna.localIpv4Networks
import me.him188.ani.app.domain.foundation.DefaultHttpClientProvider
import me.him188.ani.app.domain.media.hls.PlatformHlsPlaybackPreparer
import me.him188.ani.app.domain.media.player.data.AniSystemFileMediaData
import me.him188.ani.app.domain.settings.NoProxyProvider
import me.him188.ani.utils.ktor.createDefaultHttpClient
import me.him188.ani.utils.ktor.engineDirectConnection
import org.openani.mediamp.MediaStatus
import org.openani.mediamp.source.MediaExtraFiles
import org.openani.mediamp.source.SystemFileMediaData
import platform.posix.getenv
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * 在 iOS 上 (Kotlin/Native + Darwin 网络栈) 对着一台别人实现的 DLNA 设备投屏, 全程真实 socket.
 *
 * 投屏的逻辑由桌面端的 `DlnaInteropTest` 详细覆盖 (同一份公共代码); 这里关注只有在 iOS 上才不同的部分:
 * 不靠组播的设备搜索, Darwin 引擎发出的控制请求, 以及转发本地文件用的 HTTP 服务.
 *
 * 默认跳过. 环境变量与 `DlnaInteropTest` 相同, 运行方法见 `docs/contributing/code/cast-interop-testing.md`.
 */
@OptIn(ExperimentalForeignApi::class)
class IosDlnaInteropTest {
    @Test
    fun `local networks are enumerated`() {
        val networks = localIpv4Networks()

        // 模拟器与测试机都至少有一张联网的网卡
        assertTrue(networks.isNotEmpty())
        for (network in networks) {
            assertTrue(network.prefixLength in 1..32, network.toString())
            assertFalse(network.address.startsWith("127."), network.toString())
            assertEquals(4, network.address.split('.').size, network.toString())
        }
    }

    @Test
    fun `finds the device without multicast and relays a local file to it`() {
        val deviceName = getenv("ANI_CAST_INTEROP_DEVICE")?.toKString()
        val mediaDirectory = getenv("ANI_CAST_INTEROP_MEDIA")?.toKString()
        if (deviceName.isNullOrBlank() || mediaDirectory.isNullOrBlank()) {
            println("Skipped: set ANI_CAST_INTEROP_DEVICE and ANI_CAST_INTEROP_MEDIA to run against a real DLNA device")
            return
        }
        withMainDispatcher {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val provider = DefaultHttpClientProvider(NoProxyProvider, scope)
            val lanClient = createDefaultHttpClient(bare = true) {
                engineDirectConnection()
                expectSuccess = false
            }
            try {
                // 没有组播授权的真机上只有逐个发送的搜索能发出去; 模拟器里组播是通的, 这里关掉它
                val discovery = DlnaCastDeviceDiscovery(
                    { lanClient }, scope,
                    KtorNetworkSsdpTransport(::localIpv4Networks, multicast = false),
                )
                val device = withTimeoutOrNull(30.seconds) {
                    discovery.devices
                        .mapNotNull { devices -> devices.firstOrNull { it.name.contains(deviceName, ignoreCase = true) } }
                        .first()
                } ?: fail("No DLNA device named like \"$deviceName\" answered. Networks: ${localIpv4Networks()}")
                println("device: $device")
                val localAddress = assertNotNull(localAddressFor(device.host), "no route to ${device.host}")
                assertTrue(
                    localIpv4Networks().any { it == Ipv4Network(localAddress, it.prefixLength) },
                    "$localAddress should be an address of this machine",
                )

                val service = DlnaCastService(provider, PlatformHlsPlaybackPreparer(provider), scope)
                val remote = DlnaRendererClient(lanClient, device)
                val player = service.playerFactory.create(device, scope.coroutineContext)
                try {
                    withTimeout(90.seconds) {
                        player.setMediaData(
                            AniSystemFileMediaData(
                                SystemFileMediaData(Path("$mediaDirectory/clip.mp4"), MediaExtraFiles.EMPTY),
                            ),
                            playWhenReady = true,
                            startPositionMillis = 20_000,
                        )

                        assertEquals(MediaStatus.Ready, player.state.value.mediaStatus)
                        assertTrue(player.isRelaying.value)
                        val uri = assertNotNull(remote.getPositionInfo().trackUri)
                        assertTrue(uri.startsWith("http://$localAddress:"), "the device should fetch from this machine, got $uri")

                        // 设备经本机的转发取到了文件, 并从接续的位置播放
                        awaitUntil("device to play from the start position") {
                            (remote.getPositionInfo().positionMillis ?: 0) >= 22_000
                        }
                        delay(3.seconds)
                        val position = player.currentPositionMillis.value
                        assertTrue(position in 22_000L..45_000L, "position=$position")

                        withContext(Dispatchers.Main) { player.pause() }
                        awaitUntil("device to pause") { remote.getTransportState() == DlnaTransportState.PAUSED }

                        withContext(Dispatchers.Main) { player.seekTo(5_000) }
                        awaitUntil("device to land on the seek target") {
                            remote.getPositionInfo().positionMillis in 4_000L..9_000L
                        }

                        withContext(Dispatchers.Main) { player.play() }
                        awaitUntil("device to resume") { remote.getTransportState() == DlnaTransportState.PLAYING }
                        awaitUntil("playback to continue after the seek") { player.currentPositionMillis.value >= 7_000 }
                    }
                } finally {
                    withContext(Dispatchers.Main) { player.close() }
                }
                awaitUntil("device to stop after the player is closed") {
                    remote.getTransportState().let { it == DlnaTransportState.STOPPED || it == DlnaTransportState.NO_MEDIA }
                }
            } finally {
                provider.forceReleaseAll()
                lanClient.close()
                scope.cancel()
            }
        }
    }

    private suspend fun awaitUntil(what: String, timeout: Duration = 15.seconds, condition: suspend () -> Boolean) {
        withTimeoutOrNull(timeout) {
            while (!condition()) delay(200)
        } ?: fail("Timed out waiting for $what")
        println("ok: $what")
    }

    /** 播放器的命令要在它的主线程上调用. */
    @OptIn(ExperimentalCoroutinesApi::class, DelicateCoroutinesApi::class)
    private fun withMainDispatcher(block: suspend () -> Unit) {
        val main = newSingleThreadContext("test-main")
        Dispatchers.setMain(main)
        try {
            runBlocking { block() }
        } finally {
            Dispatchers.resetMain()
            main.close()
        }
    }
}
