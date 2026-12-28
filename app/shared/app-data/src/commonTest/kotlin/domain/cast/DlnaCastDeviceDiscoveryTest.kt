/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import me.him188.ani.app.domain.cast.dlna.Ssdp
import me.him188.ani.app.domain.cast.dlna.SsdpMessage
import me.him188.ani.app.domain.cast.dlna.SsdpTransport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class DlnaCastDeviceDiscoveryTest {
    private class Fixture(private val scope: TestScope) {
        /** 描述文档地址 -> 文档内容; 没有的地址回 404. */
        val descriptions = HashMap<String, String>()
        val describeCount = HashMap<String, Int>()

        /** 开始搜索的次数, 即打开 socket 的次数. */
        var searchCount = 0
        var activeSearches = 0
        var searchRequests: List<String> = emptyList()

        /** 接下来这么多次搜索在打开 socket 时失败. */
        var failingSearches = 0
        private val datagrams = MutableSharedFlow<SsdpMessage>(extraBufferCapacity = 64)

        /** 当前这次搜索里, 搜索方要求每一轮都直接问的地址. */
        var knownHosts: () -> List<String> = { emptyList() }

        private val transport = SsdpTransport { requests, _, knownHosts ->
            flow {
                searchCount++
                searchRequests = requests
                this@Fixture.knownHosts = knownHosts
                if (failingSearches > 0) {
                    failingSearches--
                    throw IOException("Network is unreachable")
                }
                activeSearches++
                try {
                    datagrams.collect { emit(it) }
                } finally {
                    activeSearches--
                }
            }
        }

        private val httpClient = HttpClient(
            MockEngine.create {
                dispatcher = StandardTestDispatcher(scope.testScheduler)
                addHandler { request ->
                    val location = request.url.toString()
                    describeCount[location] = (describeCount[location] ?: 0) + 1
                    val xml = descriptions[location] ?: return@addHandler respond("", HttpStatusCode.NotFound)
                    respond(xml)
                }
            },
        ) {
            expectSuccess = false
            install(HttpTimeout)
        }

        val discovery = DlnaCastDeviceDiscovery(
            httpClient = { httpClient },
            scope = scope.backgroundScope,
            transport = transport,
            timeSource = scope.testScheduler.timeSource,
        )

        var devices: List<CastDevice>? = null

        fun collect(): Job = scope.backgroundScope.launch {
            discovery.devices.collect { devices = it }
        }

        /**
         * 一台设备应答了搜索.
         *
         * @param localAddress 应答到达的本机地址.
         */
        fun respond(location: String, localAddress: String? = null) {
            check(
                datagrams.tryEmit(
                    SsdpMessage(
                        "HTTP/1.1 200 OK\r\nLOCATION: $location\r\nST: ${Ssdp.MEDIA_RENDERER}\r\n\r\n",
                        localAddress,
                    ),
                ),
            )
            scope.runCurrent()
        }

        fun addRenderer(location: String, udn: String, name: String) {
            descriptions[location] = """
                <root xmlns="urn:schemas-upnp-org:device-1-0"><device>
                  <friendlyName>$name</friendlyName><UDN>$udn</UDN>
                  <serviceList><service>
                    <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
                    <controlURL>/avt/control</controlURL>
                  </service></serviceList>
                </device></root>
            """.trimIndent()
        }
    }

    private fun runDiscoveryTest(block: suspend Fixture.(TestScope) -> Unit) = runTest {
        Fixture(this).block(this)
    }

    private val tv = "http://192.168.1.50:49152/description.xml"
    private val box = "http://192.168.1.60:8080/dd.xml"

    @Test
    fun `devices are found from search responses`() = runDiscoveryTest { scope ->
        addRenderer(tv, "uuid:tv", "Living room TV")
        addRenderer(box, "uuid:box", "Bedroom box")
        collect()
        scope.runCurrent()
        assertEquals(emptyList(), devices)
        assertEquals(Ssdp.SEARCH_TARGETS.map { Ssdp.searchRequest(it) }, searchRequests)

        respond(tv)
        assertEquals(listOf("Living room TV"), devices?.map { it.name })

        respond(box)
        assertEquals(listOf("Living room TV", "Bedroom box"), devices?.map { it.name })
        assertEquals("192.168.1.60", devices?.last()?.host)
    }

    @Test
    fun `devices carry the local address their response arrived at`() = runDiscoveryTest { scope ->
        addRenderer(tv, "uuid:tv", "Living room TV")
        addRenderer(box, "uuid:box", "Bedroom box")
        collect()
        scope.runCurrent()

        respond(tv, localAddress = "192.168.1.2")
        respond(box)
        assertEquals(listOf("192.168.1.2", null), devices?.map { it.localAddress })

        // 本机有线与无线都连着同一个网络时, 设备在两个地址上轮流应答. 哪个都连得上, 不来回更换
        respond(tv, localAddress = "192.168.1.3")
        respond(tv, localAddress = "192.168.1.2")
        respond(tv, localAddress = "192.168.1.3")
        assertEquals(listOf("192.168.1.2", null), devices?.map { it.localAddress })
    }

    @Test
    fun `a location is described only once`() = runDiscoveryTest { scope ->
        addRenderer(tv, "uuid:tv", "TV")
        collect()
        scope.runCurrent()

        // 每轮搜索设备都会应答, 且对每个搜索目标各应答一次
        repeat(6) { respond(tv) }

        assertEquals(1, describeCount[tv])
        assertEquals(1, devices?.size)
    }

    @Test
    fun `a device answering from several addresses is listed once`() = runDiscoveryTest { scope ->
        val wired = "http://192.168.1.50:49152/description.xml"
        val wireless = "http://192.168.1.51:49152/description.xml"
        addRenderer(wired, "uuid:tv", "TV")
        addRenderer(wireless, "uuid:tv", "TV")
        collect()
        scope.runCurrent()

        respond(wired)
        respond(wireless)

        assertEquals(listOf("192.168.1.50"), devices?.map { it.host })
    }

    @Test
    fun `responders that are not renderers are ignored and not fetched every round`() = runDiscoveryTest { scope ->
        val router = "http://192.168.1.1:5000/rootDesc.xml"
        descriptions[router] = "<root><device><friendlyName>Router</friendlyName><UDN>uuid:r</UDN></device></root>"
        collect()
        scope.runCurrent()

        repeat(5) {
            respond(router)
            scope.advanceTimeBy(3.seconds)
        }
        assertEquals(emptyList(), devices)
        assertEquals(1, describeCount[router])

        // 过一段时间再试一次: 设备可能刚开机, 服务还没就绪
        scope.advanceTimeBy(30.seconds)
        respond(router)
        assertEquals(2, describeCount[router])
    }

    @Test
    fun `devices that stop responding are removed`() = runDiscoveryTest { scope ->
        addRenderer(tv, "uuid:tv", "TV")
        addRenderer(box, "uuid:box", "Box")
        collect()
        scope.runCurrent()
        respond(tv)
        respond(box)

        // 电视持续应答, 盒子关机了
        repeat(10) {
            scope.advanceTimeBy(3.seconds)
            respond(tv)
        }

        assertEquals(listOf("TV"), devices?.map { it.name })
    }

    @Test
    fun `found devices are asked directly until they stop responding`() = runDiscoveryTest { scope ->
        addRenderer(tv, "uuid:tv", "TV")
        addRenderer(box, "uuid:box", "Box")
        collect()
        scope.runCurrent()
        assertEquals(emptyList(), knownHosts())

        respond(tv)
        respond(box)

        assertEquals(listOf("192.168.1.50", "192.168.1.60"), knownHosts())

        // 电视持续应答, 盒子关机了
        repeat(10) {
            scope.advanceTimeBy(3.seconds)
            respond(tv)
        }

        assertEquals(listOf("192.168.1.50"), knownHosts())
    }

    @Test
    fun `devices kept from the last search are asked directly when searching again`() = runDiscoveryTest { scope ->
        addRenderer(tv, "uuid:tv", "TV")
        val job = collect()
        scope.runCurrent()
        respond(tv)
        job.cancel()
        scope.advanceTimeBy(10.seconds)
        assertEquals(0, activeSearches)

        collect()
        scope.runCurrent()

        assertEquals(2, searchCount)
        assertEquals(listOf("192.168.1.50"), knownHosts())
    }

    @Test
    fun `searching runs only while there are collectors`() = runDiscoveryTest { scope ->
        addRenderer(tv, "uuid:tv", "TV")
        assertEquals(0, searchCount)

        val job = collect()
        scope.runCurrent()
        assertEquals(1, activeSearches)
        respond(tv)

        job.cancel()
        scope.advanceTimeBy(10.seconds)
        assertEquals(0, activeSearches)

        // 再次打开时先给出上次的结果, 并重新开始搜索
        devices = null
        collect()
        scope.runCurrent()
        assertEquals(listOf("TV"), devices?.map { it.name })
        assertEquals(1, activeSearches)
        assertEquals(2, searchCount)
        assertEquals(1, describeCount[tv])
    }

    @Test
    fun `a failed search is retried`() = runDiscoveryTest { scope ->
        addRenderer(tv, "uuid:tv", "TV")
        failingSearches = 2
        collect()
        scope.runCurrent()
        assertEquals(0, activeSearches)

        scope.advanceTimeBy(10.seconds)
        assertEquals(1, activeSearches)
        assertTrue(searchCount >= 3)

        respond(tv)
        assertEquals(listOf("TV"), devices?.map { it.name })
    }
}
