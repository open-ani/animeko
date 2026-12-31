/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.transcode

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * 帧率, 以分数表示. 分片的边界要落在整帧上, 浮点数表示不了 23.976 这样的帧率.
 */
internal data class FrameRate(val numerator: Int, val denominator: Int) {
    val value: Double get() = numerator.toDouble() / denominator

    /** FFmpeg 的 `-r` 参数. */
    override fun toString(): String = if (denominator == 1) "$numerator" else "$numerator/$denominator"

    companion object {
        private val STANDARD = listOf(
            FrameRate(24000, 1001), FrameRate(24, 1), FrameRate(25, 1),
            FrameRate(30000, 1001), FrameRate(30, 1), FrameRate(50, 1),
            FrameRate(60000, 1001), FrameRate(60, 1),
        )

        /**
         * FFmpeg 报告的帧率只有两位小数 (23.98). 贴近常见帧率时取那个帧率的准确值.
         */
        fun of(fps: Double): FrameRate {
            STANDARD.minBy { abs(it.value - fps) }.let { nearest ->
                if (abs(nearest.value - fps) / fps < 0.005) return nearest
            }
            return FrameRate((fps * 1000).roundToInt().coerceAtLeast(1000), 1000)
        }
    }
}

/**
 * 转码前需要知道的媒体信息.
 *
 * @param width 视频帧的宽度, 像素.
 * @param sampleAspectRatio 像素的宽高比. 不为 1 时画面要按它拉伸才是正确的比例.
 * @param videoStartSeconds 第一帧画面的时间, 以媒体里最早的那一路流的开头为零点, 也就是 FFmpeg `-ss` 所用的时间.
 * 音频常常比画面早一点开始 (AAC 的前导帧), 这时它不为 0.
 */
internal data class ProbedMedia(
    val durationMillis: Long,
    val videoCodec: String,
    val width: Int,
    val height: Int,
    val sampleAspectRatio: Double,
    val frameRate: FrameRate,
    val hasAudio: Boolean,
    val videoStartSeconds: Double,
)

/**
 * 从 FFmpeg 的输出里读出 [ProbedMedia]. 发行的 FFmpeg 不带 ffprobe, 这是不解码就能得到这些信息的途径:
 * 打开输入时它打印各路流的信息, 加上 `-debug_ts` 后还打印读到的每个包的时间戳. 命令见 [BurnInCommands.probe].
 */
internal object FFmpegProbeParser {
    private val DURATION = Regex("""Duration: (\d+):(\d\d):(\d\d)\.(\d+)""")

    // 附带的封面图也是一路视频, FFmpeg 把它标为 attached pic
    private val VIDEO_STREAM = Regex("""Stream #\d+:\d+.*?: Video: (\w+)""")
    private val SIZE = Regex(""", (\d{2,5})x(\d{2,5})(?=[ ,\[]|$)""")
    private val SAMPLE_ASPECT_RATIO = Regex("""\[SAR (\d+):(\d+) """)
    private val FRAME_RATE = Regex("""([\d.]+) fps""")
    private val TIME_BASE_RATE = Regex("""([\d.]+) tbr""")
    private val AUDIO_STREAM = Regex("""Stream #\d+:\d+.*?: Audio: """)

    // `-debug_ts` 打印的包: 时间戳已经换算到以媒体开头为零点
    private val VIDEO_PACKET = Regex("""demuxer\+ffmpeg -> .*?type:video """)
    private val PACKET_PTS = Regex("""pkt_pts_time:(-?[\d.]+)""")
    private val PACKET_DTS = Regex("""pkt_dts_time:(-?[\d.]+)""")

    /**
     * @return 没有视频, 或者时长未知 (直播) 时为 `null`.
     */
    fun parse(lines: List<String>): ProbedMedia? {
        val duration = lines.firstNotNullOfOrNull { DURATION.find(it) } ?: return null
        val (hours, minutes, seconds, fraction) = duration.destructured
        val durationMillis = hours.toLong() * 3600_000 + minutes.toLong() * 60_000 + seconds.toLong() * 1000 +
                ("0.$fraction".toDouble() * 1000).roundToLong()
        if (durationMillis <= 0) return null

        val videoLine = lines.firstOrNull { VIDEO_STREAM.containsMatchIn(it) && "(attached pic)" !in it }
            ?: return null
        val size = SIZE.find(videoLine) ?: return null
        val sar = SAMPLE_ASPECT_RATIO.find(videoLine)?.let { match ->
            val (numerator, denominator) = match.destructured
            if (denominator.toInt() == 0 || numerator.toInt() == 0) 1.0 else numerator.toDouble() / denominator.toDouble()
        } ?: 1.0
        val fps = (FRAME_RATE.find(videoLine) ?: TIME_BASE_RATE.find(videoLine))
            ?.groupValues?.get(1)?.toDoubleOrNull()
            ?.takeIf { it in 1.0..240.0 }
            ?: return null
        return ProbedMedia(
            durationMillis = durationMillis,
            videoCodec = VIDEO_STREAM.find(videoLine)!!.groupValues[1],
            width = size.groupValues[1].toInt(),
            height = size.groupValues[2].toInt(),
            sampleAspectRatio = sar,
            frameRate = FrameRate.of(fps),
            hasAudio = lines.any { AUDIO_STREAM.containsMatchIn(it) },
            videoStartSeconds = lines.firstOrNull { VIDEO_PACKET.containsMatchIn(it) }
                ?.let { packet -> (PACKET_PTS.find(packet) ?: PACKET_DTS.find(packet))?.groupValues?.get(1)?.toDoubleOrNull() }
                ?.coerceAtLeast(0.0)
                ?: 0.0,
        )
    }
}

/**
 * 输出的 HLS 时间轴: 每个分片恰好 [segmentFrames] 帧.
 *
 * 分片由 FFmpeg 按需转码, 一次转码可以从任何一个分片开始. 各次转码产生的分片要能接在一起播放,
 * 所以边界必须与从哪里开始转码无关: 输出固定帧率, 边界取整帧.
 */
internal class SegmentTimeline(durationMillis: Long, val frameRate: FrameRate) {
    val segmentFrames: Int = (TARGET_SEGMENT_SECONDS * frameRate.value).roundToInt().coerceAtLeast(1)
    val segmentSeconds: Double = segmentFrames / frameRate.value
    val durationSeconds: Double = durationMillis / 1000.0

    /**
     * 分片数. 结尾不足 [MIN_LAST_SEGMENT_SECONDS] 的零头不单独成片: 容器报告的时长常比视频流略长,
     * 那样的分片 FFmpeg 可能根本产生不出来.
     */
    val count: Int = run {
        val full = (durationSeconds / segmentSeconds).toInt()
        val remainder = durationSeconds - full * segmentSeconds
        (if (remainder >= MIN_LAST_SEGMENT_SECONDS) full + 1 else full).coerceAtLeast(1)
    }

    fun startSeconds(index: Int): Double = index * segmentSeconds

    /** 第 [index] 个分片在播放列表里声明的时长. */
    fun durationSecondsOf(index: Int): Double =
        if (index < count - 1) segmentSeconds
        else (durationSeconds - startSeconds(index)).coerceIn(MIN_LAST_SEGMENT_SECONDS, segmentSeconds)

    /** 播放位置所在的分片. */
    fun indexAt(positionMillis: Long): Int =
        (positionMillis / 1000.0 / segmentSeconds).toInt().coerceIn(0, count - 1)

    /**
     * 整集的播放列表. 所有分片一开始就列出, 设备因此知道总时长并可以任意跳转.
     */
    fun playlist(segmentName: (Int) -> String): String = buildString {
        append("#EXTM3U\n")
        append("#EXT-X-VERSION:3\n")
        append("#EXT-X-TARGETDURATION:").append(ceil(segmentSeconds).toInt()).append('\n')
        append("#EXT-X-MEDIA-SEQUENCE:0\n")
        append("#EXT-X-PLAYLIST-TYPE:VOD\n")
        for (index in 0 until count) {
            append("#EXTINF:").append(formatSeconds(durationSecondsOf(index))).append(",\n")
            append(segmentName(index)).append('\n')
        }
        append("#EXT-X-ENDLIST\n")
    }

    companion object {
        const val TARGET_SEGMENT_SECONDS = 4.0
        const val MIN_LAST_SEGMENT_SECONDS = 0.5

        /** 保留三位小数, 不用科学计数法. */
        fun formatSeconds(seconds: Double): String {
            val millis = (seconds * 1000).roundToLong()
            return "${millis / 1000}.${(millis % 1000).toString().padStart(3, '0')}"
        }
    }
}
