/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.foundation

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.intl.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

class PlatformFontFamilyTest {
    private fun Locale.tag(): String = toLanguageTag()

    @Test
    fun `english system with system language falls back to simplified chinese`() {
        val list = cjkFallbackLocaleList(appLanguage = null, systemLocale = Locale("en-US"))
        assertEquals(listOf("zh-CN"), list.localeList.map { it.tag() })
    }

    @Test
    fun `english system with explicit english falls back to simplified chinese`() {
        val list = cjkFallbackLocaleList(appLanguage = Locale("en"), systemLocale = Locale("en-US"))
        assertEquals(listOf("zh-CN"), list.localeList.map { it.tag() })
    }

    @Test
    fun `traditional chinese system with explicit english preserves traditional fallback`() {
        val twList = cjkFallbackLocaleList(appLanguage = Locale("en"), systemLocale = Locale("zh-TW"))
        assertEquals(listOf("zh-TW"), twList.localeList.map { it.tag() })

        val hkList = cjkFallbackLocaleList(appLanguage = Locale("en"), systemLocale = Locale("zh-HK"))
        assertEquals(listOf("zh-HK"), hkList.localeList.map { it.tag() })
    }

    @Test
    fun `explicit chinese app language overrides english system locale`() {
        assertEquals(
            listOf("zh-CN"),
            cjkFallbackLocaleList(appLanguage = Locale("zh-CN"), systemLocale = Locale("en-US")).localeList.map { it.tag() },
        )
        assertEquals(
            listOf("zh-TW"),
            cjkFallbackLocaleList(appLanguage = Locale("zh-TW"), systemLocale = Locale("en-US")).localeList.map { it.tag() },
        )
        assertEquals(
            listOf("zh-HK"),
            cjkFallbackLocaleList(appLanguage = Locale("zh-HK"), systemLocale = Locale("en-US")).localeList.map { it.tag() },
        )
    }

    @Test
    fun `explicit chinese script takes precedence over region`() {
        assertEquals(
            listOf("zh-TW"),
            cjkFallbackLocaleList(appLanguage = Locale("zh-Hant-SG"), systemLocale = Locale("en-US")).localeList.map { it.tag() },
        )
        assertEquals(
            listOf("zh-HK"),
            cjkFallbackLocaleList(appLanguage = Locale("zh-Hant-HK"), systemLocale = Locale("en-US")).localeList.map { it.tag() },
        )
        assertEquals(
            listOf("zh-CN"),
            cjkFallbackLocaleList(appLanguage = Locale("zh-Hans-TW"), systemLocale = Locale("en-US")).localeList.map { it.tag() },
        )
    }

    @Test
    fun `non-chinese non-english system falls back to simplified chinese`() {
        val list = cjkFallbackLocaleList(appLanguage = null, systemLocale = Locale("ja-JP"))
        assertEquals(listOf("zh-CN"), list.localeList.map { it.tag() })
    }

    @Test
    fun `windows overrides primary font only on non-chinese system or cross-script switch`() {
        // Non-Chinese system always gets explicit CJK primary font
        assertEquals(
            listOf("Microsoft YaHei UI", "Microsoft YaHei"),
            desktopPrimaryFontCandidates(DesktopOs.WINDOWS, appLanguage = null, systemLocale = Locale("en-US")),
        )
        assertEquals(
            listOf("Microsoft YaHei UI", "Microsoft YaHei"),
            desktopPrimaryFontCandidates(DesktopOs.WINDOWS, appLanguage = Locale("en"), systemLocale = Locale("en-US")),
        )
        assertEquals(
            listOf("Microsoft JhengHei UI", "Microsoft JhengHei", "Microsoft YaHei UI", "Microsoft YaHei"),
            desktopPrimaryFontCandidates(DesktopOs.WINDOWS, appLanguage = Locale("zh-HK"), systemLocale = Locale("en-US")),
        )

        // Matching Chinese system keeps platform default font (Segoe UI + native CJK fallback)
        assertEquals(
            emptyList(),
            desktopPrimaryFontCandidates(DesktopOs.WINDOWS, appLanguage = null, systemLocale = Locale("zh-CN")),
        )
        assertEquals(
            emptyList(),
            desktopPrimaryFontCandidates(DesktopOs.WINDOWS, appLanguage = Locale("en"), systemLocale = Locale("zh-CN")),
        )
        assertEquals(
            emptyList(),
            desktopPrimaryFontCandidates(DesktopOs.WINDOWS, appLanguage = Locale("en"), systemLocale = Locale("zh-TW")),
        )

        // Cross-script switch on Chinese system overrides primary font
        assertEquals(
            listOf("Microsoft JhengHei UI", "Microsoft JhengHei", "Microsoft YaHei UI", "Microsoft YaHei"),
            desktopPrimaryFontCandidates(DesktopOs.WINDOWS, appLanguage = Locale("zh-TW"), systemLocale = Locale("zh-CN")),
        )
        assertEquals(
            listOf("Microsoft YaHei UI", "Microsoft YaHei"),
            desktopPrimaryFontCandidates(DesktopOs.WINDOWS, appLanguage = Locale("zh-CN"), systemLocale = Locale("zh-TW")),
        )
    }

    @Test
    fun `macos overrides primary font only on non-chinese system or cross-script switch`() {
        assertEquals(
            listOf("PingFang SC"),
            desktopPrimaryFontCandidates(DesktopOs.MACOS, appLanguage = null, systemLocale = Locale("en-US")),
        )
        assertEquals(
            listOf("PingFang HK", "PingFang TC", "PingFang SC"),
            desktopPrimaryFontCandidates(DesktopOs.MACOS, appLanguage = Locale("zh-HK"), systemLocale = Locale("en-US")),
        )
        assertEquals(
            emptyList(),
            desktopPrimaryFontCandidates(DesktopOs.MACOS, appLanguage = Locale("en"), systemLocale = Locale("zh-TW")),
        )
        assertEquals(
            listOf("PingFang TC", "PingFang HK", "PingFang SC"),
            desktopPrimaryFontCandidates(DesktopOs.MACOS, appLanguage = Locale("zh-TW"), systemLocale = Locale("zh-CN")),
        )
    }

    @Test
    fun `linux keeps default primary font without override`() {
        assertEquals(
            emptyList(),
            desktopPrimaryFontCandidates(DesktopOs.LINUX, appLanguage = null, systemLocale = Locale("en-US")),
        )
        assertEquals(
            emptyList(),
            desktopPrimaryFontCandidates(DesktopOs.LINUX, appLanguage = Locale("zh-CN"), systemLocale = Locale("en-US")),
        )
    }

    @Test
    fun `applyPlatformFontFamily updates all baseline and emphasized typography styles`() {
        val localeList = cjkFallbackLocaleList(appLanguage = Locale("en"), systemLocale = Locale("en-US"))
        val updated = Typography().applyPlatformFontFamily(
            PlatformFontFamily(
                defaultFontFamily = FontFamily.SansSerif,
                localeList = localeList,
            ),
        )
        val allStyles = listOf(
            updated.displayLarge,
            updated.displayMedium,
            updated.displaySmall,
            updated.headlineLarge,
            updated.headlineMedium,
            updated.headlineSmall,
            updated.titleLarge,
            updated.titleMedium,
            updated.titleSmall,
            updated.bodyLarge,
            updated.bodyMedium,
            updated.bodySmall,
            updated.labelLarge,
            updated.labelMedium,
            updated.labelSmall,
            updated.displayLargeEmphasized,
            updated.displayMediumEmphasized,
            updated.displaySmallEmphasized,
            updated.headlineLargeEmphasized,
            updated.headlineMediumEmphasized,
            updated.headlineSmallEmphasized,
            updated.titleLargeEmphasized,
            updated.titleMediumEmphasized,
            updated.titleSmallEmphasized,
            updated.bodyLargeEmphasized,
            updated.bodyMediumEmphasized,
            updated.bodySmallEmphasized,
            updated.labelLargeEmphasized,
            updated.labelMediumEmphasized,
            updated.labelSmallEmphasized,
        )
        allStyles.forEach { style ->
            assertEquals(FontFamily.SansSerif, style.fontFamily)
            assertEquals(localeList, style.localeList)
        }
    }
}
