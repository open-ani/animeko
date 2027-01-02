/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.player

import io.ktor.http.Url
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.warn
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * 只供本机使用的 HTTP 代理, 把收到的连接经 [socksProxy] 转发出去.
 *
 * mpv (FFmpeg) 只支持 HTTP 代理. 用户设置了 SOCKS 代理时, 让 mpv 使用这个代理即可.
 * 域名原样交给 SOCKS 代理解析, 不在本机解析.
 *
 * 每个连接只处理一个请求: `CONNECT` 建立隧道 (https), 其他请求 (http) 改写为发往源站的形式并要求源站在响应后关闭连接,
 * 播放器的下一个请求会新建连接.
 */
internal class SocksHttpProxyRelay(val socksProxy: Proxy) : AutoCloseable {
    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val connections = HashSet<Socket>()

    /** 传给播放器的代理地址. */
    val url: String = "http://127.0.0.1:${server.localPort}"

    init {
        daemonThread("accept") {
            while (true) {
                val client = try {
                    server.accept()
                } catch (_: IOException) {
                    return@daemonThread // 已关闭
                }
                daemonThread("connection") { client.useTracked { handle(it) } }
            }
        }
    }

    private fun handle(client: Socket) {
        client.tcpNoDelay = true
        client.soTimeout = REQUEST_TIMEOUT_MILLIS
        val request = readRequestHead(client.getInputStream()) ?: return
        client.soTimeout = 0

        val target = request.target ?: return client.respond("400 Bad Request")
        val upstream = Socket(socksProxy)
        try {
            upstream.connect(InetSocketAddress.createUnresolved(target.host, target.port), CONNECT_TIMEOUT_MILLIS)
        } catch (e: IOException) {
            logger.warn { "Cannot connect to ${target.host}:${target.port} through $socksProxy: $e" }
            upstream.close()
            return client.respond("502 Bad Gateway")
        }
        upstream.useTracked {
            upstream.tcpNoDelay = true
            if (request.method == "CONNECT") {
                client.respond("200 Connection Established")
            } else {
                upstream.getOutputStream().write(request.toOriginForm())
            }
            daemonThread("upload") { pipe(client, upstream) }
            pipe(upstream, client)
        }
    }

    /** 转发到 [from] 结束为止, 然后告诉 [to] 不再有数据. */
    private fun pipe(from: Socket, to: Socket) {
        try {
            from.getInputStream().copyTo(to.getOutputStream(), BUFFER_BYTES)
            to.shutdownOutput()
        } catch (_: IOException) {
            // 播放器跳转或停止时会直接断开连接
            to.close()
        }
    }

    private fun Socket.respond(status: String) {
        getOutputStream().write("HTTP/1.1 $status\r\n\r\n".encodeToByteArray())
    }

    private inline fun Socket.useTracked(block: (Socket) -> Unit) {
        synchronized(connections) { connections += this }
        try {
            use(block)
        } catch (_: IOException) {
            // 对方断开了连接
        } finally {
            synchronized(connections) { connections -= this }
        }
    }

    /** 停止接受连接, 并断开所有现有连接. */
    override fun close() {
        server.close()
        synchronized(connections) { connections.toList() }.forEach { it.close() }
    }

    private fun daemonThread(name: String, block: () -> Unit) {
        thread(isDaemon = true, name = "SocksHttpProxyRelay-$name", block = block)
    }

    private class Target(val host: String, val port: Int)

    private class RequestHead(lines: List<String>) {
        private val requestLine = lines.first().split(' ')
        private val headers = lines.drop(1)

        val method: String = requestLine.first()
        private val uri: String = requestLine.getOrElse(1) { "" }

        /** 代理请求的目标写在请求行里: `CONNECT host:port` 或 `GET http://host/path`. */
        val target: Target? = when {
            method == "CONNECT" -> uri.substringAfterLast(':').toIntOrNull()
                ?.let { Target(uri.substringBeforeLast(':').removeSurrounding("[", "]"), it) }

            uri.startsWith("http://", ignoreCase = true) ->
                Url(uri).let { Target(it.host.removeSurrounding("[", "]"), it.port) }

            else -> null
        }

        fun toOriginForm(): ByteArray = buildString {
            val path = uri.substringAfter("://").let { afterScheme ->
                val start = afterScheme.indexOfAny(charArrayOf('/', '?'))
                if (start == -1) "/" else afterScheme.substring(start).let { if (it.startsWith('/')) it else "/$it" }
            }
            append(method).append(' ').append(path).append(" HTTP/1.1\r\n")
            for (header in headers) {
                val name = header.substringBefore(':').trim().lowercase()
                if (name == "connection" || name.startsWith("proxy-")) continue
                append(header).append("\r\n")
            }
            append("Connection: close\r\n\r\n")
        }.toByteArray(Charsets.ISO_8859_1)
    }

    private companion object {
        private val logger = logger<SocksHttpProxyRelay>()
        private const val REQUEST_TIMEOUT_MILLIS = 30_000
        private const val CONNECT_TIMEOUT_MILLIS = 30_000
        private const val MAX_HEAD_BYTES = 64 * 1024
        private const val BUFFER_BYTES = 64 * 1024

        /** 逐字节读到空行为止, 不能多读: 之后的数据属于隧道. 连接断开或请求过长时返回 `null`. */
        private fun readRequestHead(input: InputStream): RequestHead? {
            val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) {
                val byte = input.read()
                if (byte == -1 || head.length >= MAX_HEAD_BYTES) return null
                head.append(byte.toChar())
            }
            return RequestHead(head.removeSuffix("\r\n\r\n").split("\r\n"))
        }
    }
}
