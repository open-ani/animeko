/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.transcode

import android.graphics.fonts.FontStyle
import android.graphics.fonts.SystemFonts
import android.os.Build
import java.io.File
import kotlin.math.abs

/**
 * Android 上 libass 没有系统字体服务可用. 系统字体都是可读的文件, 找出其中的中文字体交给它.
 */
internal actual fun findSubtitleFallbackFont(): String? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        SystemFonts.getAvailableFonts()
            .filter { font ->
                font.style.slant == FontStyle.FONT_SLANT_UPRIGHT &&
                        (0 until font.localeList.size()).any { font.localeList[it].language == "zh" }
            }
            // 简体优先, 其次字重最接近常规体的
            .sortedWith(
                compareBy(
                    { font -> if ((0 until font.localeList.size()).any { font.localeList[it].script == "Hans" }) 0 else 1 },
                    { font -> abs(font.style.weight - FontStyle.FONT_WEIGHT_NORMAL) },
                ),
            )
            .firstNotNullOfOrNull { font -> font.file?.takeIf { it.canRead() } }
            ?.let { return it.absolutePath }
    }
    return KNOWN_FONT_FILES.firstOrNull { File(it).canRead() }
}

/** 各版本 Android 与常见定制系统上的中文字体. */
private val KNOWN_FONT_FILES = listOf(
    "/system/fonts/NotoSansCJK-Regular.ttc",
    "/system/fonts/NotoSansSC-Regular.otf",
    "/system/fonts/NotoSansHans-Regular.otf",
    "/system/fonts/DroidSansFallback.ttf",
    "/system/fonts/DroidSansChinese.ttf",
)
