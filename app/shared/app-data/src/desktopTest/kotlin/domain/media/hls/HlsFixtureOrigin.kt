/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.hls

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * 把测试素材 `src/androidDeviceTest/assets/hls/` (由其中的 `generate.sh` 用 ffmpeg 生成的真实 HLS 流) 作为源站提供的本地 HTTP 服务.
 *
 * - 支持 `Range` 请求 (206), 多线程处理.
 * - 记录每个路径的请求次数、请求头和所在连接, 供断言 "是否命中缓存"、"请求头是否透传"、"是否复用连接".
 * - [segmentLatencyMillis] 模拟慢速源站, [latencyByPath] 模拟个别分片卡住.
 * - [chunkedPaths] 中的路径不返回 Content-Length, 以分块传输响应; [failPaths] 中的路径返回指定状态码.
 * - [extraBodies] 按路径提供测试资源之外的内容, 例如由现有素材拼出的播放列表.
 */
class HlsFixtureOrigin : AutoCloseable {
    /** @param clientPort 请求所在 TCP 连接的客户端端口, 同一端口即同一条连接. */
    class RecordedRequest(val path: String, val headers: Map<String, String>, val clientPort: Int)

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "HlsFixtureOrigin").apply { isDaemon = true }
        }
        createContext("/") { exchange -> handle(exchange) }
        start()
    }

    val baseUrl: String = "http://127.0.0.1:${server.address.port}"

    /** 每个分片请求在响应前的人为延迟, 用于模拟慢速源站. 播放列表不受影响. */
    @Volatile
    var segmentLatencyMillis: Long = 0

    /** 按路径追加的响应前延迟, 叠加在 [segmentLatencyMillis] 之上. */
    val latencyByPath: MutableMap<String, Long> = ConcurrentHashMap()

    val chunkedPaths: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val failPaths: MutableMap<String, Int> = ConcurrentHashMap()

    /** 请求必须带有的头 (名称小写 -> 值), 缺少或不符时回 403. 用于模拟校验 Referer 的源站. */
    val requiredHeaders: MutableMap<String, String> = ConcurrentHashMap()
    val extraBodies: MutableMap<String, ByteArray> = ConcurrentHashMap()

    private val recorded = ConcurrentLinkedQueue<RecordedRequest>()
    private val resourceCache = ConcurrentHashMap<String, ByteArray?>()

    private val rangeRequestsInFlight = AtomicInteger()

    /** 同时在处理的 `Range` 请求数的峰值. 探测时间戳用的是 `Range` 请求. */
    val maxConcurrentRangeRequests = AtomicInteger()

    val requests: List<RecordedRequest> get() = recorded.toList()
    fun count(path: String): Int = recorded.count { it.path == path }

    /** 不带 `Range` 的请求次数, 即整片下载的次数. 探测时间戳用的是 `Range` 请求. */
    fun countWhole(path: String): Int = recorded.count { it.path == path && "range" !in it.headers }
    fun lastHeaders(path: String): Map<String, String>? = recorded.lastOrNull { it.path == path }?.headers

    /** 源站上某路径的字节, 即测试资源内容. */
    fun bytesOf(path: String): ByteArray = checkNotNull(resource(path)) { "No fixture at $path" }

    fun url(path: String): String = baseUrl + path

    private fun resource(path: String): ByteArray? = extraBodies[path] ?: resourceCache.getOrPut(path) {
        HlsFixtureOrigin::class.java.getResourceAsStream(path)?.use { it.readBytes() }
    }

    private fun handle(exchange: HttpExchange) {
        val path = exchange.requestURI.path
        val headers = exchange.requestHeaders.entries.associate { (k, v) -> k.lowercase() to v.joinToString(",") }
        recorded += RecordedRequest(path, headers, exchange.remoteAddress.port)
        var countedInFlight = "range" in headers
        if (countedInFlight) maxConcurrentRangeRequests.accumulateAndGet(rangeRequestsInFlight.incrementAndGet(), ::maxOf)
        try {
            if (segmentLatencyMillis > 0 && !path.endsWith(".m3u8")) Thread.sleep(segmentLatencyMillis)
            latencyByPath[path]?.let { Thread.sleep(it) }
            // 开始响应前就结束计数: 客户端收到响应即可发出下一个请求, 计到响应写完的话会与它重叠, 峰值多算
            if (countedInFlight) {
                rangeRequestsInFlight.decrementAndGet()
                countedInFlight = false
            }
            failPaths[path]?.let { status ->
                exchange.sendResponseHeaders(status, -1)
                return
            }
            if (requiredHeaders.any { (name, value) -> headers[name] != value }) {
                exchange.sendResponseHeaders(403, -1)
                return
            }
            val body = resource(path)
            if (body == null) {
                exchange.sendResponseHeaders(404, -1)
                return
            }
            exchange.responseHeaders.add("Content-Type", contentTypeOf(path))
            exchange.responseHeaders.add("Accept-Ranges", "bytes")
            val range = headers["range"]?.let { parseRange(it, body.size) }
            val (status, slice) = if (range != null) {
                exchange.responseHeaders.add("Content-Range", "bytes ${range.first}-${range.last}/${body.size}")
                206 to body.copyOfRange(range.first, range.last + 1)
            } else {
                200 to body
            }
            if (path in chunkedPaths) {
                exchange.sendResponseHeaders(status, 0) // 0 = chunked
            } else {
                exchange.sendResponseHeaders(status, slice.size.toLong())
            }
            exchange.responseBody.use { it.write(slice) }
        } finally {
            if (countedInFlight) rangeRequestsInFlight.decrementAndGet()
            exchange.close()
        }
    }

    private fun parseRange(header: String, total: Int): IntRange? {
        val spec = header.removePrefix("bytes=")
        val start = spec.substringBefore('-').toIntOrNull() ?: return null
        val end = spec.substringAfter('-').toIntOrNull() ?: (total - 1)
        if (start < 0 || start >= total) return null
        return start..end.coerceAtMost(total - 1)
    }

    private fun contentTypeOf(path: String): String = when (path.substringAfterLast('.')) {
        "m3u8" -> "application/vnd.apple.mpegurl"
        "ts" -> "video/mp2t"
        "m4s", "mp4" -> "video/mp4"
        else -> "application/octet-stream"
    }

    override fun close() {
        server.stop(0)
    }
}

/** 用 JDK 客户端请求一个 URL, 返回状态码、响应头和完整正文. */
class HttpResult(val status: Int, val headers: Map<String, String>, val body: ByteArray)

fun httpGet(url: String, headers: Map<String, String> = emptyMap()): HttpResult {
    val connection = URI(url).toURL().openConnection() as HttpURLConnection
    connection.useCaches = false
    connection.connectTimeout = 5_000
    connection.readTimeout = 20_000
    headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
    val status = connection.responseCode
    val stream = if (status >= 400) connection.errorStream else connection.inputStream
    val body = stream?.use { it.readBytes() } ?: ByteArray(0)
    val responseHeaders = connection.headerFields
        .filterKeys { it != null }
        .mapKeys { it.key.lowercase() }
        .mapValues { it.value.joinToString(",") }
    connection.disconnect()
    return HttpResult(status, responseHeaders, body)
}
