/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.transcode

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MediaProbeTest {
    @Test
    fun `reads duration size and frame rate of a matroska file`() {
        val media = FFmpegProbeParser.parse(
            """
            Input #0, matroska,webm, from 'http://127.0.0.1:1234/token/video.mkv':
              Metadata:
                ENCODER         : Lavf62.3.100
              Duration: 00:23:40.05, start: 0.000000, bitrate: 4133 kb/s
              Stream #0:0: Video: hevc (Main 10), yuv420p10le(tv, bt709), 1920x1080 [SAR 1:1 DAR 16:9], 23.98 fps, 23.98 tbr, 1k tbn (default)
              Stream #0:1(jpn): Audio: aac (LC), 48000 Hz, stereo, fltp (default)
              Stream #0:2(chi): Subtitle: ass (ssa)
            At least one output file must be specified
            """.trimIndent().lines(),
        )
        assertNotNull(media)
        assertEquals(23 * 60_000L + 40_050, media.durationMillis)
        assertEquals("hevc", media.videoCodec)
        assertEquals(1920, media.width)
        assertEquals(1080, media.height)
        assertEquals(1.0, media.sampleAspectRatio)
        assertEquals(FrameRate(24000, 1001), media.frameRate)
        assertTrue(media.hasAudio)
        assertEquals(0.0, media.videoStartSeconds)
    }

    @Test
    fun `reads when the first video frame starts`() {
        // 实际的输出: 音频带一个前导帧, 比画面早 21 毫秒开始, 整个媒体的零点在音频的开头
        val media = FFmpegProbeParser.parse(
            """
            Input #0, matroska,webm, from 'http://127.0.0.1:1234/token/video.mkv':
              Duration: 00:03:00.02, start: -0.021000, bitrate: 4133 kb/s
              Stream #0:0: Video: h264 (High), yuv420p(progressive), 1920x1080, SAR 1:1 DAR 16:9, 23.98 fps, 23.98 tbr, 1k tbn
              Stream #0:1: Audio: aac (LC), 48000 Hz, mono, fltp, start -0.021000
            Stream mapping:
              Stream #0:0 -> #0:0 (copy)
            Output #0, null, to 'pipe:':
              Stream #0:0: Video: h264 (High), yuv420p(progressive), 1920x1080 [SAR 1:1 DAR 16:9], q=2-31, 23.98 fps, 23.98 tbr, 1k tbn
            [vist#0:0/h264 @ 0x7c4c04600] demuxer -> ist_index:0:0 type:video pkt_pts:0 pkt_pts_time:0 pkt_dts:0 pkt_dts_time:0 duration:41 duration_time:0.041
            [vist#0:0/h264 @ 0x7c4c04600] demuxer+ffmpeg -> ist_index:0:0 type:video pkt_pts:21 pkt_pts_time:0.021 pkt_dts:21 pkt_dts_time:0.021 duration:41 duration_time:0.041 off:21000 off_time:0.021
            [vist#0:0/h264 @ 0x7c4c04600] demuxer+ffmpeg -> ist_index:0:0 type:video pkt_pts:63 pkt_pts_time:0.063 pkt_dts:63 pkt_dts_time:0.063 duration:41 duration_time:0.041 off:21000 off_time:0.021
            """.trimIndent().lines(),
        )
        assertNotNull(media)
        assertEquals(0.021, media.videoStartSeconds)
        assertEquals(1920, media.width)
    }

    @Test
    fun `the first video frame starts at zero when its time is unknown`() {
        val media = FFmpegProbeParser.parse(
            """
              Duration: 00:03:00.02, start: 0.000000, bitrate: 4133 kb/s
              Stream #0:0: Video: h264 (High), yuv420p(progressive), 1920x1080, 25 fps, 25 tbr, 1k tbn
            [vist#0:0/h264 @ 0x1] demuxer+ffmpeg -> ist_index:0:0 type:video pkt_pts:NOPTS pkt_pts_time:NOPTS pkt_dts:NOPTS pkt_dts_time:NOPTS duration:40 duration_time:0.04 off:0 off_time:0
            """.trimIndent().lines(),
        )
        assertNotNull(media)
        assertEquals(0.0, media.videoStartSeconds)
    }

    @Test
    fun `the codec tag of an mp4 or ts stream is not mistaken for the size`() {
        val media = FFmpegProbeParser.parse(
            listOf(
                "Input #0, hls, from 'http://127.0.0.1:1234/index.m3u8':",
                "  Duration: 00:01:00.00, start: 1.400000, bitrate: 0 kb/s",
                "  Program 0",
                "  Stream #0:0: Video: h264 (High) ([27][0][0][0] / 0x001B), yuv420p(tv, bt709), 1280x720 [SAR 1:1 DAR 16:9], 25 fps, 25 tbr, 90k tbn",
                "  Stream #0:1: Audio: aac (LC) ([15][0][0][0] / 0x000F), 44100 Hz, stereo, fltp",
            ),
        )
        assertNotNull(media)
        assertEquals(1280, media.width)
        assertEquals(720, media.height)
        assertEquals(FrameRate(25, 1), media.frameRate)
        assertEquals(60_000, media.durationMillis)
    }

    @Test
    fun `cover art is not the video`() {
        val media = FFmpegProbeParser.parse(
            listOf(
                "  Duration: 00:10:00.00, start: 0.000000, bitrate: 900 kb/s",
                "  Stream #0:0: Video: mjpeg (Baseline), yuvj420p(pc), 600x600, 90k tbr, 90k tbn (attached pic)",
                "  Stream #0:1(und): Video: h264 (High) (avc1 / 0x31637661), yuv420p(progressive), 720x480 [SAR 32:27 DAR 16:9], 800 kb/s, 29.97 fps, 29.97 tbr, 30k tbn (default)",
            ),
        )
        assertNotNull(media)
        assertEquals(720, media.width)
        assertEquals(480, media.height)
        assertEquals(32.0 / 27.0, media.sampleAspectRatio, 1e-9)
        assertEquals(FrameRate(30000, 1001), media.frameRate)
        assertFalse(media.hasAudio)
    }

    @Test
    fun `a live stream or an audio file cannot be transcoded`() {
        assertNull(
            FFmpegProbeParser.parse(
                listOf(
                    "  Duration: N/A, start: 0.000000, bitrate: N/A",
                    "  Stream #0:0: Video: h264 (High), yuv420p, 1920x1080, 25 fps, 25 tbr, 90k tbn",
                ),
            ),
        )
        assertNull(
            FFmpegProbeParser.parse(
                listOf(
                    "  Duration: 00:03:00.00, start: 0.000000, bitrate: 128 kb/s",
                    "  Stream #0:0: Audio: mp3, 44100 Hz, stereo, fltp, 128 kb/s",
                ),
            ),
        )
        assertNull(FFmpegProbeParser.parse(listOf("http://127.0.0.1:1/x: Connection refused")))
    }

    @Test
    fun `frame rates snap to the exact standard rate`() {
        assertEquals(FrameRate(24000, 1001), FrameRate.of(23.98))
        assertEquals(FrameRate(24, 1), FrameRate.of(24.0))
        assertEquals(FrameRate(30000, 1001), FrameRate.of(29.97))
        assertEquals(FrameRate(60000, 1001), FrameRate.of(59.94))
        assertEquals(FrameRate(15000, 1000), FrameRate.of(15.0))
        assertEquals("24000/1001", FrameRate(24000, 1001).toString())
        assertEquals("25", FrameRate(25, 1).toString())
    }

    @Test
    fun `segments are a whole number of frames`() {
        val timeline = SegmentTimeline(durationMillis = 180_021, FrameRate(24000, 1001))
        assertEquals(96, timeline.segmentFrames)
        assertEquals(4.004, timeline.segmentSeconds, 1e-9)
        // 180.021 / 4.004 = 44.96: 44 个完整分片加一个 3.845 秒的
        assertEquals(45, timeline.count)
        assertEquals(40.04, timeline.startSeconds(10), 1e-9)
        assertEquals(4.004, timeline.durationSecondsOf(0), 1e-9)
        assertEquals(180.021 - 44 * 4.004, timeline.durationSecondsOf(44), 1e-9)
    }

    @Test
    fun `a tiny remainder does not get its own segment`() {
        // 40.2 秒: 结尾的 0.2 秒可能根本没有视频帧
        assertEquals(10, SegmentTimeline(40_200, FrameRate(25, 1)).count)
        assertEquals(11, SegmentTimeline(41_000, FrameRate(25, 1)).count)
        assertEquals(1, SegmentTimeline(300, FrameRate(25, 1)).count)
    }

    @Test
    fun `a position maps to the segment containing it`() {
        val timeline = SegmentTimeline(60_000, FrameRate(25, 1))
        assertEquals(0, timeline.indexAt(0))
        assertEquals(0, timeline.indexAt(3_999))
        assertEquals(1, timeline.indexAt(4_000))
        assertEquals(14, timeline.indexAt(600_000))
    }

    @Test
    fun `the playlist lists every segment and is marked complete`() {
        val playlist = SegmentTimeline(10_000, FrameRate(25, 1)).playlist { "$it.ts" }
        assertEquals(
            """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-TARGETDURATION:4
            #EXT-X-MEDIA-SEQUENCE:0
            #EXT-X-PLAYLIST-TYPE:VOD
            #EXTINF:4.000,
            0.ts
            #EXTINF:4.000,
            1.ts
            #EXTINF:2.000,
            2.ts
            #EXT-X-ENDLIST

            """.trimIndent(),
            playlist,
        )
    }

    @Test
    fun `the target duration covers a segment slightly longer than four seconds`() {
        val playlist = SegmentTimeline(60_000, FrameRate(24000, 1001)).playlist { "$it.ts" }
        assertTrue("#EXT-X-TARGETDURATION:5" in playlist)
        assertTrue("#EXTINF:4.004," in playlist)
    }
}
