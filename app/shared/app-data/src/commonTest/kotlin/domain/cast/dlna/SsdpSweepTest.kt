/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.dlna

import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.Datagram
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.aSocket
import io.ktor.utils.io.core.buildPacket
import io.ktor.utils.io.core.writeFully
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.io.readByteArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class SsdpSweepTest {
    @Test
    fun `sweep targets cover every host of a home network`() {
        val targets = Ipv4Network("192.168.1.23", 24).sweepTargets()

        assertEquals(254, targets.size)
        assertEquals("192.168.1.1", targets.first())
        assertEquals("192.168.1.254", targets.last())
        // 接收端可能就在本机上
        assertTrue("192.168.1.23" in targets)
    }

    @Test
    fun `sweep targets follow the prefix length`() {
        assertEquals(510, Ipv4Network("192.168.10.200", 23).sweepTargets().size)
        assertEquals("192.168.11.254", Ipv4Network("192.168.10.200", 23).sweepTargets().last())
        assertEquals(listOf("10.0.0.5", "10.0.0.6"), Ipv4Network("10.0.0.6", 30).sweepTargets())
    }

    @Test
    fun `sweep targets of a large network are limited to the block around this machine`() {
        val targets = Ipv4Network("10.20.30.40", 8).sweepTargets()

        assertEquals(510, targets.size)
        assertEquals("10.20.30.1", targets.first())
        assertEquals("10.20.31.254", targets.last())
        assertTrue("10.20.30.40" in targets)
    }

    @Test
    fun `point to point links and malformed addresses have no sweep targets`() {
        assertEquals(emptyList(), Ipv4Network("100.64.0.1", 32).sweepTargets())
        assertEquals(emptyList(), Ipv4Network("100.64.0.1", 31).sweepTargets())
        assertEquals(emptyList(), Ipv4Network("fe80::1", 64).sweepTargets())
        assertEquals(emptyList(), Ipv4Network("300.1.1.1", 24).sweepTargets())
    }

    @Test
    fun `devices that only see unicast searches are found by the sweep`() = runTest {
        withContext(Dispatchers.Default) {
            withTimeout(15.seconds) {
                val selector = SelectorManager(Dispatchers.Default)
                // 没有加入组播组的 socket: 只有直接发给它的搜索才到得了
                val device = aSocket(selector).udp().bind(InetSocketAddress("127.0.0.1", 0))
                try {
                    val port = (device.localAddress as InetSocketAddress).port
                    val searches = ArrayList<String>()
                    val responder = launch {
                        while (true) {
                            val datagram = device.receive()
                            searches += datagram.packet.readByteArray().decodeToString()
                            val reply = "HTTP/1.1 200 OK\r\nLOCATION: http://127.0.0.1:49152/description.xml\r\n" +
                                    "ST: ${Ssdp.MEDIA_RENDERER}\r\nUSN: uuid:sweep-test\r\n\r\n"
                            device.send(Datagram(buildPacket { writeFully(reply.encodeToByteArray()) }, datagram.address))
                        }
                    }
                    val transport = KtorNetworkSsdpTransport(
                        localNetworks = { listOf(Ipv4Network("127.0.0.1", 30)) },
                        port = port,
                        multicast = false,
                    )

                    val response = transport
                        .search(listOf(Ssdp.searchRequest(Ssdp.MEDIA_RENDERER)), 1.seconds) { emptyList() }
                        .mapNotNull { Ssdp.parseSearchResponse(it.text) }
                        .first()

                    assertEquals("http://127.0.0.1:49152/description.xml", response.location)
                    assertTrue(searches.first().startsWith("M-SEARCH * HTTP/1.1"), searches.first())
                    responder.cancel()
                } finally {
                    device.close()
                    selector.close()
                }
            }
        }
    }

    @Test
    fun `a search rejected for some addresses still reaches the others`() = runTest {
        // 系统记得某个地址上一次没有应答 ARP 时, 会直接拒绝发给它的报文
        val down = setOf("192.168.1.1", "192.168.1.3")
        val reached = ArrayList<Pair<String, Int>>()

        val sent = sendToEach(listOf("192.168.1.1", "192.168.1.2", "192.168.1.3", "192.168.1.4"), payloadCount = 2) { host, index ->
            if (host in down) throw IllegalStateException("Host is down")
            reached += host to index
        }

        assertEquals(4, sent)
        assertEquals(listOf("192.168.1.2" to 0, "192.168.1.2" to 1, "192.168.1.4" to 0, "192.168.1.4" to 1), reached)
    }

    @Test
    fun `nothing is counted as sent when every address rejects the search`() = runTest {
        var attempts = 0

        val sent = sendToEach(Ipv4Network("192.168.1.23", 24).sweepTargets(), payloadCount = 2) { _, _ ->
            attempts++
            throw IllegalStateException("No route to host")
        }

        assertEquals(0, sent)
        // 仍然每个地址都试过: 个别地址失败不代表其余的也发不出去
        assertEquals(508, attempts)
    }

    @Test
    fun `a network contains the addresses that share its prefix`() {
        val network = Ipv4Network("192.168.10.200", 23)

        assertTrue("192.168.10.1" in network)
        assertTrue("192.168.11.254" in network)
        assertFalse("192.168.12.1" in network)
        assertFalse("10.0.0.1" in network)
        assertFalse("tv.local" in network)
        assertTrue("100.64.0.1" in Ipv4Network("100.64.0.1", 32))
        assertFalse("100.64.0.2" in Ipv4Network("100.64.0.1", 32))
    }

    @Test
    fun `known devices are asked every round without sweeping the network`() = runTest {
        withContext(Dispatchers.Default) {
            withTimeout(20.seconds) {
                val selector = SelectorManager(Dispatchers.Default)
                val device = aSocket(selector).udp().bind(InetSocketAddress("127.0.0.1", 0))
                try {
                    val port = (device.localAddress as InetSocketAddress).port
                    // 网段每查询一次就是问遍了一次网段
                    val sweeps = MutableStateFlow(0)
                    // 设备每收到一个搜索时, 已经问遍过几次网段
                    val sweepsAtSearch = MutableStateFlow<List<Int>>(emptyList())
                    val responder = launch {
                        while (true) {
                            device.receive()
                            sweepsAtSearch.update { it + sweeps.value }
                        }
                    }
                    val transport = KtorNetworkSsdpTransport(
                        localNetworks = {
                            sweeps.update { it + 1 }
                            // 网段里没有别的地址可问: 设备收到的搜索都是直接发给它的
                            emptyList()
                        },
                        port = port,
                        multicast = false,
                    )
                    val search = launch {
                        transport.search(listOf(Ssdp.searchRequest(Ssdp.MEDIA_RENDERER)), 300.milliseconds) {
                            listOf("127.0.0.1")
                        }.collect {}
                    }

                    val firstThree = sweepsAtSearch.first { it.size >= 3 }.take(3)

                    // 三轮里只有第一轮问遍了网段
                    assertEquals(listOf(1, 1, 1), firstThree)
                    search.cancel()
                    responder.cancel()
                } finally {
                    device.close()
                    selector.close()
                }
            }
        }
    }
}
