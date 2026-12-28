/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.utils.httpdownloader

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.FileSystem
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import me.him188.ani.utils.coroutines.IO_
import me.him188.ani.utils.io.absolutePath
import me.him188.ani.utils.io.inSystem
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.warn
import me.him188.ani.utils.platform.Platform
import me.him188.ani.utils.platform.currentPlatform
import org.openani.mediamp.ffmpeg.FFmpegLogMessage
import org.openani.mediamp.ffmpeg.FFmpegResult
import kotlin.coroutines.CoroutineContext

/**
 * 判断下载得到的文件能否播放.
 */
fun interface MediaFileVerifier {
    /**
     * 只在确定 [file] 无法播放时返回 [MediaFileVerdict.Unplayable], 无法判断时返回 [MediaFileVerdict.Accepted].
     *
     * 两种错判的代价不对等: 把能播放的文件判为无法播放, 这个下载就永远无法完成;
     * 漏掉一个损坏的文件, 它只是留到播放时才出错.
     */
    suspend fun verify(file: Path): MediaFileVerdict

    companion object {
        val AcceptAll: MediaFileVerifier = MediaFileVerifier { MediaFileVerdict.Accepted }
    }
}

sealed interface MediaFileVerdict {
    data object Accepted : MediaFileVerdict

    /**
     * @param reason 供诊断的技术信息
     */
    data class Unplayable(val reason: String) : MediaFileVerdict
}

/**
 * 用 FFmpeg 把文件的全部音视频数据读一遍, 读到了末尾的文件予以接受. 以下情况判为无法播放:
 *
 * - FFmpeg 认出了容器格式, 但打不开它 (如 MP4 没有 moov);
 * - MP4 的索引指向文件里不存在的数据 (文件被截断, 或中间缺了一段使之后的内容错位);
 * - FFmpeg 读不出媒体数据, 而文件是空的, 是文本 (服务器以成功状态返回的错误页面, 被当作视频下载的播放列表),
 *   或是图片 (防盗链的占位图).
 *
 * 判断不了的情况一律接受:
 *
 * - 没有 demuxer 认出的二进制内容: 它可能是 FFmpeg 构建里没有, 而播放器支持的容器;
 * - MP4 以外的格式在读取过程中出错: Matroska 与 MPEG-TS 的 demuxer 跳过损坏的数据继续读,
 *   MPEG-TS 里零星的损坏包在播放器的容错范围内;
 * - FFmpeg 读不到文件, 写不了输出, 或无法执行.
 *
 * 只读取, 不解码: 长度正确而内容被替换的数据发现不了.
 */
class FfmpegMediaFileVerifier internal constructor(
    private val fileSystem: FileSystem,
    private val ioDispatcher: CoroutineContext,
    private val executeFfmpeg: suspend (args: List<String>, onLog: (FFmpegLogMessage) -> Unit) -> FFmpegResult,
) : MediaFileVerifier {
    constructor(
        fileSystem: FileSystem = SystemFileSystem,
        ioDispatcher: CoroutineContext = Dispatchers.IO_,
    ) : this(
        fileSystem, ioDispatcher,
        executeFfmpeg = { args, onLog -> FfmpegRunner.execute(args, VERIFICATION_LOG, onLog) },
    )

    override suspend fun verify(file: Path): MediaFileVerdict {
        val read = try {
            readThrough(file)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logger.warn(e) { "Cannot run FFmpeg to verify $file" }
            FfmpegReadResult.Inconclusive
        }

        return when (read) {
            FfmpegReadResult.Readable -> MediaFileVerdict.Accepted
            is FfmpegReadResult.Broken -> MediaFileVerdict.Unplayable(read.reason)
            FfmpegReadResult.Inconclusive -> {
                val nonMedia = withContext(ioDispatcher) { readHead(file) }.describeNonMedia()
                if (nonMedia != null) {
                    MediaFileVerdict.Unplayable(nonMedia)
                } else {
                    logger.info { "FFmpeg read no media from $file but nothing proves it is broken, accepting it" }
                    MediaFileVerdict.Accepted
                }
            }
        }
    }

    /**
     * 让 FFmpeg 把 [file] 的全部音视频数据读一遍.
     */
    internal suspend fun readThrough(file: Path): FfmpegReadResult {
        val log = MutableStateFlow(emptyList<FFmpegLogMessage>())
        val result = executeFfmpeg(readThroughArgs(file)) { message ->
            if (message.isRelevantToClassification()) {
                log.update { (it + message).takeLast(MAX_LOG_LINES) }
            }
        }
        return classifyFfmpegRead(result.exitCode, log.value)
    }

    /**
     * 把全部音视频流原样复制到空设备. 这个 FFmpeg 构建没有 null muxer, Matroska 能容纳的编码最多.
     */
    private fun readThroughArgs(file: Path): List<String> = listOf(
        "-hide_banner", "-nostdin", "-nostats",
        // 读取出错时以错误码退出, 而不是把已经读到的部分当作全部.
        "-xerror",
        "-i", file.inSystem.absolutePath,
        // V 不含封面图.
        "-map", "0:V?", "-map", "0:a?",
        "-c", "copy",
        "-f", "matroska",
        "-y", if (currentPlatform() is Platform.Windows) "NUL" else "/dev/null",
    )

    private fun readHead(file: Path): ByteArray = fileSystem.source(file).buffered().use { source ->
        val buffer = ByteArray(HEAD_SIZE)
        var size = 0
        while (size < buffer.size) {
            val read = source.readAtMostTo(buffer, size, buffer.size)
            if (read == -1) break
            size += read
        }
        buffer.copyOf(size)
    }

    private companion object {
        val logger = logger<FfmpegMediaFileVerifier>()
        const val HEAD_SIZE = 512
        const val MAX_LOG_LINES = 100

        /**
         * 只有警告与错误写入应用日志, 且行数有上限: 中间缺了一段的文件, FFmpeg 会为缺口之后的每个数据包报一次错.
         */
        val VERIFICATION_LOG = FfmpegRunner.AppLog(maxLevel = FFMPEG_LOG_WARNING, maxLines = 30)
    }
}

/**
 * [classifyFfmpegRead] 只看错误级别的日志, 以及格式探测的警告.
 */
private fun FFmpegLogMessage.isRelevantToClassification(): Boolean =
    level <= FFMPEG_LOG_ERROR || FORMAT_GUESSED_MARK in line

internal sealed interface FfmpegReadResult {
    /**
     * 读到了文件末尾.
     */
    data object Readable : FfmpegReadResult

    /**
     * 输入的内容确定是损坏的.
     */
    data class Broken(val reason: String) : FfmpegReadResult

    /**
     * 命令失败, 但不能归因于输入的内容.
     */
    data object Inconclusive : FfmpegReadResult
}

/**
 * 根据把输入复制到空设备的命令 (带 `-xerror`) 的退出码与日志, 判断输入是否损坏.
 *
 * 退出码分不清出错的是输入还是输出, 依据是 FFmpeg 给日志加的组件标签:
 * 输入打不开时是 `[in#0 @ …] Error opening input: …`, 读取中途出错时是 `[in#0/<格式> @ …] …`,
 * 输出一侧的错误是 `[out#0/<格式> @ …] …`. 标签对不上时结果是 [FfmpegReadResult.Inconclusive].
 */
internal fun classifyFfmpegRead(exitCode: Int, log: List<FFmpegLogMessage>): FfmpegReadResult {
    if (exitCode == 0) return FfmpegReadResult.Readable

    val errors = log.filter { it.level <= FFMPEG_LOG_ERROR }.mapNotNull { TaggedLine.parse(it.line) }
    val inputErrors = errors.filter { it.component == "in" }

    val openFailure = inputErrors.firstOrNull { it.format == null && it.message.startsWith(OPEN_FAILURE_PREFIX) }
    if (openFailure != null) {
        return when {
            // 找不到文件, 没有权限, IO 错误: 与文件内容无关.
            openFailure.message.removePrefix(OPEN_FAILURE_PREFIX) !in CONTENT_ERRORS -> FfmpegReadResult.Inconclusive
            // 没有 demuxer 认出内容: 格式是按扩展名猜的, 或根本没有选出 demuxer.
            log.any { FORMAT_GUESSED_MARK in it.line } -> FfmpegReadResult.Inconclusive
            errors.none { it.component == null } -> FfmpegReadResult.Inconclusive
            else -> FfmpegReadResult.Broken(errors.describe())
        }
    }

    // mov 的数据包只在读到的字节少于索引记录的大小时才算损坏, 即文件里缺数据.
    val movErrors = inputErrors.filter {
        it.format?.startsWith("mov") == true && (INVALID_DATA in it.message || CORRUPT_PACKET in it.message)
    }
    // 其余的错误行可能来自各个流的 parser, 缺口之后的每个数据包都会有, 说明不了问题.
    if (movErrors.isNotEmpty()) return FfmpegReadResult.Broken(movErrors.describe())

    return FfmpegReadResult.Inconclusive
}

private fun List<TaggedLine>.describe(): String =
    filter { it.component != "out" }.map { it.message }.distinct().take(2).joinToString("; ")

/**
 * 一行带组件标签的日志, 如 `[in#0/mov,mp4,m4a,3gp,3g2,mj2 @ 0x600000] corrupt input packet in stream 0`.
 *
 * @param component fftools 的组件 (`in`, `out` 等); 标签来自 demuxer 或 muxer 自己时为 `null`
 * @param format 标签里的格式名. 输入还没打开时 `in` 的标签里没有格式
 */
private class TaggedLine(
    val component: String?,
    val format: String?,
    val message: String,
) {
    companion object {
        private val pattern = Regex("""\[([^\]@]+) @ [^\]]*\] (.*)""")
        private val componentPattern = Regex("""([a-z]+)#\d+(?::\d+)?(?:/(.+))?""")

        fun parse(line: String): TaggedLine? {
            val (tag, message) = pattern.matchEntire(line.trim())?.destructured ?: return null
            val component = componentPattern.matchEntire(tag)
                ?: return TaggedLine(component = null, format = tag, message = message)
            return TaggedLine(
                component = component.groupValues[1],
                format = component.groupValues[2].takeIf { it.isNotEmpty() },
                message = message,
            )
        }
    }
}

// libavutil/log.h
private const val FFMPEG_LOG_ERROR = 16
private const val FFMPEG_LOG_WARNING = 24

private const val OPEN_FAILURE_PREFIX = "Error opening input: "
private const val INVALID_DATA = "Invalid data found when processing input"

/**
 * 打不开输入时, 说明问题出在文件内容上的错误. 文件头被截断时解析会读到文件末尾.
 */
private val CONTENT_ERRORS = setOf(INVALID_DATA, "End of file")
private const val CORRUPT_PACKET = "corrupt input packet"
private const val FORMAT_GUESSED_MARK = "misdetection possible"

/**
 * 文件的开头说明它不是媒体文件时, 返回它是什么.
 *
 * 只在 FFmpeg 读不出媒体数据时才有意义: 分片可能被伪装成图片, 在图片的文件头之后才是视频数据.
 */
private fun ByteArray.describeNonMedia(): String? = when {
    isEmpty() -> "The file is empty"
    looksLikeText() -> "The file is text instead of media: ${textExcerpt()}"
    else -> imageFormat()?.let { "The file is a $it image instead of media" }
}

/**
 * 容器格式的开头都是二进制数据, 开头没有控制字符的文件是文本.
 */
private fun ByteArray.looksLikeText(): Boolean = none { byte ->
    val value = byte.toInt() and 0xFF
    value < 0x09 || value == 0x0B || value in 0x0E..0x1F || value == 0x7F
}

private fun ByteArray.textExcerpt(): String =
    decodeToString().replace(Regex("""\s+"""), " ").trim().take(120)

private fun ByteArray.imageFormat(): String? = when {
    startsWith(0x89, 'P'.code, 'N'.code, 'G'.code, 0x0D, 0x0A, 0x1A, 0x0A) -> "PNG"
    startsWith(0xFF, 0xD8, 0xFF) -> "JPEG"
    startsWith(*"GIF87a".codes()) || startsWith(*"GIF89a".codes()) -> "GIF"
    startsWith(*"RIFF".codes()) && drop(8).toByteArray().startsWith(*"WEBP".codes()) -> "WebP"
    else -> null
}

private fun ByteArray.startsWith(vararg signature: Int): Boolean =
    size >= signature.size && signature.indices.all { this[it] == signature[it].toByte() }

private fun String.codes(): IntArray = IntArray(length) { this[it].code }
