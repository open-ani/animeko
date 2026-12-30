/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.utils.ktor

import io.ktor.client.request.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BypassProxySelectorTest {
    private val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 7890))
    private val selector = BypassProxySelector(
        proxy,
        listOf("localhost", ".example.org", "*.home.arpa", "127.0.0.0/8", "::1", "10.4.0.0/15", "media:8096", "192.168.0.1"),
    )

    @Test
    fun `bypasses names addresses and CIDR ranges`() {
        for (host in listOf(
            "LOCALHOST", "localhost.", "example.org", "www.example.org", "video.home.arpa",
            "127.0.0.1", "127.255.255.255", "[::1]", "[0:0:0:0:0:0:0:1]", "10.5.2.3", "media:8096", "192.168.0.1",
        )) {
            assertEquals(listOf(Proxy.NO_PROXY), selector.select(URI("http://$host/video")), host)
        }
    }

    @Test
    fun `uses only the proxy outside exact domain port and network boundaries`() {
        for (host in listOf(
            "notlocalhost", "notexample.org", "example.org.evil", "home.arpa.test", "126.0.0.1",
            "128.0.0.1", "[::2]", "10.6.0.1", "media:8080", "192.168.0.10",
        )) {
            assertEquals(listOf(proxy), selector.select(URI("https://$host/video")), host)
        }
    }

    @Test
    fun `HTTPS sends proxy credentials on CONNECT`() = runBlocking {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5_000
            val connect = async(Dispatchers.IO) {
                server.accept().use { socket ->
                    socket.soTimeout = 5_000
                    val lines = socket.getInputStream().bufferedReader().lineSequence().takeWhile { it.isNotEmpty() }.toList()
                    // 收到握手即可结束，测试不需要建立 TLS 会话。
                    socket.getOutputStream().write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n".toByteArray())
                    lines
                }
            }
            createDefaultHttpClient(bare = true) {
                proxy(ClientProxyConfig("http://127.0.0.1:${server.localPort}", "Basic dXNlcjpwYXNz"))
            }.use { client ->
                assertFailsWith<IOException> { client.get("https://ani.invalid/status") }
            }
            val headers = connect.await()
            assertEquals("CONNECT ani.invalid:443 HTTP/1.1", headers.first())
            assertTrue("Proxy-Authorization: Basic dXNlcjpwYXNz" in headers)
        }
    }
}
