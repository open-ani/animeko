/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.exploration.search

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.paging.PagingData
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import me.him188.ani.app.data.models.preference.NsfwMode
import me.him188.ani.app.data.models.subject.RatingCounts
import me.him188.ani.app.data.models.subject.RatingInfo
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.app.ui.search.TestSearchState
import kotlin.test.Test
import kotlin.test.assertEquals

class SearchPageSelectResultTest {
    private val results = List(40) { index ->
        SubjectPreviewItemInfo(
            subjectId = index + 1,
            imageUrl = "https://example.com/image.jpg",
            title = "Subject ${index + 1}",
            tags = "2024 年 10 月 · 全 12 话",
            staff = null,
            actors = null,
            rating = RatingInfo(
                rank = 1,
                total = 100,
                count = RatingCounts.Zero,
                score = "7.0",
            ),
            nsfw = false,
            nsfwMode = NsfwMode.DISPLAY,
        )
    }

    @Test
    fun `selecting a cover result opens list detail layout`() = runAniComposeUiTest {
        var state by mutableStateOf(
            createTestSearchPageState(
                searchState = TestSearchState(MutableStateFlow(flowOf(PagingData.from(results)))),
            ),
        )
        setContent {
            ProvideCompositionLocalsForPreview {
                SearchPage(
                    state = state,
                    onIntent = { intent ->
                        if (intent is SearchPageIntent.SelectResult) {
                            state = state.copy(selectedItemIndex = intent.index)
                        }
                    },
                    suggestionsPager = { flowOf(PagingData.empty()) },
                    detailContent = { subjectId -> Text("Detail of $subjectId") },
                    contentWindowInsets = WindowInsets(0),
                )
            }
        }
        waitForIdle()

        onNodeWithContentDescription("Subject 3").performClick()
        waitForIdle()

        runOnIdle { assertEquals(2, state.selectedItemIndex) }
        onNodeWithText("Detail of 3").assertIsDisplayed()
        onNodeWithText("Subject 3").assertIsDisplayed()

        onNodeWithText("Subject 2").performClick()
        waitForIdle()

        runOnIdle { assertEquals(1, state.selectedItemIndex) }
        onNodeWithText("Detail of 2").assertIsDisplayed()
    }
}
