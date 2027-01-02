/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.desktop

import me.him188.ani.utils.logging.Logger
import me.him188.ani.utils.logging.error
import me.him188.ani.utils.logging.logger

/**
 * 进程的默认未捕获异常处理器: 先写日志, 再交给之前的默认处理器.
 *
 * 所有线程未捕获的异常都到这里, 包括 AWT 事件线程. Compose 窗口 (以及其中的对话框和弹出层) 渲染, 处理输入和运行协程时抛出的异常也一样:
 * Compose 的默认处理器安排弹出 "Error" 对话框和关闭窗口之后, 在事件线程上重新抛出异常.
 */
internal class LoggingUncaughtExceptionHandler(
    private val previous: Thread.UncaughtExceptionHandler?,
    private val logger: Logger = logger<LoggingUncaughtExceptionHandler>(),
) : Thread.UncaughtExceptionHandler {
    override fun uncaughtException(thread: Thread, throwable: Throwable) {
        try {
            logger.error(throwable) { "!!!ANI UNCAUGHT EXCEPTION!!! in thread \"${thread.name}\"" }
        } finally {
            previous?.uncaughtException(thread, throwable)
        }
    }
}
