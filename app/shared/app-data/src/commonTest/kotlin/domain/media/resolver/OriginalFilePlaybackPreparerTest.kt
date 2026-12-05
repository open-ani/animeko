/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.resolver

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.readString
import me.him188.ani.app.domain.media.hls.HlsProxyRequest
import me.him188.ani.app.domain.media.hls.HlsProxyRequestHandler
import me.him188.ani.app.domain.media.hls.HlsProxyResponseSink
import me.him188.ani.app.domain.media.hls.HlsProxyServer
import me.him188.ani.app.domain.media.hls.HlsProxyServerFactory
import org.openani.mediamp.source.UriMediaData

class OriginalFilePlaybackPreparerTest {
    @Test
    fun `original file with supported headers does not start a downloader or relay`() = runTest {
        val preparer = OriginalFilePlaybackPreparer(
            serverFactory = { error("Unexpected byte relay") },
            clientFactory = { error("Unexpected HTTP client") },
        )
        val data = UriMediaData("https://cdn.test/original.mkv", mapOf("User-Agent" to "Player", "Referer" to "https://web.test/"))
        assertSame(data, preparer.prepare(data).data)
    }

    @Test
    fun `Emby token already in the URL permits direct native HTTP`() = runTest {
        val preparer = OriginalFilePlaybackPreparer(
            serverFactory = { error("Unexpected byte relay") }, clientFactory = { error("Unexpected HTTP client") },
        )
        val data = UriMediaData("https://emby.test/video.mkv?api_key=token%2Bvalue", mapOf("X-Emby-Token" to "token+value"))
        val prepared = preparer.prepare(data).data as UriMediaData
        assertEquals(data.uri, prepared.uri)
        assertEquals(emptyMap(), prepared.headers)
        assertNull(directOriginalHeaders(UriMediaData(data.uri, mapOf("X-Emby-Token" to "different"))))
    }

    @Test
    fun `authenticated original media preserves Range and streams only requested bytes`() = runTest {
        val server = RelayServer()
        var requests = 0
        val client = HttpClient(MockEngine { request ->
            requests++
            assertEquals("Basic credential", request.headers[HttpHeaders.Authorization])
            assertEquals("bytes=1048576-1048579", request.headers[HttpHeaders.Range])
            respond("mkv!", HttpStatusCode.PartialContent, headersOf(
                HttpHeaders.ContentRange to listOf("bytes 1048576-1048579/5000000"),
                HttpHeaders.ContentLength to listOf("4"),
            ))
        }) { followRedirects = false }
        val prepared = OriginalFilePlaybackPreparer(HlsProxyServerFactory { server }, { client }).prepare(
            UriMediaData("https://dav.test/original.mkv", mapOf(HttpHeaders.Authorization to "Basic credential"), options = listOf("original")),
        )
        try {
            assertEquals(0, requests)
            assertEquals(listOf("original"), prepared.data.options)
            val sink = RelaySink()
            server.handler.handle(HlsProxyRequest(Url((prepared.data as UriMediaData).uri).encodedPath, mapOf("range" to "bytes=1048576-1048579")), sink)
            val response = sink.buffer.readString()
            assertTrue(response.startsWith("HTTP/1.1 206"))
            assertTrue("Content-Range: bytes 1048576-1048579/5000000" in response)
            assertTrue(response.endsWith("\r\n\r\nmkv!"))
            assertEquals(1, requests)
        } finally {
            prepared.close()
        }
        assertTrue(server.closed)
    }

    @Test
    fun `cross origin redirect retains Range and strips private authorization headers`() = runTest {
        val server = RelayServer()
        var requests = 0
        val client = HttpClient(MockEngine { request ->
            requests++
            assertEquals("bytes=100-103", request.headers[HttpHeaders.Range])
            if (request.url.host == "dav.test") {
                assertEquals("Basic credential", request.headers[HttpHeaders.Authorization])
                respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://cdn.test/signed.mkv"))
            } else {
                assertEquals(null, request.headers[HttpHeaders.Authorization])
                assertEquals(null, request.headers["X-Private-Token"])
                assertEquals("Player", request.headers[HttpHeaders.UserAgent])
                respond("data", HttpStatusCode.PartialContent)
            }
        }) { followRedirects = false }
        val prepared = OriginalFilePlaybackPreparer(HlsProxyServerFactory { server }, { client }).prepare(UriMediaData(
            "https://dav.test/original.mkv",
            mapOf(HttpHeaders.Authorization to "Basic credential", "X-Private-Token" to "secret", HttpHeaders.UserAgent to "Player"),
        ))
        try {
            val sink = RelaySink()
            server.handler.handle(HlsProxyRequest(Url((prepared.data as UriMediaData).uri).encodedPath, mapOf("range" to "bytes=100-103")), sink)
            assertTrue(sink.buffer.readString().endsWith("data"))
            assertEquals(2, requests)
        } finally {
            prepared.close()
        }
    }

    private class RelayServer : HlsProxyServer {
        override val port = 12345
        lateinit var handler: HlsProxyRequestHandler
        var closed = false
        override fun start(handler: HlsProxyRequestHandler) { this.handler = handler }
        override fun close() { closed = true }
    }

    private class RelaySink : HlsProxyResponseSink {
        val buffer = Buffer()
        override suspend fun write(bytes: ByteArray, offset: Int, length: Int) { buffer.write(bytes, offset, offset + length) }
    }
}
