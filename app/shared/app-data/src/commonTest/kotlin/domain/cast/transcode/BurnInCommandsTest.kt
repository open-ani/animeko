/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.transcode

import me.him188.ani.utils.platform.Arch
import me.him188.ani.utils.platform.Platform
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BurnInCommandsTest {
    private val media = ProbedMedia(
        durationMillis = 180_021, videoCodec = "h264", width = 1920, height = 1080, sampleAspectRatio = 1.0,
        frameRate = FrameRate(24000, 1001), hasAudio = true, videoStartSeconds = 0.0,
    )
    private val timeline = SegmentTimeline(media.durationMillis, media.frameRate)
    private val encoder = H264Encoder("h264_videotoolbox", options = listOf("-allow_sw", "1"))

    private fun transcode(
        startSegment: Int = 0,
        input: TranscodeInput = TranscodeInput("http://127.0.0.1:1/t/video.mkv", isHls = false),
        output: TranscodeOutput = TranscodeOutput.of(media, 1080, this.encoder),
        encoder: H264Encoder = this.encoder,
        font: SubtitleFont = SubtitleFont("PingFang SC"),
        hasAudio: Boolean = true,
        videoStartSeconds: Double = media.videoStartSeconds,
    ) = BurnInCommands.transcode(
        input, timeline, output, encoder, font, startSegment,
        subtitleFile = "/tmp/run/danmaku.ass", outputDirectory = "/tmp/run", hasAudio = hasAudio,
        videoStartSeconds = videoStartSeconds,
    )

    private fun List<String>.valueOf(option: String): String = this[indexOf(option) + 1]

    @Test
    fun `transcoding from the start does not seek`() {
        val args = transcode()
        assertFalse("-ss" in args)
        assertEquals("0", args.valueOf("-start_number"))
        assertEquals("10.000000", args.valueOf("-output_ts_offset"))
        assertEquals("subtitles=filename=/tmp/run/danmaku.ass,format=yuv420p", args.valueOf("-vf"))
        assertEquals("/tmp/run/seg%06d.ts", args.valueOf("-hls_segment_filename"))
    }

    @Test
    fun `transcoding is paced slightly faster than playback after an unthrottled start`() {
        val args = transcode()
        assertEquals("1.1", args.valueOf("-readrate"))
        assertEquals("60", args.valueOf("-readrate_initial_burst"))
        // FFmpeg 8.0 里开头的那一段按追赶的速度读, 默认只比 readrate 快 5%
        assertEquals("100", args.valueOf("-readrate_catchup"))
        assertTrue(args.indexOf("-readrate_catchup") < args.indexOf("-i"), "pacing options belong to the input")
    }

    @Test
    fun `transcoding from a later segment seeks there and keeps the timeline`() {
        val args = transcode(startSegment = 10)
        // 第 10 个分片从 40.04 秒开始; 往前让 2 毫秒
        assertEquals("40.038000", args.valueOf("-ss"))
        assertTrue(args.indexOf("-ss") < args.indexOf("-i"), "-ss must be an input option")
        assertEquals("10", args.valueOf("-start_number"))
        assertEquals("50.040000", args.valueOf("-output_ts_offset"))
    }

    @Test
    fun `the first packets of a run are marked as a discontinuity`() {
        assertEquals("mpegts_flags=+initial_discontinuity", transcode().valueOf("-hls_segment_options"))
    }

    @Test
    fun `seeking is relative to the first video frame`() {
        // 音频比画面早 21 毫秒开始: 画面的第 0 帧在 FFmpeg 的时间轴上是 0.021 秒
        assertEquals("0.019000", transcode(videoStartSeconds = 0.021).valueOf("-ss"))
        assertEquals("40.059000", transcode(startSegment = 10, videoStartSeconds = 0.021).valueOf("-ss"))
        // 输出的时间轴不受影响
        assertEquals("50.040000", transcode(startSegment = 10, videoStartSeconds = 0.021).valueOf("-output_ts_offset"))
    }

    @Test
    fun `probing reads the first video packet without decoding`() {
        val args = BurnInCommands.probe(TranscodeInput("http://127.0.0.1:1/a.mkv", false))
        assertTrue("-debug_ts" in args)
        assertEquals("http://127.0.0.1:1/a.mkv", args.valueOf("-i"))
        assertEquals("0:V:0", args.valueOf("-map"))
        assertEquals("copy", args.valueOf("-c"))
        assertEquals("1", args.valueOf("-frames:v"))
        assertEquals(listOf("-f", "null", "-"), args.takeLast(3))
    }

    @Test
    fun `segments are cut at a fixed number of frames`() {
        val args = transcode()
        assertEquals("cfr", args.valueOf("-fps_mode"))
        assertEquals("24000/1001", args.valueOf("-r"))
        assertEquals("96", args.valueOf("-g"))
        assertEquals("expr:gte(n,n_forced*96)", args.valueOf("-force_key_frames"))
        // 比一个分片短半帧
        assertEquals("3.983146", args.valueOf("-hls_time"))
    }

    @Test
    fun `a larger source is scaled down before the subtitles are drawn`() {
        val uhd = media.copy(width = 3840, height = 2160)
        val output = TranscodeOutput.of(uhd, 1080, encoder)
        assertEquals(1920, output.width)
        assertEquals(1080, output.height)
        assertEquals(
            "scale=1920:1080,subtitles=filename=/tmp/run/danmaku.ass,format=yuv420p",
            transcode(output = output).valueOf("-vf"),
        )
    }

    @Test
    fun `non-square pixels are stretched to square ones`() {
        val dvd = media.copy(width = 720, height = 480, sampleAspectRatio = 32.0 / 27.0)
        val output = TranscodeOutput.of(dvd, 1080, encoder)
        assertEquals(854, output.width)
        assertEquals(480, output.height)
        assertTrue(output.scale)
    }

    @Test
    fun `a source that already fits is not scaled`() {
        val output = TranscodeOutput.of(media, 1080, encoder)
        assertFalse(output.scale)
        // 1920 * 1080 * 23.976 * 0.16
        assertEquals(7_954_669, output.videoBitrate)
        assertEquals(1_500_000, TranscodeOutput.of(media.copy(width = 320, height = 240), 1080, encoder).videoBitrate)
    }

    @Test
    fun `hls input options are only given for hls`() {
        assertFalse("-allowed_extensions" in transcode())
        val args = transcode(input = TranscodeInput("http://127.0.0.1:1/index.m3u8", isHls = true))
        assertTrue(args.indexOf("-allowed_extensions") < args.indexOf("-i"))
        assertTrue("-allowed_extensions" in BurnInCommands.probe(TranscodeInput("http://127.0.0.1:1/a.m3u8", true)))
    }

    @Test
    fun `a silent video maps no audio`() {
        val args = transcode(hasAudio = false)
        assertFalse("-c:a" in args)
        assertEquals(1, args.count { it == "-map" })
    }

    @Test
    fun `the fallback font and the encoder filters are part of the filter chain`() {
        val vaapi = H264Encoder.candidatesFor(Platform.Linux(Arch.X86_64)).first { it.name == "h264_vaapi" }
        val args = transcode(encoder = vaapi, font = SubtitleFont("Noto Sans CJK SC", "/usr/share/fonts/a.ttc"))
        assertEquals(
            "subtitles=filename=/tmp/run/danmaku.ass:default_font=/usr/share/fonts/a.ttc,format=nv12,hwupload",
            args.valueOf("-vf"),
        )
        assertTrue(args.indexOf("-vaapi_device") < args.indexOf("-i"))
    }

    @Test
    fun `paths are escaped for both levels of the filter graph parser`() {
        assertEquals("/plain/path.ass", BurnInCommands.escapeFilterValue("/plain/path.ass"))
        // Windows 的盘符: 反斜杠换成正斜杠, 冒号在参数一级转义, 转义用的反斜杠在滤镜图一级再转义
        assertEquals("C\\\\:/Users/a b/d.ass", BurnInCommands.escapeFilterValue("C:\\Users\\a b\\d.ass"))
        assertEquals("/a\\,b\\[1\\]/it\\\\\\'s.ass", BurnInCommands.escapeFilterValue("/a,b[1]/it's.ass"))
    }

    @Test
    fun `an encoder limited to whole second key frames gets an integer frame rate`() {
        val mediaCodec = H264Encoder.candidatesFor(Platform.Android(Arch.ARMV8A)).single()
        val output = TranscodeOutput.of(media, 1080, mediaCodec)
        assertEquals(FrameRate(24, 1), output.frameRate)
        assertEquals(FrameRate(24000, 1001), TranscodeOutput.of(media, 1080, encoder).frameRate)

        // 一个分片恰好四秒, 关键帧的间隔是整数秒
        val timeline = SegmentTimeline(media.durationMillis, output.frameRate)
        assertEquals(96, timeline.segmentFrames)
        assertEquals(4.0, timeline.segmentSeconds)
        val args = BurnInCommands.transcode(
            TranscodeInput("http://127.0.0.1:1/t/video.mkv", isHls = false), timeline, output, mediaCodec,
            SubtitleFont("Noto Sans CJK SC", "/system/fonts/NotoSansCJK-Regular.ttc"), startSegment = 3,
            subtitleFile = "/tmp/run/danmaku.ass", outputDirectory = "/tmp/run", hasAudio = true,
            videoStartSeconds = 0.0,
        )
        assertEquals("24", args.valueOf("-r"))
        assertEquals("96", args.valueOf("-g"))
        assertEquals("11.998000", args.valueOf("-ss"))
        assertTrue(args.valueOf("-vf").endsWith(",format=nv12"), args.valueOf("-vf"))
    }

    @Test
    fun `the capability check encodes one second segments the way transcoding does`() {
        val args = BurnInCommands.capabilityCheck(
            encoder, SubtitleFont("PingFang SC"), subtitleFile = "/tmp/check/check.ass", outputDirectory = "/tmp/check/out",
        )
        assertEquals("lavfi", args.valueOf("-f"))
        assertEquals("subtitles=filename=/tmp/check/check.ass,format=yuv420p", args.valueOf("-vf"))
        assertEquals("h264_videotoolbox", args.valueOf("-c:v"))
        assertTrue("-allow_sw" in args)
        assertEquals("24", args.valueOf("-g"))
        assertEquals("expr:gte(n,n_forced*24)", args.valueOf("-force_key_frames"))
        assertEquals("/tmp/check/out/check.m3u8", args.last())
    }

    @Test
    fun `the capability check passes only when every segment is one second long`() {
        fun playlist(vararg durations: String) = buildString {
            appendLine("#EXTM3U")
            appendLine("#EXT-X-TARGETDURATION:1")
            durations.forEachIndexed { index, duration ->
                appendLine("#EXTINF:$duration,")
                appendLine("check$index.ts")
            }
            appendLine("#EXT-X-ENDLIST")
        }
        assertTrue(BurnInCommands.isCapabilityCheckPassed(playlist("1.000000", "1.000000", "1.000000")))
        // 关键帧没有落在要求的位置: 分片有长有短, 或者干脆只有一个
        assertFalse(BurnInCommands.isCapabilityCheckPassed(playlist("1.500000", "1.000000", "0.500000")))
        assertFalse(BurnInCommands.isCapabilityCheckPassed(playlist("2.000000", "1.000000")))
        assertFalse(BurnInCommands.isCapabilityCheckPassed(playlist("3.000000")))
        assertFalse(BurnInCommands.isCapabilityCheckPassed(""))
    }

    @Test
    fun `every platform has an encoder to try`() {
        assertEquals(listOf("h264_mediacodec"), H264Encoder.candidatesFor(Platform.Android(Arch.ARMV8A)).map { it.name })
        assertEquals(listOf("h264_videotoolbox"), H264Encoder.candidatesFor(Platform.Ios).map { it.name })
        assertEquals(listOf("h264_videotoolbox"), H264Encoder.candidatesFor(Platform.MacOS(Arch.AARCH64)).map { it.name })
        assertEquals(listOf("h264_mf"), H264Encoder.candidatesFor(Platform.Windows(Arch.X86_64)).map { it.name })
    }
}
