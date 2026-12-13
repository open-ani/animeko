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
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.text.intl.Locale
import me.him188.ani.app.data.models.subject.ContentLanguage

/**
 * 当前界面语言对应的条目内容语言, 由 App 根组件按实际生效的 locale 提供.
 *
 * 未提供时使用 [ContentLanguage.CHINESE]: 预览与测试无需额外接线.
 */
val LocalContentLanguage: ProvidableCompositionLocal<ContentLanguage> =
    compositionLocalOf { ContentLanguage.CHINESE }

/**
 * 按当前界面语言判断条目内容语言.
 */
@Composable
fun rememberContentLanguage(): ContentLanguage =
    ContentLanguage.fromLanguageTag(Locale.current.language)
