/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.exploration.search

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.runBlocking
import me.him188.ani.app.data.models.subject.CanonicalTagKind
import me.him188.ani.app.data.models.subject.ContentLanguage
import me.him188.ani.app.ui.foundation.LocalContentLanguage
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.exploration_search_filter_genre
import org.jetbrains.compose.resources.getString
import kotlin.test.Test

/**
 * 筛选候选项的值是 Bangumi 公共标签名 (同时作为查询参数), 显示时按界面语言本地化.
 */
class SearchFilterChipLocalizationTest {
    private val chineseTag = "奇幻"
    private val englishTag = "Fantasy"

    private val state = SearchFilterChipState(
        kind = CanonicalTagKind.Genre,
        values = listOf(chineseTag, "科幻"),
        selected = emptyList(),
    )

    @Test
    fun `English UI shows English tag names in filter dropdown`() = runAniComposeUiTest {
        val genreLabel = runBlocking { getString(Lang.exploration_search_filter_genre) }
        setContent {
            CompositionLocalProvider(LocalContentLanguage provides ContentLanguage.ENGLISH) {
                ProvideCompositionLocalsForPreview {
                    SearchFilterChip(
                        state = state,
                        onClickItemText = {},
                        onCheckedChange = {},
                    )
                }
            }
        }

        onNodeWithText(genreLabel).performClick()

        onNodeWithText(englishTag, useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText(chineseTag, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `Chinese UI keeps showing Chinese tag names in filter dropdown`() = runAniComposeUiTest {
        val genreLabel = runBlocking { getString(Lang.exploration_search_filter_genre) }
        setContent {
            ProvideCompositionLocalsForPreview {
                SearchFilterChip(
                    state = state,
                    onClickItemText = {},
                    onCheckedChange = {},
                )
            }
        }

        onNodeWithText(genreLabel).performClick()

        onNodeWithText(chineseTag, useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText(englishTag, useUnmergedTree = true).assertDoesNotExist()
    }
}
