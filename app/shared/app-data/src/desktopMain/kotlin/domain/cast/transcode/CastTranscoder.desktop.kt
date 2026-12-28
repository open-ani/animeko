/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.transcode

import me.him188.ani.utils.platform.Platform
import me.him188.ani.utils.platform.currentPlatform
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * macOS 与 Windows 上 libass 经系统的字体服务查找字体. Linux 上它没有链接 fontconfig, 这里替它找一个中文字体文件.
 */
internal actual fun findSubtitleFallbackFont(): String? {
    if (currentPlatform() !is Platform.Linux) return null
    return fontconfigMatch() ?: KNOWN_FONT_FILES.firstOrNull { File(it).isFile }
}

private fun fontconfigMatch(): String? = try {
    val process = ProcessBuilder("fc-match", "--format=%{file}", "sans-serif:lang=zh-cn")
        .redirectErrorStream(true)
        .start()
    val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
    if (process.waitFor(3, TimeUnit.SECONDS) && process.exitValue() == 0 && File(output).isFile) {
        output
    } else {
        process.destroyForcibly()
        null
    }
} catch (_: Exception) {
    // 没有安装 fontconfig 的命令行工具
    null
}

private val KNOWN_FONT_FILES = listOf(
    "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc",
    "/usr/share/fonts/noto-cjk/NotoSansCJK-Regular.ttc",
    "/usr/share/fonts/google-noto-cjk/NotoSansCJK-Regular.ttc",
    "/usr/share/fonts/truetype/wqy/wqy-microhei.ttc",
    "/usr/share/fonts/wenquanyi/wqy-microhei/wqy-microhei.ttc",
    "/usr/share/fonts/truetype/droid/DroidSansFallbackFull.ttf",
)
