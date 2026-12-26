/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.exploration.recommend

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.paging.compose.collectAsLazyPagingItems
import me.him188.ani.app.data.models.recommend.RecommendedItemInfo
import me.him188.ani.app.data.models.recommend.RecommendedSubjectInfo
import me.him188.ani.app.data.models.subject.ContentLanguage
import me.him188.ani.app.ui.foundation.LocalContentLanguage
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.app.ui.search.createTestPager
import me.him188.ani.app.ui.search.rememberLoadErrorState
import kotlin.test.Test

/**
 * 首页推荐格子的条目名按界面语言选择.
 */
class RecommendedSubjectCardLocalizationTest {
    private val chineseTitle = "孤独摇滚！"
    private val originalTitle = "ぼっち・ざ・ろっく！"

    private val items: List<RecommendedItemInfo> = listOf(
        RecommendedSubjectInfo(
            bangumiId = 1,
            nameCn = chineseTitle,
            name = originalTitle,
            imageLarge = "",
        ),
    )

    /**
     * 在 composition 外创建, 避免每次重组都产生新的 paging 流.
     */
    private val pager = createTestPager(items)

    @Test
    fun `English UI shows original title of recommended subjects`() = runAniComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalContentLanguage provides ContentLanguage.ENGLISH) {
                ProvideCompositionLocalsForPreview {
                    RecommendationGrid()
                }
            }
        }

        onNodeWithText(originalTitle, useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText(chineseTitle, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `Chinese UI keeps showing Chinese title of recommended subjects`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                RecommendationGrid()
            }
        }

        onNodeWithText(chineseTitle, useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText(originalTitle, useUnmergedTree = true).assertDoesNotExist()
    }

    @Composable
    private fun RecommendationGrid() {
        val layoutParams = RecommendationDefaults.layoutParameters()
        val data = pager.collectAsLazyPagingItems()
        val loadError by data.rememberLoadErrorState()
        LazyVerticalGrid(
            layoutParams.gridCells,
            contentPadding = PaddingValues(0.dp),
            horizontalArrangement = layoutParams.horizontalArrangement,
            verticalArrangement = layoutParams.verticalArrangement,
        ) {
            recommendationItems(
                data = data,
                loadError = loadError,
                onClick = {},
                layoutParams = layoutParams,
            )
        }
    }
}
