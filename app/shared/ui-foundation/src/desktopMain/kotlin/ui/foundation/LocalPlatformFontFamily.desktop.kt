/*
 * Copyright (C) 2024-2025 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.foundation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.intl.Locale
import org.jetbrains.skia.FontMgr
import java.util.concurrent.ConcurrentHashMap
import java.util.Locale as JavaLocale

private val fontFamilyAvailabilityCache = ConcurrentHashMap<String, Boolean>()

private val currentDesktopOs: DesktopOs by lazy {
    val osName = System.getProperty("os.name").orEmpty()
    when {
        osName.startsWith("Mac", ignoreCase = true) -> DesktopOs.MACOS
        osName.startsWith("Linux", ignoreCase = true) -> DesktopOs.LINUX
        else -> DesktopOs.WINDOWS
    }
}

/**
 * 从 JVM 启动属性读取宿主系统的原始语言偏好。
 *
 * `user.language` / `user.script` / `user.country` 在 JVM 启动时由宿主系统注入，
 * 不受应用内 `Locale.setDefault` 覆盖影响。
 */
private val hostSystemLocale: Locale by lazy {
    val language = System.getProperty("user.language")?.trim().orEmpty()
    if (language.isEmpty()) {
        Locale(JavaLocale.getDefault().toLanguageTag())
    } else {
        val script = System.getProperty("user.script")?.trim().orEmpty()
        val country = System.getProperty("user.country")?.trim().orEmpty()
        val tag = buildString {
            append(language)
            if (script.isNotEmpty()) {
                append('-')
                append(script)
            }
            if (country.isNotEmpty()) {
                append('-')
                append(country)
            }
        }
        Locale(tag)
    }
}

private fun isSystemFontInstalled(name: String): Boolean =
    fontFamilyAvailabilityCache.computeIfAbsent(name) { familyName ->
        runCatching {
            FontMgr.default.matchFamily(familyName).use { it.count() > 0 }
        }.getOrDefault(false)
    }

/**
 * 按当前应用语言与宿主系统语言按需选取单个实际存在的系统主字体与 [LocaleList]。
 *
 * Compose Desktop 的 `FontListFontFamily` 按字重只取第一个匹配的 `SystemFont`，后续字体会被丢弃，
 * 因此通过进程级缓存的 Skia [FontMgr] 探测候选列表并仅构造单个主 [FontFamily]。
 */
@OptIn(ExperimentalTextApi::class)
@Composable
actual fun rememberPlatformFontFamily(
    appLanguage: Locale?,
): PlatformFontFamily {
    val systemLocale = hostSystemLocale
    return remember(appLanguage, systemLocale) {
        val candidates = desktopPrimaryFontCandidates(
            os = currentDesktopOs,
            appLanguage = appLanguage,
            systemLocale = systemLocale,
        )
        val picked = candidates.firstOrNull(::isSystemFontInstalled)
        PlatformFontFamily(
            defaultFontFamily = picked?.let(::FontFamily),
            localeList = cjkFallbackLocaleList(appLanguage, systemLocale),
        )
    }
}