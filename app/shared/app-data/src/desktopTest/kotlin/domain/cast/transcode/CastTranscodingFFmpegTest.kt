/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.transcode

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.io.files.Path
import me.him188.ani.app.domain.cast.CastMediaOptions
import me.him188.ani.app.domain.cast.CastMediaPublisher
import me.him188.ani.app.domain.cast.PublishedCastMedia
import me.him188.ani.app.domain.cast.danmaku.CastDanmaku
import me.him188.ani.app.domain.cast.danmaku.CastDanmakuStyle
import me.him188.ani.app.domain.foundation.DefaultHttpClientProvider
import me.him188.ani.app.domain.media.hls.HlsFixtureOrigin
import me.him188.ani.app.domain.media.hls.PlatformHlsPlaybackPreparer
import me.him188.ani.app.domain.media.hls.TsPacketReader
import me.him188.ani.app.domain.media.hls.httpGet
import me.him188.ani.app.domain.media.player.data.AniSystemFileMediaData
import me.him188.ani.app.domain.settings.NoProxyProvider
import me.him188.ani.danmaku.api.DanmakuContent
import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.DanmakuLocation
import me.him188.ani.danmaku.api.DanmakuServiceId
import me.him188.ani.danmaku.ui.DanmakuConfig
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.openani.mediamp.ffmpeg.FFmpegKit
import org.openani.mediamp.source.MediaData
import org.openani.mediamp.source.MediaExtraFiles
import org.openani.mediamp.source.SystemFileMediaData
import org.openani.mediamp.source.UriMediaData
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * 用应用内置的 FFmpeg 实际转码, 验证 [BurnInCommands] 拼出的命令在它上面的行为: 读出的媒体信息,
 * 各次转码产生的分片能否接在一条时间轴上, 以及停下之后能否接着执行别的命令.
 * [DanmakuBurnInSessionTest] 与 `CastMediaPublisherTest` 里的 FFmpeg 是假的, 这些它们看不到.
 *
 * 源片段也由这个 FFmpeg 生成. 本机没有能用的 H.264 编码器时跳过 (例如没有显卡的 Linux).
 */
class CastTranscodingFFmpegTest {
    private class Fixture(
        val ffmpeg: CastFFmpeg,
        val transcoder: CastTranscoder,
        val encoder: H264Encoder,
        val publisher: CastMediaPublisher,
        val origin: HlsFixtureOrigin,
        val directory: File,
    ) {
        /** 画面比声音晚一帧开始的 30 秒片段, 23.976 帧. */
        val clip = File(directory, "clip.mkv")

        val danmaku = MutableStateFlow(
            CastDanmaku(
                List(60) { index ->
                    DanmakuInfo(
                        "id-$index", DanmakuServiceId.Animeko, "sender",
                        DanmakuContent(index * 500L, 0xFFFFFF, "弹幕 $index", DanmakuLocation.NORMAL),
                    )
                },
                CastDanmakuStyle.from(DanmakuConfig.Default),
            ),
        )

        suspend fun run(vararg args: String) {
            val log = FFmpegLogBuffer()
            val exitCode = ffmpeg.execute(listOf("-hide_banner", "-nostdin", "-y", "-loglevel", "error") + args, log::add)
            assertEquals(0, exitCode, "ffmpeg ${args.joinToString(" ")}: ${log.drain().joinToString(" | ")}")
        }

        suspend fun publish(data: MediaData): PublishedCastMedia =
            publisher.publish(data, localAddress = "127.0.0.1", CastMediaOptions(danmaku = danmaku))

        suspend fun PublishedCastMedia.segment(index: Int): ByteArray = withContext(Dispatchers.IO) {
            val response = httpGet(uri.substringBeforeLast('/') + "/$index.ts")
            assertEquals(200, response.status, "segment $index")
            response.body
        }

        /** 分片里第一帧画面的时间, 90kHz 刻度. */
        fun videoPts(segment: ByteArray): Long = assertNotNull(TsPacketReader.firstPts(segment), "no video in the segment")
    }

    private fun withFixture(block: suspend Fixture.() -> Unit) = runBlocking {
        val ffmpeg = FFmpegKitCastFFmpeg()
        val transcoder = CastTranscoder(ffmpeg)
        // 应用启动时做的事: 让内置的 FFmpeg 找到它的运行库
        val support = runCatching { FFmpegKit.useDefaultRuntimeLibraryDirectory() }.getOrNull()
            ?.let { transcoder.support() }
        assumeTrue(support != null, "This machine cannot draw danmaku into the video")

        val directory = Files.createTempDirectory("cast-transcoding-test").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = DefaultHttpClientProvider(NoProxyProvider, scope)
        val origin = HlsFixtureOrigin()
        try {
            val fixture = Fixture(
                ffmpeg, transcoder, support!!.encoder,
                CastMediaPublisher(provider, PlatformHlsPlaybackPreparer(provider), transcoder),
                origin, directory,
            )
            fixture.run(
                "-f", "lavfi", "-i", "testsrc2=size=640x360:rate=24000/1001",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000",
                "-t", "30", "-c:v", "mpeg4", "-q:v", "6", "-g", "48", "-c:a", "aac", fixture.clip.path,
            )
            withTimeout(120.seconds) { fixture.block() }
        } finally {
            provider.forceReleaseAll()
            scope.cancel()
            origin.close()
            directory.deleteRecursively()
        }
    }

    @Test
    fun `reads the media info of a file`() = withFixture {
        val media = assertNotNull(transcoder.probe(TranscodeInput(clip.path, isHls = false)))

        assertEquals("mpeg4", media.videoCodec)
        assertEquals(640, media.width)
        assertEquals(360, media.height)
        assertEquals(FrameRate(24000, 1001), media.frameRate)
        assertTrue(media.hasAudio)
        assertTrue(media.durationMillis in 29_900L..30_200L, "duration was ${media.durationMillis}")
        // AAC 的前导帧让声音比画面早 21 毫秒开始
        assertTrue(media.videoStartSeconds in 0.015..0.03, "video starts at ${media.videoStartSeconds}")
    }

    @Test
    fun `segments from different runs share one timeline`() = withFixture {
        publish(AniSystemFileMediaData(SystemFileMediaData(Path(clip.path), MediaExtraFiles.EMPTY))).use { media ->
            assertTrue(media.hasDanmaku)
            val playlist = withContext(Dispatchers.IO) { httpGet(media.uri) }.body.decodeToString()
            // 每片 96 帧即 4.004 秒; 30 秒是 7 片再加一截
            assertEquals(8, playlist.lines().count { it.endsWith(".ts") }, playlist)

            val first = videoPts(media.segment(0))
            assertEquals(first + SEGMENT_TICKS, videoPts(media.segment(1)))
            // 往后跳: FFmpeg 从第 5 片重新开始, 时间戳仍然接在原来的时间轴上
            assertEquals(first + 5 * SEGMENT_TICKS, videoPts(media.segment(5)))
            assertEquals(first + 6 * SEGMENT_TICKS, videoPts(media.segment(6)))
            // 最后一片不满 96 帧, 转码到媒体结尾时它才算完整
            assertEquals(first + 7 * SEGMENT_TICKS, videoPts(media.segment(7)))
            // 往回跳到没有转码过的分片
            assertEquals(first + 3 * SEGMENT_TICKS, videoPts(media.segment(3)))
        }
    }

    @Test
    fun `transcodes an hls stream read through the local proxy`() = withFixture {
        // 源站的 HLS 是 H.264 的, 用本机的编码器做一份
        val hls = File(directory, "hls").apply { mkdirs() }
        run(
            *encoder.globalOptions.toTypedArray(),
            "-i", clip.path, "-vf", encoder.filters.joinToString(","),
            "-c:v", encoder.name, *encoder.options.toTypedArray(), "-g", "48", "-c:a", "copy",
            "-f", "hls", "-hls_time", "4", "-hls_list_size", "0",
            "-hls_segment_filename", "${hls.path}/seg%d.ts", "${hls.path}/index.m3u8",
        )
        for (file in hls.listFiles().orEmpty()) origin.extraBodies["/hls/${file.name}"] = file.readBytes()

        publish(UriMediaData(origin.url("/hls/index.m3u8"))).use { media ->
            assertTrue(media.hasDanmaku)
            val first = videoPts(media.segment(0))
            assertEquals(first + 4 * SEGMENT_TICKS, videoPts(media.segment(4)))
        }
    }

    @Test
    fun `ffmpeg is free again once the media is closed`() = withFixture {
        // 够长的片段: 开头不限速的那一段转完之后, 转码按播放的速度进行, 关闭时它还没有结束
        val long = File(directory, "long.mkv")
        run(
            "-f", "lavfi", "-i", "testsrc2=size=320x180:rate=24", "-t", "180",
            "-c:v", "mpeg4", "-q:v", "10", "-g", "48", long.path,
        )
        val media = publish(AniSystemFileMediaData(SystemFileMediaData(Path(long.path), MediaExtraFiles.EMPTY)))
        media.segment(0)

        media.close()

        withTimeout(15.seconds) {
            assertNotNull(transcoder.probe(TranscodeInput(clip.path, isHls = false)))
            ffmpeg.pendingExecutions.first { it == 0 }
        }
    }

    private companion object {
        /** 23.976 帧时一个分片的长度: 96 帧, 90kHz 刻度. */
        const val SEGMENT_TICKS = 96 * 90_000L * 1001 / 24_000
    }
}
