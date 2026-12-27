/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.dlna

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * 在真实的网卡上验证 [JvmSsdpTransport] 逐个地址发送搜索的途径.
 */
class JvmSsdpTransportTest {
    /** 与 [JvmSsdpTransport] 选用网卡的条件一致. 没有这样的网卡 (机器没有联网) 时无从验证. */
    private fun hasLanInterface(): Boolean = try {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().any { networkInterface ->
            networkInterface.isUp && !networkInterface.isLoopback && !networkInterface.isPointToPoint &&
                    networkInterface.supportsMulticast() &&
                    networkInterface.interfaceAddresses.any { it.address is Inet4Address && it.networkPrefixLength in 1..30 }
        }
    } catch (_: SocketException) {
        false
    }

    @Test
    fun `devices that only see unicast searches are found without multicast`() {
        assumeTrue(hasLanInterface(), "No LAN interface to search on")
        val request = Ssdp.searchRequest(Ssdp.MEDIA_RENDERER)
        val response = "HTTP/1.1 200 OK\r\nST: ${Ssdp.MEDIA_RENDERER}\r\n" +
                "LOCATION: http://192.0.2.1:49152/description.xml\r\n\r\n"
        val searches = CopyOnWriteArrayList<String>()
        // 没有加入组播组、监听所有地址的 socket, 相当于本机上的一台只收得到单播搜索的设备.
        // 逐个地址发送时也会发给本机自己的地址
        DatagramSocket(0).use { device ->
            val responder = thread(isDaemon = true, name = "fake-ssdp-device") {
                val buffer = ByteArray(8 * 1024)
                try {
                    while (true) {
                        val packet = DatagramPacket(buffer, buffer.size)
                        device.receive(packet)
                        searches += String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                        val bytes = response.toByteArray(Charsets.UTF_8)
                        device.send(DatagramPacket(bytes, bytes.size, packet.socketAddress))
                    }
                } catch (_: SocketException) {
                    // 测试结束, socket 已关闭
                }
            }
            try {
                val transport = JvmSsdpTransport(port = device.localPort, multicast = false)

                val received = runBlocking(Dispatchers.Default) {
                    withTimeout(20.seconds) {
                        transport.search(listOf(request), resendInterval = 1.seconds) { emptyList() }.first()
                    }
                }

                assertEquals(response, received.text)
                // 应答是发到某一张局域网网卡的地址上的, 而不是回环地址
                val lanAddresses = localIpv4Networks().map { it.address }
                assertTrue(received.localAddress in lanAddresses, "${received.localAddress} should be one of $lanAddresses")
                assertTrue(searches.isNotEmpty())
                assertEquals(request, searches.first())
            } finally {
                device.close()
                responder.join(5_000)
            }
        }
    }
}
