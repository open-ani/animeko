/*
 * Copyright (C) 2024-2025 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.foundation

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.intl.Locale
import me.him188.ani.app.platform.createAppLocaleController

@Composable
actual fun rememberPlatformFontFamily(appLanguage: Locale?): PlatformFontFamily {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val currentLocale = Locale.current
    val localeController = remember(context) { createAppLocaleController(context) }
    val effectiveAppLanguage = remember(appLanguage, configuration, localeController) {
        appLanguage ?: localeController.languageTag?.let(::Locale)
    }
    val systemLocale = remember(configuration, currentLocale) {
        val locales = Resources.getSystem().configuration.locales
        if (!locales.isEmpty) Locale(locales[0].toLanguageTag()) else currentLocale
    }
    return remember(effectiveAppLanguage, systemLocale) {
        PlatformFontFamily(
            defaultFontFamily = null,
            localeList = cjkFallbackLocaleList(effectiveAppLanguage, systemLocale),
        )
    }
}