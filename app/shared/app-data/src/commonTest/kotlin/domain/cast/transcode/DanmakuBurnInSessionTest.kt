/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.transcode

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import me.him188.ani.app.domain.cast.danmaku.CastDanmaku
import me.him188.ani.app.domain.cast.danmaku.CastDanmakuStyle
import me.him188.ani.danmaku.api.DanmakuContent
import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.DanmakuLocation
import me.him188.ani.danmaku.api.DanmakuServiceId
import me.him188.ani.utils.io.SystemPath
import me.him188.ani.utils.io.SystemPaths
import me.him188.ani.utils.io.createTempDirectory
import me.him188.ani.utils.io.deleteRecursively
import me.him188.ani.utils.io.exists
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * 用真实的文件与时间驱动 [DanmakuBurnInSession], FFmpeg 由 [FakeCastFFmpeg] 扮演.
 */
class DanmakuBurnInSessionTest {
    private val style = CastDanmakuStyle(
        fontSize = 0.05f, speed = 0.25f, safeSeparation = 0.05f, strokeWidth = 0.002f, bold = true, alpha = 1f,
        displayArea = 0.25f, enableColor = true, enableTop = true, enableFloating = true, enableBottom = true,
    )

    private fun danmaku(vararg items: Pair<Long, String>) = CastDanmaku(
        items.mapIndexed { index, (time, text) ->
            DanmakuInfo(
                "id-$index", DanmakuServiceId.Animeko, "sender",
                DanmakuContent(time, 0xFFFFFF, text, DanmakuLocation.NORMAL),
            )
        },
        style,
    )

    private class Fixture(
        val session: DanmakuBurnInSession,
        val ffmpeg: FakeCastFFmpeg,
        val danmakuUpdates: MutableSharedFlow<CastDanmaku?>,
        val directory: SystemPath,
    ) {
        suspend fun read(index: Int): String? = session.readSegment(index)?.decodeToString()
    }

    /**
     * @param declaredSegments 播放列表里的分片数. 25 帧每秒时每个分片正好 4 秒.
     * @param actualSegments FFmpeg 实际能产生的分片数.
     */
    private fun runSessionTest(
        declaredSegments: Int = 12,
        actualSegments: Int = declaredSegments,
        segmentInterval: Duration = 20.milliseconds,
        initialDanmaku: CastDanmaku? = null,
        segmentTimeout: Duration = 10.seconds,
        failuresToInject: Int = 0,
        block: suspend Fixture.() -> Unit,
    ) = runTest {
        withContext(Dispatchers.Default) {
            val directory = SystemPaths.createTempDirectory("burn-in-test")
            val ffmpeg = FakeCastFFmpeg(actualSegments, segmentInterval)
            ffmpeg.failuresToInject = failuresToInject
            val updates = MutableSharedFlow<CastDanmaku?>(extraBufferCapacity = 8)
            val media = ProbedMedia(
                durationMillis = declaredSegments * 4000L, videoCodec = "h264", width = 1280, height = 720,
                sampleAspectRatio = 1.0, frameRate = FrameRate(25, 1), hasAudio = true, videoStartSeconds = 0.0,
            )
            val session = DanmakuBurnInSession(
                ffmpeg = ffmpeg,
                input = TranscodeInput("http://127.0.0.1:1/video.mkv", isHls = false),
                media = media,
                output = TranscodeOutput.of(media, 1080, H264Encoder("h264_test")),
                encoder = H264Encoder("h264_test"),
                font = SubtitleFont("Test Font"),
                initialDanmaku = initialDanmaku,
                danmakuUpdates = updates,
                directory = directory,
                parentCoroutineContext = coroutineContext,
                ioDispatcher = Dispatchers.Default,
                pollInterval = 5.milliseconds,
                segmentTimeout = segmentTimeout,
            )
            try {
                // 会话一创建就从头开始转码. 等它发起之后再开始测试: 第 1 次运行总是这一次
                awaitCondition("transcoding should start by itself") { ffmpeg.runs().isNotEmpty() }
                withTimeout(30.seconds) { Fixture(session, ffmpeg, updates, directory).block() }
            } finally {
                session.close()
                runCatching { directory.deleteRecursively() }
            }
        }
    }

    private suspend fun awaitCondition(message: String, condition: suspend () -> Boolean) {
        withTimeout(10.seconds) {
            while (!condition()) delay(5.milliseconds)
        }.also { assertTrue(condition(), message) }
    }

    @Test
    fun `the playlist lists every declared segment`() = runSessionTest(declaredSegments = 3) {
        assertEquals(3, session.playlist.lines().count { it.endsWith(".ts") })
        assertTrue("0.ts" in session.playlist)
        assertTrue("#EXT-X-ENDLIST" in session.playlist)
    }

    @Test
    fun `segments are transcoded in order by a single run`() = runSessionTest {
        for (index in 0 until 6) {
            assertEquals("run=1;segment=$index", read(index))
        }
        assertEquals(listOf(0), ffmpeg.runs().map { it.startSegment })
    }

    @Test
    fun `transcoding starts before the device asks`() = runSessionTest {
        awaitCondition("ffmpeg should have been started") { ffmpeg.runs().isNotEmpty() }
        assertEquals(0, ffmpeg.runs().single().startSegment)
    }

    @Test
    fun `a seek restarts ffmpeg at the requested segment`() = runSessionTest(declaredSegments = 100) {
        assertEquals("run=1;segment=0", read(0))
        assertEquals("run=2;segment=60", read(60))
        assertEquals("run=2;segment=61", read(61))
        val runs = ffmpeg.runs()
        assertEquals(listOf(0, 60), runs.map { it.startSegment })
        assertTrue(runs[0].cancelled)
    }

    @Test
    fun `a segment slightly ahead is waited for instead of restarting`() = runSessionTest(
        segmentInterval = 100.milliseconds,
    ) {
        // 第 2 个分片要等 FFmpeg 写完前两个
        assertEquals("run=1;segment=2", read(2))
        assertEquals(1, ffmpeg.runs().size)
    }

    @Test
    fun `segments left by a stopped run are not served`() = runSessionTest(
        declaredSegments = 100,
        segmentInterval = 200.milliseconds,
    ) {
        assertEquals("run=1;segment=0", read(0))
        // 第一次运行此时正在写第 1 或第 2 个分片; 跳走会让它停下, 留下那个分片和它后面的一个, 都是空的
        assertEquals("run=2;segment=10", read(10))
        assertEquals("run=3;segment=1", read(1))
        assertEquals("run=3;segment=2", read(2))
    }

    @Test
    fun `segments already transcoded are served without ffmpeg`() = runSessionTest(declaredSegments = 100) {
        for (index in 0..3) read(index)
        assertNotNull(read(14))
        // 小幅回退: 那些分片还在
        assertEquals("run=1;segment=1", read(1))
        assertEquals("run=1;segment=2", read(2))
    }

    @Test
    fun `a run stops when it reaches segments that already exist`() = runSessionTest(declaredSegments = 40) {
        // 第 1 次运行是会话一开始从头转码的那一次
        assertEquals("run=2;segment=20", read(20))
        assertEquals("run=2;segment=21", read(21))
        assertEquals("run=3;segment=10", read(10))
        // 第 3 次运行从 10 往后写, 写到 20 时接上了第 2 次运行的分片
        awaitCondition("the third run should stop at segment 20") {
            ffmpeg.runs().getOrNull(2)?.cancelled == true
        }
        for (index in 11 until 20) assertEquals("run=3;segment=$index", read(index))
        assertEquals("run=2;segment=20", read(20))
    }

    @Test
    fun `segments declared beyond the real end do not exist`() = runSessionTest(
        declaredSegments = 12,
        actualSegments = 10,
    ) {
        assertEquals("segment=9", read(9)?.substringAfter(';'))
        assertNull(read(10))
        assertNull(read(11))
        assertNull(read(12))
        assertNull(read(-1))
    }

    @Test
    fun `the last segment is complete when ffmpeg reaches the end`() = runSessionTest(declaredSegments = 3) {
        assertEquals("run=1;segment=2", read(2))
        assertTrue(ffmpeg.runs().single().finished)
    }

    @Test
    fun `a single ffmpeg failure is retried`() = runSessionTest(failuresToInject = 1) {
        assertEquals("run=2;segment=0", read(0))
    }

    @Test
    fun `repeated ffmpeg failures fail the request`() = runSessionTest(failuresToInject = 10) {
        assertFailsWith<TranscodeFailedException> { read(0) }
        // 放弃之后不再反复启动 FFmpeg
        val runs = ffmpeg.runs().size
        delay(1.seconds)
        assertEquals(runs, ffmpeg.runs().size)
        assertFailsWith<TranscodeFailedException> { read(1) }
    }

    @Test
    fun `a segment that never arrives times out`() = runSessionTest(
        segmentInterval = 5.seconds,
        segmentTimeout = 300.milliseconds,
    ) {
        assertFailsWith<TranscodeFailedException> { read(0) }
    }

    @Test
    fun `the subtitles are written for the run`() = runSessionTest(
        initialDanmaku = danmaku(1_000L to "第一条", 41_000L to "第二条"),
    ) {
        read(0)
        val subtitle = ffmpeg.runs().first().subtitle
        assertTrue("PlayResX: 1280" in subtitle)
        assertTrue("第一条" in subtitle)
        assertTrue("0:00:01.00" in subtitle)
    }

    @Test
    fun `the subtitles of a run starting later are shifted to its start`() = runSessionTest(
        declaredSegments = 100,
        initialDanmaku = danmaku(1_000L to "第一条", 41_000L to "第二条"),
    ) {
        read(10) // 从 40 秒开始
        val subtitle = ffmpeg.runs().last().subtitle
        assertFalse("第一条" in subtitle)
        assertTrue(subtitle.lines().any { it.startsWith("Dialogue: 0,0:00:01.00,") && it.endsWith("第二条") }, subtitle)
    }

    @Test
    fun `new danmaku replace the transcoded segments`() = runSessionTest(
        declaredSegments = 100,
        initialDanmaku = danmaku(1_000L to "旧弹幕"),
    ) {
        assertEquals("run=1;segment=0", read(0))
        assertEquals("run=1;segment=1", read(1))
        danmakuUpdates.emit(danmaku(1_000L to "新弹幕"))
        awaitCondition("ffmpeg should be restarted with the new danmaku") {
            ffmpeg.runs().lastOrNull()?.subtitle?.contains("新弹幕") == true
        }
        // 已经转码过的分片也作废了
        val again = read(0)
        assertNotNull(again)
        assertFalse(again.startsWith("run=1;"), again)
        val run = ffmpeg.runs().first { it.number == again.substringAfter("run=").substringBefore(';').toInt() }
        assertTrue("新弹幕" in run.subtitle)
    }

    @Test
    fun `the same danmaku do not restart anything`() = runSessionTest(
        initialDanmaku = danmaku(1_000L to "弹幕"),
    ) {
        read(0)
        danmakuUpdates.emit(danmaku(1_000L to "弹幕"))
        delay(1500.milliseconds)
        assertEquals("run=1;segment=1", read(1))
        assertEquals(1, ffmpeg.runs().size)
    }

    @Test
    fun `danmaku that are loading again keep the current ones on screen`() = runSessionTest(
        initialDanmaku = danmaku(1_000L to "弹幕"),
    ) {
        read(0)
        danmakuUpdates.emit(null)
        delay(1500.milliseconds)
        assertEquals("run=1;segment=1", read(1))
        assertEquals(1, ffmpeg.runs().size)
    }

    @Test
    fun `danmaku replaced before they settle are never drawn`() = runSessionTest(
        initialDanmaku = danmaku(1_000L to "弹幕"),
    ) {
        read(0)
        // 换到下一集的那一刻, 流里先来了一份过时的弹幕, 紧接着变成加载中
        danmakuUpdates.emit(danmaku(1_000L to "过时的弹幕"))
        delay(200.milliseconds)
        danmakuUpdates.emit(null)
        delay(1500.milliseconds)
        assertEquals("run=1;segment=1", read(1))
        assertTrue(ffmpeg.runs().none { "过时的弹幕" in it.subtitle })
    }

    @Test
    fun `ffmpeg is given up while others wait for it`() = runSessionTest(
        declaredSegments = 100,
        segmentInterval = 50.milliseconds,
    ) {
        assertEquals("run=1;segment=0", read(0))
        ffmpeg.pendingExecutions.value = 1
        awaitCondition("the run should be stopped") { ffmpeg.runs().single().cancelled }
        // 别人还在等的时候不主动重新开始
        delay(1.seconds)
        assertEquals(1, ffmpeg.runs().size)

        ffmpeg.pendingExecutions.value = 0
        awaitCondition("transcoding should resume") { ffmpeg.runs().size == 2 }
        // 从上次确认完整的分片之后继续, 而不是从头
        assertTrue(ffmpeg.runs()[1].startSegment > 0)
    }

    @Test
    fun `a request restarts transcoding after ffmpeg was given up`() = runSessionTest(declaredSegments = 100) {
        assertEquals("run=1;segment=0", read(0))
        ffmpeg.pendingExecutions.value = 1
        awaitCondition("the run should be stopped") { ffmpeg.runs().first().cancelled }
        ffmpeg.pendingExecutions.value = 0
        assertEquals("segment=50", read(50)?.substringAfter(';'))
    }

    @Test
    fun `ffmpeg stops when it is far ahead of the device`() = runSessionTest(
        declaredSegments = 400,
        segmentInterval = 2.milliseconds,
    ) {
        assertEquals("run=1;segment=0", read(0))
        awaitCondition("the run should stop by itself") { ffmpeg.runs().single().cancelled }
        // 领先 75 个分片后停下; 那之前的分片都可以直接取用
        assertEquals("run=1;segment=70", read(70))
        // 设备接近没转码的地方时恢复
        awaitCondition("transcoding should resume") { ffmpeg.runs().size == 2 }
        assertTrue(ffmpeg.runs()[1].startSegment in 71..80, "resumed at ${ffmpeg.runs()[1].startSegment}")
    }

    @Test
    fun `segments far behind the device are deleted`() = runSessionTest(
        declaredSegments = 100,
        segmentInterval = 2.milliseconds,
    ) {
        for (index in 0..30) assertEquals("run=1;segment=$index", read(index))
        // 第 0 个分片在 15 个分片之前, 已经删掉, 要重新转码
        val first = read(0)
        assertNotNull(first)
        assertFalse(first.startsWith("run=1;"), first)
    }

    @Test
    fun `an older request does not pull ffmpeg back`() = runSessionTest(
        declaredSegments = 100,
        segmentInterval = 100.milliseconds,
    ) {
        assertEquals("run=1;segment=0", read(0))
        coroutineScope {
            val old = async { runCatching { read(30) } }
            awaitCondition("ffmpeg should move to segment 30") { ffmpeg.runs().lastOrNull()?.startSegment == 30 }
            // 设备又跳到了 70; 30 的请求还没断开, 不应该再把 FFmpeg 拉回去
            assertEquals("segment=70", read(70)?.substringAfter(';'))
            delay(500.milliseconds)
            assertEquals(listOf(0, 30, 70), ffmpeg.runs().map { it.startSegment })
            old.cancel()
        }
    }

    @Test
    fun `closing stops ffmpeg and deletes the directory`() = runSessionTest(
        declaredSegments = 100,
        segmentInterval = 50.milliseconds,
    ) {
        assertEquals("run=1;segment=0", read(0))
        session.close()
        awaitCondition("ffmpeg should be stopped") { ffmpeg.runs().all { it.cancelled } }
        awaitCondition("the directory should be deleted") { !directory.exists() }
    }
}
