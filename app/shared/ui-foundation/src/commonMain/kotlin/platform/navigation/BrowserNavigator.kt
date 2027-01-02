/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.platform.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalClipboard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.him188.ani.app.navigation.BrowserNavigator
import me.him188.ani.app.navigation.OpenBrowserResult
import me.him188.ani.app.platform.Context
import me.him188.ani.app.ui.foundation.LocalPlatform
import me.him188.ani.app.ui.foundation.rememberAsyncHandler
import me.him188.ani.app.ui.foundation.setClipEntryText
import me.him188.ani.app.ui.foundation.widgets.LocalToaster
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.foundation_browser_open_failed_copied
import me.him188.ani.utils.coroutines.IO_
import me.him188.ani.utils.logging.error
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.platform.isLinux
import org.jetbrains.compose.resources.stringResource

/**
 * Please use [rememberAsyncBrowserNavigator] instead of this directly.
 */
val LocalBrowserNavigator: ProvidableCompositionLocal<BrowserNavigator> = staticCompositionLocalOf {
    error("No BrowserNavigator provided")
}

private val logger = logger<BrowserNavigator>()

/**
 * Get [BrowserNavigator] which handles opening URLs asynchronously.
 * That means calling any of its methods always returns [OpenBrowserResult.Success] whether succeeded or failed.
 *
 * If operation failed, the URL will be copied to clipboard, and a toast will be shown.
 */
@Composable
@Suppress("DEPRECATION")
fun rememberAsyncBrowserNavigator(): BrowserNavigator {
    val navigator = LocalBrowserNavigator.current
    val toaster = LocalToaster.current
    val clipboard = LocalClipboard.current
    val scope = rememberAsyncHandler()
    val openFailedCopiedText = stringResource(Lang.foundation_browser_open_failed_copied)
    val isLinux = LocalPlatform.current.isLinux()

    return remember(navigator, clipboard, toaster, openFailedCopiedText, isLinux) {
        object : BrowserNavigator {
            private fun open(action: () -> OpenBrowserResult): OpenBrowserResult {
                scope.launch {
                    // Linux 的系统启动器可能需要等待子进程, 复制链接和提示仍在主线程执行.
                    val result = if (isLinux) withContext(Dispatchers.IO_) { action() } else action()
                    if (result is OpenBrowserResult.Failure) {
                        clipboard.setClipEntryText(result.dest)
                        toaster.toast(openFailedCopiedText)
                        logger.error(result.throwable) { "Failed to open browser" }
                    }
                }
                return OpenBrowserResult.Success
            }

            override fun openBrowser(context: Context, url: String): OpenBrowserResult =
                open { navigator.openBrowser(context, url) }

            override fun intentActionView(context: Context, url: String): OpenBrowserResult =
                open { navigator.intentActionView(context, url) }

            override fun intentOpenVideo(context: Context, url: String): OpenBrowserResult =
                open { navigator.intentOpenVideo(context, url) }
        }
    }
}
