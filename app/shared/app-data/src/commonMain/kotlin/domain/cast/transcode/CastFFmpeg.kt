/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.transcode

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.StateFlow
import me.him188.ani.utils.platform.Platform
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * 投屏转码使用的 FFmpeg.
 *
 * 应用内的 FFmpeg 在进程里运行, 同一时刻只能执行一条命令, 其他调用排队. 转码一集要运行几十分钟,
 * 所以它的调用方要在 [pendingExecutions] 大于 0 时取消自己的命令让别人先执行 (例如缓存完成后的合并), 之后再继续.
 */
internal interface CastFFmpeg {
    /**
     * 执行一条命令并等它结束. 取消调用的协程会让 FFmpeg 尽快停下; 它停下之后调用才以 `CancellationException` 结束.
     *
     * @param onLog FFmpeg 输出的每一行日志.
     * @return FFmpeg 的退出码, 0 表示成功.
     */
    suspend fun execute(args: List<String>, onLog: (String) -> Unit = {}): Int

    /** 正在排队等待的其他调用的数量. */
    val pendingExecutions: StateFlow<Int>
}

/**
 * 收集 FFmpeg 的日志. FFmpeg 在自己的线程上输出日志, [add] 可以从任何线程调用.
 *
 * @param capacity 最多保留的行数, 超出时丢弃最早的.
 */
internal class FFmpegLogBuffer(capacity: Int = 2000) {
    private val lines = Channel<String>(capacity, BufferOverflow.DROP_OLDEST)

    fun add(line: String) {
        lines.trySend(line)
    }

    /** 取走目前收集到的所有行. */
    fun drain(): List<String> = generateSequence { lines.tryReceive().getOrNull() }.toList()
}

/**
 * 一个 H.264 编码器以及使用它所需的参数.
 *
 * @param name FFmpeg 里的编码器名.
 * @param globalOptions 放在命令最前面的参数, 例如硬件设备.
 * @param filters 接在滤镜链末尾的滤镜, 把画面转成编码器接受的格式.
 * @param options 编码器自己的参数.
 * @param wholeSecondKeyFrames 编码器只能每隔整数秒出一个关键帧, 不理会逐帧的要求. 分片要从关键帧开始,
 * 所以用这样的编码器时输出取整数帧率, 一个分片才是整数帧.
 */
internal data class H264Encoder(
    val name: String,
    val globalOptions: List<String> = emptyList(),
    val filters: List<String> = listOf("format=yuv420p"),
    val options: List<String> = emptyList(),
    val wholeSecondKeyFrames: Boolean = false,
) {
    companion object {
        /**
         * [platform] 上可以尝试的编码器, 按优先顺序. 都是系统自带的编码器: 应用内的 FFmpeg 不含软件 H.264 编码器
         * (x264 的许可证与它不兼容). 是否真的可用要实际编码一小段才知道, 见 [BurnInSupport].
         */
        fun candidatesFor(platform: Platform): List<H264Encoder> = when (platform) {
            is Platform.Android -> listOf(
                H264Encoder("h264_mediacodec", filters = listOf("format=nv12"), wholeSecondKeyFrames = true),
            )
            is Platform.Ios, is Platform.MacOS -> listOf(
                // allow_sw: 硬件编码器被占满或不可用 (模拟器) 时由系统的软件编码器接手
                H264Encoder("h264_videotoolbox", options = listOf("-allow_sw", "1", "-profile:v", "high")),
            )

            is Platform.Windows -> listOf(H264Encoder("h264_mf", filters = listOf("format=nv12")))
            is Platform.Linux -> listOf(
                // forced-idr: 没有它, 被要求的关键帧不是 IDR, 分片不能从它开始解码
                H264Encoder("h264_nvenc", options = listOf("-forced-idr", "1")),
                H264Encoder(
                    "h264_vaapi",
                    globalOptions = listOf("-vaapi_device", "/dev/dri/renderD128"),
                    filters = listOf("format=nv12", "hwupload"),
                ),
            )
        }
    }
}

/**
 * 画弹幕用的字体.
 *
 * @param family 写进字幕的字体名. 由 libass 经系统的字体服务查找.
 * @param fallbackFile 找不到 [family] 时使用的字体文件. 没有系统字体服务可用的平台 (Android, Linux) 靠它.
 */
internal data class SubtitleFont(
    val family: String,
    val fallbackFile: String? = null,
)

/**
 * FFmpeg 读取的源. 总是本机回环地址上的转发服务: 数据源要求的请求头、代理设置与 BT 都由应用处理, FFmpeg 只管读.
 *
 * @param isHls 源是 HLS 播放列表.
 */
internal data class TranscodeInput(
    val uri: String,
    val isHls: Boolean,
) {
    /** 放在 `-i` 之前的参数. */
    val options: List<String>
        get() = if (isHls) HLS_OPTIONS else emptyList()

    private companion object {
        /** 经本机代理读 HLS 时, 分片的地址没有 FFmpeg 认识的扩展名. 这些是 HLS 解复用器的参数, 用在别的格式上会报错. */
        val HLS_OPTIONS = listOf(
            "-allowed_extensions", "ALL",
            "-allowed_segment_extensions", "ALL",
            "-extension_picky", "0",
        )
    }
}

/**
 * 输出视频的尺寸、帧率与码率.
 *
 * @param scale 输出的尺寸与源不同.
 */
internal data class TranscodeOutput(
    val width: Int,
    val height: Int,
    val frameRate: FrameRate,
    val videoBitrate: Int,
    val scale: Boolean,
) {
    companion object {
        /**
         * @param maxHeight 输出画面的最大高度. 源更高时等比缩小.
         * @param encoder 决定帧率要不要取整, 见 [H264Encoder.wholeSecondKeyFrames].
         */
        fun of(media: ProbedMedia, maxHeight: Int, encoder: H264Encoder): TranscodeOutput {
            // 像素不是正方形的源 (DVD) 拉伸成正方形像素, 字幕才不会跟着变形
            val displayWidth = media.width * media.sampleAspectRatio
            val ratio = minOf(1.0, maxHeight.toDouble() / media.height)
            val width = even(displayWidth * ratio)
            val height = even(media.height * ratio)
            // 23.976 变成 24: 每一千帧重复一帧, 画面的时间不变
            val frameRate = if (encoder.wholeSecondKeyFrames) {
                FrameRate(media.frameRate.value.roundToInt().coerceAtLeast(1), 1)
            } else {
                media.frameRate
            }
            val bitrate = (width.toLong() * height * frameRate.value * BITS_PER_PIXEL).toLong()
                .coerceIn(MIN_BITRATE, MAX_BITRATE).toInt()
            return TranscodeOutput(
                width, height, frameRate, bitrate,
                scale = width != media.width || height != media.height,
            )
        }

        private fun even(value: Double): Int = ((value / 2).roundToInt() * 2).coerceAtLeast(2)

        /** 硬件编码器在这个码率下画面与文字边缘都足够干净: 1080p24 约 8 Mbps. */
        private const val BITS_PER_PIXEL = 0.16
        private const val MIN_BITRATE = 1_500_000L
        private const val MAX_BITRATE = 12_000_000L
    }
}

/**
 * 拼出各条 FFmpeg 命令.
 */
internal object BurnInCommands {
    /**
     * 读取 [input] 的信息, 输出交给 [FFmpegProbeParser]. 只读到第一个视频包为止, 不解码.
     */
    fun probe(input: TranscodeInput): List<String> = buildList {
        add("-hide_banner")
        add("-nostdin")
        // 打印读到的包的时间戳: 第一帧画面的时间只能这样得到
        add("-debug_ts")
        addAll(input.options)
        add("-i")
        add(input.uri)
        add("-map")
        add("0:V:0")
        add("-c")
        add("copy")
        add("-frames:v")
        add("1")
        add("-f")
        add("null")
        add("-")
    }

    /**
     * 用 [encoder] 把一小段带字幕的纯色画面按转码时的方式编码并分片, 用来确认字幕滤镜与编码器都可用,
     * 而且编码器把关键帧放在了要求的位置. 结果是 [outputDirectory] 下的 [CAPABILITY_CHECK_PLAYLIST],
     * 用 [isCapabilityCheckPassed] 判断.
     */
    fun capabilityCheck(
        encoder: H264Encoder,
        font: SubtitleFont,
        subtitleFile: String,
        outputDirectory: String,
    ): List<String> = buildList {
        add("-hide_banner")
        add("-nostdin")
        add("-y")
        add("-loglevel")
        add("error")
        addAll(encoder.globalOptions)
        add("-f")
        add("lavfi")
        add("-i")
        add("color=c=black:s=320x240:r=$CHECK_FRAME_RATE:d=$CHECK_SEGMENTS")
        add("-vf")
        add((listOf(subtitlesFilter(subtitleFile, font)) + encoder.filters).joinToString(","))
        add("-fps_mode")
        add("cfr")
        add("-r")
        add(CHECK_FRAME_RATE.toString())
        add("-c:v")
        add(encoder.name)
        addAll(encoder.options)
        add("-b:v")
        add("500k")
        // 每秒一个关键帧, 一秒一个分片
        add("-g")
        add(CHECK_FRAME_RATE.toString())
        add("-force_key_frames")
        add("expr:gte(n,n_forced*$CHECK_FRAME_RATE)")
        add("-an")
        add("-f")
        add("hls")
        add("-hls_time")
        add(formatSeconds(1 - 0.5 / CHECK_FRAME_RATE))
        add("-hls_list_size")
        add("0")
        add("-hls_segment_type")
        add("mpegts")
        add("-hls_segment_filename")
        add("$outputDirectory/check%d.ts")
        add("$outputDirectory/$CAPABILITY_CHECK_PLAYLIST")
    }

    /**
     * [capabilityCheck] 写出的播放列表是否说明编码器可用: 每个分片恰好一秒.
     * 关键帧不在要求的位置上时分片有长有短, 转码出来的分片就对不上事先给设备的播放列表.
     */
    fun isCapabilityCheckPassed(playlist: String): Boolean {
        val durations = playlist.lineSequence()
            .filter { it.startsWith("#EXTINF:") }
            .map { it.removePrefix("#EXTINF:").substringBefore(',').toDoubleOrNull() }
            .toList()
        return durations.size == CHECK_SEGMENTS && durations.all { it != null && abs(it - 1.0) < 0.5 / CHECK_FRAME_RATE }
    }

    /**
     * 从第 [startSegment] 个分片开始转码, 直到媒体结束或被取消. 分片写到 [outputDirectory] 下, 文件名见 [segmentFileName].
     *
     * @param videoStartSeconds 见 [ProbedMedia.videoStartSeconds].
     * @param subtitleFile 字幕文件, 其中的时间以 [startSegment] 的起点为零点.
     */
    fun transcode(
        input: TranscodeInput,
        timeline: SegmentTimeline,
        output: TranscodeOutput,
        encoder: H264Encoder,
        font: SubtitleFont,
        startSegment: Int,
        subtitleFile: String,
        outputDirectory: String,
        hasAudio: Boolean,
        videoStartSeconds: Double,
    ): List<String> = buildList {
        val startSeconds = timeline.startSeconds(startSegment)
        // 这次转码的第一帧在源里的时间. 从它前面一点点开始: 帧的时间戳有取整误差, 恰好从它开始可能把它漏掉;
        // 但也不能早太多, 固定帧率的输出把第一帧离零点超过半帧的情况当作缺了一帧, 会重复它来补.
        // 从头转码也是如此, 所以各次转码的画面与声音对得一样齐.
        val seekSeconds = videoStartSeconds + startSeconds - SEEK_TOLERANCE_SECONDS
        add("-hide_banner")
        add("-nostdin")
        add("-y")
        // 每个分片一行的进度信息不需要; 警告与错误留着, 失败时用来说明原因
        add("-loglevel")
        add("warning")
        add("-nostats")
        addAll(encoder.globalOptions)
        // 只比播放快一点: 匀速转码比全速转完再空闲更省电, 也不会一下子占满磁盘; 快出来的那一点让领先的量慢慢变多,
        // 一集之内不至于多到要停下来 (停下再继续会留下一处接缝). 开头的一段不限速, 让设备尽快缓冲起来
        add("-readrate")
        add(READ_RATE)
        add("-readrate_initial_burst")
        add(INITIAL_BURST_SECONDS)
        // FFmpeg 把开头那一段也算作 "落后", 按追赶的速度读; 不放开这个速度, 开头就不会快
        add("-readrate_catchup")
        add(CATCHUP_RATE)
        addAll(input.options)
        if (seekSeconds > 0) {
            add("-ss")
            add(formatSeconds(seekSeconds))
        }
        add("-i")
        add(input.uri)
        add("-map")
        add("0:V:0")
        if (hasAudio) {
            add("-map")
            add("0:a:0")
        }
        add("-sn")
        add("-dn")

        add("-vf")
        add(
            buildList {
                if (output.scale) add("scale=${output.width}:${output.height}")
                add(subtitlesFilter(subtitleFile, font))
                addAll(encoder.filters)
            }.joinToString(","),
        )
        // 固定帧率: 每个分片恰好 segmentFrames 帧, 与从哪个分片开始转码无关
        add("-fps_mode")
        add("cfr")
        add("-r")
        add(timeline.frameRate.toString())
        add("-c:v")
        add(encoder.name)
        addAll(encoder.options)
        add("-b:v")
        add(output.videoBitrate.toString())
        add("-maxrate")
        add((output.videoBitrate * 3L / 2).toString())
        add("-bufsize")
        add((output.videoBitrate * 2L).toString())
        // 分片必须以关键帧开头. 两种方式都指定: 有的硬件编码器只认其中一种
        add("-g")
        add(timeline.segmentFrames.toString())
        add("-force_key_frames")
        add("expr:gte(n,n_forced*${timeline.segmentFrames})")

        if (hasAudio) {
            add("-c:a")
            add("aac")
            add("-b:a")
            add("160k")
            add("-ac")
            add("2")
            add("-ar")
            add("48000")
        }

        // 各次转码的时间戳落在同一条时间轴上. 再加一个固定的偏移: 音频编码器的第一帧时间戳为负,
        // 不加的话从头开始的那一次会被整体后移, 与其他各次对不上
        add("-output_ts_offset")
        add(formatSeconds(startSeconds + TIMESTAMP_BASE_SECONDS))
        add("-f")
        add("hls")
        // 略小于一个分片: 切分只发生在时长够了之后的第一个关键帧上
        add("-hls_time")
        add(formatSeconds(timeline.segmentSeconds - 0.5 / timeline.frameRate.value))
        add("-hls_list_size")
        add("1")
        add("-hls_segment_type")
        add("mpegts")
        // 先写到临时文件, 写完再改名: 分片文件存在就是完整的
        add("-hls_flags")
        add("temp_file")
        // 每次转码的 TS 连续计数都从头开始. 把开头的包标记为不连续, 设备接着另一次转码的分片播放时才不会把它们当作损坏的
        add("-hls_segment_options")
        add("mpegts_flags=+initial_discontinuity")
        add("-start_number")
        add(startSegment.toString())
        add("-hls_segment_filename")
        add("$outputDirectory/$SEGMENT_PATTERN")
        add("$outputDirectory/ffmpeg.m3u8")
    }

    fun segmentFileName(index: Int): String = "seg" + index.toString().padStart(6, '0') + ".ts"

    /** FFmpeg 正在写入的分片的文件名. */
    fun temporarySegmentFileName(index: Int): String = segmentFileName(index) + ".tmp"

    private fun subtitlesFilter(subtitleFile: String, font: SubtitleFont): String = buildString {
        append("subtitles=filename=").append(escapeFilterValue(subtitleFile))
        if (font.fallbackFile != null) {
            append(":default_font=").append(escapeFilterValue(font.fallbackFile))
        }
    }

    /**
     * 把一个路径写成滤镜参数的值. 滤镜图要解析两遍 (先拆出各个滤镜, 再拆出各个参数), 两遍各有自己的特殊字符.
     */
    internal fun escapeFilterValue(path: String): String {
        val optionLevel = buildString {
            for (char in path.replace('\\', '/')) {
                if (char == '\\' || char == ':' || char == '\'') append('\\')
                append(char)
            }
        }
        return buildString {
            for (char in optionLevel) {
                if (char in "\\',;[]") append('\\')
                append(char)
            }
        }
    }

    private fun formatSeconds(seconds: Double): String {
        val micros = round(seconds * 1_000_000).toLong().coerceAtLeast(0)
        return "${micros / 1_000_000}.${(micros % 1_000_000).toString().padStart(6, '0')}"
    }

    const val CAPABILITY_CHECK_PLAYLIST = "check.m3u8"
    private const val CHECK_FRAME_RATE = 24
    private const val CHECK_SEGMENTS = 3
    private const val SEGMENT_PATTERN = "seg%06d.ts"
    private const val READ_RATE = "1.1"
    private const val INITIAL_BURST_SECONDS = "60"
    private const val CATCHUP_RATE = "100"
    private const val SEEK_TOLERANCE_SECONDS = 0.002
    private const val TIMESTAMP_BASE_SECONDS = 10.0
}
