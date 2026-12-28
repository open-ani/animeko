/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.transcode

import kotlinx.coroutines.flow.StateFlow
import org.openani.mediamp.ffmpeg.FFmpegKit

/**
 * 应用内置的 FFmpeg. 它与缓存完成后合并分片用的是同一个 [FFmpegKit], 排的也是同一个队.
 */
internal class FFmpegKitCastFFmpeg : CastFFmpeg {
    // 桌面端要等应用配置好运行库的位置之后才能创建
    private val kit by lazy { FFmpegKit() }

    override val pendingExecutions: StateFlow<Int> get() = FFmpegKit.pendingExecutions

    override suspend fun execute(args: List<String>, onLog: (String) -> Unit): Int = kit.execute(args) { message ->
        // FFmpegKit 把所有级别的日志都交过来, 不看命令里的 -loglevel. 调试级的每帧都有, 会把要紧的几行淹没
        if (message.level <= LOG_LEVEL_INFO) onLog(message.line)
    }.exitCode

    private companion object {
        /** FFmpeg 的 `AV_LOG_INFO`. 数值越小越要紧. */
        const val LOG_LEVEL_INFO = 32
    }
}
