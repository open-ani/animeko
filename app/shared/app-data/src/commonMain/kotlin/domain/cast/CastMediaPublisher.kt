/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast

import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.contentLength
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import me.him188.ani.app.domain.cast.danmaku.CastDanmaku
import me.him188.ani.app.domain.cast.transcode.CastTranscoder
import me.him188.ani.app.domain.cast.transcode.DanmakuBurnInSession
import me.him188.ani.app.domain.cast.transcode.TranscodeFailedException
import me.him188.ani.app.domain.cast.transcode.TranscodeInput
import me.him188.ani.app.domain.foundation.HttpClientProvider
import me.him188.ani.app.domain.foundation.ScopedHttpClientUserAgent
import me.him188.ani.app.domain.foundation.get
import me.him188.ani.app.domain.media.hls.HlsPlaybackOptions
import me.him188.ani.app.domain.media.hls.HlsPlaybackPreparer
import me.him188.ani.app.domain.media.hls.HlsProxyEndpoint
import me.him188.ani.app.domain.media.hls.HlsProxyRequest
import me.him188.ani.app.domain.media.hls.HlsProxyResponseSink
import me.him188.ani.app.domain.media.hls.HlsProxyServer
import me.him188.ani.app.domain.media.hls.HlsProxyServerFactory
import me.him188.ani.app.domain.media.hls.PlatformHlsProxyServerFactory
import me.him188.ani.app.domain.media.hls.parseByteRange
import me.him188.ani.app.domain.media.player.data.AniSystemFileMediaData
import me.him188.ani.app.domain.media.player.data.filenameOrNull
import me.him188.ani.utils.ktor.ScopedHttpClient
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.warn
import org.openani.mediamp.io.SeekableInput
import org.openani.mediamp.source.MediaData
import org.openani.mediamp.source.SeekableInputMediaData
import org.openani.mediamp.source.UriMediaData
import kotlin.concurrent.Volatile
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * 一次投屏的媒体参数.
 *
 * @param title 显示在设备上的标题.
 * @param filterHlsAds 移除 HLS 播放列表里的插播广告, 与本机播放时的广告过滤一致. 有广告可移除的播放列表改由本机提供.
 * @param alwaysRelay 一律由本机转发媒体, 而不是让设备直接访问源站.
 * @param danmaku 要画进画面的弹幕. 不为 `null` 时媒体由本机转码后提供给设备; 流里的新值替换画面上的弹幕,
 * `null` 表示弹幕还在加载. 本机无法转码时照常投屏, 只是没有弹幕.
 */
data class CastMediaOptions(
    val title: String? = null,
    val filterHlsAds: Boolean = false,
    val alwaysRelay: Boolean = false,
    val danmaku: Flow<CastDanmaku?>? = null,
)

/**
 * 设备可以直接取用的媒体地址.
 *
 * @param isRelayed 地址指向本机: 设备经由本机取得媒体, 播放期间本应用必须保持运行. 为 `false` 时设备直接访问源站.
 * @param hasDanmaku 弹幕已经画进了画面.
 */
internal class PublishedCastMedia(
    val uri: String,
    val mimeType: String,
    val isRelayed: Boolean,
    val hasDanmaku: Boolean = false,
    private val resource: AutoCloseable? = null,
) : AutoCloseable {
    override fun close() {
        resource?.close()
    }
}

/**
 * 这个媒体无法投屏, 例如地址不是设备能访问的协议.
 */
internal class UnsupportedCastMediaException(message: String) : Exception(message)

/**
 * 把播放器要播放的 [MediaData] 变成投屏设备能取到的地址.
 *
 * 设备自己去取媒体, 它带不上数据源要求的请求头, 也访问不到本机的文件和 BT 下载. 所以分两种方式:
 *
 * - **直连**: 把源站地址原样交给设备. 设备独立播放, 本应用退到后台甚至关闭都不影响.
 *   只用于不需要请求头就能访问的 HTTP 地址.
 * - **转发**: 在本机的局域网地址上起一个 HTTP 服务, 设备从本机取, 本机再从源站或本地存储读.
 *   用于本地文件, BT, 需要请求头的地址, 以及要移除广告的 HLS. 播放期间本应用必须保持运行.
 * - **转码**: 要把弹幕画进画面时 ([CastMediaOptions.danmaku]), 本机用 FFmpeg 把媒体连同弹幕重新编码成 HLS,
 *   设备取到的是转码的结果. FFmpeg 读的源是只在回环地址上监听的一个转发.
 *
 * @param transcoder 本机的转码能力. 为 `null` 时不支持把弹幕画进画面.
 */
internal class CastMediaPublisher(
    private val relayClient: ScopedHttpClient,
    private val probeClient: ScopedHttpClient,
    private val hlsPlaybackPreparer: HlsPlaybackPreparer,
    private val serverFactory: HlsProxyServerFactory = PlatformHlsProxyServerFactory,
    private val transcoder: CastTranscoder? = null,
) {
    constructor(
        httpClientProvider: HttpClientProvider,
        hlsPlaybackPreparer: HlsPlaybackPreparer,
        transcoder: CastTranscoder? = null,
    ) : this(
        relayClient = httpClientProvider.get(ScopedHttpClientUserAgent.BROWSER),
        probeClient = httpClientProvider.get(ScopedHttpClientUserAgent.NONE),
        hlsPlaybackPreparer = hlsPlaybackPreparer,
        transcoder = transcoder,
    )

    /**
     * @param localAddress 本机在设备所在局域网内的地址, 转发时设备用它连回本机.
     * @param startPositionMillis 起播位置, 只用于转发 HLS 时预先下载那里的分片.
     * @throws UnsupportedCastMediaException [data] 无法投屏
     */
    suspend fun publish(
        data: MediaData,
        localAddress: String,
        options: CastMediaOptions,
        startPositionMillis: Long = 0L,
    ): PublishedCastMedia {
        if (options.danmaku != null) {
            publishTranscoded(data, localAddress, options, options.danmaku)?.let { return it }
        }
        return publishSource(data, HlsProxyEndpoint.lan(localAddress), options, startPositionMillis)
    }

    /**
     * 不转码地提供 [data]: 直连或转发.
     *
     * @param endpoint 转发服务监听的地址与写进媒体地址的主机名.
     */
    private suspend fun publishSource(
        data: MediaData,
        endpoint: HlsProxyEndpoint,
        options: CastMediaOptions,
        startPositionMillis: Long,
    ): PublishedCastMedia = when (data) {
        is UriMediaData -> publishUri(data, endpoint, options, startPositionMillis)
        is SeekableInputMediaData -> publishSeekableInput(data, endpoint)
    }

    /**
     * 把 [data] 连同 [danmaku] 转码后提供给设备.
     *
     * @return 本机无法转码这个媒体时为 `null`: 没有可用的编码器, 或者 FFmpeg 读不了它.
     */
    @OptIn(ExperimentalUuidApi::class, FlowPreview::class)
    private suspend fun publishTranscoded(
        data: MediaData,
        localAddress: String,
        options: CastMediaOptions,
        danmaku: Flow<CastDanmaku?>,
    ): PublishedCastMedia? {
        val transcoder = transcoder ?: return null
        val support = transcoder.support() ?: return null
        // FFmpeg 读的源一律经本机转发: 请求头、代理设置、BT 与广告过滤都由应用处理
        val source = try {
            publishSource(data, HlsProxyEndpoint.Loopback, options.copy(alwaysRelay = true, danmaku = null), 0L)
        } catch (_: UnsupportedCastMediaException) {
            return null
        }
        var session: DanmakuBurnInSession? = null
        var server: HlsProxyServer? = null
        try {
            val input = TranscodeInput(source.uri, isHls = source.mimeType == HLS_MIME_TYPE)
            val media = transcoder.probe(input)
            if (media == null) {
                logger.warn { "FFmpeg cannot read ${source.uri}, casting without danmaku" }
                source.close()
                return null
            }
            // 弹幕通常已经加载好了; 还在加载就稍等一下, 免得刚开始转码又因为弹幕到了而重来.
            // 取稳定下来的值: 刚换到下一集时, 流里可能还留着上一集的弹幕, 紧接着才变成 "加载中"
            val initialDanmaku = withTimeoutOrNull(INITIAL_DANMAKU_TIMEOUT) {
                danmaku.debounce(INITIAL_DANMAKU_SETTLE_TIME).filterNotNull().first()
            }
            val newSession = transcoder.createSession(input, media, support, initialDanmaku, danmaku)
            session = newSession
            val newServer = serverFactory.create(bindHost = "0.0.0.0")
            server = newServer
            val base = "/${Uuid.random().toHexString()}/"
            val playlistPath = base + TRANSCODED_PLAYLIST_NAME
            newServer.start { request, sink ->
                if (request.method != "GET" && request.method != "HEAD") {
                    sink.write(statusOnlyResponse(405, "Method Not Allowed"))
                    return@start
                }
                when {
                    request.path == playlistPath ->
                        respondWithBytes(request, sink, newSession.playlist.encodeToByteArray(), HLS_MIME_TYPE)

                    request.path.startsWith(base) -> serveSegment(newSession, request.path.removePrefix(base), request, sink)
                    else -> sink.write(statusOnlyResponse(404, "Not Found"))
                }
            }
            val uri = "http://$localAddress:${newServer.port}$playlistPath"
            logger.info {
                "Casting with danmaku via local transcoding: $uri " +
                        "(${media.width}x${media.height} ${media.videoCodec} -> ${support.encoder.name})"
            }
            return PublishedCastMedia(
                uri, HLS_MIME_TYPE, isRelayed = true, hasDanmaku = true,
                resource = AutoCloseable {
                    newServer.close()
                    newSession.close()
                    source.close()
                },
            )
        } catch (e: Throwable) {
            server?.close()
            session?.close()
            source.close()
            throw e
        }
    }

    private suspend fun serveSegment(
        session: DanmakuBurnInSession,
        name: String,
        request: HlsProxyRequest,
        sink: HlsProxyResponseSink,
    ) {
        val index = DanmakuBurnInSession.segmentIndexOf(name)
        val bytes = try {
            index?.let { session.readSegment(it) }
        } catch (e: TranscodeFailedException) {
            logger.warn(e) { "Failed to transcode segment $name" }
            sink.write(statusOnlyResponse(500, "Internal Server Error"))
            return
        }
        if (bytes == null) {
            sink.write(statusOnlyResponse(404, "Not Found"))
            return
        }
        respondWithBytes(request, sink, bytes, SEGMENT_MIME_TYPE)
    }

    private suspend fun publishUri(
        data: UriMediaData,
        endpoint: HlsProxyEndpoint,
        options: CastMediaOptions,
        startPositionMillis: Long,
    ): PublishedCastMedia {
        val uri = data.uri
        val scheme = uri.substringBefore("://", missingDelimiterValue = "").lowercase()
        if (scheme != "http" && scheme != "https") {
            throw UnsupportedCastMediaException("Unsupported scheme for casting: $scheme")
        }
        val isHls = uri.substringBefore('#').lowercase().contains(".m3u8")
        val mimeType = if (isHls) HLS_MIME_TYPE else mimeTypeOf(fileNameOf(uri))
        val relayAll = options.alwaysRelay || (data.headers.isNotEmpty() && !isReachableWithoutHeaders(uri))

        if (isHls) {
            if (relayAll || options.filterHlsAds) {
                val result = hlsPlaybackPreparer.prepare(
                    data,
                    HlsPlaybackOptions(
                        filterSegments = options.filterHlsAds,
                        proxySegments = relayAll,
                        endpoint = endpoint,
                        // 设备上的播放器多基于 FFmpeg, 它不按 discontinuity 重映射时间戳; 对其他播放器对齐后的时间戳同样有效
                        alignTimestamps = true,
                    ),
                    startPositionHintMillis = startPositionMillis.takeIf { it > 0 },
                )
                val session = result.session
                if (session != null) {
                    logger.info { "Casting HLS via local relay: ${result.data.uri}" }
                    return PublishedCastMedia(result.data.uri, mimeType, isRelayed = true, resource = session)
                }
                // 播放列表不需要或无法代理 (没有广告, 直播, 使用 BYTERANGE): 交给设备直连
            }
            return PublishedCastMedia(uri, mimeType, isRelayed = false)
        }

        if (!relayAll) {
            return PublishedCastMedia(uri, mimeType, isRelayed = false)
        }
        return startRelay(endpoint, fileNameOf(uri), mimeType, resource = null) { request, sink ->
            relayHttp(data, mimeType, request, sink)
        }
    }

    private suspend fun publishSeekableInput(
        data: SeekableInputMediaData,
        endpoint: HlsProxyEndpoint,
    ): PublishedCastMedia {
        val fileName = data.filenameOrNull ?: fileNameOf(data.uri)
        val mimeType = mimeTypeOf(fileName)
        if (data is AniSystemFileMediaData) {
            // 本地文件直接按位置读: 不必让各个连接排队, 也不依赖只在部分平台上实现了的文件输入
            val handler = withContext(castIoDispatcher) { FileHandler(data.delegate.file.toString(), mimeType) }
            return startRelay(endpoint, fileName, mimeType, resource = handler, handler::handle)
        }
        val handler = SeekableInputHandler(data, mimeType)
        return startRelay(endpoint, fileName, mimeType, resource = handler, handler::handle)
    }

    /**
     * 在 [endpoint] 上监听一个随机端口, 只响应带随机令牌的那一个路径.
     */
    @OptIn(ExperimentalUuidApi::class)
    private suspend fun startRelay(
        endpoint: HlsProxyEndpoint,
        fileName: String,
        mimeType: String,
        resource: AutoCloseable?,
        handle: suspend (HlsProxyRequest, HlsProxyResponseSink) -> Unit,
    ): PublishedCastMedia {
        val server = serverFactory.create(bindHost = endpoint.bindHost)
        // 路径以原文件的扩展名结尾: 有的设备按扩展名而不是 Content-Type 选择解码方式
        val path = "/${Uuid.random().toHexString()}/${routeFileName(fileName)}"
        server.start { request, sink ->
            if (request.path != path) {
                sink.write(statusOnlyResponse(404, "Not Found"))
                return@start
            }
            if (request.method != "GET" && request.method != "HEAD") {
                sink.write(statusOnlyResponse(405, "Method Not Allowed"))
                return@start
            }
            handle(request, sink)
        }
        val uri = "http://${endpoint.advertisedHost}:${server.port}$path"
        logger.info { "Relaying the media at $uri" }
        return PublishedCastMedia(
            uri, mimeType, isRelayed = true,
            resource = AutoCloseable {
                server.close()
                resource?.close()
            },
        )
    }

    /**
     * 不带数据源的请求头能否取到 [uri]. 能取到就可以让设备直连.
     */
    private suspend fun isReachableWithoutHeaders(uri: String): Boolean {
        return try {
            withTimeoutOrNull(PROBE_TIMEOUT) {
                probeClient.use {
                    prepareGet(uri) {
                        expectSuccess = false
                        header(HttpHeaders.UserAgent, PROBE_USER_AGENT)
                        // 只要状态码; 不支持 Range 的源站会回整个文件, 读到响应头就断开
                        header(HttpHeaders.Range, "bytes=0-1023")
                    }.execute { it.status.isSuccess() }
                }
            } ?: false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "Failed to probe $uri without headers, will relay it" }
            false
        }
    }

    /**
     * 把设备对非 HLS 的 HTTP 媒体的请求带上数据源的请求头转发到源站, `Range` 原样透传.
     */
    private suspend fun relayHttp(
        data: UriMediaData,
        fallbackMimeType: String,
        request: HlsProxyRequest,
        sink: HlsProxyResponseSink,
    ) {
        var headersWritten = false
        try {
            relayClient.use {
                prepareGet(data.uri) {
                    // 设备的 HEAD 请求也用 GET 去取, 读到响应头就断开:
                    // 带签名的地址常只对 GET 有效, 有的源站对 HEAD 也不给 Content-Length
                    // 源站的错误状态原样转发给设备
                    expectSuccess = false
                    // 设备按播放速度读取, 一个连接可以持续整集的时长
                    timeout { requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS }
                    data.headers.forEach { (name, value) -> header(name, value) }
                    request.headers["range"]?.let { header(HttpHeaders.Range, it) }
                }.execute { response ->
                    val contentLength = response.contentLength()
                    val isHead = request.method == "HEAD"
                    val header = buildString {
                        append("HTTP/1.1 ").append(response.status.value).append(' ')
                        append(response.status.description).append("\r\n")
                        append("Content-Type: ").append(response.contentType()?.toString() ?: fallbackMimeType)
                        append("\r\n")
                        response.headers[HttpHeaders.ContentRange]?.let { append("Content-Range: ").append(it).append("\r\n") }
                        append("Accept-Ranges: ").append(response.headers[HttpHeaders.AcceptRanges] ?: "bytes").append("\r\n")
                        if (contentLength != null) {
                            append("Content-Length: ").append(contentLength).append("\r\n")
                        } else if (!isHead) {
                            append("Transfer-Encoding: chunked\r\n")
                        }
                        append(DLNA_RESPONSE_HEADERS)
                        append("Connection: close\r\n")
                        append("\r\n")
                    }
                    headersWritten = true
                    sink.write(header.encodeToByteArray())
                    if (isHead) return@execute

                    val channel = response.bodyAsChannel()
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        val read = channel.readAvailable(buffer, 0, buffer.size)
                        if (read < 0) break
                        if (read == 0) continue
                        if (contentLength != null) {
                            sink.write(buffer, 0, read)
                        } else {
                            sink.write(read.toString(16).encodeToByteArray())
                            sink.write(CRLF)
                            sink.write(buffer, 0, read)
                            sink.write(CRLF)
                        }
                    }
                    if (contentLength == null) {
                        sink.write("0\r\n\r\n".encodeToByteArray())
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // 连不上源站时回 502; 已经在写正文则只能断开, 由设备重新请求
            if (headersWritten) throw e
            logger.warn(e) { "Failed to relay ${data.uri} to the cast device" }
            sink.write(statusOnlyResponse(502, "Bad Gateway"))
        }
    }

    /**
     * 从一个 [SeekableInputMediaData] 响应设备的请求.
     *
     * [SeekableInputMediaData.createInput] 同时只允许一个输入, 而设备会同时开几个连接 (例如先读文件末尾的索引),
     * 所以各个连接共用一个输入: 每读一块都先定位到本连接的位置, 由 [mutex] 保证读取不交错.
     */
    private class SeekableInputHandler(
        private val data: SeekableInputMediaData,
        private val mimeType: String,
    ) : AutoCloseable {
        private val mutex = Mutex()
        private var input: SeekableInput? = null

        @Volatile
        private var closed = false

        suspend fun handle(request: HlsProxyRequest, sink: HlsProxyResponseSink) {
            val size = mutex.withLock {
                withContext(castIoDispatcher) { data.fileLength() ?: openedInputOrNull()?.size }
            } ?: return
            respondWithRange(request, sink, size, mimeType) { position, buffer, length ->
                try {
                    mutex.withLock {
                        // 读取会阻塞到数据可用 (BT 要等对应的 piece 下载完)
                        withContext(castIoDispatcher) {
                            val input = openedInputOrNull() ?: return@withContext -1
                            if (input.position != position) input.seekTo(position)
                            input.read(buffer, 0, length)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // 投屏结束时设备的连接往往还开着, 关闭输入会让正在进行的读取失败
                    if (closed) -1 else throw e
                }
            }
        }

        /** 必须持有 [mutex]. 转发已经关闭时返回 `null`. */
        private suspend fun openedInputOrNull(): SeekableInput? {
            if (closed) return null
            return input ?: data.createInput(castIoDispatcher).also { input = it }
        }

        override fun close() {
            closed = true
            // 不等 mutex: 正在读取的连接可能阻塞在等待数据上, 关闭输入才能让它返回
            runCatching { input?.close() }
        }
    }

    /**
     * 从一个本地文件响应设备的请求. 按位置读取, 设备同时开的几个连接互不影响.
     */
    private class FileHandler(path: String, private val mimeType: String) : AutoCloseable {
        private val reader = PositionedFileReader(path)

        @Volatile
        private var closed = false

        suspend fun handle(request: HlsProxyRequest, sink: HlsProxyResponseSink) {
            if (closed) return
            respondWithRange(request, sink, reader.size, mimeType) { position, buffer, length ->
                withContext(castIoDispatcher) {
                    try {
                        reader.read(position, buffer, 0, length)
                    } catch (e: Exception) {
                        // 投屏结束时设备的连接往往还开着, 关闭文件会让正在进行的读取失败
                        if (closed) -1 else throw e
                    }
                }
            }
        }

        override fun close() {
            closed = true
            runCatching { reader.close() }
        }
    }

    private companion object {
        private val logger = logger<CastMediaPublisher>()

        const val HLS_MIME_TYPE = "application/vnd.apple.mpegurl"
        const val SEGMENT_MIME_TYPE = "video/mp2t"
        const val TRANSCODED_PLAYLIST_NAME = "video.m3u8"
        val INITIAL_DANMAKU_TIMEOUT = 3.seconds
        val INITIAL_DANMAKU_SETTLE_TIME = 300.milliseconds
        const val BUFFER_SIZE = 64 * 1024
        val CRLF = "\r\n".encodeToByteArray()
        val PROBE_TIMEOUT = 5.seconds

        /**
         * 探测直连时使用的 User-Agent. 设备上的播放器多基于 FFmpeg, 用它的 User-Agent 探测,
         * 只放行浏览器的源站就会探测失败, 从而改为转发.
         */
        const val PROBE_USER_AGENT = "Lavf/60.16.100"

        /**
         * 让遵循 DLNA 规范的设备把响应当作可按字节定位的流媒体. 不带这些头时, 一部分电视拒绝播放或不能拖动进度.
         */
        const val DLNA_RESPONSE_HEADERS = "transferMode.dlna.org: Streaming\r\n" +
                "contentFeatures.dlna.org: DLNA.ORG_OP=01;DLNA.ORG_CI=0;" +
                "DLNA.ORG_FLAGS=01700000000000000000000000000000\r\n"

        /**
         * 按请求里的 Range 响应一个已知大小的资源, HEAD 请求只回响应头.
         *
         * @param read 从 `position` 起读最多 `length` 个字节到 `buffer` 的开头, 返回读到的字节数; 没有更多数据时返回 -1.
         */
        suspend inline fun respondWithRange(
            request: HlsProxyRequest,
            sink: HlsProxyResponseSink,
            size: Long,
            mimeType: String,
            read: (position: Long, buffer: ByteArray, length: Int) -> Int,
        ) {
            val rangeHeader = request.headers["range"]
            val range = rangeHeader?.let { parseByteRange(it, size) }
            if (rangeHeader != null && range == null) {
                sink.write(
                    buildString {
                        append("HTTP/1.1 416 Range Not Satisfiable\r\n")
                        append("Content-Range: bytes */").append(size).append("\r\n")
                        append("Content-Length: 0\r\n")
                        append("Connection: close\r\n")
                        append("\r\n")
                    }.encodeToByteArray(),
                )
                return
            }
            val start = range?.first ?: 0L
            val endInclusive = range?.last ?: (size - 1)
            val header = buildString {
                if (range != null) {
                    append("HTTP/1.1 206 Partial Content\r\n")
                    append("Content-Range: bytes ").append(start).append('-').append(endInclusive)
                    append('/').append(size).append("\r\n")
                } else {
                    append("HTTP/1.1 200 OK\r\n")
                }
                append("Content-Type: ").append(mimeType).append("\r\n")
                append("Accept-Ranges: bytes\r\n")
                append("Content-Length: ").append(endInclusive - start + 1).append("\r\n")
                append(DLNA_RESPONSE_HEADERS)
                append("Connection: close\r\n")
                append("\r\n")
            }
            sink.write(header.encodeToByteArray())
            if (request.method == "HEAD") return

            val buffer = ByteArray(BUFFER_SIZE)
            var position = start
            while (position <= endInclusive) {
                val length = minOf(buffer.size.toLong(), endInclusive - position + 1).toInt()
                val count = read(position, buffer, length)
                if (count < 0) break
                sink.write(buffer, 0, count)
                position += count
            }
        }

        /**
         * 响应一段已经在内存里的内容.
         */
        suspend fun respondWithBytes(
            request: HlsProxyRequest,
            sink: HlsProxyResponseSink,
            bytes: ByteArray,
            mimeType: String,
        ) {
            respondWithRange(request, sink, bytes.size.toLong(), mimeType) { position, buffer, length ->
                bytes.copyInto(buffer, 0, position.toInt(), position.toInt() + length)
                length
            }
        }

        fun statusOnlyResponse(code: Int, reason: String): ByteArray = buildString {
            append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n")
            append("Content-Length: 0\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }.encodeToByteArray()

        /** 地址路径里的文件名, 不含查询参数. */
        fun fileNameOf(uri: String): String =
            uri.substringBefore('#').substringBefore('?').substringAfterLast('/')

        /**
         * 用在转发地址里的文件名: 只保留扩展名. 原文件名常含中文和空格, 一部分设备处理不了转义后的路径.
         */
        fun routeFileName(fileName: String): String {
            val extension = fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase()
            return if (extension.length in 1..5 && extension.all { it in 'a'..'z' || it in '0'..'9' }) {
                "video.$extension"
            } else {
                "video"
            }
        }

        fun mimeTypeOf(fileName: String): String =
            when (fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase()) {
                "m3u8" -> HLS_MIME_TYPE
                "mkv" -> "video/x-matroska"
                "webm" -> "video/webm"
                "ts", "m2ts", "mts" -> "video/mp2t"
                "avi" -> "video/x-msvideo"
                "mov" -> "video/quicktime"
                "flv" -> "video/x-flv"
                "wmv" -> "video/x-ms-wmv"
                "rmvb", "rm" -> "application/vnd.rn-realmedia-vbr"
                else -> "video/mp4"
            }
    }
}
