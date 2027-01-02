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
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ProxyAuthenticationTest {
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
