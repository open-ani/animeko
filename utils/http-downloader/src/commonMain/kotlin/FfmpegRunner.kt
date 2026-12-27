/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.utils.httpdownloader

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.him188.ani.utils.logging.debug
import me.him188.ani.utils.logging.error
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.trace
import me.him188.ani.utils.logging.warn
import org.openani.mediamp.ffmpeg.FFmpegKit
import org.openani.mediamp.ffmpeg.FFmpegLogMessage
import org.openani.mediamp.ffmpeg.FFmpegResult
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.fetchAndIncrement

/**
 * 本模块执行 FFmpeg 命令的唯一入口.
 *
 * [FFmpegKit] 的日志回调是进程级的, 两条命令同时执行时分不清一行日志属于哪一条.
 * 命令在这里逐条执行, [execute] 的 `onLog` 只收到自己那条命令的日志.
 */
internal object FfmpegRunner {
    private val logger = logger<FfmpegRunner>()
    private val mutex = Mutex()
    private val kit by lazy { FFmpegKit() }

    /**
     * 一条命令的日志有多少写入应用日志.
     *
     * @param maxLevel 级别数值不超过它的日志才写入. FFmpeg 的级别数值越小越严重
     * @param maxLines 最多写入的行数
     */
    class AppLog(val maxLevel: Int, val maxLines: Int) {
        companion object {
            val Everything = AppLog(maxLevel = Int.MAX_VALUE, maxLines = Int.MAX_VALUE)
        }
    }

    /**
     * 执行一条命令并等待它结束.
     *
     * @param onLog 收到这条命令的每一行日志, 不受 [appLog] 限制
     */
    @OptIn(ExperimentalAtomicApi::class)
    suspend fun execute(
        args: List<String>,
        appLog: AppLog = AppLog.Everything,
        onLog: (FFmpegLogMessage) -> Unit = {},
    ): FFmpegResult = mutex.withLock {
        // FFmpeg 从它自己的线程输出日志.
        val lines = AtomicInt(0)
        FFmpegKit.setLogHandler { message ->
            if (message.level <= appLog.maxLevel && lines.fetchAndIncrement() < appLog.maxLines) {
                log(message)
            }
            onLog(message)
        }
        try {
            kit.execute(args)
        } finally {
            FFmpegKit.setLogHandler(null)
            val omitted = lines.load() - appLog.maxLines
            if (omitted > 0) logger.warn { "[FFmpeg] $omitted more lines are omitted" }
        }
    }

    // See -loglevel argument in https://ffmpeg.org/ffmpeg.html
    private fun log(msg: FFmpegLogMessage) {
        when {
            msg.isError -> logger.error { "[FFmpeg:${msg.level}] ${msg.line}" }
            msg.level >= 48 -> logger.trace { "[FFmpeg:${msg.level}] ${msg.line}" }
            msg.level >= 40 -> logger.debug { "[FFmpeg:${msg.level}] ${msg.line}" }
            msg.level >= 32 -> logger.info { "[FFmpeg:${msg.level}] ${msg.line}" }
            else -> logger.warn { "[FFmpeg:${msg.level}] ${msg.line}" }
        }
    }
}
