/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.platform

import com.sun.net.httpserver.HttpServer
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.him188.ani.app.data.models.preference.ProxyAuthorization
import me.him188.ani.app.data.models.preference.ProxyConfig
import me.him188.ani.app.domain.settings.FlowProxyProvider
import me.him188.ani.app.domain.settings.SystemProxyProvider
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class ServerSelectorTest {
    @Test
    fun `status uses an authenticated proxy and respects bypass rules without leaking credentials`() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default)
        val directRequests = ConcurrentLinkedQueue<Pair<String, String?>>()
        val proxyRequests = ConcurrentLinkedQueue<Pair<String, String?>>()
        val origin = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val proxy = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        try {
            origin.createContext("/") { exchange ->
                directRequests.add(exchange.requestURI.path to exchange.requestHeaders.getFirst(HttpHeaders.ProxyAuthorization))
                exchange.sendResponseHeaders(200, -1)
                exchange.close()
            }
            proxy.createContext("/") { exchange ->
                val header = exchange.requestHeaders.getFirst(HttpHeaders.ProxyAuthorization)
                proxyRequests.add(exchange.requestURI.toString() to header)
                if (header == null) {
                    exchange.responseHeaders.add(HttpHeaders.ProxyAuthenticate, "Basic realm=\"proxy\"")
                    exchange.sendResponseHeaders(407, -1)
                } else {
                    exchange.sendResponseHeaders(200, -1)
                }
                exchange.close()
            }
            origin.start()
            proxy.start()
            val server = AniServer("local", Url("http://127.0.0.1:${origin.address.port}"))
            val config = ProxyConfig("http://127.0.0.1:${proxy.address.port}", ProxyAuthorization("user", "pass"))
            val active = MutableStateFlow<ProxyConfig?>(config)
            val selector = ServerSelector(flowOf(null), FlowProxyProvider(active), scope)
            withTimeout(15.seconds) {
                assertEquals(server, selector.getFastestServer(listOf(server)).value)
                assertTrue(directRequests.isEmpty())
                assertEquals("${server.url}/status" to "Basic dXNlcjpwYXNz", proxyRequests.last())

                val count = proxyRequests.size
                active.value = config.copy(bypassHosts = listOf("127.0.0.0/8"))
                assertEquals(server, selector.getFastestServer(listOf(server)).value)
                assertEquals(count, proxyRequests.size)
                assertEquals(listOf("/status" to null), directRequests.toList())

                active.value = null
                assertEquals(server, selector.getFastestServer(listOf(server)).value)
                assertEquals(2, directRequests.size)
                assertEquals(count, proxyRequests.size)

                proxy.stop(0)
                active.value = config
                assertFailsWith<IOException> { selector.getFastestServer(listOf(server)) }
                assertEquals(2, directRequests.size)
            }
        } finally {
            scope.cancel()
            proxy.stop(0)
            origin.stop(0)
        }
    }

    @Test
    fun `status never silently connects directly on a proxy detection failure`() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default)
        val origin = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = ConcurrentLinkedQueue<String>()
        try {
            origin.createContext("/") { exchange ->
                requests.add(exchange.requestURI.path)
                exchange.sendResponseHeaders(200, -1)
                exchange.close()
            }
            origin.start()
            val server = AniServer("local", Url("http://127.0.0.1:${origin.address.port}"))
            val proxy = SystemProxyProvider(scope, object : SystemProxyDetector {
                override fun detect(): SystemProxyInfo? = throw IOException("gsettings timeout")
            })
            val selector = ServerSelector(flowOf(null), proxy, scope)
            withTimeout(10.seconds) {
                assertFailsWith<IOException> { selector.getFastestServer(listOf(server)) }
                assertTrue(requests.isEmpty())
            }
        } finally {
            scope.cancel()
            origin.stop(0)
        }
    }
}
