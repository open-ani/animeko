/*
 * Copyright (C) 2024-2025 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.foundation

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.text.intl.LocaleList

val LocalPlatformFontFamily = compositionLocalOf<PlatformFontFamily> {
    error("No PlatformFontFamily provided")
}

@Immutable
data class PlatformFontFamily(
    /**
     * `null` for platform default font family.
     */
    val defaultFontFamily: FontFamily?,
    /**
     * Explicit locale fallback chain applied to typography styles.
     */
    val localeList: LocaleList? = null,
)

enum class DesktopOs {
    WINDOWS,
    MACOS,
    LINUX,
}

internal enum class CjkScriptPreference {
    SIMPLIFIED,
    TRADITIONAL_TW,
    TRADITIONAL_HK,
}

private fun Locale.isChinese(): Boolean {
    val lang = language.lowercase()
    return lang == "zh" || lang == "chi" || lang == "zho"
}

private fun Locale.cjkScriptPreferenceOrNull(): CjkScriptPreference? {
    if (!isChinese()) return null
    val normalizedRegion = region.uppercase()
    return when (script.lowercase()) {
        "hant" -> when (normalizedRegion) {
            "HK", "MO" -> CjkScriptPreference.TRADITIONAL_HK
            else -> CjkScriptPreference.TRADITIONAL_TW
        }
        "hans" -> CjkScriptPreference.SIMPLIFIED
        else -> when (normalizedRegion) {
            "HK", "MO" -> CjkScriptPreference.TRADITIONAL_HK
            "TW" -> CjkScriptPreference.TRADITIONAL_TW
            else -> CjkScriptPreference.SIMPLIFIED
        }
    }
}

private fun CjkScriptPreference.toLocale(): Locale = when (this) {
    CjkScriptPreference.SIMPLIFIED -> Locale("zh-CN")
    CjkScriptPreference.TRADITIONAL_TW -> Locale("zh-TW")
    CjkScriptPreference.TRADITIONAL_HK -> Locale("zh-HK")
}

private fun resolveCjkPreference(
    appLanguage: Locale?,
    systemLocale: Locale,
): CjkScriptPreference {
    val effective = appLanguage ?: systemLocale
    return effective.cjkScriptPreferenceOrNull()
        ?: systemLocale.cjkScriptPreferenceOrNull()
        ?: CjkScriptPreference.SIMPLIFIED
}

/**
 * 构建随应用语言与系统语言确定的 [LocaleList]。
 *
 * 将目标 CJK locale 置于首位（英文或非中文系统下优先遵循系统原有简/繁偏好，否则默认 `zh-CN`），
 * 供 Android / iOS 系统排版引擎在汉字缺字回退时确定性落到目标简/繁中文字库。
 */
fun cjkFallbackLocaleList(
    appLanguage: Locale?,
    systemLocale: Locale,
): LocaleList = LocaleList(resolveCjkPreference(appLanguage, systemLocale).toLocale())

/**
 * 桌面端按需介入的主字体候选列表。
 *
 * - 当宿主系统本身已是中文且与目标简/繁偏好一致时返回空列表，保留系统默认主字体与原生 CJK 回退；
 * - 仅在非中文系统（如 `en-US`）或跨简繁切换时，为 Windows 与 macOS 返回对应无衬线 CJK 主字体候选；
 * - Linux 保持默认行为（返回空列表）。
 */
fun desktopPrimaryFontCandidates(
    os: DesktopOs,
    appLanguage: Locale?,
    systemLocale: Locale,
): List<String> {
    if (os == DesktopOs.LINUX) return emptyList()
    val systemCjk = systemLocale.cjkScriptPreferenceOrNull()
    val targetCjk = resolveCjkPreference(appLanguage, systemLocale)
    if (systemCjk == targetCjk) return emptyList()
    return when (os) {
        DesktopOs.WINDOWS -> when (targetCjk) {
            CjkScriptPreference.SIMPLIFIED -> listOf(
                "Microsoft YaHei UI",
                "Microsoft YaHei",
            )
            CjkScriptPreference.TRADITIONAL_TW,
            CjkScriptPreference.TRADITIONAL_HK,
            -> listOf(
                "Microsoft JhengHei UI",
                "Microsoft JhengHei",
                "Microsoft YaHei UI",
                "Microsoft YaHei",
            )
        }
        DesktopOs.MACOS -> when (targetCjk) {
            CjkScriptPreference.SIMPLIFIED -> listOf("PingFang SC")
            CjkScriptPreference.TRADITIONAL_TW -> listOf("PingFang TC", "PingFang HK", "PingFang SC")
            CjkScriptPreference.TRADITIONAL_HK -> listOf("PingFang HK", "PingFang TC", "PingFang SC")
        }
        DesktopOs.LINUX -> emptyList()
    }
}

@Composable
expect fun rememberPlatformFontFamily(
    appLanguage: Locale?,
): PlatformFontFamily

@Composable
fun Typography.copyWithPlatformFontFamily(
    platformFontFamily: PlatformFontFamily,
): Typography = remember(this, platformFontFamily) {
    applyPlatformFontFamily(platformFontFamily)
}

internal fun Typography.applyPlatformFontFamily(
    platformFontFamily: PlatformFontFamily,
): Typography {
    val fontFamily = platformFontFamily.defaultFontFamily
    val localeList = platformFontFamily.localeList
    if (fontFamily == null && localeList == null) {
        return this
    }
    fun TextStyle.applyPlatformFont(): TextStyle = copy(
        fontFamily = fontFamily ?: this.fontFamily,
        localeList = localeList ?: this.localeList,
    )
    return copy(
        displayLarge = displayLarge.applyPlatformFont(),
        displayMedium = displayMedium.applyPlatformFont(),
        displaySmall = displaySmall.applyPlatformFont(),
        headlineLarge = headlineLarge.applyPlatformFont(),
        headlineMedium = headlineMedium.applyPlatformFont(),
        headlineSmall = headlineSmall.applyPlatformFont(),
        titleLarge = titleLarge.applyPlatformFont(),
        titleMedium = titleMedium.applyPlatformFont(),
        titleSmall = titleSmall.applyPlatformFont(),
        bodyLarge = bodyLarge.applyPlatformFont(),
        bodyMedium = bodyMedium.applyPlatformFont(),
        bodySmall = bodySmall.applyPlatformFont(),
        labelLarge = labelLarge.applyPlatformFont(),
        labelMedium = labelMedium.applyPlatformFont(),
        labelSmall = labelSmall.applyPlatformFont(),
        displayLargeEmphasized = displayLargeEmphasized.applyPlatformFont(),
        displayMediumEmphasized = displayMediumEmphasized.applyPlatformFont(),
        displaySmallEmphasized = displaySmallEmphasized.applyPlatformFont(),
        headlineLargeEmphasized = headlineLargeEmphasized.applyPlatformFont(),
        headlineMediumEmphasized = headlineMediumEmphasized.applyPlatformFont(),
        headlineSmallEmphasized = headlineSmallEmphasized.applyPlatformFont(),
        titleLargeEmphasized = titleLargeEmphasized.applyPlatformFont(),
        titleMediumEmphasized = titleMediumEmphasized.applyPlatformFont(),
        titleSmallEmphasized = titleSmallEmphasized.applyPlatformFont(),
        bodyLargeEmphasized = bodyLargeEmphasized.applyPlatformFont(),
        bodyMediumEmphasized = bodyMediumEmphasized.applyPlatformFont(),
        bodySmallEmphasized = bodySmallEmphasized.applyPlatformFont(),
        labelLargeEmphasized = labelLargeEmphasized.applyPlatformFont(),
        labelMediumEmphasized = labelMediumEmphasized.applyPlatformFont(),
        labelSmallEmphasized = labelSmallEmphasized.applyPlatformFont(),
    )
}