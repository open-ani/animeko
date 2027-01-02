/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.foundation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.NativeClipboard
import androidx.compose.ui.platform.asAwtTransferable
import androidx.compose.ui.platform.awtClipboard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.him188.ani.utils.logging.Logger
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.warn
import java.awt.datatransfer.ClipboardOwner
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.FlavorListener
import java.awt.datatransfer.Transferable
import kotlin.time.Duration.Companion.milliseconds
import java.awt.datatransfer.Clipboard as AwtClipboard

/**
 * 包装窗口的平台剪贴板, 在窗口内容的根部提供给 [LocalClipboard].
 *
 * Compose 在每个对话框和弹出层里重新提供平台的剪贴板, 所以它在那些层里不生效: 系统剪贴板被占用时, 复制没有效果,
 * 读取 (粘贴, 打开文本框的右键菜单) 抛出的异常会写进日志并关闭窗口.
 */
@Composable
fun rememberRetryingClipboard(): Clipboard {
    val platformClipboard = LocalClipboard.current
    return remember(platformClipboard) { RetryingClipboard(platformClipboard) }
}

/**
 * 系统剪贴板被其他程序占用时重试读写的 [Clipboard].
 *
 * Windows 同一时间只允许一个程序打开剪贴板. 划词翻译等工具读写剪贴板期间, AWT 读写剪贴板抛出 [IllegalStateException].
 * 异常进入组合内的协程时, Compose 取消整个窗口的组合并关闭窗口. 这里每隔 [RETRY_INTERVAL] 重试, 最多 [MAX_RETRIES] 次,
 * 仍然失败就写日志并放弃: 写入时这次复制没有效果, 读取时与剪贴板为空相同.
 */
internal class RetryingClipboard(
    private val delegate: Clipboard,
    private val logger: Logger = logger<RetryingClipboard>(),
) : Clipboard {
    private val writeMutex = Mutex()

    override suspend fun getClipEntry(): ClipEntry? = retryWhileUnavailable("read") { delegate.getClipEntry() }

    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
        val awtClipboard = delegate.awtClipboard
        val transferable = clipEntry?.asAwtTransferable
        if (awtClipboard == null || transferable == null) {
            delegate.setClipEntry(clipEntry)
            return
        }
        // 依次写入, 还在重试的旧内容不会盖掉新内容
        writeMutex.withLock {
            // Compose 的平台剪贴板忽略写入失败, 直接写入 AWT 剪贴板才知道要不要重试
            retryWhileUnavailable("write") {
                awtClipboard.setContents(transferable, transferable as? ClipboardOwner)
            }
        }
    }

    private val unavailableAsEmptyClipboard by lazy {
        delegate.awtClipboard?.let { UnavailableAsEmptyClipboard(it, logger) }
    }

    /**
     * 文本框的右键菜单不经过 [getClipEntry], 直接查询 AWT 剪贴板里有没有文字.
     */
    @Suppress("DEPRECATION")
    @Deprecated("Use platform-specific extension to get platform reference")
    override val nativeClipboard: NativeClipboard
        get() = unavailableAsEmptyClipboard ?: delegate.nativeClipboard

    private suspend fun <T> retryWhileUnavailable(action: String, block: suspend () -> T): T? {
        var retries = 0
        while (true) {
            try {
                return block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalStateException) {
                if (retries == MAX_RETRIES) {
                    logger.warn(e) { "System clipboard is unavailable, gave up trying to $action it" }
                    return null
                }
            }
            retries++
            delay(RETRY_INTERVAL)
        }
    }

    private companion object {
        const val MAX_RETRIES = 3
        val RETRY_INTERVAL = 30.milliseconds
    }
}

/**
 * 读取时把不可用的剪贴板当作空剪贴板的 AWT 剪贴板. 在事件线程上同步读取, 所以不重试.
 */
private class UnavailableAsEmptyClipboard(
    private val delegate: AwtClipboard,
    private val logger: Logger,
) : AwtClipboard(delegate.name) {
    override fun getContents(requestor: Any?): Transferable? =
        readOrElse(null) { delegate.getContents(requestor) }

    override fun getAvailableDataFlavors(): Array<DataFlavor> =
        readOrElse(emptyArray()) { delegate.availableDataFlavors }

    override fun isDataFlavorAvailable(flavor: DataFlavor): Boolean =
        readOrElse(false) { delegate.isDataFlavorAvailable(flavor) }

    override fun setContents(contents: Transferable?, owner: ClipboardOwner?) = delegate.setContents(contents, owner)
    override fun addFlavorListener(listener: FlavorListener?) = delegate.addFlavorListener(listener)
    override fun removeFlavorListener(listener: FlavorListener?) = delegate.removeFlavorListener(listener)
    override fun getFlavorListeners(): Array<FlavorListener> = delegate.flavorListeners

    private inline fun <T> readOrElse(empty: T, read: () -> T): T = try {
        read()
    } catch (e: IllegalStateException) {
        logger.warn(e) { "System clipboard is unavailable, treating it as empty" }
        empty
    }
}
