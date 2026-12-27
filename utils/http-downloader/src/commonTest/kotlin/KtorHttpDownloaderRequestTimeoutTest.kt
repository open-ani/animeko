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
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.writeByteArray
import io.ktor.utils.io.writer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import me.him188.ani.utils.io.deleteRecursively
import me.him188.ani.utils.io.resolve
import me.him188.ani.utils.ktor.asScopedHttpClient
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock

/**
 * 分片可能是整个视频文件, 下载耗时没有上限, 不受 [HttpTimeout] 的请求总耗时限制.
 */
class KtorHttpDownloaderRequestTimeoutTest {
    private val saveDir = SystemTemporaryDirectory
        .resolve("test-download-request-timeout-${Clock.System.now().toEpochMilliseconds()}")

    @AfterTest
    fun cleanup() {
        if (SystemFileSystem.exists(saveDir)) {
            SystemFileSystem.deleteRecursively(saveDir)
        }
    }

    @Test
    fun `segment download outlives the request timeout`() = runTest {
        val client = HttpClient(
            MockEngine { request ->
                val headers = headersOf(HttpHeaders.ContentLength, "$FILE_SIZE")
                if (request.headers[HttpHeaders.Range] != null) {
                    // 探测请求: 以 200 回应, 表示不支持 Range, 整个文件作为一个分片下载.
                    respond(ByteArray(1), HttpStatusCode.OK, headers)
                } else {
                    respond(slowBody(request.executionContext), HttpStatusCode.OK, headers)
                }
            },
        ) {
            expectSuccess = true
            install(HttpTimeout) {
                requestTimeoutMillis = REQUEST_TIMEOUT_MILLIS
            }
        }
        val downloader = KtorHttpDownloader(
            client = client.asScopedHttpClient(),
            fileSystem = SystemFileSystem,
            baseSaveDir = saveDir,
            parentScope = backgroundScope,
        )
        try {
            val downloadId = DownloadId("slow")
            downloader.downloadWithId(
                downloadId = downloadId,
                url = "https://example.com/slow.mp4",
                options = DownloadOptions(maxRetriesPerSegment = 1),
            )
            downloader.joinDownload(downloadId)

            val state = downloader.getState(downloadId)
            assertEquals(DownloadStatus.COMPLETED, state?.status, state?.error.toString())
            assertEquals(FILE_SIZE, SystemFileSystem.metadataOrNull(saveDir.resolve("slow.mp4"))?.size)
        } finally {
            client.close()
        }
    }

    /**
     * 后一半在请求总耗时的限制之后才发出的响应体.
     *
     * 与真实引擎一样, 响应体在请求的 [executionContext] 下产生: 请求超时取消它时, 响应体随之中断.
     */
    private fun slowBody(executionContext: Job): ByteReadChannel = CoroutineScope(executionContext + Dispatchers.Default).writer {
        channel.writeByteArray(ByteArray((FILE_SIZE / 2).toInt()))
        channel.flush()
        delay(REQUEST_TIMEOUT_MILLIS * 5)
        channel.writeByteArray(ByteArray((FILE_SIZE / 2).toInt()))
    }.channel

    private companion object {
        const val REQUEST_TIMEOUT_MILLIS = 200L
        const val FILE_SIZE = 64 * 1024L
    }
}
