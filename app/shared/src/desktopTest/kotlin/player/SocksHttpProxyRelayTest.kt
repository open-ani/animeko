/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.player

import com.sun.net.httpserver.HttpServer
import java.io.DataInputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SocksHttpProxyRelayTest {
    private val body = ByteArray(300_000) { it.toByte() }
    private val originRequests = CopyOnWriteArrayList<String>()
    private val origin = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            originRequests += "${exchange.requestURI} range=${exchange.requestHeaders.getFirst("Range")} " +
                    "proxyHeader=${exchange.requestHeaders.getFirst("Proxy-Connection")}"
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        start()
    }
    private val socks = FakeSocks5Server(origin.address.port)
    private val relay = SocksHttpProxyRelay(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", socks.port)))

    @AfterTest
    fun tearDown() {
        relay.close()
        socks.close()
        origin.stop(0)
    }

    private fun connectToRelay() = Socket("127.0.0.1", URI(relay.url).port).apply { soTimeout = 10_000 }

    private fun get(url: String): ByteArray {
        val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", URI(relay.url).port))
        val connection = URI(url).toURL().openConnection(proxy) as HttpURLConnection
        connection.setRequestProperty("Range", "bytes=0-")
        return connection.inputStream.use { it.readBytes() }
    }

    @Test
    fun `forwards http requests in origin form`() {
        assertContentEquals(body, get("http://media.invalid/a/b.ts?token=1"))
        assertContentEquals(body, get("http://cdn.invalid:8080/c.ts"))
        assertEquals(
            listOf("/a/b.ts?token=1 range=bytes=0- proxyHeader=null", "/c.ts range=bytes=0- proxyHeader=null"),
            originRequests,
        )
        // 域名由 SOCKS 代理解析
        assertEquals(listOf("media.invalid:80", "cdn.invalid:8080"), socks.targets)
    }

    @Test
    fun `tunnels CONNECT requests`() {
        connectToRelay().use { socket ->
            val output = socket.getOutputStream()
            output.write("CONNECT media.invalid:443 HTTP/1.1\r\nHost: media.invalid:443\r\n\r\n".encodeToByteArray())
            val input = socket.getInputStream()
            val response = buildString { while (!endsWith("\r\n\r\n")) append(input.read().toChar()) }
            assertTrue(response.startsWith("HTTP/1.1 200 "), response)
            // 隧道里的内容原样转发
            output.write("GET /in-tunnel HTTP/1.1\r\nHost: a\r\nConnection: close\r\n\r\n".encodeToByteArray())
            assertTrue(input.readBytes().toString(Charsets.ISO_8859_1).startsWith("HTTP/1.1 200 OK"))
        }
        assertEquals(listOf("media.invalid:443"), socks.targets)
        assertEquals("/in-tunnel", originRequests.single().substringBefore(' '))
    }

    @Test
    fun `answers 502 when the socks proxy is not available`() {
        socks.close()
        connectToRelay().use { socket ->
            socket.getOutputStream().write("CONNECT media.invalid:443 HTTP/1.1\r\n\r\n".encodeToByteArray())
            assertTrue(socket.getInputStream().readBytes().decodeToString().startsWith("HTTP/1.1 502 "))
        }
    }

    @Test
    fun `closing the relay disconnects open tunnels`() {
        connectToRelay().use { socket ->
            socket.getOutputStream().write("CONNECT media.invalid:443 HTTP/1.1\r\n\r\n".encodeToByteArray())
            assertEquals('H'.code, socket.getInputStream().read())
            relay.close()
            runCatching { socket.getInputStream().readBytes() } // 到达末尾或连接被重置, 不会超时
                .onFailure { assertTrue(it !is java.net.SocketTimeoutException, "the tunnel is still open") }
        }
    }

    /** 不要求认证的 SOCKS5 代理. 记录请求的目标, 一律连接到本机的 [originPort]. */
    private class FakeSocks5Server(private val originPort: Int) : AutoCloseable {
        private val server = ServerSocket(0)
        val port: Int get() = server.localPort
        val targets = CopyOnWriteArrayList<String>()

        init {
            thread(isDaemon = true) {
                while (true) {
                    val client = runCatching { server.accept() }.getOrNull() ?: return@thread
                    thread(isDaemon = true) { runCatching { handle(client) } }
                }
            }
        }

        private fun handle(client: Socket) {
            val input = DataInputStream(client.getInputStream())
            val output = client.getOutputStream()
            input.readByte() // version
            input.skipNBytes(input.readByte().toLong()) // auth methods
            output.write(byteArrayOf(5, 0))
            input.skipNBytes(3) // version, command, reserved
            check(input.readByte().toInt() == 3) { "the host must be sent as a domain name" }
            val host = ByteArray(input.readUnsignedByte()).also { input.readFully(it) }.decodeToString()
            targets += "$host:${input.readUnsignedShort()}"
            val origin = Socket("127.0.0.1", originPort)
            output.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0))
            thread(isDaemon = true) { runCatching { input.copyTo(origin.getOutputStream()) } }
            runCatching { origin.getInputStream().copyTo(output) }
            client.close()
            origin.close()
        }

        override fun close() = server.close()
    }
}
