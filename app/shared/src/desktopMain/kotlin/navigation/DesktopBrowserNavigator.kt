/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.navigation

import me.him188.ani.app.platform.Context
import me.him188.ani.utils.platform.currentPlatform
import me.him188.ani.utils.platform.isLinux
import java.awt.Desktop
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit

class DesktopBrowserNavigator internal constructor(
    private val isLinux: Boolean,
    private val browse: (URI) -> Unit = { Desktop.getDesktop().browse(it) },
    private val launch: (List<String>) -> Int? = ::launchBrowserProcess,
) : BrowserNavigator {
    constructor() : this(currentPlatform().isLinux())

    override fun openBrowser(context: Context, url: String): OpenBrowserResult = try {
        open(URI.create(url))
        OpenBrowserResult.Success
    } catch (ex: Exception) {
        OpenBrowserResult.Failure(ex, url)
    }

    private fun open(uri: URI) {
        try {
            browse(uri)
        } catch (ex: UnsupportedOperationException) {
            // Linux 上 AWT 依赖 GIO 报告支持 HTTP, 系统有默认浏览器时也可能缺少 BROWSE.
            if (!isLinux || !uri.isWebUrl()) throw ex
            val exitCode = launch(listOf("xdg-open", uri.toString()))
            if (exitCode != null && exitCode != 0) {
                throw IOException("xdg-open exited with code $exitCode", ex)
            }
        }
    }

    override fun intentActionView(context: Context, url: String): OpenBrowserResult {
        return openBrowser(context, url)
    }
}

private fun URI.isWebUrl(): Boolean = !rawAuthority.isNullOrEmpty() &&
        (scheme.equals("https", ignoreCase = true) || scheme.equals("http", ignoreCase = true))

private fun launchBrowserProcess(command: List<String>): Int? {
    val process = ProcessBuilder(command)
        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .start()
    process.outputStream.close()
    // 部分桌面环境的 xdg-open 会等到浏览器关闭才退出, 只检查启动阶段的失败.
    return if (process.waitFor(2, TimeUnit.SECONDS)) process.exitValue() else null
}
