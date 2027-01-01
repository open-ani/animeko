/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.transcode

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.him188.ani.app.domain.cast.danmaku.CastDanmaku
import me.him188.ani.utils.coroutines.IO_
import me.him188.ani.utils.io.SystemPath
import me.him188.ani.utils.io.SystemPaths
import me.him188.ani.utils.io.absolutePath
import me.him188.ani.utils.io.createDirectories
import me.him188.ani.utils.io.createTempDirectory
import me.him188.ani.utils.io.deleteRecursively
import me.him188.ani.utils.io.exists
import me.him188.ani.utils.io.readText
import me.him188.ani.utils.io.resolve
import me.him188.ani.utils.io.writeText
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.warn
import me.him188.ani.utils.platform.Platform
import me.him188.ani.utils.platform.currentPlatform
import me.him188.ani.utils.platform.isMobile
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * 本机把字幕画进视频所用的编码器与字体.
 */
internal class BurnInSupport(
    val encoder: H264Encoder,
    val font: SubtitleFont,
)

/**
 * 本机的转码能力: 判断能否把弹幕画进视频, 读取媒体信息, 以及创建转码会话.
 *
 * @param findFallbackFont 没有系统字体服务的平台上, 一个含中文的字体文件.
 * @param createDirectory 创建一个转码会话专用的空目录.
 * @param maxOutputHeight 输出画面的最大高度.
 */
internal class CastTranscoder(
    private val ffmpeg: CastFFmpeg,
    private val platform: Platform = currentPlatform(),
    private val findFallbackFont: () -> String? = ::findSubtitleFallbackFont,
    private val createDirectory: () -> SystemPath = { SystemPaths.createTempDirectory("ani-cast") },
    private val maxOutputHeight: Int = if (platform.isMobile()) 720 else 1080,
    private val ioDispatcher: CoroutineContext = Dispatchers.IO_,
) {
    private val supportLock = Mutex()
    private var supportChecked = false
    private var support: BurnInSupport? = null

    /**
     * 本机能否把字幕画进视频. 第一次调用时实际编码一小段来确认, 结果在应用运行期间有效.
     *
     * 能力取决于 FFmpeg 的构建 (有没有字幕滤镜) 和系统 (有没有能用的 H.264 编码器), 两者都只有试了才知道.
     *
     * @return 不能时为 `null`.
     */
    suspend fun support(): BurnInSupport? = supportLock.withLock {
        if (!supportChecked) {
            support = withContext(ioDispatcher) { detectSupport() }
            supportChecked = true
        }
        support
    }

    private suspend fun detectSupport(): BurnInSupport? {
        val font = SubtitleFont(
            family = when (platform) {
                is Platform.Ios, is Platform.MacOS -> "PingFang SC"
                is Platform.Windows -> "Microsoft YaHei"
                is Platform.Android, is Platform.Linux -> "Noto Sans CJK SC"
            },
            fallbackFile = try {
                findFallbackFont()
            } catch (e: Exception) {
                logger.warn(e) { "Failed to look for a subtitle font" }
                null
            },
        )
        if (font.fallbackFile == null && (platform is Platform.Android || platform is Platform.Linux)) {
            // 这两个平台上 libass 没有系统字体可查, 没有字体文件就什么也画不出来
            logger.warn { "No CJK font file found, danmaku cannot be rendered into the video" }
            return null
        }
        val directory = try {
            createDirectory()
        } catch (e: Exception) {
            logger.warn(e) { "Failed to create a directory for transcoding" }
            return null
        }
        try {
            val subtitleFile = directory.resolve("check.ass")
            subtitleFile.writeText(CHECK_SUBTITLE)
            for (encoder in H264Encoder.candidatesFor(platform)) {
                val log = FFmpegLogBuffer()
                val output = directory.resolve(encoder.name).apply { createDirectories() }
                val exitCode = ffmpeg.execute(
                    BurnInCommands.capabilityCheck(
                        encoder, font,
                        subtitleFile = subtitleFile.absolutePath,
                        outputDirectory = output.absolutePath,
                    ),
                    log::add,
                )
                val playlist = output.resolve(BurnInCommands.CAPABILITY_CHECK_PLAYLIST)
                    .takeIf { exitCode == 0 && it.exists() }?.readText()
                when {
                    playlist == null -> logger.info {
                        "Encoder ${encoder.name} is not usable (exit code $exitCode): " +
                                log.drain().takeLast(5).joinToString(" | ")
                    }

                    !BurnInCommands.isCapabilityCheckPassed(playlist) -> logger.warn {
                        "Encoder ${encoder.name} does not put key frames where requested: " +
                                playlist.lines().filter { it.startsWith("#EXTINF") }.joinToString(" ")
                    }

                    else -> {
                        logger.info { "Danmaku can be rendered into the video with ${encoder.name}, font $font" }
                        return BurnInSupport(encoder, font)
                    }
                }
            }
            return null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // FFmpeg 的运行库没有随应用带上, 或者加载不了时, 抛出的是 Error
            logger.warn(e) { "Failed to check whether danmaku can be rendered into the video" }
            return null
        } finally {
            runCatching { directory.deleteRecursively() }
        }
    }

    /**
     * 读取 [input] 的时长、画面尺寸与帧率.
     *
     * @return FFmpeg 读不了这个输入, 或者它没有视频、时长未知时为 `null`.
     */
    suspend fun probe(input: TranscodeInput): ProbedMedia? {
        val log = FFmpegLogBuffer()
        ffmpeg.execute(BurnInCommands.probe(input), log::add)
        val lines = log.drain()
        val media = FFmpegProbeParser.parse(lines)
        if (media == null) {
            logger.warn { "Cannot read media info of ${input.uri}: " + lines.takeLast(8).joinToString(" | ") }
        }
        return media
    }

    /**
     * @see DanmakuBurnInSession
     */
    suspend fun createSession(
        input: TranscodeInput,
        media: ProbedMedia,
        support: BurnInSupport,
        initialDanmaku: CastDanmaku?,
        danmakuUpdates: Flow<CastDanmaku?>,
    ): DanmakuBurnInSession {
        val directory = withContext(ioDispatcher) { createDirectory() }
        return DanmakuBurnInSession(
            ffmpeg = ffmpeg,
            input = input,
            media = media,
            output = TranscodeOutput.of(media, maxOutputHeight, support.encoder),
            encoder = support.encoder,
            font = support.font,
            initialDanmaku = initialDanmaku,
            danmakuUpdates = danmakuUpdates,
            directory = directory,
            // 会话的生命周期由调用方通过 close 管理, 不随创建它的协程结束
            parentCoroutineContext = EmptyCoroutineContext,
            ioDispatcher = ioDispatcher,
        )
    }

    private companion object {
        private val logger = logger<CastTranscoder>()

        private val CHECK_SUBTITLE = """
            [Script Info]
            ScriptType: v4.00+
            PlayResX: 320
            PlayResY: 240

            [V4+ Styles]
            Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
            Style: Default,sans-serif,20,&H00FFFFFF,&H00FFFFFF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,1,0,7,0,0,0,1

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:00.00,0:00:03.00,Default,,0,0,0,,弹幕
        """.trimIndent() + "\n"
    }
}

/**
 * 一个含中文字形的系统字体文件, 供没有系统字体服务可用的平台画字幕. 不需要 (Apple, Windows) 或找不到时为 `null`.
 */
internal expect fun findSubtitleFallbackFont(): String?
