/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.cache.engine

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlinx.io.readByteArray
import me.him188.ani.app.data.persistent.database.dao.HttpCacheDownloadStateDao
import me.him188.ani.utils.httpdownloader.DownloadErrorCode
import me.him188.ani.utils.httpdownloader.DownloadId
import me.him188.ani.utils.httpdownloader.DownloadState
import me.him188.ani.utils.httpdownloader.DownloadStatus
import me.him188.ani.utils.httpdownloader.MediaFileVerdict
import me.him188.ani.utils.httpdownloader.MediaFileVerifier
import me.him188.ani.utils.httpdownloader.MediaType
import me.him188.ani.utils.httpdownloader.SegmentInfo
import me.him188.ani.utils.io.deleteRecursively
import me.him188.ani.utils.io.resolve
import me.him188.ani.utils.ktor.asScopedHttpClient
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Clock

@OptIn(ExperimentalCoroutinesApi::class)
class KtorPersistentHttpDownloaderTest {
    private val saveDir = SystemTemporaryDirectory
        .resolve("persistent-http-downloader-test-${Clock.System.now().toEpochMilliseconds()}")
    // 分片在引擎自己的线程上并发请求.
    private val rangeRequests = MutableStateFlow(emptyList<String>())

    @AfterTest
    fun cleanup() {
        if (SystemFileSystem.exists(saveDir)) {
            SystemFileSystem.deleteRecursively(saveDir)
        }
    }

    @Test
    fun `merged download with a truncated segment is downloaded again after restore`() = runTest {
        // 不校验分片长度的版本留下的记录: 第二个分片只收到一部分, 仍被记为完成并合并.
        val saved = completedState(secondSegmentReceived = SEGMENT_SIZE - 4096)
        writeOutput(saved, fileBytes(0, SEGMENT_SIZE) + fileBytes(SEGMENT_SIZE, SEGMENT_SIZE - 4096))
        val dao = InMemoryDownloadStateDao(saved)
        val downloader = createDownloader(dao)

        downloader.init()

        val restored = assertNotNull(downloader.getState(DOWNLOAD_ID))
        assertEquals(DownloadStatus.PAUSED, restored.status)
        assertTrue(restored.segments.none { it.isDownloaded }, restored.segments.toString())

        assertTrue(downloader.resume(DOWNLOAD_ID))
        downloader.joinDownload(DOWNLOAD_ID)
        advanceUntilIdle()

        assertEquals(DownloadStatus.COMPLETED, downloader.getState(DOWNLOAD_ID)?.status)
        assertEquals(listOf("bytes=0-${SEGMENT_SIZE - 1}", "bytes=$SEGMENT_SIZE-${FILE_SIZE - 1}"), rangeRequests.value.sorted())
        assertContentEquals(fileBytes(0, FILE_SIZE), readOutput(saved))
        val persisted = assertNotNull(dao.getById(DOWNLOAD_ID))
        assertEquals(DownloadStatus.COMPLETED, persisted.status)
        assertEquals(listOf(SEGMENT_SIZE, SEGMENT_SIZE), persisted.segments.map { it.byteSize.toInt() })
    }

    @Test
    fun `intact merged download stays completed after restore`() = runTest {
        val saved = completedState(secondSegmentReceived = SEGMENT_SIZE)
        writeOutput(saved, fileBytes(0, FILE_SIZE))
        val downloader = createDownloader(InMemoryDownloadStateDao(saved))

        downloader.init()

        assertEquals(saved, downloader.getState(DOWNLOAD_ID))
        assertEquals(false, downloader.resume(DOWNLOAD_ID))
        assertEquals(emptyList(), rangeRequests.value)
    }

    @Test
    fun `unplayable download stays failed after restore`() = runTest {
        val pending = completedState(secondSegmentReceived = SEGMENT_SIZE).let { state ->
            state.copy(
                status = DownloadStatus.PAUSED,
                segments = state.segments.map { it.copy(isDownloaded = false) },
                downloadedBytes = 0,
            )
        }
        val dao = InMemoryDownloadStateDao(pending)
        val downloader = createDownloader(dao) { MediaFileVerdict.Unplayable("moov atom not found") }
        downloader.init()
        assertTrue(downloader.resume(DOWNLOAD_ID))
        downloader.joinDownload(DOWNLOAD_ID)
        advanceUntilIdle()
        val requests = rangeRequests.value
        assertEquals(2, requests.size)

        // 应用重启后从同一份记录恢复. 恢复缓存时每个任务都会被 resume.
        val restarted = createDownloader(dao)
        restarted.init()

        val restored = assertNotNull(restarted.getState(DOWNLOAD_ID))
        assertEquals(DownloadStatus.FAILED, restored.status)
        assertEquals(DownloadErrorCode.UNPLAYABLE_OUTPUT, restored.error?.code)
        assertEquals(false, restarted.resume(DOWNLOAD_ID))
        advanceUntilIdle()
        assertEquals(requests, rangeRequests.value)
        assertFalse(SystemFileSystem.exists(saveDir.resolve(pending.relativeOutputPath)))
    }

    private fun TestScope.createDownloader(
        dao: HttpCacheDownloadStateDao,
        // 测试用的文件内容不是视频.
        mediaFileVerifier: MediaFileVerifier = MediaFileVerifier.AcceptAll,
    ): KtorPersistentHttpDownloader {
        val client = HttpClient(
            MockEngine { request ->
                val rangeHeader = assertNotNull(request.headers[HttpHeaders.Range])
                rangeRequests.update { it + rangeHeader }
                val (start, end) = rangeHeader.removePrefix("bytes=").split("-").map { it.toInt() }
                respond(
                    content = fileBytes(start, end - start + 1),
                    status = HttpStatusCode.PartialContent,
                    headers = headersOf(
                        HttpHeaders.ContentRange to listOf("bytes $start-$end/$FILE_SIZE"),
                        HttpHeaders.ContentLength to listOf("${end - start + 1}"),
                    ),
                )
            },
        ) {
            expectSuccess = true
        }
        return KtorPersistentHttpDownloader(
            dao = dao,
            client = client.asScopedHttpClient(),
            fileSystem = SystemFileSystem,
            baseSaveDir = saveDir,
            ioDispatcher = StandardTestDispatcher(testScheduler),
            scope = backgroundScope,
            mediaFileVerifier = mediaFileVerifier,
        )
    }

    private fun completedState(secondSegmentReceived: Int): DownloadState {
        fun segment(index: Int, received: Int) = SegmentInfo(
            index = index,
            url = FILE_URL,
            isDownloaded = true,
            byteSize = received.toLong(),
            relativeTempFilePath = "segments_$DOWNLOAD_ID/$index.part",
            rangeStart = index.toLong() * SEGMENT_SIZE,
            rangeEnd = (index + 1L) * SEGMENT_SIZE - 1,
        )
        return DownloadState(
            downloadId = DOWNLOAD_ID,
            url = FILE_URL,
            relativeOutputPath = "$DOWNLOAD_ID.mp4",
            segments = listOf(segment(0, SEGMENT_SIZE), segment(1, secondSegmentReceived)),
            totalSegments = 2,
            downloadedBytes = SEGMENT_SIZE.toLong() + secondSegmentReceived,
            timestamp = 0,
            status = DownloadStatus.COMPLETED,
            relativeSegmentCacheDir = "segments_$DOWNLOAD_ID",
            requestHeaders = emptyMap(),
            mediaType = MediaType.MP4,
        )
    }

    private fun writeOutput(state: DownloadState, bytes: ByteArray) {
        SystemFileSystem.createDirectories(saveDir)
        SystemFileSystem.sink(saveDir.resolve(state.relativeOutputPath)).buffered().use { it.write(bytes) }
    }

    private fun readOutput(state: DownloadState): ByteArray =
        SystemFileSystem.source(saveDir.resolve(state.relativeOutputPath)).buffered().use { it.readByteArray() }

    private companion object {
        val DOWNLOAD_ID = DownloadId("truncated")
        const val FILE_URL = "https://example.com/video.mp4"
        const val SEGMENT_SIZE = 64 * 1024
        const val FILE_SIZE = SEGMENT_SIZE * 2

        /**
         * 服务器上的文件从 [start] 开始的 [length] 个字节.
         */
        fun fileBytes(start: Int, length: Int) = ByteArray(length) { (it + start).toByte() }
    }
}

private class InMemoryDownloadStateDao(vararg states: DownloadState) : HttpCacheDownloadStateDao {
    private val states = MutableStateFlow(states.associateBy { it.downloadId })

    override fun getAll(): Flow<List<DownloadState>> = states.map { it.values.toList() }

    override suspend fun upsert(state: DownloadState) {
        states.update { it + (state.downloadId to state) }
    }

    override suspend fun updateStatus(id: DownloadId, status: DownloadStatus) {
        states.update { map ->
            val state = map[id] ?: return@update map
            map + (id to state.copy(status = status))
        }
    }

    override suspend fun deleteAll() {
        states.value = emptyMap()
    }

    override suspend fun deleteById(id: DownloadId) {
        states.update { it - id }
    }

    override suspend fun getById(id: DownloadId): DownloadState? = states.value[id]
}
