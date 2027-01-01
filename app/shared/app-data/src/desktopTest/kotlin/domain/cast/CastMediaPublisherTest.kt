/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.files.Path
import me.him188.ani.app.domain.cast.danmaku.CastDanmaku
import me.him188.ani.app.domain.cast.danmaku.CastDanmakuStyle
import me.him188.ani.app.domain.cast.transcode.CastTranscoder
import me.him188.ani.app.domain.cast.transcode.FakeCastFFmpeg
import me.him188.ani.app.domain.foundation.DefaultHttpClientProvider
import me.him188.ani.app.domain.media.hls.HlsFixtureOrigin
import me.him188.ani.app.domain.media.hls.PlatformHlsPlaybackPreparer
import me.him188.ani.app.domain.media.hls.httpGet
import me.him188.ani.app.domain.media.player.data.AniSystemFileMediaData
import me.him188.ani.app.domain.settings.NoProxyProvider
import me.him188.ani.danmaku.api.DanmakuContent
import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.DanmakuLocation
import me.him188.ani.danmaku.api.DanmakuServiceId
import me.him188.ani.danmaku.ui.DanmakuConfig
import me.him188.ani.utils.platform.Arch
import me.him188.ani.utils.platform.Platform
import org.openani.mediamp.source.MediaData
import org.openani.mediamp.source.MediaExtraFiles
import org.openani.mediamp.source.SystemFileMediaData
import org.openani.mediamp.source.UriMediaData
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * 用真实的 socket 验证 [CastMediaPublisher]: 源站是本机的 [HlsFixtureOrigin], 测试代码扮演投屏设备来取媒体.
 */
class CastMediaPublisherTest {
    private class Fixture(
        val origin: HlsFixtureOrigin,
        val publisher: CastMediaPublisher,
    ) {
        /** 一个普通视频文件的内容. */
        val videoBytes: ByteArray = Random(1).nextBytes(300_000)

        init {
            origin.extraBodies["/video/ep1.mp4"] = videoBytes
        }

        suspend fun publish(
            data: MediaData,
            options: CastMediaOptions = CastMediaOptions(),
        ): PublishedCastMedia = publisher.publish(data, localAddress = "127.0.0.1", options)
    }

    /**
     * @param ffmpeg 本机的 FFmpeg. 为 `null` 时本机不能转码.
     */
    private fun withFixture(ffmpeg: FakeCastFFmpeg? = null, block: suspend Fixture.() -> Unit) = runBlocking {
        val origin = HlsFixtureOrigin()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = DefaultHttpClientProvider(NoProxyProvider, scope)
        val transcoder = ffmpeg?.let {
            CastTranscoder(it, platform = Platform.MacOS(Arch.AARCH64), findFallbackFont = { null })
        }
        try {
            Fixture(origin, CastMediaPublisher(provider, PlatformHlsPlaybackPreparer(provider), transcoder)).block()
        } finally {
            provider.forceReleaseAll()
            scope.cancel()
            origin.close()
        }
    }

    private class Response(val status: Int, val headers: Map<String, String>, val body: ByteArray)

    private fun request(url: String, method: String = "GET", range: String? = null): Response {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        connection.useCaches = false
        connection.requestMethod = method
        connection.connectTimeout = 5_000
        connection.readTimeout = 20_000
        range?.let { connection.setRequestProperty("Range", it) }
        val status = connection.responseCode
        val stream = if (status >= 400) connection.errorStream else connection.inputStream
        val body = stream?.use { it.readBytes() } ?: ByteArray(0)
        val headers = connection.headerFields.filterKeys { it != null }
            .mapKeys { it.key.lowercase() }
            .mapValues { it.value.joinToString(",") }
        connection.disconnect()
        return Response(status, headers, body)
    }

    private val referer = mapOf("Referer" to "https://site.example/play")

    // ---------- HTTP 媒体 ----------

    @Test
    fun `http media without headers is cast directly`() = withFixture {
        val uri = origin.url("/video/ep1.mp4")

        val media = publish(UriMediaData(uri))

        assertEquals(uri, media.uri)
        assertEquals("video/mp4", media.mimeType)
        assertFalse(media.isRelayed)
        assertEquals(0, origin.count("/video/ep1.mp4"), "direct casting needs no probe")
    }

    @Test
    fun `http media is cast directly when the origin does not require its headers`() = withFixture {
        val uri = origin.url("/video/ep1.mp4")

        val media = publish(UriMediaData(uri, referer))

        assertEquals(uri, media.uri)
        assertFalse(media.isRelayed)
    }

    @Test
    fun `http media is relayed with its headers when the origin requires them`() = withFixture {
        origin.requiredHeaders["referer"] = "https://site.example/play"

        publish(UriMediaData(origin.url("/video/ep1.mp4"), referer)).use { media ->
            assertTrue(media.isRelayed)
            assertTrue(media.uri.startsWith("http://127.0.0.1:"), media.uri)
            assertTrue(media.uri.endsWith("/video.mp4"), media.uri)
            assertFalse(media.uri.startsWith(origin.baseUrl))

            val whole = request(media.uri)
            assertEquals(200, whole.status)
            assertContentEquals(videoBytes, whole.body)
            assertEquals("video/mp4", whole.headers["content-type"])
            assertEquals("Streaming", whole.headers["transfermode.dlna.org"])

            val part = request(media.uri, range = "bytes=1000-1999")
            assertEquals(206, part.status)
            assertEquals("bytes 1000-1999/300000", part.headers["content-range"])
            assertContentEquals(videoBytes.copyOfRange(1000, 2000), part.body)
            assertEquals("bytes=1000-1999", origin.lastHeaders("/video/ep1.mp4")?.get("range"))

            val head = request(media.uri, method = "HEAD")
            assertEquals(200, head.status)
            assertEquals("300000", head.headers["content-length"])
            assertEquals(0, head.body.size)
        }
    }

    @Test
    fun `relay only serves the published path`() = withFixture {
        publish(UriMediaData(origin.url("/video/ep1.mp4")), CastMediaOptions(alwaysRelay = true)).use { media ->
            assertTrue(media.isRelayed)
            val base = media.uri.substringBeforeLast('/').substringBeforeLast('/')

            assertEquals(404, request("$base/video.mp4").status)
            assertEquals(404, request("$base/00000000000000000000000000000000/video.mp4").status)
            assertEquals(405, request(media.uri, method = "POST").status)
            assertEquals(200, request(media.uri).status)
        }
    }

    @Test
    fun `relay stops serving after it is closed`() = withFixture {
        val media = publish(UriMediaData(origin.url("/video/ep1.mp4")), CastMediaOptions(alwaysRelay = true))
        assertEquals(200, request(media.uri).status)

        media.close()

        assertFailsWith<IOException> { request(media.uri) }
    }

    @Test
    fun `origin errors are forwarded to the device`() = withFixture {
        origin.failPaths["/video/gone.mp4"] = 404

        publish(UriMediaData(origin.url("/video/gone.mp4")), CastMediaOptions(alwaysRelay = true)).use { media ->
            assertEquals(404, request(media.uri).status)
        }
    }

    @Test
    fun `non http uris cannot be cast`() = withFixture {
        assertFailsWith<UnsupportedCastMediaException> { publish(UriMediaData("file:///videos/ep1.mp4")) }
    }

    // ---------- HLS ----------

    @Test
    fun `hls is cast directly when nothing needs to be relayed`() = withFixture {
        val uri = origin.url("/hls/vod/index.m3u8")

        val media = publish(UriMediaData(uri))

        assertEquals(uri, media.uri)
        assertEquals("application/vnd.apple.mpegurl", media.mimeType)
        assertFalse(media.isRelayed)
    }

    @Test
    fun `hls is relayed through the lan endpoint when the origin requires headers`() = withFixture {
        origin.requiredHeaders["referer"] = "https://site.example/play"

        publish(UriMediaData(origin.url("/hls/vod/index.m3u8"), referer)).use { media ->
            assertTrue(media.isRelayed)
            assertTrue(media.uri.startsWith("http://127.0.0.1:"), media.uri)
            assertFalse(media.uri.startsWith(origin.baseUrl))

            val playlist = httpGet(media.uri)
            assertEquals(200, playlist.status)
            val segments = playlist.body.decodeToString().lineSequence()
                .filter { it.isNotBlank() && !it.startsWith("#") }.toList()
            assertTrue(segments.isNotEmpty())
            // 分片也由本机提供, 设备不需要自己带请求头访问源站
            assertTrue(segments.all { it.startsWith("http://127.0.0.1:") && !it.startsWith(origin.baseUrl) }, "$segments")

            val segment = httpGet(segments.first())
            assertEquals(200, segment.status)
            assertContentEquals(origin.bytesOf("/hls/vod/seg000.ts"), segment.body)
        }
    }

    @Test
    fun `hls with ads is relayed and filtered when ad filtering is on`() = withFixture {
        publish(UriMediaData(origin.url("/hls/withads.m3u8")), CastMediaOptions(filterHlsAds = true)).use { media ->
            assertTrue(media.isRelayed)
            val filtered = httpGet(media.uri).body.decodeToString()
            val original = origin.bytesOf("/hls/withads.m3u8").decodeToString()

            fun String.segmentCount() = lineSequence().count { it.isNotBlank() && !it.startsWith("#") }
            assertTrue(filtered.segmentCount() < original.segmentCount(), "ads should be removed")
        }
    }

    @Test
    fun `hls without ads stays direct even when ad filtering is on`() = withFixture {
        val uri = origin.url("/hls/vod/index.m3u8")

        val media = publish(UriMediaData(uri), CastMediaOptions(filterHlsAds = true))

        assertEquals(uri, media.uri)
        assertFalse(media.isRelayed)
    }

    // ---------- 本地文件, BT ----------

    private fun withFile(extension: String, block: suspend Fixture.(AniSystemFileMediaData, ByteArray) -> Unit) {
        val file = Files.createTempFile("cast-publisher-test", ".$extension")
        try {
            val bytes = Random(2).nextBytes(200_000)
            Files.write(file, bytes)
            withFixture {
                val data = AniSystemFileMediaData(SystemFileMediaData(Path(file.toString()), MediaExtraFiles.EMPTY))
                try {
                    block(data, bytes)
                } finally {
                    data.close()
                }
            }
        } finally {
            Files.deleteIfExists(file)
        }
    }

    @Test
    fun `a file is served with range support`() = withFile("mkv") { data, bytes ->
        publish(data).use { media ->
            assertTrue(media.isRelayed)
            assertEquals("video/x-matroska", media.mimeType)
            assertTrue(media.uri.startsWith("http://127.0.0.1:"), media.uri)
            // 原文件名不出现在地址里, 只保留扩展名
            assertTrue(media.uri.endsWith("/video.mkv"), media.uri)

            val whole = request(media.uri)
            assertEquals(200, whole.status)
            assertEquals("bytes", whole.headers["accept-ranges"])
            assertEquals("video/x-matroska", whole.headers["content-type"])
            assertEquals("Streaming", whole.headers["transfermode.dlna.org"])
            assertContentEquals(bytes, whole.body)

            val middle = request(media.uri, range = "bytes=100-199")
            assertEquals(206, middle.status)
            assertEquals("bytes 100-199/200000", middle.headers["content-range"])
            assertContentEquals(bytes.copyOfRange(100, 200), middle.body)

            val tail = request(media.uri, range = "bytes=199000-")
            assertEquals(206, tail.status)
            assertContentEquals(bytes.copyOfRange(199_000, 200_000), tail.body)

            val suffix = request(media.uri, range = "bytes=-500")
            assertEquals(206, suffix.status)
            assertContentEquals(bytes.copyOfRange(199_500, 200_000), suffix.body)

            val head = request(media.uri, method = "HEAD")
            assertEquals(200, head.status)
            assertEquals("200000", head.headers["content-length"])
            assertEquals(0, head.body.size)

            val invalid = request(media.uri, range = "bytes=300000-")
            assertEquals(416, invalid.status)
            assertEquals("bytes */200000", invalid.headers["content-range"])
        }
    }

    @Test
    fun `file relay serves multiple chunks while default IO is busy`() = withFile("mp4") { data, bytes ->
        publish(data).use { media ->
            coroutineScope {
                // 模拟 OkHttp 在默认 IO 上阻塞读取响应体. 只在本机的一次 Range 请求期间占用这些线程.
                val parallelism = Integer.getInteger(
                    "kotlinx.coroutines.io.parallelism", maxOf(64, Runtime.getRuntime().availableProcessors()),
                )
                val started = CountDownLatch(parallelism)
                val release = CountDownLatch(1)
                repeat(parallelism) {
                    launch(Dispatchers.IO) {
                        started.countDown()
                        assertTrue(release.await(10, TimeUnit.SECONDS), "relay waited for default IO")
                    }
                }
                try {
                    assertTrue(started.await(5, TimeUnit.SECONDS))
                    val part = request(media.uri, range = "bytes=10000-169999")
                    assertEquals(206, part.status)
                    assertContentEquals(bytes.copyOfRange(10_000, 170_000), part.body)
                } finally {
                    release.countDown()
                }
            }
        }
    }

    @Test
    fun `concurrent connections each read their own range`() = withFile("mp4") { data, bytes ->
        publish(data).use { media ->
            // 设备常同时开几个连接: 顺序读正文的同时去读文件末尾的索引
            val ranges = List(16) { index ->
                val start = index * bytes.size / 16
                start until minOf(start + 150_000, bytes.size)
            }
            val results = coroutineScope {
                ranges.map { range ->
                    async(Dispatchers.IO) { request(media.uri, range = "bytes=${range.first}-${range.last}") }
                }.awaitAll()
            }

            for ((range, result) in ranges.zip(results)) {
                assertEquals(206, result.status)
                assertContentEquals(bytes.copyOfRange(range.first, range.last + 1), result.body, "range $range")
            }
        }
    }

    // ---------- 弹幕 ----------

    private val danmaku = flowOf(
        CastDanmaku(
            listOf(
                DanmakuInfo(
                    "1", DanmakuServiceId.Animeko, "sender",
                    DanmakuContent(1_000, 0xFFFFFF, "第一条弹幕", DanmakuLocation.NORMAL),
                ),
            ),
            CastDanmakuStyle.from(DanmakuConfig.Default),
        ),
    )

    @Test
    fun `media is transcoded with the danmaku when they are requested`() {
        val ffmpeg = FakeCastFFmpeg(segmentCount = 12)
        withFixture(ffmpeg) {
            val uri = origin.url("/video/ep1.mp4")

            publish(UriMediaData(uri, referer), CastMediaOptions(danmaku = danmaku)).use { media ->
                assertTrue(media.hasDanmaku)
                assertTrue(media.isRelayed)
                assertEquals("application/vnd.apple.mpegurl", media.mimeType)
                assertTrue(media.uri.startsWith("http://127.0.0.1:"), media.uri)
                assertTrue(media.uri.endsWith("/video.m3u8"), media.uri)

                val playlist = request(media.uri)
                assertEquals(200, playlist.status)
                assertEquals("application/vnd.apple.mpegurl", playlist.headers["content-type"])
                val lines = playlist.body.decodeToString().lines()
                assertEquals(12, lines.count { it.endsWith(".ts") })
                assertTrue("#EXT-X-ENDLIST" in lines)

                val base = media.uri.substringBeforeLast('/')
                val segment = request("$base/0.ts")
                assertEquals(200, segment.status)
                assertEquals("video/mp2t", segment.headers["content-type"])
                assertEquals("run=1;segment=0", segment.body.decodeToString())
                assertEquals("run=1;segment=1", request("$base/1.ts").body.decodeToString())

                // 弹幕交给了 FFmpeg, 画面尺寸取自源
                val subtitle = ffmpeg.runs().first().subtitle
                assertTrue("第一条弹幕" in subtitle)
                assertTrue("PlayResX: 1280" in subtitle)

                // FFmpeg 读的是回环地址上的转发, 带着数据源的请求头去取源站
                val input = ffmpeg.probedInputs.single()
                assertTrue(input.startsWith("http://127.0.0.1:"), input)
                assertFalse(input.startsWith(origin.baseUrl))
                origin.requiredHeaders["referer"] = "https://site.example/play"
                assertContentEquals(videoBytes, request(input).body)
            }
        }
    }

    @Test
    fun `danmaku left over from the previous episode are not drawn`() {
        fun danmakuOf(text: String) = CastDanmaku(
            listOf(DanmakuInfo("1", DanmakuServiceId.Animeko, "sender", DanmakuContent(1_000, 0xFFFFFF, text, DanmakuLocation.NORMAL))),
            CastDanmakuStyle.from(DanmakuConfig.Default),
        )
        // 刚换到下一集: 流里先是上一集的弹幕, 随即变成加载中, 稍后才是这一集的
        val changing = flow {
            emit(danmakuOf("上一集的弹幕"))
            delay(50.milliseconds)
            emit(null)
            delay(600.milliseconds)
            emit(danmakuOf("这一集的弹幕"))
            awaitCancellation()
        }
        val ffmpeg = FakeCastFFmpeg(segmentCount = 12)
        withFixture(ffmpeg) {
            publish(UriMediaData(origin.url("/video/ep1.mp4")), CastMediaOptions(danmaku = changing)).use { media ->
                assertEquals(200, request(media.uri.substringBeforeLast('/') + "/0.ts").status)
                val subtitles = ffmpeg.runs().map { it.subtitle }
                assertTrue(subtitles.none { "上一集的弹幕" in it }, subtitles.toString())
                assertTrue("这一集的弹幕" in subtitles.first())
            }
        }
    }

    @Test
    fun `transcoding starts without danmaku when they take too long to load`() {
        val loading = flow<CastDanmaku?> {
            emit(null)
            awaitCancellation()
        }
        val ffmpeg = FakeCastFFmpeg(segmentCount = 12)
        withFixture(ffmpeg) {
            publish(UriMediaData(origin.url("/video/ep1.mp4")), CastMediaOptions(danmaku = loading)).use { media ->
                assertTrue(media.hasDanmaku)
                assertEquals(200, request(media.uri.substringBeforeLast('/') + "/0.ts").status)
                assertFalse("Dialogue:" in ffmpeg.runs().first().subtitle)
            }
        }
    }

    @Test
    fun `segments support range requests and head`() {
        withFixture(FakeCastFFmpeg(segmentCount = 12)) {
            publish(UriMediaData(origin.url("/video/ep1.mp4")), CastMediaOptions(danmaku = danmaku)).use { media ->
                val base = media.uri.substringBeforeLast('/')
                val head = request("$base/0.ts", method = "HEAD")
                assertEquals(200, head.status)
                assertEquals("run=1;segment=0".length.toString(), head.headers["content-length"])
                val partial = request("$base/0.ts", range = "bytes=4-8")
                assertEquals(206, partial.status)
                assertEquals("1;seg", partial.body.decodeToString())
            }
        }
    }

    @Test
    fun `unknown paths and segments that do not exist are not found`() {
        withFixture(FakeCastFFmpeg(segmentCount = 12)) {
            publish(UriMediaData(origin.url("/video/ep1.mp4")), CastMediaOptions(danmaku = danmaku)).use { media ->
                val base = media.uri.substringBeforeLast('/')
                assertEquals(404, request("$base/12.ts").status)
                assertEquals(404, request("$base/abc.ts").status)
                assertEquals(404, request("$base/other.m3u8").status)
                assertEquals(404, request(base.substringBeforeLast('/') + "/x/0.ts").status)
                assertEquals(405, request(media.uri, method = "POST").status)
            }
        }
    }

    @Test
    fun `a failing transcode is reported to the device as a server error`() {
        val ffmpeg = FakeCastFFmpeg(segmentCount = 12)
        ffmpeg.failuresToInject = 100
        withFixture(ffmpeg) {
            publish(UriMediaData(origin.url("/video/ep1.mp4")), CastMediaOptions(danmaku = danmaku)).use { media ->
                assertEquals(500, request(media.uri.substringBeforeLast('/') + "/0.ts").status)
            }
        }
    }

    @Test
    fun `media is cast without danmaku when this device cannot transcode`() {
        val ffmpeg = FakeCastFFmpeg(segmentCount = 12)
        ffmpeg.capable = false
        withFixture(ffmpeg) {
            val uri = origin.url("/video/ep1.mp4")
            val media = publish(UriMediaData(uri), CastMediaOptions(danmaku = danmaku))
            assertFalse(media.hasDanmaku)
            assertEquals(uri, media.uri)
        }
        withFixture(ffmpeg = null) {
            val uri = origin.url("/video/ep1.mp4")
            val media = publish(UriMediaData(uri), CastMediaOptions(danmaku = danmaku))
            assertFalse(media.hasDanmaku)
            assertEquals(uri, media.uri)
        }
    }

    @Test
    fun `media is cast without danmaku when the encoder does not put key frames where requested`() {
        // 这样的编码器转出来的分片对不上事先给设备的播放列表
        val ffmpeg = FakeCastFFmpeg(segmentCount = 12)
        ffmpeg.checkSegmentDurations = listOf("1.500000", "1.000000", "0.500000")
        withFixture(ffmpeg) {
            val uri = origin.url("/video/ep1.mp4")
            val media = publish(UriMediaData(uri), CastMediaOptions(danmaku = danmaku))
            assertFalse(media.hasDanmaku)
            assertEquals(uri, media.uri)
            assertTrue(ffmpeg.runs().isEmpty())
        }
    }

    @Test
    fun `media is cast without danmaku when ffmpeg cannot read it`() {
        val ffmpeg = FakeCastFFmpeg(segmentCount = 12)
        ffmpeg.probeOutput = listOf("Invalid data found when processing input")
        withFixture(ffmpeg) {
            val uri = origin.url("/video/ep1.mp4")
            val media = publish(UriMediaData(uri), CastMediaOptions(danmaku = danmaku))
            assertFalse(media.hasDanmaku)
            assertEquals(uri, media.uri)
            assertTrue(ffmpeg.runs().isEmpty())
        }
    }

    @Test
    fun `closing the media stops the transcoding and the servers`() {
        val ffmpeg = FakeCastFFmpeg(segmentCount = 12, segmentInterval = 200.milliseconds)
        withFixture(ffmpeg) {
            val media = publish(UriMediaData(origin.url("/video/ep1.mp4")), CastMediaOptions(danmaku = danmaku))
            val base = media.uri.substringBeforeLast('/')
            assertEquals(200, request("$base/0.ts").status)
            val input = ffmpeg.probedInputs.single()

            media.close()

            assertFailsWith<IOException> { request(media.uri) }
            assertFailsWith<IOException> { request(input) }
            withTimeout(10.seconds) {
                while (ffmpeg.runs().any { !it.cancelled && !it.finished }) delay(10.milliseconds)
            }
        }
    }
}
