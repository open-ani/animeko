/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.utils.httpdownloader

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import me.him188.ani.utils.ktor.asScopedHttpClient
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull

/**
 * 下载器与随应用分发的 FFmpeg 一起工作: 下载到的不是完整视频时, 任务不会成为完成.
 */
class KtorHttpDownloaderVerificationRealTest {
    @TempDir
    lateinit var dir: File

    private val scope = CoroutineScope(SupervisorJob())

    @AfterTest
    fun cleanup() {
        scope.cancel()
    }

    @Test
    fun `intact video completes`() {
        val video = FfmpegSamples.generate(dir, "source.mp4", "-movflags", "+faststart")

        val state = download { request -> respondRange(request, video) }

        assertEquals(DownloadStatus.COMPLETED, state.status, state.error.toString())
        assertContentEquals(video, File(dir, "video.mp4").readBytes())
    }

    @Test
    fun `error page served as the video fails`() {
        FfmpegSamples.prepareRuntime()
        val page = "<!DOCTYPE html><html><body>403 Forbidden</body></html>".encodeToByteArray()

        val state = download { request -> respondRange(request, page) }

        assertEquals(DownloadStatus.FAILED, state.status)
        assertEquals(DownloadErrorCode.UNPLAYABLE_OUTPUT, state.error?.code)
        assertFalse(File(dir, "video.mp4").exists())
    }

    @Test
    fun `video cut short by a server that declares no length fails`() {
        val video = FfmpegSamples.generate(dir, "source.mp4", "-movflags", "+faststart")

        // 没有 Content-Length 也不支持 range: 下载器无从知道响应体应有多长.
        val state = download {
            respond(ByteReadChannel(video.copyOf(video.size * 6 / 10)), HttpStatusCode.OK)
        }

        assertEquals(DownloadStatus.FAILED, state.status)
        assertEquals(DownloadErrorCode.UNPLAYABLE_OUTPUT, state.error?.code)
        assertFalse(File(dir, "video.mp4").exists())
    }

    private fun download(
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ): DownloadState = runBlocking {
        val client = HttpClient(MockEngine(handler)) { expectSuccess = true }
        val downloader = KtorHttpDownloader(
            client = client.asScopedHttpClient(),
            fileSystem = SystemFileSystem,
            baseSaveDir = Path(dir.absolutePath),
            parentScope = scope,
        )
        try {
            val downloadId = DownloadId("video")
            downloader.downloadWithId(downloadId, "https://example.com/video.mp4", DownloadOptions(maxRetriesPerSegment = 1))
            downloader.joinDownload(downloadId)
            assertNotNull(downloader.getState(downloadId))
        } finally {
            client.close()
        }
    }

    /**
     * 支持 range 请求的服务器.
     */
    private fun MockRequestHandleScope.respondRange(request: HttpRequestData, file: ByteArray): HttpResponseData {
        val range = request.headers[HttpHeaders.Range]?.removePrefix("bytes=")?.split("-")
            ?: return respond(file, HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, "${file.size}"))
        val start = range[0].toInt()
        val end = range[1].toInt().coerceAtMost(file.size - 1)
        return respond(
            content = file.copyOfRange(start, end + 1),
            status = HttpStatusCode.PartialContent,
            headers = headersOf(
                HttpHeaders.ContentRange to listOf("bytes $start-$end/${file.size}"),
                HttpHeaders.ContentLength to listOf("${end - start + 1}"),
            ),
        )
    }
}
