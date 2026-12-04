/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.resolver

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.takeFrom
import io.ktor.utils.io.readAvailable
import kotlin.random.Random
import me.him188.ani.app.domain.media.hls.HlsProxyServerFactory
import me.him188.ani.app.domain.media.hls.PlatformHlsProxyServerFactory
import me.him188.ani.utils.ktor.getPlatformKtorEngine
import org.openani.mediamp.source.UriMediaData

/** Forwards byte ranges and keeps private HTTP headers on the originating server. */
internal class OriginalFilePlaybackPreparer(
    private val serverFactory: HlsProxyServerFactory = PlatformHlsProxyServerFactory,
    private val clientFactory: () -> HttpClient = {
        HttpClient(getPlatformKtorEngine()) {
            followRedirects = false
            install(HttpTimeout) {
                connectTimeoutMillis = 30_000
                socketTimeoutMillis = 30_000
            }
        }
    },
) {
    suspend fun prepare(data: UriMediaData): PlatformMediaPlayback {
        if (!data.uri.startsWith("http")) return PlatformMediaPlayback(data)
        val directHeaders = directOriginalHeaders(data)
        if (directHeaders != null) {
            if (directHeaders == data.headers) return PlatformMediaPlayback(data)
            return PlatformMediaPlayback(UriMediaData(data.uri, directHeaders, data.extraFiles, data.options)) {
                data.close()
            }
        }
        val server = serverFactory.create()
        val client = try { clientFactory() } catch (failure: Throwable) {
            server.close()
            throw failure
        }
        val extension = Url(data.uri).encodedPath.substringAfterLast('.', "").takeIf { it.length in 1..8 && it.all(Char::isLetterOrDigit) }
        val path = "/${Random.nextLong().toString(16)}/media${extension?.let { ".$it" }.orEmpty()}"
        try {
            server.start { request, sink ->
                if (request.path != path) {
                    sink.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".encodeToByteArray())
                    return@start
                }
                var target = Url(data.uri)
                var headers = data.headers
                for (redirect in 0..8) {
                    val redirected = client.prepareGet(target) {
                        expectSuccess = false
                        headers.filterKeys { !it.equals(HttpHeaders.Range, true) && !it.equals(HttpHeaders.AcceptEncoding, true) }
                            .forEach { (name, value) -> header(name, value) }
                        header(HttpHeaders.AcceptEncoding, "identity")
                        request.headers["range"]?.let { header(HttpHeaders.Range, it) }
                    }.execute { response ->
                        val location = response.headers[HttpHeaders.Location]
                        if (response.status.value in listOf(301, 302, 303, 307, 308) && location != null) {
                            val next = URLBuilder(target).apply { takeFrom(location) }.build()
                            require(next.protocol.name in setOf("http", "https")) { "Unsupported media redirect protocol" }
                            if (target.host != next.host || target.port != next.port || target.protocol != next.protocol) {
                                headers = headers.filterKeys { it.equals(HttpHeaders.UserAgent, true) || it.equals(HttpHeaders.Referrer, true) }
                            }
                            target = next
                            true
                        } else {
                            val head = buildString {
                                append("HTTP/1.1 ${response.status.value} ${response.status.description}\r\nConnection: close\r\n")
                                for (name in listOf(HttpHeaders.ContentLength, HttpHeaders.ContentRange, HttpHeaders.AcceptRanges, HttpHeaders.ContentType, HttpHeaders.ContentEncoding)) {
                                    response.headers[name]?.let { append("$name: $it\r\n") }
                                }
                                append("\r\n")
                            }
                            sink.write(head.encodeToByteArray())
                            val channel = response.bodyAsChannel()
                            val bytes = ByteArray(256 * 1024)
                            while (true) {
                                val count = channel.readAvailable(bytes)
                                if (count < 0) break
                                if (count > 0) sink.write(bytes, 0, count)
                            }
                            false
                        }
                    }
                    if (!redirected) return@start
                }
                error("Too many original media redirects")
            }
            return PlatformMediaPlayback(UriMediaData(
                "http://127.0.0.1:${server.port}$path", extraFiles = data.extraFiles, options = data.options,
            )) {
                server.close()
                client.close()
                data.close()
            }
        } catch (failure: Throwable) {
            server.close()
            client.close()
            throw failure
        }
    }
}

internal fun directOriginalHeaders(data: UriMediaData): Map<String, String>? {
    val token = Url(data.uri).parameters["api_key"]
    val headers = data.headers.filterNot { (name, value) ->
        name.equals("X-Emby-Token", true) && token == value
    }
    return headers.takeIf { it.keys.all { name -> name.equals(HttpHeaders.UserAgent, true) || name.equals(HttpHeaders.Referrer, true) } }
}
