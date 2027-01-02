/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.utils.httpdownloader

import app.cash.turbine.test
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.core.readAvailable
import io.ktor.utils.io.writeByteArray
import io.ktor.utils.io.writer
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.io.Source
import kotlinx.io.buffered
import kotlinx.io.files.FileMetadata
import kotlinx.io.files.FileSystem
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlinx.io.readByteArray
import me.him188.ani.utils.io.copyTo
import me.him188.ani.utils.io.deleteRecursively
import me.him188.ani.utils.io.resolve
import me.him188.ani.utils.ktor.asScopedHttpClient
import org.openani.mediamp.ffmpeg.FFmpegResult
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.time.Duration
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class, ExperimentalEncodingApi::class)
class KtorHttpDownloaderTest {
    private lateinit var testScope: TestScope
    private lateinit var testScheduler: TestCoroutineScheduler
    private lateinit var testDispatcher: TestDispatcher
    private lateinit var mockClient: HttpClient
    private lateinit var mockClock: TestClock
    private lateinit var tempDir: String
    private lateinit var downloader: KtorHttpDownloader
    private val fileSystem = SystemFileSystem
    private var lastFfmpegArgs: List<String>? = null
    private var lastInputPlaylistContent: String? = null
    private var forceFfmpegFailure = false
    private var partFileBytesWhenBodySent = -1L

    // Files handed to the fake verifier, and the reason it rejects them with. `null` accepts.
    private val verifiedFiles = mutableListOf<Path>()
    private var unplayableReason: String? = null
    private val fakeVerifier = MediaFileVerifier { file ->
        verifiedFiles += file
        unplayableReason?.let { MediaFileVerdict.Unplayable(it) } ?: MediaFileVerdict.Accepted
    }

    // We use this to track how many times a given URL has been requested.
    // This allows us to simulate "fails first time, succeeds second time", etc.
    private val attempts = mutableMapOf<String, Int>().withDefault { 0 }

    // Requests per URL and Range header, to truncate one particular segment on chosen attempts.
    // Segments are requested concurrently on the engine's own threads.
    private val rangeAttempts = MutableStateFlow(emptyMap<String, Int>())

    @BeforeTest
    fun setup() {
        testDispatcher = StandardTestDispatcher()
        testScheduler = testDispatcher.scheduler
        testScope = TestScope(testDispatcher)
        mockClock = TestClock(testScheduler)
        tempDir = SystemTemporaryDirectory
            .resolve("test-m3u8-downloads-${Clock.System.now().toEpochMilliseconds()}")
            .toString()

        // Create directories
        if (!fileSystem.exists(Path(tempDir))) {
            fileSystem.createDirectories(Path(tempDir))
        }
        if (!fileSystem.exists(Path("$tempDir/persistence"))) {
            fileSystem.createDirectories(Path("$tempDir/persistence"))
        }
        lastFfmpegArgs = null
        lastInputPlaylistContent = null
        forceFfmpegFailure = false
        partFileBytesWhenBodySent = -1L

        // Create mock client with preset responses
        mockClient = HttpClient(MockEngine) {
            expectSuccess = true
            engine {
                addHandler { request ->
                    val urlString = request.url.toString()
                    // Bump attempt counter for this URL
                    val currentAttempt = attempts.getValue(urlString)
                    attempts[urlString] = currentAttempt + 1

                    // Master playlist
                    when (urlString) {
                        "https://example.com/master.m3u8" -> {
                            respond(
                                content = MASTER_PLAYLIST,
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, "application/vnd.apple.mpegurl"),
                            )
                        }

                        "https://example.com/playlist.m3u8" -> {
                            respond(
                                content = MEDIA_PLAYLIST,
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, "application/vnd.apple.mpegurl"),
                            )
                        }

                        "https://example.com/bad-segments.m3u8" -> {
                            // Replace a valid segment with a missing one => 404
                            respond(
                                content = MEDIA_PLAYLIST.replace("segment1.ts", "missing-segment.ts"),
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, "application/vnd.apple.mpegurl"),
                            )
                        }

                        "https://example.com/encrypted.m3u8" -> {
                            respond(
                                content = ENCRYPTED_MEDIA_PLAYLIST,
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, "application/vnd.apple.mpegurl"),
                            )
                        }

                        "https://example.com/tagged.m3u8" -> {
                            respond(
                                content = TAGGED_MEDIA_PLAYLIST,
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, "application/vnd.apple.mpegurl"),
                            )
                        }

                        "https://example.com/expired-key.m3u8" -> {
                            respond(
                                content = ENCRYPTED_MEDIA_PLAYLIST.replace("key.bin", "expired-key.bin"),
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, "application/vnd.apple.mpegurl"),
                            )
                        }

                        "https://example.com/expired-key.bin" -> {
                            respond("sign expired", HttpStatusCode.Unauthorized)
                        }

                        "https://example.com/key.bin" -> {
                            respond(
                                content = HLS_ENCRYPTION_KEY,
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, "application/octet-stream"),
                            )
                        }

                        "https://example.com/encrypted-segment0.ts" -> {
                            respond(
                                content = Base64.Default.decode(ENCRYPTED_TS_SEGMENT_BASE64),
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, "video/mp2t"),
                            )
                        }

                        "https://example.com/error.m3u8" -> {
                            // 404 response
                            respond("Not found", HttpStatusCode.NotFound)
                        }

                        // 分片请求一直挂起: 下载停在 DOWNLOADING, 直到被暂停或取消.
                        "https://example.com/stalled.m3u8" -> {
                            respond(
                                content = STALLED_MEDIA_PLAYLIST,
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, "application/vnd.apple.mpegurl"),
                            )
                        }

                        "https://example.com/stalled-segment.ts" -> awaitCancellation()

                        "https://example.com/timeout.m3u8" -> {
                            // Simulate a long delay
                            withContext(testDispatcher) {
                                delay(10.seconds)
                            }
                            respond("Timeout", HttpStatusCode.OK)
                        }

                        "https://example.com/sample.mp4" -> {
                            // Handle range requests for MP4 files
                            val rangeHeader = request.headers["Range"]
                            handleMp4(rangeHeader)
                        }

                        "https://example.com/sample.mkv" -> {
                            // Handle range requests for MKV files
                            val rangeHeader = request.headers["Range"]
                            handleMkv(rangeHeader)
                        }

                        "https://example.com/error.mp4" -> {
                            // 404 response for MP4
                            respond("Not found", HttpStatusCode.NotFound)
                        }

                        "https://example.com/error.mkv" -> {
                            // 404 response for MKV
                            respond("Not found", HttpStatusCode.NotFound)
                        }

                        // 签名在分片创建后过期: Range 探测成功, 分片请求返回 401.
                        "https://example.com/expired-sign.mp4" -> {
                            val rangeHeader = request.headers[HttpHeaders.Range]
                            if (rangeHeader == "bytes=0-0") {
                                handleMp4(rangeHeader)
                            } else {
                                countRangeAttempt(urlString, rangeHeader)
                                respond("sign expired", HttpStatusCode.Unauthorized)
                            }
                        }

                        // 签名在第一个分片下完后过期: 之后的分片请求返回 401.
                        "https://example.com/expiring.mp4" -> {
                            val rangeHeader = request.headers[HttpHeaders.Range]
                            if (rangeHeader == "bytes=0-0" || rangeHeader == "bytes=0-${SEGMENT_SIZE - 1}") {
                                handleMp4(rangeHeader)
                            } else {
                                respond("sign expired", HttpStatusCode.Unauthorized)
                            }
                        }

                        // 数据源重新给出的同一个文件的地址.
                        "https://example.com/refreshed.mp4" -> {
                            val rangeHeader = request.headers[HttpHeaders.Range]
                            countRangeAttempt(urlString, rangeHeader)
                            handleMp4(rangeHeader)
                        }

                        // 第一个分片之后的分片地址的签名已过期.
                        "https://example.com/expiring.m3u8" -> {
                            respond(
                                content = MEDIA_PLAYLIST
                                    .replace("segment2.ts", "expired-segment2.ts")
                                    .replace("segment3.ts", "expired-segment3.ts"),
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, "application/vnd.apple.mpegurl"),
                            )
                        }

                        // 同样的分片, 换了新签名的地址.
                        "https://example.com/refreshed.m3u8" -> {
                            respond(
                                content = MEDIA_PLAYLIST.replace(".ts", ".ts?sign=new"),
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, "application/vnd.apple.mpegurl"),
                            )
                        }

                        // 分片时长不同: 不是同一个视频.
                        "https://example.com/refreshed-different.m3u8" -> {
                            respond(
                                content = MEDIA_PLAYLIST.replaceFirst("#EXTINF:4.0,", "#EXTINF:5.0,"),
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, "application/vnd.apple.mpegurl"),
                            )
                        }

                        // 分片请求被拒绝访问: Range 探测成功, 分片请求返回 403.
                        "https://example.com/forbidden.mp4" -> {
                            val rangeHeader = request.headers[HttpHeaders.Range]
                            if (rangeHeader == "bytes=0-0") {
                                handleMp4(rangeHeader)
                            } else {
                                countRangeAttempt(urlString, rangeHeader)
                                respond("Forbidden", HttpStatusCode.Forbidden)
                            }
                        }

                        "https://example.com/no-range-support.mp4" -> {
                            // Server that doesn't support range requests
                            val headers = headersOf(
                                HttpHeaders.ContentType to listOf("video/mp4"),
                                HttpHeaders.ContentLength to listOf("$MP4_FILE_SIZE"),
                            )
                            respond(
                                content = ByteArray(MP4_FILE_SIZE.toInt()) { it.toByte() },
                                status = HttpStatusCode.OK,
                                headers = headers,
                            )
                        }

                        "https://example.com/streaming-no-range.mp4" -> {
                            // A server that does not support range requests and streams its body
                            // lazily, like a real video CDN. The downloader must consume the body
                            // as a stream; it must not buffer the whole file in memory first.
                            if (request.headers[HttpHeaders.Range] != null) {
                                // Range probe: answer 200 so that range support is not detected,
                                // which makes the downloader create one single unbounded segment.
                                respond(
                                    content = ByteArray(1),
                                    status = HttpStatusCode.OK,
                                    headers = headersOf(
                                        HttpHeaders.ContentType to listOf("video/mp4"),
                                        HttpHeaders.ContentLength to listOf("$STREAMING_FILE_SIZE"),
                                    ),
                                )
                            } else {
                                respond(
                                    content = lazilyProducedBody(),
                                    status = HttpStatusCode.OK,
                                    headers = headersOf(
                                        HttpHeaders.ContentType to listOf("video/mp4"),
                                        HttpHeaders.ContentLength to listOf("$STREAMING_FILE_SIZE"),
                                    ),
                                )
                            }
                        }

                        "https://example.com/unstable-playlist1.m3u8" -> {
                            // Fails the first time (attempt==1 => 500), succeeds second time => return a valid playlist
                            if (currentAttempt == 0) {
                                respond("Server error", HttpStatusCode.InternalServerError)
                            } else {
                                respond(
                                    content = MEDIA_PLAYLIST,
                                    status = HttpStatusCode.OK,
                                    headers = headersOf(HttpHeaders.ContentType, "application/vnd.apple.mpegurl"),
                                )
                            }
                        }

                        "https://example.com/unstable-playlist2.m3u8" -> {
                            // Always fail => 500
                            respond("Server error", HttpStatusCode.InternalServerError)
                        }

                        // A playlist referencing "unstable-segment1.ts" & "unstable-segment2.ts"
                        "https://example.com/unstable-segments.m3u8" -> {
                            respond(
                                content = UNSTABLE_SEGMENTS_PLAYLIST,
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, "application/vnd.apple.mpegurl"),
                            )
                        }

                        // Unstable segments
                        "https://example.com/unstable-segment1.ts" -> {
                            // fails on first attempt => 500, succeeds afterwards => returns 512 bytes
                            if (currentAttempt == 1) {
                                respond("Internal server error", HttpStatusCode.InternalServerError)
                            } else {
                                val bytes = ByteArray(512) { it.toByte() }
                                respond(
                                    content = bytes,
                                    status = HttpStatusCode.OK,
                                    headers = headersOf(HttpHeaders.ContentType, "video/mp2t"),
                                )
                            }
                        }

                        "https://example.com/unstable-segment2.ts" -> {
                            // always fails => 500
                            respond("Internal server error", HttpStatusCode.InternalServerError)
                        }

                        // The second range segment ends early on its first attempt, with headers
                        // that still describe the whole range.
                        "https://example.com/truncated-once.mp4" -> {
                            val rangeHeader = request.headers[HttpHeaders.Range]
                            val truncate = rangeHeader == SECOND_SEGMENT_RANGE &&
                                    countRangeAttempt(urlString, rangeHeader) == 0
                            handleMp4(rangeHeader, bodyLimit = if (truncate) TRUNCATED_BODY_SIZE else null)
                        }

                        // The second range segment always ends early.
                        "https://example.com/always-truncated.mp4" -> {
                            val rangeHeader = request.headers[HttpHeaders.Range]
                            countRangeAttempt(urlString, rangeHeader)
                            handleMp4(
                                rangeHeader,
                                bodyLimit = if (rangeHeader == SECOND_SEGMENT_RANGE) TRUNCATED_BODY_SIZE else null,
                            )
                        }

                        // Answers the range probe with 206, then ignores Range and sends the whole file.
                        "https://example.com/range-ignored.mp4" -> {
                            val rangeHeader = request.headers[HttpHeaders.Range]
                            countRangeAttempt(urlString, rangeHeader)
                            handleMp4(rangeHeader.takeIf { it == "bytes=0-0" })
                        }

                        // No range support, and the body ends early on the first download attempt.
                        "https://example.com/truncated-once-no-range.mp4" -> {
                            val isProbe = request.headers[HttpHeaders.Range] != null
                            val truncate = !isProbe && countRangeAttempt(urlString, null) == 0
                            handleMp4(null, bodyLimit = if (truncate) TRUNCATED_BODY_SIZE else null)
                        }

                        "https://example.com/truncated-segment.m3u8" -> {
                            respond(
                                content = TRUNCATED_SEGMENT_PLAYLIST,
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, "application/vnd.apple.mpegurl"),
                            )
                        }

                        // Declares 1024 bytes, sends 512 on the first attempt.
                        "https://example.com/truncated-segment.ts" -> {
                            val truncate = countRangeAttempt(urlString, null) == 0
                            respond(
                                content = ByteArray(if (truncate) 512 else 1024) { it.toByte() },
                                status = HttpStatusCode.OK,
                                headers = headersOf(
                                    HttpHeaders.ContentType to listOf("video/mp2t"),
                                    HttpHeaders.ContentLength to listOf("1024"),
                                ),
                            )
                        }

                        "https://example.com/encoded-segment.m3u8" -> {
                            respond(
                                content = ENCODED_SEGMENT_PLAYLIST,
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, "application/vnd.apple.mpegurl"),
                            )
                        }

                        // Content-Length counts the encoded bytes, the body here is already decoded.
                        "https://example.com/encoded-segment.ts" -> {
                            respond(
                                content = ByteArray(1024) { it.toByte() },
                                status = HttpStatusCode.OK,
                                headers = headersOf(
                                    HttpHeaders.ContentType to listOf("video/mp2t"),
                                    HttpHeaders.ContentEncoding to listOf("gzip"),
                                    HttpHeaders.ContentLength to listOf("300"),
                                ),
                            )
                        }

                        // Segment responses or unknown
                        else -> {
                            val path = urlString.substringBefore('?')
                            if (path.startsWith("https://example.com/expired-segment")) {
                                respond("sign expired", HttpStatusCode.Unauthorized)
                            } else if (path.startsWith("https://example.com/segment") && path.endsWith(".ts")) {
                                val num = path.substringAfter("segment").substringBefore(".ts").toInt()
                                respond(
                                    content = ByteArray(1024 * num) { it.toByte() },
                                    status = HttpStatusCode.OK,
                                    headers = headersOf(HttpHeaders.ContentType, "video/mp2t"),
                                )
                            } else {
                                respond("Unknown request: $urlString", HttpStatusCode.BadRequest)
                            }
                        }
                    }
                }
            }
        }

        downloader = object : KtorHttpDownloader(
            client = mockClient.asScopedHttpClient(),
            fileSystem = fileSystem,
            clock = mockClock,
            baseSaveDir = Path(tempDir),
            parentScope = CoroutineScope(SupervisorJob() + testDispatcher),
            ioDispatcher = testDispatcher,
            mediaFileVerifier = fakeVerifier,
        ) {
            override suspend fun executeFfmpeg(args: List<String>): FFmpegResult {
                lastFfmpegArgs = args
                val inputIndex = args.indexOf("-i")
                if (inputIndex >= 0 && inputIndex + 1 < args.size) {
                    val inputPath = Path(args[inputIndex + 1])
                    if (fileSystem.exists(inputPath)) {
                        lastInputPlaylistContent = fileSystem.read(inputPath) {
                            readByteArray().decodeToString()
                        }
                    }
                }

                if (forceFfmpegFailure) {
                    return FFmpegResult(exitCode = 1)
                }

                val outputPath = Path(args.last())
                if (lastInputPlaylistContent.orEmpty().contains("#EXT-X-KEY:")) {
                    writeBytes(
                        outputPath,
                        byteArrayOf(
                            0x00, 0x00, 0x00, 0x18,
                            'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
                            'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
                        ) + ByteArray(16),
                    )
                } else {
                    val inputPath = Path(args[inputIndex + 1])
                    val inputDir = inputPath.parent ?: error("Missing parent dir for $inputPath")
                    fileSystem.sink(outputPath).buffered().use { out ->
                        lastInputPlaylistContent.orEmpty().lines()
                            .map { it.trim() }
                            .filter { it.isNotEmpty() && !it.startsWith("#") }
                            .forEach { relativeSegmentPath ->
                                fileSystem.source(inputDir.resolve(relativeSegmentPath)).buffered().use { input ->
                                    input.copyTo(out)
                                }
                            }
                    }
                }
                return FFmpegResult(exitCode = 0)
            }
        }
    }

    /**
     * Produces [STREAMING_FILE_SIZE] bytes chunk by chunk, and records in
     * [partFileBytesWhenBodySent] how many bytes the downloader had already flushed to its
     * `.part` file by the time the whole body had been handed to the client.
     *
     * A streaming consumer writes to disk while the body is still arriving, so the recorded value
     * is > 0. A consumer that buffers the whole response in memory first has not even created the
     * `.part` file at that point, so the recorded value stays 0.
     */
    private fun lazilyProducedBody(): ByteReadChannel {
        val chunk = ByteArray(STREAMING_CHUNK_SIZE) { it.toByte() }
        return CoroutineScope(testDispatcher + SupervisorJob()).writer {
            repeat((STREAMING_FILE_SIZE / STREAMING_CHUNK_SIZE).toInt()) {
                channel.writeByteArray(chunk)
                channel.flush()
            }
            partFileBytesWhenBodySent =
                fileSystem.metadataOrNull(Path("$tempDir/segments_streaming-no-range/0.part"))?.size ?: 0L
        }.channel
    }

    /**
     * Counts a request, returning how many requests with the same [url] and [rangeHeader] preceded it.
     */
    private fun countRangeAttempt(url: String, rangeHeader: String?): Int {
        val key = "$url#$rangeHeader"
        return rangeAttempts.getAndUpdate { it + (key to (it[key] ?: 0) + 1) }[key] ?: 0
    }

    /**
     * Helper to handle MP4 partial or full.
     *
     * @param bodyLimit when not null, the body stops after this many bytes while the headers still
     * describe the complete response, like a server that ends the response early.
     */
    private fun MockRequestHandleScope.handleMp4(rangeHeader: String?, bodyLimit: Int? = null): HttpResponseData {
        return if (rangeHeader != null) {
            // Parse range header (format: "bytes=start-end")
            val range = rangeHeader.removePrefix("bytes=").split("-")
            val start = range[0].toLong()
            val end = if (range[1].isNotEmpty()) range[1].toLong() else MP4_FILE_SIZE - 1
            val length = end - start + 1

            val headers = headersOf(
                HttpHeaders.ContentType to listOf("video/mp4"),
                HttpHeaders.ContentRange to listOf("bytes $start-$end/$MP4_FILE_SIZE"),
                HttpHeaders.ContentLength to listOf("$length"),
            )

            respond(
                content = ByteArray(minOf(length.toInt(), bodyLimit ?: Int.MAX_VALUE)) { (it + start).toByte() },
                status = HttpStatusCode.PartialContent,
                headers = headers,
            )
        } else {
            // Full file response
            val headers = headersOf(
                HttpHeaders.ContentType to listOf("video/mp4"),
                HttpHeaders.ContentLength to listOf("$MP4_FILE_SIZE"),
            )

            respond(
                content = ByteArray(minOf(MP4_FILE_SIZE.toInt(), bodyLimit ?: Int.MAX_VALUE)) { it.toByte() },
                status = HttpStatusCode.OK,
                headers = headers,
            )
        }
    }

    // Helper to handle MKV partial or full
    private fun MockRequestHandleScope.handleMkv(rangeHeader: String?): HttpResponseData {
        return if (rangeHeader != null) {
            // Parse range header (format: "bytes=start-end")
            val range = rangeHeader.removePrefix("bytes=").split("-")
            val start = range[0].toLong()
            val end = if (range[1].isNotEmpty()) range[1].toLong() else MKV_FILE_SIZE - 1
            val length = end - start + 1

            val headers = headersOf(
                HttpHeaders.ContentType to listOf("video/x-matroska"),
                HttpHeaders.ContentRange to listOf("bytes $start-$end/$MKV_FILE_SIZE"),
                HttpHeaders.ContentLength to listOf("$length"),
            )

            respond(
                content = ByteArray(length.toInt()) { (it + start).toByte() },
                status = HttpStatusCode.PartialContent,
                headers = headers,
            )
        } else {
            // Full file response
            val headers = headersOf(
                HttpHeaders.ContentType to listOf("video/x-matroska"),
                HttpHeaders.ContentLength to listOf("$MKV_FILE_SIZE"),
            )

            respond(
                content = ByteArray(MKV_FILE_SIZE.toInt()) { it.toByte() },
                status = HttpStatusCode.OK,
                headers = headers,
            )
        }
    }

    @AfterTest
    fun cleanup() {
        runBlocking {
            downloader.close()
            mockClient.close()
            if (fileSystem.exists(Path(tempDir))) {
                fileSystem.deleteRecursively(Path(tempDir))
            }
        }
    }

    // ----------------------------------------------------
    // Basic functionality tests
    // ----------------------------------------------------

    @Test
    fun `download - should complete successfully`() = testScope.runTest {
        val downloadId = downloader.downloadWithId(
            url = "https://example.com/master.m3u8",
            downloadId = DownloadId("output"),
        )?.downloadId
        assertNotNull(downloadId)
        // Wait for actual completion
        downloader.joinDownload(downloadId)

        val state = downloader.getState(downloadId)
        assertNotNull(state)
        assertEquals(DownloadStatus.COMPLETED, state.status)
        assertTrue(fileSystem.exists(Path("$tempDir/output.mp4")))

        // Merged segments directory should be cleaned
        assertFalse(fileSystem.exists(Path("$tempDir/segments_$downloadId")))

        // New: check final file size (segment1 + segment2 + segment3 => 1024 + 2048 + 3072 = 6144)
        val outputFileSize = fileSystem.metadata(Path("$tempDir/output.mp4")).size
        assertEquals(1024 + 2048 + 3072, outputFileSize, "M3U8 final output file size mismatch.")
        assertTrue(lastFfmpegArgs?.contains("-allowed_extensions") == true)
        assertTrue(lastFfmpegArgs?.contains("-protocol_whitelist") == true)
        assertTrue(lastInputPlaylistContent?.contains("0.ts") == true)
    }

    @Test
    fun `download - should merge AES-128 encrypted HLS`() = testScope.runTest {
        val downloadId = downloader.downloadWithId(
            url = "https://example.com/encrypted.m3u8",
            downloadId = DownloadId("encrypted-output"),
        )?.downloadId
        assertNotNull(downloadId)

        downloader.joinDownload(downloadId)

        val state = downloader.getState(downloadId)
        assertNotNull(state)
        assertEquals(DownloadStatus.COMPLETED, state.status)

        val outputPath = Path("$tempDir/encrypted-output.mp4")
        assertTrue(fileSystem.exists(outputPath), "Expected decrypted HLS output to exist")
        assertFalse(
            fileSystem.exists(Path("$tempDir/segments_$downloadId")),
            "Merged encrypted cache dir should be removed",
        )
        assertEquals(1, attempts["https://example.com/key.bin"], "Expected key to be downloaded exactly once")
        assertTrue(lastInputPlaylistContent?.contains("URI=\"keys/") == true)
        assertFalse(lastInputPlaylistContent?.contains("https://example.com/key.bin") == true)
        assertFalse(lastInputPlaylistContent?.contains("https://example.com/encrypted-segment0.ts") == true)

        val header = fileSystem.read(outputPath) { readByteArray(8) }
        assertEquals("ftyp", header.decodeToString(startIndex = 4, endIndex = 8))
    }

    @Test
    fun `download - HLS key answered with 401 is not retried and ends in FAILED state`() = testScope.runTest {
        val downloadId = DownloadId("expired-key")
        downloader.downloadWithId(
            url = "https://example.com/expired-key.m3u8",
            downloadId = downloadId,
        )
        downloader.joinDownload(downloadId)

        val state = assertNotNull(downloader.getState(downloadId))
        assertEquals(DownloadStatus.FAILED, state.status)
        assertEquals(
            1,
            attempts["https://example.com/expired-key.bin"],
            "An HLS key answered with 401 must be requested only once.",
        )
        assertEquals(DownloadErrorCode.URL_REJECTED, state.error?.code)
        assertTrue(state.error?.technicalMessage.orEmpty().contains("401"), state.error.toString())
        assertFalse(fileSystem.exists(Path("$tempDir/expired-key.mp4")), "No output may be produced.")
    }

    @Test
    fun `download - should preserve upstream playlist metadata in local HLS input`() = testScope.runTest {
        val downloadId = downloader.downloadWithId(
            url = "https://example.com/tagged.m3u8",
            downloadId = DownloadId("tagged-output"),
        )?.downloadId
        assertNotNull(downloadId)

        downloader.joinDownload(downloadId)

        val state = downloader.getState(downloadId)
        assertNotNull(state)
        assertEquals(DownloadStatus.COMPLETED, state.status)
        assertEquals(lastInputPlaylistContent?.contains("#EXT-X-PLAYLIST-TYPE:VOD"), true)
        assertEquals(lastInputPlaylistContent?.contains("#EXT-X-INDEPENDENT-SEGMENTS"), true)
        assertEquals(lastInputPlaylistContent?.contains("#EXT-X-MEDIA-SEQUENCE:10"), true)
        assertEquals(lastInputPlaylistContent?.contains("10.ts"), true)
        assertNotEquals(lastInputPlaylistContent?.contains("segment1.ts"), true)
    }

    @Test
    fun `download - ffmpeg failure should end in FAILED state and keep cache`() = testScope.runTest {
        forceFfmpegFailure = true

        val downloadId = downloader.downloadWithId(
            url = "https://example.com/master.m3u8",
            downloadId = DownloadId("ffmpeg-failure"),
        )?.downloadId
        assertNotNull(downloadId)

        downloader.joinDownload(downloadId)

        val state = downloader.getState(downloadId)
        assertNotNull(state)
        assertEquals(DownloadStatus.FAILED, state.status)
        assertTrue(fileSystem.exists(Path("$tempDir/segments_$downloadId")))
        assertFalse(fileSystem.exists(Path("$tempDir/ffmpeg-failure.mp4")))
    }

    @Test
    fun `downloadWithId - should use provided ID`() = testScope.runTest {
        val customId = DownloadId("custom-test-id")
        downloader.downloadWithId(
            downloadId = customId,
            url = "https://example.com/master.m3u8",
        )
        downloader.joinDownload(customId)

        val state = downloader.getState(customId)
        assertNotNull(state)
        assertEquals(customId, state.downloadId)
        assertEquals(DownloadStatus.COMPLETED, state.status)
    }

    @Test
    fun `downloadWithId - dont start if completed`() = testScope.runTest {
        val customId = DownloadId("custom-test-id")
        downloader.downloadWithId(
            downloadId = customId,
            url = "https://example.com/master.m3u8",
        )
        downloader.joinDownload(customId)

        check(downloader.getState(customId)?.status == DownloadStatus.COMPLETED)

        downloader.downloadWithId(
            downloadId = customId,
            url = "https://example.com/master.m3u8",
        )
        val state = downloader.getState(customId)
        assertNotNull(state)
        assertEquals(customId, state.downloadId)
        assertEquals(DownloadStatus.COMPLETED, state.status)
    }

    @Test
    fun `pause - should pause download and save state`() = testScope.runTest {
        val downloadId = downloader.download(
            url = "https://example.com/master.m3u8",
        )

        val result = downloader.pause(downloadId)
        assertTrue(result)

        val state = downloader.getState(downloadId)
        assertNotNull(state)
        assertEquals(DownloadStatus.PAUSED, state.status)
        assertFalse(downloadId in downloader.getActiveDownloadIds())
    }

    @Test
    fun `resume - should continue from paused state`() = testScope.runTest {
        val downloadId = downloader.download(
            url = "https://example.com/master.m3u8",
        )
        downloader.pause(downloadId)

        // Resume
        val resumed = downloader.resume(downloadId)
        assertTrue(resumed)

        // Wait until finished
        downloader.joinDownload(downloadId)

        val state = downloader.getState(downloadId)
        assertNotNull(state)
        assertEquals(DownloadStatus.COMPLETED, state.status)
    }

    @Test
    fun `cancel - should stop download and mark canceled`() = testScope.runTest {
        val downloadId = DownloadId("cancellable")
        downloader.downloadWithId(
            url = "https://example.com/unstable-playlist1.m3u8",
            downloadId = downloadId,
        )

        val result = downloader.cancel(downloadId)
        assertTrue(result)

        val state = downloader.getState(downloadId)
        assertNotNull(state)
        assertEquals(DownloadStatus.CANCELED, state.status)
        assertFalse(downloadId in downloader.getActiveDownloadIds())
        // Temporary segment directory should NOT be removed
        assertTrue(fileSystem.exists(Path("$tempDir/segments_$downloadId")))
    }

    @Test
    fun `remove - should delete completed output file and state`() = testScope.runTest {
        val downloadId = DownloadId("removable-complete")
        downloader.downloadWithId(
            url = "https://example.com/master.m3u8",
            downloadId = downloadId,
        )
        downloader.joinDownload(downloadId)

        assertTrue(fileSystem.exists(Path("$tempDir/removable-complete.mp4")))
        assertEquals(DownloadStatus.COMPLETED, downloader.getState(downloadId)?.status)

        val removed = downloader.remove(downloadId)

        assertTrue(removed)
        assertFalse(fileSystem.exists(Path("$tempDir/removable-complete.mp4")))
        assertNull(downloader.getState(downloadId))
    }

    @Test
    fun `remove - should delete active cache dir and state`() = testScope.runTest {
        val downloadId = DownloadId("removable-active")
        downloader.downloadWithId(
            url = "https://example.com/unstable-playlist1.m3u8",
            downloadId = downloadId,
        )

        assertTrue(fileSystem.exists(Path("$tempDir/segments_$downloadId")))

        val removed = downloader.remove(downloadId)

        assertTrue(removed)
        assertFalse(fileSystem.exists(Path("$tempDir/segments_$downloadId")))
        assertNull(downloader.getState(downloadId))
    }

    // ----------------------------------------------------
    // Progress reporting
    // ----------------------------------------------------

    @Test
    fun `progressFlow - should emit progress updates`() = testScope.runTest {
        val progressUpdates = mutableListOf<DownloadProgress>()
        val collectJob = launch(start = CoroutineStart.UNDISPATCHED) {
            downloader.progressFlow.collect { progressUpdates.add(it) }
        }

        val downloadId = downloader.download(
            url = "https://example.com/master.m3u8",
        )
        downloader.joinDownload(downloadId)

        // Cancel flow collection
        collectJob.cancel()

        assertTrue(progressUpdates.isNotEmpty())
        assertEquals(downloadId, progressUpdates.first().downloadId)
        assertTrue(progressUpdates.any { it.status == DownloadStatus.INITIALIZING })
        assertEquals(DownloadStatus.COMPLETED, progressUpdates.last().status)

        val downloadingUpdates = progressUpdates.filter { it.status == DownloadStatus.DOWNLOADING }
        assertTrue(downloadingUpdates.isNotEmpty())
        // Check for increasing segment counts (if multiple updates)
        if (downloadingUpdates.size > 1) {
            val segments = downloadingUpdates.map { it.downloadedSegments }
            // consecutive segments should be non-decreasing
            assertTrue(segments.zipWithNext { a, b -> b >= a }.all { it })
        }
    }

    @Test
    fun `getProgressFlow - should provide flow for a single download`() = testScope.runTest {
        val downloadId = downloader.download(
            url = "https://example.com/master.m3u8",
        )

        downloader.getProgressFlow(downloadId).test {
            // First emission
            val first = awaitItem()
            assertEquals(downloadId, first.downloadId)

            downloader.joinDownload(downloadId)
            // The last item should be COMPLETED
            val last = expectMostRecentItem()
            assertEquals(DownloadStatus.COMPLETED, last.status)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `getProgressFlow - should reflect latest state without explicit progress emission`() = testScope.runTest {
        val stateAwareDownloader = object : KtorHttpDownloader(
            client = mockClient.asScopedHttpClient(),
            fileSystem = fileSystem,
            clock = mockClock,
            baseSaveDir = Path(tempDir),
            parentScope = CoroutineScope(SupervisorJob() + testDispatcher),
            ioDispatcher = testDispatcher,
            mediaFileVerifier = fakeVerifier,
        ) {
            override suspend fun executeFfmpeg(args: List<String>): FFmpegResult = FFmpegResult(exitCode = 0)

            suspend fun seedState(downloadId: DownloadId, status: DownloadStatus) {
                val state = DownloadState(
                    downloadId = downloadId,
                    url = "https://example.com/sample.mp4",
                    relativeOutputPath = "${downloadId.value}.mp4",
                    segments = emptyList(),
                    totalSegments = 0,
                    downloadedBytes = 0L,
                    timestamp = 0L,
                    status = status,
                    relativeSegmentCacheDir = "segments_${downloadId.value}",
                    requestHeaders = emptyMap(),
                    mediaType = MediaType.MP4,
                )
                stateMutex.withLock {
                    _downloadStatesFlow.value = persistentMapOf(
                        downloadId to DownloadEntry(job = null, state = state),
                    )
                }
            }

            suspend fun forceStatus(downloadId: DownloadId, status: DownloadStatus) {
                stateMutex.withLock {
                    val entry = _downloadStatesFlow.value[downloadId] ?: error("Missing state for $downloadId")
                    _downloadStatesFlow.value = _downloadStatesFlow.value.put(
                        downloadId,
                        entry.copy(state = entry.state.copy(status = status)),
                    )
                }
            }
        }
        val downloadId = DownloadId("state-only")
        stateAwareDownloader.seedState(downloadId, DownloadStatus.PAUSED)

        stateAwareDownloader.getProgressFlow(downloadId).test {
            assertEquals(DownloadStatus.PAUSED, awaitItem().status)

            stateAwareDownloader.forceStatus(downloadId, DownloadStatus.COMPLETED)

            assertEquals(DownloadStatus.COMPLETED, awaitItem().status)
            cancelAndIgnoreRemainingEvents()
        }

        stateAwareDownloader.close()
    }

    // ----------------------------------------------------
    // Error handling
    // ----------------------------------------------------

    @Test
    fun `download - 404 error should end in FAILED state`() = testScope.runTest {
        val downloadId = downloader.download(
            url = "https://example.com/error.m3u8",
        )
        downloader.joinDownload(downloadId)

        val state = downloader.getState(downloadId)
        assertNotNull(state)
        assertEquals(DownloadStatus.FAILED, state.status, "Expected FAILED status for 404 HTTP error")
        assertNotNull(state.error, "Expected an error object in the state")
    }

    @Test
    fun `download - timeouts should end in FAILED state`() = testScope.runTest {
        // Short timeouts
        val options = DownloadOptions(
            connectTimeoutMs = 500,
            readTimeoutMs = 500,
        )
        val downloadId = downloader.download(
            url = "https://example.com/timeout.m3u8",
            options = options,
        )
        downloader.joinDownload(downloadId)

        val state = downloader.getState(downloadId)
        assertNotNull(state)
        assertEquals(DownloadStatus.FAILED, state.status)
        assertNotNull(state.error)
    }

    @Test
    fun `download - missing segments should end in FAILED state`() = testScope.runTest {
        val downloadId = downloader.download(
            url = "https://example.com/bad-segments.m3u8",
        )
        downloader.joinDownload(downloadId)

        val state = downloader.getState(downloadId)
        assertNotNull(state)
        assertEquals(DownloadStatus.FAILED, state.status)
        assertNotNull(state.error)
    }

    // ----------------------------------------------------
    // Regular media file tests (MP4, MKV)
    // ----------------------------------------------------

    @Test
    fun `download - mp4 file should complete successfully`() = testScope.runTest {
        val downloadId = downloader.downloadWithId(
            url = "https://example.com/sample.mp4",
            downloadId = DownloadId("sample"),
        )?.downloadId
        assertNotNull(downloadId)
        // Wait for actual completion
        downloader.joinDownload(downloadId)

        val state = downloader.getState(downloadId)
        assertNotNull(state)
        assertEquals(DownloadStatus.COMPLETED, state.status)
        assertTrue(fileSystem.exists(Path("$tempDir/sample.mp4")))

        // Merged segments directory should be cleaned
        assertFalse(fileSystem.exists(Path("$tempDir/segments_$downloadId")))

        // New: check final file size and partial content
        val fileSize = fileSystem.metadata(Path("$tempDir/sample.mp4")).size
        assertEquals(MP4_FILE_SIZE, fileSize, "MP4 file size mismatch.")

        fileSystem.read(Path("$tempDir/sample.mp4")) {
            checkByteMatchSampleMp4(this)
        }
    }

    private fun checkByteMatchSampleMp4(source: Source, expectedSize: Long = MP4_FILE_SIZE) {
        assertTrue(!source.exhausted(), "Source should not be exhausted at the beginning.")
        var position = 0
        val chunk = ByteArray(4096) // choose a buffer size
        while (true) {
            val readCount = source.readAvailable(chunk)
            if (readCount == -1) {
                break
            }
            if (readCount > 0) {
                for (i in 0 until readCount) {
                    val byte = chunk[i]
                    assertEquals(
                        position.toByte(),
                        byte,
                        "Byte mismatch at position $position",
                    )
                    position++
                }
            }
            if (source.exhausted()) {
                break
            }
        }
        assertEquals(expectedSize, position.toLong(), "Total byte count mismatch.")
    }

    @Test
    fun `download - mkv file should complete successfully`() = testScope.runTest {
        val downloadId = downloader.downloadWithId(
            url = "https://example.com/sample.mkv",
            downloadId = DownloadId("sample-mkv"),
        )?.downloadId
        assertNotNull(downloadId)
        // Wait for actual completion
        downloader.joinDownload(downloadId)

        val state = downloader.getState(downloadId)
        assertNotNull(state)
        assertEquals(DownloadStatus.COMPLETED, state.status)
        assertTrue(fileSystem.exists(Path("$tempDir/sample-mkv.mkv")))

        // Merged segments directory should be cleaned
        assertFalse(fileSystem.exists(Path("$tempDir/segments_$downloadId")))

        // New: check final file size and partial content
        val fileSize = fileSystem.metadata(Path("$tempDir/sample-mkv.mkv")).size
        assertEquals(MKV_FILE_SIZE, fileSize, "MKV file size mismatch.")

        fileSystem.read(Path("$tempDir/sample-mkv.mkv")) {
            checkByteMatchSampleMp4(this, expectedSize = MKV_FILE_SIZE)
        }
    }


    @Test
    fun `download - mp4 file with error should end in FAILED state`() = testScope.runTest {
        val downloadId = downloader.download(
            url = "https://example.com/error.mp4",
        )
        downloader.joinDownload(downloadId)

        val state = downloader.getState(downloadId)
        assertNotNull(state)
        assertEquals(DownloadStatus.FAILED, state.status, "Expected FAILED status for 404 HTTP error")
        assertNotNull(state.error, "Expected an error object in the state")
    }

    @Test
    fun `download - mkv file with error should end in FAILED state`() = testScope.runTest {
        val downloadId = downloader.download(
            url = "https://example.com/error.mkv",
        )
        downloader.joinDownload(downloadId)

        val state = downloader.getState(downloadId)
        assertNotNull(state)
        assertEquals(DownloadStatus.FAILED, state.status, "Expected FAILED status for 404 HTTP error")
        assertNotNull(state.error, "Expected an error object in the state")
    }

    @Test
    fun `pause and resume - mp4 file should continue from paused state`() = testScope.runTest {
        val downloadId = downloader.downloadWithId(
            url = "https://example.com/sample.mp4",
            downloadId = DownloadId("resumable"),
        )?.downloadId
        assertNotNull(downloadId)
        downloader.pause(downloadId)

        // Resume
        val resumed = downloader.resume(downloadId)
        assertTrue(resumed)

        // Wait until finished
        downloader.joinDownload(downloadId)

        val state = downloader.getState(downloadId)
        assertNotNull(state)
        assertEquals(DownloadStatus.COMPLETED, state.status)
        assertTrue(fileSystem.exists(Path("$tempDir/resumable.mp4")))
    }

    @Test
    fun `cancel - mp4 file should stop download and mark canceled`() = testScope.runTest {
        val downloadId = downloader.download(
            url = "https://example.com/sample.mp4",
        )
        val result = downloader.cancel(downloadId)
        assertTrue(result)

        val state = downloader.getState(downloadId)
        assertNotNull(state)
        assertEquals(DownloadStatus.CANCELED, state.status)
        assertFalse(downloadId in downloader.getActiveDownloadIds())
    }

    @Test
    fun `progressFlow - mp4 file should emit progress updates`() = testScope.runTest {
        val progressUpdates = mutableListOf<DownloadProgress>()
        val collectJob = launch(start = CoroutineStart.UNDISPATCHED) {
            downloader.progressFlow.collect { progressUpdates.add(it) }
        }

        val downloadId = downloader.download(
            url = "https://example.com/sample.mp4",
        )
        downloader.joinDownload(downloadId)

        // Cancel flow collection
        collectJob.cancel()

        assertTrue(progressUpdates.isNotEmpty())
        assertEquals(downloadId, progressUpdates.first().downloadId)
        assertTrue(progressUpdates.any { it.status == DownloadStatus.INITIALIZING })
        assertEquals(DownloadStatus.COMPLETED, progressUpdates.last().status)

        val downloadingUpdates = progressUpdates.filter { it.status == DownloadStatus.DOWNLOADING }
        assertTrue(downloadingUpdates.isNotEmpty())
    }

    @Test
    fun `download - server without range support should still complete successfully`() = testScope.runTest {
        val downloadId = downloader.downloadWithId(
            url = "https://example.com/no-range-support.mp4",
            downloadId = DownloadId("no-range-support"),
        )?.downloadId
        assertNotNull(downloadId)
        // Wait for actual completion
        downloader.joinDownload(downloadId)

        val state = downloader.getState(downloadId)
        assertNotNull(state)
        assertEquals(DownloadStatus.COMPLETED, state.status)
        assertTrue(fileSystem.exists(Path("$tempDir/no-range-support.mp4")))

        // The download should complete even without range support
        // New: check final file size (no partial content check to keep it simple)
        val fileSize = fileSystem.metadata(Path("$tempDir/no-range-support.mp4")).size
        assertEquals(MP4_FILE_SIZE, fileSize, "File size mismatch for non-range-support mp4.")
    }

    @Test
    fun `download - segment body is streamed to disk instead of buffered in memory`() = testScope.runTest {
        val downloadId = downloader.downloadWithId(
            url = "https://example.com/streaming-no-range.mp4",
            downloadId = DownloadId("streaming-no-range"),
        )?.downloadId
        assertNotNull(downloadId)
        downloader.joinDownload(downloadId)

        assertEquals(DownloadStatus.COMPLETED, downloader.getState(downloadId)?.status)
        assertEquals(
            STREAMING_FILE_SIZE,
            fileSystem.metadata(Path("$tempDir/streaming-no-range.mp4")).size,
        )

        assertNotEquals(-1L, partFileBytesWhenBodySent, "The streaming body was never produced.")
        assertTrue(
            partFileBytesWhenBodySent > 0,
            "The whole response body was buffered in memory before anything was written to disk. " +
                    "A single allocation of the full file size OOMs on large videos.",
        )
    }

    @Test
    fun `progress counts bytes of a segment still in transfer`() = testScope.runTest {
        val totalSize = 1000
        val body = ByteChannel()
        val client = HttpClient(MockEngine) {
            engine {
                dispatcher = testDispatcher
                addHandler { request ->
                    if (request.headers[HttpHeaders.Range] != null) {
                        // 不支持范围请求, 整个文件作为一个分片.
                        respond(
                            ByteArray(totalSize), HttpStatusCode.OK,
                            headersOf(HttpHeaders.ContentLength, totalSize.toString()),
                        )
                    } else {
                        respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, totalSize.toString()))
                    }
                }
            }
        }
        val live = KtorHttpDownloader(
            client = client.asScopedHttpClient(),
            fileSystem = fileSystem,
            baseSaveDir = Path(tempDir),
            parentScope = backgroundScope,
            ioDispatcher = testDispatcher,
            receivedBytesReportInterval = Duration.ZERO,
        )
        try {
            val downloadId = DownloadId("live-progress")
            live.downloadWithId(downloadId, "https://example.com/live-progress.mp4")
            body.writeByteArray(ByteArray(400))
            body.flush()
            testScheduler.runCurrent()

            val inTransfer = live.getProgressFlow(downloadId).first()
            assertEquals(DownloadStatus.DOWNLOADING, inTransfer.status)
            assertEquals(0L, inTransfer.downloadedBytes)
            assertEquals(400L, inTransfer.receivedBytes)
            assertEquals(0.4f, inTransfer.receivedSegments)
            assertEquals(400L, live.receivedBytesFlow.first())

            body.writeByteArray(ByteArray(totalSize - 400))
            body.flushAndClose()
            live.joinDownload(downloadId)

            val done = live.getProgressFlow(downloadId).first()
            assertEquals(DownloadStatus.COMPLETED, done.status)
            assertEquals(totalSize.toLong(), done.downloadedBytes)
            assertEquals(totalSize.toLong(), done.receivedBytes)
            assertEquals(1f, done.receivedSegments)
        } finally {
            live.closeSuspend()
            client.close()
        }
    }

    @Test
    fun `bytes of a failed attempt are not counted after the failure`() = testScope.runTest {
        val totalSize = 1000
        val firstBody = ByteChannel()
        val secondBody = ByteChannel()
        var bodyRequests = 0
        val client = HttpClient(MockEngine) {
            engine {
                dispatcher = testDispatcher
                addHandler { request ->
                    if (request.headers[HttpHeaders.Range] != null) {
                        respond(
                            ByteArray(totalSize), HttpStatusCode.OK,
                            headersOf(HttpHeaders.ContentLength, totalSize.toString()),
                        )
                    } else {
                        val channel = if (bodyRequests++ == 0) firstBody else secondBody
                        respond(channel, HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, totalSize.toString()))
                    }
                }
            }
        }
        val live = KtorHttpDownloader(
            client = client.asScopedHttpClient(),
            fileSystem = fileSystem,
            baseSaveDir = Path(tempDir),
            parentScope = backgroundScope,
            ioDispatcher = testDispatcher,
            receivedBytesReportInterval = Duration.ZERO,
        )
        try {
            val downloadId = DownloadId("live-progress-retry")
            live.downloadWithId(downloadId, "https://example.com/live-progress-retry.mp4")
            firstBody.writeByteArray(ByteArray(600))
            firstBody.flush()
            testScheduler.runCurrent()
            assertEquals(600L, live.getProgressFlow(downloadId).first().receivedBytes)

            // 响应体提前结束, 分片按截断处理并重试.
            firstBody.flushAndClose()
            testScheduler.runCurrent()
            assertEquals(0L, live.getProgressFlow(downloadId).first().receivedBytes)

            testScheduler.advanceUntilIdle()
            secondBody.writeByteArray(ByteArray(totalSize))
            secondBody.flushAndClose()
            live.joinDownload(downloadId)
            assertEquals(totalSize.toLong(), live.getProgressFlow(downloadId).first().receivedBytes)
        } finally {
            live.closeSuspend()
            client.close()
        }
    }

    @Test
    fun `download - should create multiple segments for mp4 file`() = testScope.runTest {
        // Set a small max concurrent segments value to ensure multiple segments are created
        val options = DownloadOptions(maxConcurrentSegments = 3)

        val downloadId = DownloadId("multi-segment")
        downloader.downloadWithId(
            url = "https://example.com/sample.mp4",
            downloadId = downloadId,
            options = options,
        )

        val state = downloader.getState(downloadId)
        assertNotNull(state)
        assertTrue(
            state.segments.size >= 2,
            "Expected at least 2 segments to be created, but got ${state.segments.size}",
        )

        // Complete the download
        downloader.joinDownload(downloadId)

        val finalState = downloader.getState(downloadId)
        assertNotNull(finalState)
        assertEquals(DownloadStatus.COMPLETED, finalState.status)
        assertTrue(fileSystem.exists(Path("$tempDir/multi-segment.mp4")))

        // New: check final file size and partial content
        val fileSize = fileSystem.metadata(Path("$tempDir/multi-segment.mp4")).size
        assertEquals(MP4_FILE_SIZE, fileSize, "Multi-segment MP4 file size mismatch.")

        fileSystem.read(Path("$tempDir/multi-segment.mp4")) {
            checkByteMatchSampleMp4(this)
        }
    }

    // ----------------------------------------------------
    // Segment integrity
    // ----------------------------------------------------

    @Test
    fun `download - truncated range segment is downloaded again`() = testScope.runTest {
        val downloadId = DownloadId("truncated-once")
        downloader.downloadWithId(
            url = "https://example.com/truncated-once.mp4",
            downloadId = downloadId,
            options = DownloadOptions(baseRetryDelayMillis = 10),
        )
        downloader.joinDownload(downloadId)

        val state = assertNotNull(downloader.getState(downloadId))
        assertEquals(DownloadStatus.COMPLETED, state.status)
        assertEquals(MP4_FILE_SIZE, state.downloadedBytes)
        assertEquals(
            2,
            rangeAttempts.value["https://example.com/truncated-once.mp4#$SECOND_SEGMENT_RANGE"],
            "The truncated segment should be requested exactly once more.",
        )
        fileSystem.read(Path("$tempDir/truncated-once.mp4")) {
            checkByteMatchSampleMp4(this)
        }
    }

    @Test
    fun `download - range segment that stays truncated ends in FAILED state`() = testScope.runTest {
        val downloadId = DownloadId("always-truncated")
        downloader.downloadWithId(
            url = "https://example.com/always-truncated.mp4",
            downloadId = downloadId,
            options = DownloadOptions(maxRetriesPerSegment = 3, baseRetryDelayMillis = 10),
        )
        downloader.joinDownload(downloadId)

        val state = assertNotNull(downloader.getState(downloadId))
        assertEquals(DownloadStatus.FAILED, state.status)
        assertEquals(3, rangeAttempts.value["https://example.com/always-truncated.mp4#$SECOND_SEGMENT_RANGE"])
        assertFalse(state.segments.single { it.rangeStart == SEGMENT_SIZE }.isDownloaded)
        assertTrue(state.error?.technicalMessage.orEmpty().contains("incomplete"), state.error.toString())
        assertFalse(fileSystem.exists(Path("$tempDir/always-truncated.mp4")), "No output may be produced.")
    }

    @Test
    fun `download - segment answered with 401 is not retried and ends in FAILED state`() = testScope.runTest {
        val downloadId = DownloadId("expired-sign")
        downloader.downloadWithId(
            url = "https://example.com/expired-sign.mp4",
            downloadId = downloadId,
            // 默认 maxRetriesPerSegment = 100: 401 若进入重试, 同一分片会被请求 100 次.
            options = DownloadOptions(maxConcurrentSegments = 1),
        )
        downloader.joinDownload(downloadId)

        val state = assertNotNull(downloader.getState(downloadId))
        assertEquals(DownloadStatus.FAILED, state.status)
        assertEquals(
            1,
            rangeAttempts.value["https://example.com/expired-sign.mp4#bytes=0-${SEGMENT_SIZE - 1}"],
            "A segment answered with 401 must be requested only once.",
        )
        assertTrue(state.segments.none { it.isDownloaded }, state.segments.toString())
        assertEquals(DownloadErrorCode.URL_REJECTED, state.error?.code)
        assertTrue(state.error?.technicalMessage.orEmpty().contains("401"), state.error.toString())
        assertFalse(fileSystem.exists(Path("$tempDir/expired-sign.mp4")), "No output may be produced.")
    }

    @Test
    fun `download - segment answered with 403 is not retried and ends in FAILED state`() = testScope.runTest {
        val downloadId = DownloadId("forbidden")
        downloader.downloadWithId(
            url = "https://example.com/forbidden.mp4",
            downloadId = downloadId,
            options = DownloadOptions(maxConcurrentSegments = 1),
        )
        downloader.joinDownload(downloadId)

        val state = assertNotNull(downloader.getState(downloadId))
        assertEquals(DownloadStatus.FAILED, state.status)
        assertEquals(
            1,
            rangeAttempts.value["https://example.com/forbidden.mp4#bytes=0-${SEGMENT_SIZE - 1}"],
            "A segment answered with 403 must be requested only once.",
        )
        assertTrue(state.segments.none { it.isDownloaded }, state.segments.toString())
        assertEquals(DownloadErrorCode.URL_REJECTED, state.error?.code)
        assertTrue(state.error?.technicalMessage.orEmpty().contains("403"), state.error.toString())
        assertFalse(fileSystem.exists(Path("$tempDir/forbidden.mp4")), "No output may be produced.")
    }

    private suspend fun downloadUntilRejected(downloadId: DownloadId, url: String): DownloadState {
        downloader.downloadWithId(downloadId, url, DownloadOptions(maxConcurrentSegments = 1))
        downloader.joinDownload(downloadId)
        val state = assertNotNull(downloader.getState(downloadId))
        assertEquals(DownloadStatus.FAILED, state.status)
        assertEquals(DownloadErrorCode.URL_REJECTED, state.error?.code)
        return state
    }

    @Test
    fun `replaceUrl - a new url of the same file keeps the downloaded segments`() = testScope.runTest {
        val downloadId = DownloadId("expiring")
        val rejected = downloadUntilRejected(downloadId, "https://example.com/expiring.mp4")
        assertEquals(listOf(true, false), rejected.segments.map { it.isDownloaded })

        val headers = mapOf("Referer" to "https://example.com/play")
        assertTrue(downloader.replaceUrl(downloadId, "https://example.com/refreshed.mp4", headers))
        val replaced = assertNotNull(downloader.getState(downloadId))
        assertEquals("https://example.com/refreshed.mp4", replaced.url)
        assertEquals(headers, replaced.requestHeaders)
        assertEquals(listOf(true, false), replaced.segments.map { it.isDownloaded })
        assertEquals(listOf("https://example.com/refreshed.mp4"), replaced.segments.map { it.url }.distinct())
        assertEquals(DownloadStatus.FAILED, replaced.status)

        assertTrue(downloader.resume(downloadId))
        downloader.joinDownload(downloadId)
        val state = assertNotNull(downloader.getState(downloadId))
        assertEquals(DownloadStatus.COMPLETED, state.status)
        assertNull(
            rangeAttempts.value["https://example.com/refreshed.mp4#bytes=0-${SEGMENT_SIZE - 1}"],
            "The downloaded segment must not be requested again.",
        )
        assertEquals(1, rangeAttempts.value["https://example.com/refreshed.mp4#$SECOND_SEGMENT_RANGE"])
        assertEquals(MP4_FILE_SIZE, fileSystem.metadataOrNull(Path("$tempDir/${state.relativeOutputPath}"))?.size)
    }

    @Test
    fun `replaceUrl - a new url of a different file discards the downloaded segments`() = testScope.runTest {
        val downloadId = DownloadId("expiring-different")
        val rejected = downloadUntilRejected(downloadId, "https://example.com/expiring.mp4")

        // 不支持 Range 的地址无法确认是同一个文件.
        assertTrue(downloader.replaceUrl(downloadId, "https://example.com/no-range-support.mp4", emptyMap()))
        val replaced = assertNotNull(downloader.getState(downloadId))
        assertEquals(emptyList(), replaced.segments)
        assertEquals(0L, replaced.downloadedBytes)
        assertFalse(fileSystem.exists(Path("$tempDir/${rejected.relativeSegmentCacheDir}")))

        assertTrue(downloader.resume(downloadId))
        downloader.joinDownload(downloadId)
        val state = assertNotNull(downloader.getState(downloadId))
        assertEquals(DownloadStatus.COMPLETED, state.status)
        assertEquals(1, state.segments.size)
        assertEquals(MP4_FILE_SIZE, state.downloadedBytes)
    }

    @Test
    fun `replaceUrl - an HLS playlist with the same segments keeps the downloaded segments`() = testScope.runTest {
        val downloadId = DownloadId("expiring-hls")
        val rejected = downloadUntilRejected(downloadId, "https://example.com/expiring.m3u8")
        assertEquals(listOf(true, false, false), rejected.segments.map { it.isDownloaded })

        assertTrue(downloader.replaceUrl(downloadId, "https://example.com/refreshed.m3u8", emptyMap()))
        val replaced = assertNotNull(downloader.getState(downloadId))
        assertEquals(listOf(true, false, false), replaced.segments.map { it.isDownloaded })
        assertEquals(
            (1..3).map { "https://example.com/segment$it.ts?sign=new" },
            replaced.segments.map { it.url },
        )

        assertTrue(downloader.resume(downloadId))
        downloader.joinDownload(downloadId)
        assertEquals(DownloadStatus.COMPLETED, downloader.getState(downloadId)?.status)
        assertEquals(0, attempts.getValue("https://example.com/segment1.ts?sign=new"))
        assertEquals(1, attempts.getValue("https://example.com/segment2.ts?sign=new"))
        assertEquals(1, attempts.getValue("https://example.com/segment3.ts?sign=new"))
    }

    @Test
    fun `replaceUrl - an HLS playlist with different segments discards the downloaded segments`() = testScope.runTest {
        val downloadId = DownloadId("expiring-hls-different")
        downloadUntilRejected(downloadId, "https://example.com/expiring.m3u8")

        assertTrue(downloader.replaceUrl(downloadId, "https://example.com/refreshed-different.m3u8", emptyMap()))
        assertEquals(emptyList(), downloader.getState(downloadId)?.segments)

        assertTrue(downloader.resume(downloadId))
        downloader.joinDownload(downloadId)
        assertEquals(DownloadStatus.COMPLETED, downloader.getState(downloadId)?.status)
        // 第一个分片从头再下一次.
        assertEquals(2, attempts.getValue("https://example.com/segment1.ts"))
    }

    @Test
    fun `replaceUrl - a running download keeps its url`() = testScope.runTest {
        val downloadId = DownloadId("running")
        downloader.downloadWithId(downloadId, "https://example.com/stalled.m3u8")
        testScheduler.runCurrent()
        assertEquals(DownloadStatus.DOWNLOADING, downloader.getState(downloadId)?.status)

        assertFalse(downloader.replaceUrl(downloadId, "https://example.com/refreshed.m3u8", emptyMap()))
        assertEquals("https://example.com/stalled.m3u8", downloader.getState(downloadId)?.url)
        downloader.cancel(downloadId)
    }

    @Test
    fun `download - whole file sent for a range segment ends in FAILED state`() = testScope.runTest {
        val downloadId = DownloadId("range-ignored")
        downloader.downloadWithId(
            url = "https://example.com/range-ignored.mp4",
            downloadId = downloadId,
            options = DownloadOptions(maxRetriesPerSegment = 2, baseRetryDelayMillis = 10),
        )
        downloader.joinDownload(downloadId)

        val state = assertNotNull(downloader.getState(downloadId))
        assertEquals(DownloadStatus.FAILED, state.status)
        assertTrue(state.segments.none { it.isDownloaded }, state.segments.toString())
        assertFalse(fileSystem.exists(Path("$tempDir/range-ignored.mp4")), "No output may be produced.")
    }

    @Test
    fun `download - truncated body without range support is downloaded again`() = testScope.runTest {
        val downloadId = DownloadId("truncated-once-no-range")
        downloader.downloadWithId(
            url = "https://example.com/truncated-once-no-range.mp4",
            downloadId = downloadId,
            options = DownloadOptions(baseRetryDelayMillis = 10),
        )
        downloader.joinDownload(downloadId)

        val state = assertNotNull(downloader.getState(downloadId))
        assertEquals(DownloadStatus.COMPLETED, state.status)
        assertEquals(1, state.segments.size)
        assertEquals(2, rangeAttempts.value["https://example.com/truncated-once-no-range.mp4#null"])
        fileSystem.read(Path("$tempDir/truncated-once-no-range.mp4")) {
            checkByteMatchSampleMp4(this)
        }
    }

    @Test
    fun `download - truncated HLS segment is downloaded again`() = testScope.runTest {
        val downloadId = DownloadId("truncated-segment")
        downloader.downloadWithId(
            url = "https://example.com/truncated-segment.m3u8",
            downloadId = downloadId,
            options = DownloadOptions(baseRetryDelayMillis = 10),
        )
        downloader.joinDownload(downloadId)

        assertEquals(DownloadStatus.COMPLETED, downloader.getState(downloadId)?.status)
        assertEquals(2, rangeAttempts.value["https://example.com/truncated-segment.ts#null"])
        assertEquals(1024, fileSystem.metadata(Path("$tempDir/truncated-segment.mp4")).size)
    }

    @Test
    fun `download - content length of an encoded body is not compared`() = testScope.runTest {
        val downloadId = DownloadId("encoded-segment")
        downloader.downloadWithId(
            url = "https://example.com/encoded-segment.m3u8",
            downloadId = downloadId,
            options = DownloadOptions(maxRetriesPerSegment = 1, baseRetryDelayMillis = 10),
        )
        downloader.joinDownload(downloadId)

        assertEquals(DownloadStatus.COMPLETED, downloader.getState(downloadId)?.status)
        assertEquals(1024, fileSystem.metadata(Path("$tempDir/encoded-segment.mp4")).size)
    }

    // ----------------------------------------------------
    // Output verification
    // ----------------------------------------------------

    @Test
    fun `download - merged file is verified before the download completes`() = testScope.runTest {
        val downloadId = DownloadId("verified")
        downloader.downloadWithId(url = "https://example.com/sample.mkv", downloadId = downloadId)
        downloader.joinDownload(downloadId)

        assertEquals(DownloadStatus.COMPLETED, downloader.getState(downloadId)?.status)
        assertEquals(listOf("verified.mkv"), verifiedFiles.map { it.name })
    }

    @Test
    fun `download - unplayable output ends in FAILED state and is deleted`() = testScope.runTest {
        unplayableReason = "moov atom not found"
        val downloadId = DownloadId("unplayable")
        downloader.downloadWithId(url = "https://example.com/sample.mp4", downloadId = downloadId)
        downloader.joinDownload(downloadId)

        val state = assertNotNull(downloader.getState(downloadId))
        assertEquals(DownloadStatus.FAILED, state.status)
        assertEquals(DownloadErrorCode.UNPLAYABLE_OUTPUT, state.error?.code)
        assertEquals("moov atom not found", state.error?.technicalMessage)
        assertEquals(listOf("unplayable.mp4"), verifiedFiles.map { it.name })
        assertFalse(fileSystem.exists(Path("$tempDir/unplayable.mp4")), "The unplayable file should be deleted.")
        assertFalse(fileSystem.exists(Path("$tempDir/segments_unplayable")), "The segments should be deleted.")
    }

    @Test
    fun `resume - unplayable download is not downloaded again`() = testScope.runTest {
        unplayableReason = "moov atom not found"
        val downloadId = DownloadId("unplayable-resume")
        downloader.downloadWithId(url = "https://example.com/sample.mp4", downloadId = downloadId)
        downloader.joinDownload(downloadId)
        val requests = attempts.getValue("https://example.com/sample.mp4")

        // The same file would pass now, but it must not be fetched again on its own.
        unplayableReason = null
        assertFalse(downloader.resume(downloadId))
        downloader.joinDownload(downloadId)

        val state = assertNotNull(downloader.getState(downloadId))
        assertEquals(DownloadStatus.FAILED, state.status)
        assertEquals(DownloadErrorCode.UNPLAYABLE_OUTPUT, state.error?.code)
        assertEquals(requests, attempts.getValue("https://example.com/sample.mp4"))
    }

    @Test
    fun `download - HLS output is not verified`() = testScope.runTest {
        unplayableReason = "would be rejected"
        val downloadId = DownloadId("hls-unverified")
        downloader.downloadWithId(url = "https://example.com/master.m3u8", downloadId = downloadId)
        downloader.joinDownload(downloadId)

        assertEquals(DownloadStatus.COMPLETED, downloader.getState(downloadId)?.status)
        assertEquals(emptyList(), verifiedFiles)
    }

    // ----------------------------------------------------
    // Multiple downloads
    // ----------------------------------------------------

    @Test
    fun `downloads share a request limit until the response body is released`() = testScope.runTest {
        val releaseProbes = CompletableDeferred<Unit>()
        var probes = 0
        var bodies = 0
        val client = HttpClient(MockEngine) {
            engine {
                dispatcher = testDispatcher
                addHandler { request ->
                    if (request.headers[HttpHeaders.Range] == "bytes=0-0") {
                        probes++
                        releaseProbes.await()
                        respond(
                            byteArrayOf(0), HttpStatusCode.PartialContent,
                            headersOf(HttpHeaders.ContentRange, "bytes 0-0/${4 * SEGMENT_SIZE}"),
                        )
                    } else {
                        bodies++
                        respond(ByteChannel(), HttpStatusCode.PartialContent) // 响应头已返回, 正文一直未到
                    }
                }
            }
        }
        val batch = KtorHttpDownloader(
            client = client.asScopedHttpClient(),
            fileSystem = fileSystem,
            baseSaveDir = Path(tempDir),
            parentScope = backgroundScope,
            ioDispatcher = testDispatcher,
            maxConcurrentRequests = 12,
            // 所有文件在同一 host 上, 让所有任务同时下载、放开每个任务的限制, 只测总的请求上限.
            segmentSchedulerOptions = SegmentSchedulerOptions(maxRequestsPerDownload = 64, initialWindow = 64),
        )
        try {
            repeat(40) { index ->
                launch { batch.download("https://example.com/$index.mp4") }
            }
            testScheduler.runCurrent()
            assertEquals(12, probes)
            releaseProbes.complete(Unit)
            testScheduler.runCurrent()
            assertEquals(40, probes)
            assertEquals(12, bodies)

            // 取消正在读取和排队中的分片后, 所有许可都能复用. 单个文件的 4 个分片同时开始.
            val paused = batch.pauseAll()
            testScheduler.runCurrent()
            assertEquals(40, paused.size)
            bodies = 0
            assertTrue(batch.resume(paused.first()))
            testScheduler.runCurrent()
            assertEquals(4, bodies)
            paused.drop(1).forEach { assertTrue(batch.resume(it)) }
            testScheduler.runCurrent()
            assertEquals(12, bodies)
        } finally {
            releaseProbes.complete(Unit)
            batch.closeSuspend()
            client.close()
        }
    }

    /**
     * 每个 mp4 文件 [segmentCount] 个分片. 分片正文在测试写入之前一直未到, 分片一直占用名额. [bodies] 按请求顺序记录分片请求的路径.
     */
    private class QueueTestServer(private val segmentCount: Int = 4) {
        val bodies = mutableListOf<String>()
        val channels = mutableMapOf<String, MutableList<ByteChannel>>()

        fun client(dispatcher: TestDispatcher) = HttpClient(MockEngine) {
            engine {
                this.dispatcher = dispatcher
                addHandler { request ->
                    if (request.headers[HttpHeaders.Range] == "bytes=0-0") {
                        respond(
                            byteArrayOf(0), HttpStatusCode.PartialContent,
                            headersOf(HttpHeaders.ContentRange, "bytes 0-0/${segmentCount * SEGMENT_SIZE}"),
                        )
                    } else {
                        val path = request.url.encodedPath
                        bodies += path
                        val body = ByteChannel()
                        channels.getOrPut(path) { mutableListOf() } += body
                        respond(body, HttpStatusCode.PartialContent)
                    }
                }
            }
        }

        fun count(path: String) = bodies.count { it == path }
    }

    private fun TestScope.queueTestDownloader(
        client: HttpClient,
        initialQueueMode: DownloadQueueMode = DownloadQueueMode.SMART,
    ) = KtorHttpDownloader(
        client = client.asScopedHttpClient(),
        fileSystem = fileSystem,
        baseSaveDir = Path(tempDir),
        parentScope = backgroundScope,
        ioDispatcher = testDispatcher,
        initialQueueMode = initialQueueMode,
        // 每收到一块数据都报告, 测速不受真实时间影响.
        receivedBytesReportInterval = Duration.ZERO,
    )

    @Test
    fun `segments of the download with the smallest priority get the connections first`() = testScope.runTest {
        val server = QueueTestServer()
        val client = server.client(testDispatcher)
        val downloader = queueTestDownloader(client)
        try {
            val first = DownloadId("first")
            val second = DownloadId("second")
            downloader.setPriority(first, 1)
            downloader.setPriority(second, 2)
            launch { downloader.downloadWithId(second, "https://example.com/second.mp4") }
            testScheduler.runCurrent()
            assertEquals(3, server.count("/second.mp4"))

            // 后加的任务优先级更高, 立即开始; second 已经开始的请求不打断.
            launch { downloader.downloadWithId(first, "https://example.com/first.mp4") }
            testScheduler.runCurrent()
            assertEquals(3, server.count("/first.mp4"))

            // second 下完一个分片后不再分到名额.
            server.channels.getValue("/second.mp4").first().run {
                writeByteArray(ByteArray(SEGMENT_SIZE.toInt()))
                flushAndClose()
            }
            testScheduler.runCurrent()
            assertEquals(3, server.count("/second.mp4"))
            assertEquals(emptyMap(), downloader.queuePositions.first())
        } finally {
            downloader.closeSuspend()
            client.close()
        }
    }

    @Test
    fun `the next download starts once the first one is measured to leave capacity`() = testScope.runTest {
        val server = QueueTestServer()
        val client = server.client(testDispatcher)
        val downloader = queueTestDownloader(client)
        try {
            val ids = listOf("a", "b").map { DownloadId(it) }
            ids.forEachIndexed { index, id ->
                downloader.setPriority(id, index.toLong())
                launch { downloader.downloadWithId(id, "https://example.com/${id.value}.mp4") }
                testScheduler.runCurrent()
            }
            assertEquals(listOf("/a.mp4", "/a.mp4", "/a.mp4"), server.bodies)
            assertEquals(mapOf(ids[1] to 1), downloader.queuePositions.first())

            // a 一直收不到数据, 放 b 进来不会让 a 变慢.
            advanceTimeBy(SegmentSchedulerOptions().sampleInterval)
            testScheduler.runCurrent()
            assertEquals(3, server.count("/b.mp4"))
            assertEquals(emptyMap(), downloader.queuePositions.first())
        } finally {
            downloader.closeSuspend()
            client.close()
        }
    }

    @Test
    fun `the next download goes back to the queue when the first one slows down`() = testScope.runTest {
        val server = QueueTestServer()
        val client = server.client(testDispatcher)
        val downloader = queueTestDownloader(client)
        val interval = SegmentSchedulerOptions().sampleInterval
        try {
            val ids = listOf("a", "b").map { DownloadId(it) }
            ids.forEachIndexed { index, id ->
                downloader.setPriority(id, index.toLong())
                launch { downloader.downloadWithId(id, "https://example.com/${id.value}.mp4") }
                testScheduler.runCurrent()
            }
            // 第一个测速间隔内 a 收到数据, 之后放 b 进来.
            server.channels.getValue("/a.mp4").forEach {
                it.writeByteArray(ByteArray(64 * 1024))
                it.flush()
            }
            advanceTimeBy(interval)
            testScheduler.runCurrent()
            assertEquals(3, server.count("/b.mp4"))

            // 第二个间隔内 a 什么都没收到: b 退回队列. b 下完一个分片后不再分到名额.
            advanceTimeBy(interval)
            testScheduler.runCurrent()
            server.channels.getValue("/b.mp4").first().run {
                writeByteArray(ByteArray(SEGMENT_SIZE.toInt()))
                flushAndClose()
            }
            testScheduler.runCurrent()
            assertEquals(3, server.count("/b.mp4"))
        } finally {
            downloader.closeSuspend()
            client.close()
        }
    }

    @Test
    fun `setQueueMode switches between sequential unlimited and smart at runtime`() = testScope.runTest {
        val server = QueueTestServer(segmentCount = 5)
        val client = server.client(testDispatcher)
        val downloader = queueTestDownloader(client, initialQueueMode = DownloadQueueMode.SEQUENTIAL)
        try {
            val a = DownloadId("a")
            val b = DownloadId("b")
            val c = DownloadId("c")
            downloader.setPriority(a, 1)
            downloader.setPriority(b, 2)
            downloader.setPriority(c, 3)

            // 严格按顺序模式跨 host 只下载最前面的 a.
            launch { downloader.downloadWithId(a, "https://a.example.com/a.mp4") }
            launch { downloader.downloadWithId(b, "https://b.example.com/b.mp4") }
            launch { downloader.downloadWithId(c, "https://a.example.com/c.mp4") }
            testScheduler.runCurrent()
            assertEquals(3, server.count("/a.mp4"))
            assertEquals(0, server.count("/b.mp4"))
            assertEquals(0, server.count("/c.mp4"))
            assertEquals(mapOf(b to 1, c to 2), downloader.queuePositions.first())

            // 切到不限制后, 等待中的 b 和 c 立即开始, 每集最多 3 个并发分片, 排队位置清空.
            downloader.setQueueMode(DownloadQueueMode.UNLIMITED)
            testScheduler.runCurrent()
            assertEquals(3, server.count("/b.mp4"))
            assertEquals(3, server.count("/c.mp4"))
            assertEquals(emptyMap(), downloader.queuePositions.first())

            // 切到智能后按 host 从初始窗口 1 重新开始: 同 host 的 c 不再分到新名额, 独立 host 的 b 继续下载第 4 片.
            downloader.setQueueMode(DownloadQueueMode.SMART)
            testScheduler.runCurrent()
            server.channels.getValue("/c.mp4")[0].run {
                writeByteArray(ByteArray(SEGMENT_SIZE.toInt()))
                flushAndClose()
            }
            server.channels.getValue("/b.mp4")[0].run {
                writeByteArray(ByteArray(SEGMENT_SIZE.toInt()))
                flushAndClose()
            }
            testScheduler.runCurrent()
            assertEquals(3, server.count("/c.mp4"))
            assertEquals(4, server.count("/b.mp4"))

            // 切回严格按顺序后跨 host 限制生效: 另一 host 的 b 结束分片后不再拿新名额, a 仍继续拿第 4 片.
            downloader.setQueueMode(DownloadQueueMode.SEQUENTIAL)
            testScheduler.runCurrent()
            server.channels.getValue("/b.mp4")[1].run {
                writeByteArray(ByteArray(SEGMENT_SIZE.toInt()))
                flushAndClose()
            }
            server.channels.getValue("/a.mp4")[0].run {
                writeByteArray(ByteArray(SEGMENT_SIZE.toInt()))
                flushAndClose()
            }
            testScheduler.runCurrent()
            assertEquals(4, server.count("/b.mp4"))
            assertEquals(4, server.count("/a.mp4"))
        } finally {
            downloader.closeSuspend()
            client.close()
        }
    }

    @Test
    fun `multiple downloads - should complete concurrently`() = testScope.runTest {
        val id1 = downloader.download(
            url = "https://example.com/master.m3u8",
        )
        val id2 = downloader.download(
            url = "https://example.com/master.m3u8",
        )

        // Wait for both
        downloader.joinDownload(id1)
        downloader.joinDownload(id2)

        assertEquals(DownloadStatus.COMPLETED, downloader.getState(id1)?.status)
        assertEquals(DownloadStatus.COMPLETED, downloader.getState(id2)?.status)
    }

    @Test
    fun `pauseAll - should pause all downloads`() = testScope.runTest {
        // 第二个任务准备期间, 第一个任务不能先下载完.
        val id1 = downloader.download(
            url = "https://example.com/stalled.m3u8",
        )
        val id2 = downloader.download(
            url = "https://example.com/stalled.m3u8",
        )

        assertEquals(2, downloader.getActiveDownloadIds().size)
        val paused = downloader.pauseAll()

        assertEquals(2, paused.size)
        assertTrue(id1 in paused)
        assertTrue(id2 in paused)
        assertTrue(downloader.getActiveDownloadIds().isEmpty())

        assertEquals(DownloadStatus.PAUSED, downloader.getState(id1)?.status)
        assertEquals(DownloadStatus.PAUSED, downloader.getState(id2)?.status)
    }

    @Test
    fun `cancelAll - should cancel all downloads`() = testScope.runTest {
        // 第二个任务准备期间, 第一个任务不能先下载完.
        val id1 = downloader.download(
            url = "https://example.com/stalled.m3u8",
        )
        val id2 = downloader.download(
            url = "https://example.com/stalled.m3u8",
        )
        assertEquals(2, downloader.getActiveDownloadIds().size)

        downloader.cancelAll()

        assertTrue(downloader.getActiveDownloadIds().isEmpty())

        assertEquals(DownloadStatus.CANCELED, downloader.getState(id1)?.status)
        assertEquals(DownloadStatus.CANCELED, downloader.getState(id2)?.status)
    }

    @Test
    fun `close - should clean up resources and cancel active jobs`() = testScope.runTest {
        val downloadId = downloader.download(
            url = "https://example.com/master.m3u8",
        )
        // Let it run briefly

        // Closing should cancel all active downloads
        downloader.closeSuspend()
        // After close, no active downloads
        assertEquals(0, downloader.getActiveDownloadIds().size)

        // If you want to test what happens if we try to start a new one:
        val newId = downloader.download(
            url = "https://example.com/master.m3u8",
        )
        // Because the scope is canceled, that job won't actually proceed.
        downloader.joinDownload(newId)

        val newState = downloader.getState(newId)
        assertNotNull(newState)
        println("New job state after calling download on a closed downloader => $newState")
    }

    // ----------------------------------------------------
    // NEW TESTS for "retry segment creation" scenario
    // ----------------------------------------------------

    @Test
    fun `resume - segment creation fails first time - success second time`() = testScope.runTest {
        // 1) Download (which will fail on first attempt because of internal server error).
        val downloadId = DownloadId("unstable1")
        downloader.downloadWithId(
            url = "https://example.com/unstable-playlist1.m3u8",
            downloadId = downloadId,
        )
        downloader.joinDownload(downloadId)

        // Expect FAILED
        val failedState = downloader.getState(downloadId)
        assertNotNull(failedState)
        assertEquals(DownloadStatus.FAILED, failedState.status, "Expected first attempt to fail")

        // 2) Resume => it should attempt segment creation again => now returns valid playlist => should succeed
        val resumed = downloader.resume(downloadId)
        assertTrue(resumed, "resume() should return true from a FAILED state")
        downloader.joinDownload(downloadId)

        val finalState = downloader.getState(downloadId)
        assertNotNull(finalState)
        assertEquals(DownloadStatus.COMPLETED, finalState.status, "Expected second attempt to succeed")
        assertTrue(fileSystem.exists(Path("$tempDir/unstable1.mp4")), "Expected final file to exist")
    }

    @Test
    fun `resume clears the previous error when a failed segment recovers`() = testScope.runTest {
        registerSingleUnstableSegmentPlaylist()
        val downloadId = downloader.download(
            url = "https://example.com/unstable-single.m3u8",
            options = DownloadOptions(maxRetriesPerSegment = 1),
        )
        downloader.joinDownload(downloadId)
        val failed = assertNotNull(downloader.getState(downloadId))
        assertEquals(DownloadStatus.FAILED, failed.status)
        assertNotNull(failed.error)

        assertTrue(downloader.resume(downloadId))
        assertNull(downloader.getState(downloadId)?.error)
        downloader.joinDownload(downloadId)
        val progress = downloader.getProgressFlow(downloadId).first()
        assertEquals(DownloadStatus.COMPLETED, progress.status)
        assertNull(progress.error)
        assertNull(progress.lastSegmentFailure)
    }

    @Test
    fun `failed resume keeps the terminal error and clears segment retry details`() = testScope.runTest {
        val downloadId = downloader.download(
            url = "https://example.com/bad-segments.m3u8",
            options = DownloadOptions(maxRetriesPerSegment = 1),
        )
        downloader.joinDownload(downloadId)
        assertEquals(DownloadStatus.FAILED, downloader.getState(downloadId)?.status)

        assertTrue(downloader.resume(downloadId))
        downloader.joinDownload(downloadId)
        val progress = downloader.getProgressFlow(downloadId).first()
        assertEquals(DownloadStatus.FAILED, progress.status)
        assertNotNull(progress.error)
        assertNull(progress.lastSegmentFailure)
    }

    @Test
    fun `resume - segment creation fails first time - fails second time then remain FAILED`() = testScope.runTest {
        // 1) Download => always fails
        val downloadId = downloader.download(
            url = "https://example.com/unstable-playlist2.m3u8",
        )
        downloader.joinDownload(downloadId)

        // Expect FAILED
        val failedState = downloader.getState(downloadId)
        assertNotNull(failedState)
        assertEquals(DownloadStatus.FAILED, failedState.status, "Expected first attempt to fail")

        // 2) Resume => creation fails again => remain FAILED
        val resumed = downloader.resume(downloadId)
        assertFalse(resumed)
        downloader.joinDownload(downloadId)

        val finalState = downloader.getState(downloadId)
        assertNotNull(finalState)
        assertEquals(DownloadStatus.FAILED, finalState.status, "Expected to remain FAILED after second fail")
        assertFalse(fileSystem.exists(Path("$tempDir/unstable2.mp4")), "File should not exist after repeated failures")
    }

    /**
     * This test references "unstable-segments.m3u8" which has:
     *  - unstable-segment1.ts => fails the first time, then succeeds
     *  - unstable-segment2.ts => always fails
     *
     * We use a custom [DownloadOptions] with some small [maxRetriesPerSegment].
     * We verify that even though segment1 recovers, the entire download eventually fails
     * because segment2 never succeeds (all retries will fail).
     */
    @Test
    fun `download - segment always fails - marks as FAILED after max retries`() = testScope.runTest {
        // We'll set maxRetriesPerSegment to 2 => each segment can fail up to 2 times.
        val options = DownloadOptions(
            maxConcurrentSegments = 2,
            maxRetriesPerSegment = 2,
            baseRetryDelayMillis = 10, // shorten for test
        )

        val downloadId = downloader.download(
            url = "https://example.com/unstable-segments.m3u8",
            options = options,
        )
        downloader.joinDownload(downloadId)

        val state = downloader.getState(downloadId)
        assertNotNull(state, "Expected to find a state for $downloadId")
        assertEquals(DownloadStatus.FAILED, state.status, "Expected the entire download to fail in the end.")
        assertNotNull(state.error, "Expected error details on final state")
    }

    /**
     * If we remove the second always-failing segment from the playlist, we can test
     * that a single segment which fails once but succeeds on second attempt *does not*
     * break the entire download. This test uses a custom playlist with only "unstable-segment1.ts".
     *
     * We show it inline for clarity.
     */
    @Test
    fun `download - partial segment failure - recovers on second attempt`() = testScope.runTest {
        registerSingleUnstableSegmentPlaylist()
        val options = DownloadOptions(
            maxConcurrentSegments = 1,
            maxRetriesPerSegment = 2,
            baseRetryDelayMillis = 10, // short delay for test
        )
        val downloadId = downloader.downloadWithId(
            url = "https://example.com/unstable-single.m3u8",
            downloadId = DownloadId("unstable-single"),
            options = options,
        )?.downloadId
        assertNotNull(downloadId)

        downloader.joinDownload(downloadId)

        // Final state => should be COMPLETED since the single segment recovers on 2nd attempt
        val finalState = downloader.getState(downloadId)
        assertNotNull(finalState)
        assertEquals(DownloadStatus.COMPLETED, finalState.status, "Expected success after segment eventually recovers")

        // Check final file's existence and size
        assertTrue(fileSystem.exists(Path("$tempDir/unstable-single.mp4")), "Output file should exist")
        val size = fileSystem.metadata(Path("$tempDir/unstable-single.mp4")).size
        assertEquals(512, size, "File should contain the final recovered segment")
    }


    /**
     * 只含 "unstable-segment1.ts" 的播放列表 "unstable-single.m3u8": 该分片首次请求返回 500, 之后成功.
     */
    private fun registerSingleUnstableSegmentPlaylist() {
        val singleSegmentPlaylist = """
            #EXTM3U
            #EXT-X-TARGETDURATION:5
            #EXT-X-MEDIA-SEQUENCE:0
            #EXTINF:4.0,
            https://example.com/unstable-segment1.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        attempts["https://example.com/unstable-single.m3u8"] = 0
        val originalHandler = (mockClient.engine as MockEngine).config.requestHandlers.first()
        (mockClient.engine as MockEngine).config.requestHandlers.clear()
        (mockClient.engine as MockEngine).config.addHandler { request ->
            val urlString = request.url.toString()
            val currentAttempt = attempts.getValue(urlString)
            attempts[urlString] = currentAttempt + 1
            when (urlString) {
                "https://example.com/unstable-single.m3u8" -> {
                    respond(
                        content = singleSegmentPlaylist,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/vnd.apple.mpegurl"),
                    )
                }

                "https://example.com/unstable-segment1.ts" -> {
                    if (currentAttempt == 0) {
                        respond("Internal server error", HttpStatusCode.InternalServerError)
                    } else {
                        val bytes = ByteArray(512) { it.toByte() }
                        respond(
                            content = bytes,
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, "video/mp2t"),
                        )
                    }
                }

                else -> originalHandler.invoke(this, request)
            }
        }
    }

    @Test
    fun `progress reports the last segment failure while retrying and clears it once the segment succeeds`() = testScope.runTest {
        registerSingleUnstableSegmentPlaylist()
        val progress = mutableListOf<DownloadProgress>()
        val collectJob = launch(start = CoroutineStart.UNDISPATCHED) {
            downloader.progressFlow.collect { progress += it }
        }
        val downloadId = downloader.downloadWithId(
            url = "https://example.com/unstable-single.m3u8",
            downloadId = DownloadId("unstable-single-failure"),
            options = DownloadOptions(maxConcurrentSegments = 1, maxRetriesPerSegment = 3, baseRetryDelayMillis = 10),
        )?.downloadId
        assertNotNull(downloadId)
        downloader.joinDownload(downloadId)
        collectJob.cancel()

        val failure = assertNotNull(progress.firstNotNullOfOrNull { it.lastSegmentFailure })
        assertNotNull(failure.segmentIndex)
        assertEquals(1, failure.attempt)
        assertEquals(3, failure.maxAttempts)
        assertTrue(failure.message.contains("500"), failure.message)
        assertEquals(DownloadStatus.COMPLETED, progress.last().status)
        assertNull(progress.last().lastSegmentFailure)
        assertNull(downloader.getProgressFlow(downloadId).first().lastSegmentFailure)
    }

    companion object {
        private const val MASTER_PLAYLIST = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-STREAM-INF:BANDWIDTH=1400000,RESOLUTION=1280x720
            playlist.m3u8
        """

        private const val MEDIA_PLAYLIST = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-TARGETDURATION:5
            #EXT-X-MEDIA-SEQUENCE:0

            #EXTINF:4.0,
            segment1.ts
            #EXTINF:4.0,
            segment2.ts
            #EXTINF:4.0,
            segment3.ts
            #EXT-X-ENDLIST
        """

        private const val STALLED_MEDIA_PLAYLIST = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-TARGETDURATION:5
            #EXT-X-MEDIA-SEQUENCE:0

            #EXTINF:4.0,
            stalled-segment.ts
            #EXT-X-ENDLIST
        """

        private const val ENCRYPTED_MEDIA_PLAYLIST = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-TARGETDURATION:2
            #EXT-X-MEDIA-SEQUENCE:0
            #EXT-X-KEY:METHOD=AES-128,URI="https://example.com/key.bin",IV=0x0102030405060708090A0B0C0D0E0F10

            #EXTINF:1.0,
            https://example.com/encrypted-segment0.ts
            #EXT-X-ENDLIST
        """

        private const val TAGGED_MEDIA_PLAYLIST = """
            #EXTM3U
            #EXT-X-VERSION:6
            #EXT-X-TARGETDURATION:5
            #EXT-X-MEDIA-SEQUENCE:10
            #EXT-X-PLAYLIST-TYPE:VOD
            #EXT-X-INDEPENDENT-SEGMENTS

            #EXTINF:4.0,
            segment1.ts
            #EXTINF:4.0,
            segment2.ts
            #EXT-X-ENDLIST
        """

        private val HLS_ENCRYPTION_KEY = byteArrayOf(
            0x00, 0x11, 0x22, 0x33,
            0x44, 0x55, 0x66, 0x77,
            0x88.toByte(), 0x99.toByte(), 0xAA.toByte(), 0xBB.toByte(),
            0xCC.toByte(), 0xDD.toByte(), 0xEE.toByte(), 0xFF.toByte(),
        )

        private val ENCRYPTED_TS_SEGMENT_BASE64 = """
            iQvfCN9mTaaYT4glaia0fX3HlZa8qwDHVjKfoaZ8MwUHPfMHixowe2ZBn/KOi5tSi0hZRokYzYRuZY/7
            AxRL29c8ovCJ3OJDff30McT1+Flzx5+BXpGnyok9sPEius779jl+ZRltpaCahCUVyEwW6COnyvXbNsdh
            hsgmJ7AKIM/MM5Pc+p43KHXC6oyBYd4t0jHGty/qTjIWJuWYLAGE6pNwxBkuVMZqba0rMxdrqrjEhRxT
            Ue0pkenCiuZw86zpXAiZHJbt85yGHocMIR7ulTxHyQTK48sPTO5D1IVepzIedvsSh3L3v+UgYLnUwh0K
            mD4aLGnf7AiWxiBFHd+BS1twW7urpDe/Pk+/DfsBVVpBwNZSE/p2e3AO/p/7vaWq13JrJAlDIt3NTY46
            hIhJLYWt6qj6okl0R30sT3WWVzfrCsmiBUbb7XZKagDVzfGAWvlreffUmuCyQVG85vhskcX+eJ5XqpJu
            dAaVcAmVzVUvaRls63ZcFaxKoJQMBBxO6SGIsu3cZi/mybCoYTlvb3U1f3D/eXA9dNy8If5IYtcuBtJr
            rrhdzWqVzd89oUkWu2y71re6dVqp5TWBTW+LdqPhMUbOtme1hv13YsQSsgtO056wgrXb1fL4dFJ3tos6
            ORTib1djZwD7EprJ01qEITbRtGEe8sWt7eZEwgt3ivpiOTEiwPtcLZNf58MjGWZ5h1e8Kz7RELNhO74j
            nmu4Umx/YDtQ3895VvPqCc1SXoprI69mbDo0shhWakgPEMun91iKdpPyxE19d/ra29CnVQgJ6v7Syz32
            uB3wlZdPwBf4KSUcsvhL+go95W2v5CTUamfQwVcnccqtALDfDdDa9ZRz9sd6z1YHNVO3UMJLqY4suBrm
            Juh+wCxiMBrtAB2BGM3VYxMcApyBUz3iAv88A6PUrDmhBZeCXkue+c9JePjGJX1IaMt3+jyj/Ir5Fod8
            5MW2dMj0tLQop3NvnX28KJcrC+9d45N8+rvPfQgOnLoLX2n6j6Cd8INRmeRFHAbhc5v/s+hQU4Rlcd9a
            dXUC6AcK8CkbkutM+HVJtbLC6Y5FuoPungEA8D6t/RABbnAq1vBPSujmxOzTURNgUluf2PZuRAF3cwrf
            X6tO1w1rRK2zGLrrFmD+EN+DT6Q3YaECSASJboKN8s5PacvYKGSvpLIxvnEuwhJZ3MlhEp/TL/jGU6ar
            LH1jCiJD0cVO0D7rhQoGuWatQLM0DlO/rHb4okFhmtJHbOtljx/xHHwyLVS3XMA3WeDBiXbNH2DH2hrV
            lCoZ9wkZ/6jF2dFpA1UUwWO4zjZwIa8wDNa4jjm/6aIl7VOZ3uXC7+nLRiV4NI0443tklU5pWcqNIFRj
            ZTQlcVm+FEO88p8NfWS6J3X+1cbbHeCsxLFuv0Wva+F3Vjb/06qYo+uN7jj1F0LphYwdj4D6yjcMriEB
            Ay/sryHbbLqgjztMExOznS20m+E9H4V/bMhrRIkm2PKn6jRPm1HGBDWQXFfoZ3KwP4utgPx7wmj4hZ7r
            xn7TKeQTGklh0wx+0GWROeT4mCFQQ14giVyymrBqz8zWi5mVgEnErC7A4EW6CmsTLTXmmdHc37fGx4G5
            CQZ+dgaiHXqO8Gg1mKR3ibXdrfr3Osq+Gyi7mfH/e7cghuv2PvWwGDnG5tZaYyrqyLtll2rPf4xiS/QX
            EDcpGyPhrhNlHuOguffD0vYoxs26/QJTTO1kllxRjXPXpCdcX0oBffgfBEO2OsUD3tCTJJQFEgo33yQ9
            qs+tCfNfudg307rE2Ix0ZkYR3Z38nnYwZ8H0G2f/gISgpfKHI8mJGZmcXslKGruhXZ5dHD65Y7w5D3uc
            pAkOQelck+hLUQnEPKOZTBLorOXp0TRN+TxtI5Fp7OGrah7KvA+l4pcmkMVJNb4GbQkJM54i+37nzb4J
            +/XV8E+MwgzQOkF4oxeXl3gXjNAWjIqAnjcqTw4S+jBHajDEkIcE0khLUfkEahCQyXefO5QlMBgJq0Qo
            mPxqVzcfJ863A1Wkfc+1jZqb8SQDneAqj1df0posl7THIfl7AE270JUCVfKDuMLJVbz7Cgrdy3JfYmpU
            NQwREXJ0GlUtsumkQroZY/DpWT+tFl8nV7xf0zL+MtRChHNZxvO0sx0za7YzkvkCRX0HH9UBQSWa1+eO
            M2p3RpK8FBYvSJQP6CnLG0aO7m5UoUSnfG5LsXHOwrIaYHRytx2r0jHerPHGRsHMA9Ph0PGW3yvhdKhz
            bthBUpUnYIlFoE/La4lyq1O7WA3q27pLX3pX2J/9oLiCxIkJDzqkC3sHFUhcBiiAWAVH+13hYDLUutry
            Y0c74ER4I3lXVv9eS+qPPKYyZUXwe6iH7jwKkuzo7NB3bhPnGdxetiEgXp4vFmE+vjJ981mQpanDBlZj
            RJhD5J3jp8Oe8qFdtSk+qOyPOcLoF2j+1K3ZHdhAlTDBcpD3kDsNYX+BIHKrNrtEJmogAd2OYfpjbxwt
            IxZKd5HuVQmvd78TlRZbxRqluGhwr3aPlza9NlkPMCjl2imNd+4l70DO+RyEwXCJwMyQx2HEkOA4JLvx
            fw/cALGA5K+hAoOvxInnJWobn99YyLGbqIREzlKTpI7gyw437pFzPec15L0cf+scTiO8olknpYa5f7/0
            uYf4Ru/0Js3pG3GNGJAzgP9ntfI9lIDTl2UXfufnHAjtHrzSf6trd/5n2UBH//SoDwNP56ys860Ab/6N
            yF0As0MucsRES02EoZTpLmEho8zeCSdWhaasweyJDsK3qX71eGL1jJebY9d1ikdMMcCR+dml5boB+h8Q
            NjBQ6NvqILr5otvyXl+pk9hyqKq2PaWV5x367QbuVerPQqFB8kwonibq6Pha3p8lwIF2BCKjP8JxuvbP
            67JMQFKaDkP7ZMhwCJ15W57BJB5T5ticKM6oMMsExtcnQiq88NmryrV1nZUVvqKaxg5BfpLhcG8Hcwvg
            7SEbHckRy/1Hyp/W1UDOQr4Qq5eBQm9/lAorlWHQAw537NwR4bFGmir7WbsiOlTMLeNw2WwW5npNO9Rw
            vRrhGRSUz+u7k6v4dri75k2V5aWGv//iQMWceXb5wChClZZ5bYix/6f2qz1XNnIYcQzSTyx1HXQcw1RO
            J4UEAtKhYRYOJiFKCrKiMDIiNqeqH6YCkpaeQSiW3/QIk5hsTVwAC2i78SINuvewwUeR+sFS44dq8P3+
            yJShVbcQEms+Iau4/jHmCNWNLXtvlhgtIShg5LtpcanagpyAEgcrBYK6f7szwcAy
        """.trimIndent().replace("\n", "")

        // ------------------------------------------------------------
        // NEW: references 2 segments:
        //  - unstable-segment1.ts => fails first time, then success
        //  - unstable-segment2.ts => always fails
        // ------------------------------------------------------------
        private const val UNSTABLE_SEGMENTS_PLAYLIST = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-TARGETDURATION:5
            #EXT-X-MEDIA-SEQUENCE:0

            #EXTINF:4.0,
            https://example.com/unstable-segment1.ts
            #EXTINF:4.0,
            https://example.com/unstable-segment2.ts

            #EXT-X-ENDLIST
        """

        private const val TRUNCATED_SEGMENT_PLAYLIST = """
            #EXTM3U
            #EXT-X-TARGETDURATION:5
            #EXT-X-MEDIA-SEQUENCE:0
            #EXTINF:4.0,
            https://example.com/truncated-segment.ts
            #EXT-X-ENDLIST
        """

        private const val ENCODED_SEGMENT_PLAYLIST = """
            #EXTM3U
            #EXT-X-TARGETDURATION:5
            #EXT-X-MEDIA-SEQUENCE:0
            #EXTINF:4.0,
            https://example.com/encoded-segment.ts
            #EXT-X-ENDLIST
        """

        // File sizes for testing regular media files
        private const val MP4_FILE_SIZE = 10 * 1024 * 1024L // 10MB
        private const val MKV_FILE_SIZE = 15 * 1024 * 1024L // 15MB

        // The downloader splits ranged files into 5MB segments.
        private const val SEGMENT_SIZE = 5 * 1024 * 1024L
        private const val SECOND_SEGMENT_RANGE = "bytes=5242880-10485759"
        private const val TRUNCATED_BODY_SIZE = 1024 * 1024 // 1MB

        // A body streamed chunk by chunk, used to assert that responses are not fully buffered.
        private const val STREAMING_CHUNK_SIZE = 64 * 1024 // 64KB
        private const val STREAMING_FILE_SIZE = 4 * 1024 * 1024L // 4MB
    }

    private class TestClock(private val scheduler: TestCoroutineScheduler) : Clock {
        override fun now(): Instant {
            return Instant.fromEpochMilliseconds(scheduler.currentTime)
        }
    }
}

private fun FileSystem.metadata(path: Path): FileMetadata = metadataOrNull(path)!!

private inline fun <R> FileSystem.read(path: Path, function: Source.() -> R): R {
    return source(path).buffered().use { it.function() }
}

private fun writeBytes(path: Path, data: ByteArray) {
    SystemFileSystem.sink(path).buffered().use { sink ->
        sink.write(data, startIndex = 0, endIndex = data.size)
    }
}
