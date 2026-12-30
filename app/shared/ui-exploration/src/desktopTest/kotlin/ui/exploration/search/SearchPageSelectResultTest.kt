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
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.paging.PagingData
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import me.him188.ani.app.data.models.preference.NsfwMode
import me.him188.ani.app.data.models.subject.RatingCounts
import me.him188.ani.app.data.models.subject.RatingInfo
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.AniComposeUiTest
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.exploration_search_back_to_top
import me.him188.ani.app.ui.lang.exploration_search_filter_year_all
import me.him188.ani.app.ui.lang.exploration_search_results_shown
import me.him188.ani.app.ui.search.TestSearchState
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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

    private inner class Fixture {
        var state by mutableStateOf(
            createTestSearchPageState(
                searchState = TestSearchState(MutableStateFlow(flowOf(PagingData.from(results)))),
            ),
        )
        lateinit var gridState: LazyGridState

        /** 与 SearchViewModel 处理这两个 intent 的方式相同. */
        fun onIntent(intent: SearchPageIntent) {
            when (intent) {
                is SearchPageIntent.SelectResult -> state = state.copy(selectedItemIndex = intent.index)
                SearchPageIntent.ClearSelection -> state = state.copy(selectedItemIndex = -1)
                else -> {}
            }
        }

        /** 网格里正在显示的结果, subjectId 为 key. */
        fun visibleResults(): Map<Int, LazyGridItemInfo> =
            gridState.layoutInfo.visibleItemsInfo.mapNotNull { item -> item.subjectId?.let { it to item } }.toMap()

        /** 结果列表当前有几列. */
        fun columnCount(): Int = visibleResults().values.map { it.column }.distinct().size

        /** 列表底部有没有被截断的结果. */
        fun hasResultCutOffAtBottom(): Boolean {
            val viewportHeight = gridState.layoutInfo.viewportSize.height
            return visibleResults().values.any { it.offset.y + it.size.height > viewportHeight }
        }

        /**
         * 滚动结果列表, 让第一行没有完整显示的结果只露出上半部分, 返回这一行的最后一个结果.
         */
        fun cutOffRowAtBottom(): Int {
            val viewportHeight = gridState.layoutInfo.viewportSize.height
            val row = visibleResults().values
                .filter { it.offset.y + it.size.height > viewportHeight }
                .groupBy { it.row }
                .minBy { (row, _) -> row }
                .value
            val item = row.maxBy { it.column }
            gridState.dispatchRawDelta((item.offset.y + item.size.height / 2 - viewportHeight).toFloat())
            return item.subjectId!!
        }

        private val LazyGridItemInfo.subjectId: Int?
            get() = (key as? String)?.takeIf { it.startsWith("search-result-") }
                ?.substringAfterLast('-')?.toIntOrNull()
    }

    private fun AniComposeUiTest.showSearchPage(): Fixture {
        val fixture = Fixture()
        setContent {
            fixture.gridState = rememberLazyGridState()
            ProvideCompositionLocalsForPreview {
                SearchPage(
                    state = fixture.state,
                    onIntent = fixture::onIntent,
                    suggestionsPager = { flowOf(PagingData.empty()) },
                    detailContent = { subjectId -> Text("Detail of $subjectId") },
                    gridState = fixture.gridState,
                    contentWindowInsets = WindowInsets(0),
                )
            }
        }
        waitForIdle()
        return fixture
    }

    /**
     * 卡片在列表里露出的比例, 1 为完整显示.
     * 语义树里的 bounds 已经按列表的范围裁剪过, size 则是卡片本身的大小.
     */
    private fun shownFraction(card: SemanticsNodeInteraction): Float {
        val node = card.fetchSemanticsNode()
        return node.boundsInRoot.height / node.size.height
    }

    /** PREVIEW 布局里的结果卡片. */
    private fun AniComposeUiTest.previewCard(subjectId: Int) = onNodeWithText("Subject $subjectId")

    /** COVER 布局里的结果卡片. */
    private fun AniComposeUiTest.coverCard(subjectId: Int) = onNodeWithContentDescription("Subject $subjectId")

    /** PREVIEW 布局里结果卡片露出的比例. */
    private fun AniComposeUiTest.shownFraction(subjectId: Int): Float = shownFraction(previewCard(subjectId))

    /**
     * 让列表里第一行没有完整显示的结果只露出一半, 然后用鼠标点击这一行的最后一个结果.
     * 在桌面端, 按下时这个结果会获得焦点, Compose 随即开始用动画把它滚动到可见.
     */
    private fun AniComposeUiTest.clickResultCutOffAtBottom(
        fixture: Fixture,
        card: (subjectId: Int) -> SemanticsNodeInteraction = { previewCard(it) },
    ): Int {
        runOnIdle {
            // 列表底部正好是一个结果的下边缘时, 先滚动一点, 让下一行露出来
            if (!fixture.hasResultCutOffAtBottom()) {
                fixture.gridState.dispatchRawDelta(fixture.gridState.layoutInfo.viewportSize.height / 4f)
            }
        }
        waitForIdle()
        val target = runOnIdle { fixture.cutOffRowAtBottom() }
        waitForIdle()
        val shown = runOnIdle { shownFraction(card(target)) }
        assertTrue(shown > 0f && shown < 1f, "Subject $target should be cut off at the bottom, shown: $shown")

        card(target).performMouseInput { click() }
        waitForIdle()
        return target
    }

    /**
     * 在只有列表栏的多列布局中选择一个结果后, 详情栏打开, 列表栏变窄成一列 PREVIEW, 选中的结果仍要完整显示在列表里.
     */
    private fun AniComposeUiTest.assertSelectionOpenedDetailPane(fixture: Fixture, target: Int) {
        runOnIdle { assertEquals(target - 1, fixture.state.selectedItemIndex) }
        onNodeWithText("Detail of $target").assertIsDisplayed()
        runOnIdle {
            assertEquals(1, fixture.columnCount())
            assertEquals(1f, shownFraction(target), 0.01f, "Subject $target should be fully shown in the list pane")
        }
    }

    /**
     * 列表没有移动, 停在顶部: 筛选栏和 summary (结果数, 切换布局, 排序) 完整显示, 也没有回到顶部的按钮.
     */
    private fun AniComposeUiTest.assertListStaysAtTop(fixture: Fixture) {
        runOnIdle {
            assertEquals(0, fixture.gridState.firstVisibleItemIndex)
            assertEquals(0, fixture.gridState.firstVisibleItemScrollOffset)
        }
        val filterChip = runBlocking { getString(Lang.exploration_search_filter_year_all) }
        val resultCount = runBlocking { getString(Lang.exploration_search_results_shown, results.size) }
        runOnIdle {
            assertEquals(1f, shownFraction(onNodeWithText(filterChip)), 0.01f, "Filter chips should be fully shown")
            assertEquals(1f, shownFraction(onNodeWithText(resultCount)), 0.01f, "Summary should be fully shown")
            assertEquals(
                1f,
                shownFraction(onNodeWithContentDescription(SearchResultLayoutKind.PREVIEW.name)),
                0.01f,
                "Layout button should be fully shown",
            )
        }
        val backToTop = runBlocking { getString(Lang.exploration_search_back_to_top) }
        onNodeWithContentDescription(backToTop).assertDoesNotExist()
    }

    private fun AniComposeUiTest.clearSelection(fixture: Fixture) {
        // 详情栏的返回按钮: 清除选中项, 列表栏回到全宽, 布局仍然是 PREVIEW
        runOnIdle { fixture.onIntent(SearchPageIntent.ClearSelection) }
        waitForIdle()
    }

    @Test
    fun `selecting a cover result opens list detail layout`() = runAniComposeUiTest {
        val fixture = showSearchPage()

        coverCard(3).performClick()
        waitForIdle()

        runOnIdle { assertEquals(2, fixture.state.selectedItemIndex) }
        onNodeWithText("Detail of 3").assertIsDisplayed()
        onNodeWithText("Subject 3").assertIsDisplayed()

        onNodeWithText("Subject 2").performClick()
        waitForIdle()

        runOnIdle { assertEquals(1, fixture.state.selectedItemIndex) }
        onNodeWithText("Detail of 2").assertIsDisplayed()
    }

    @Test
    fun `selecting a cover result pushed below the list scrolls just enough to show it`() = runAniComposeUiTest {
        val fixture = showSearchPage()

        coverCard(3).performMouseInput { click() }
        waitForIdle()

        // 换成一列 PREVIEW 后, Subject 3 排在筛选栏, summary, Subject 1 和 2 下面, 被列表底部截断.
        // 列表只滚动到它完整显示, 它上面的 Subject 1 和 2 仍然完整显示.
        assertSelectionOpenedDetailPane(fixture, 3)
        runOnIdle {
            assertEquals(1f, shownFraction(1), 0.01f, "Subject 1 should still be fully shown")
            assertEquals(1f, shownFraction(2), 0.01f, "Subject 2 should still be fully shown")
        }
    }

    @Test
    fun `selecting the first cover result keeps the filter chips and summary in view`() = runAniComposeUiTest {
        val fixture = showSearchPage()

        coverCard(1).performMouseInput { click() }
        waitForIdle()

        assertSelectionOpenedDetailPane(fixture, 1)
        assertListStaysAtTop(fixture)
    }

    @Test
    fun `selecting the first result in the preview layout keeps the filter chips and summary in view`() =
        runAniComposeUiTest {
            val fixture = showSearchPage()
            onNodeWithContentDescription(SearchResultLayoutKind.COVER.name).performClick() // 切换布局的按钮
            waitForIdle()
            runOnIdle { assertTrue(fixture.columnCount() > 1) }

            previewCard(1).performMouseInput { click() }
            waitForIdle()

            assertSelectionOpenedDetailPane(fixture, 1)
            assertListStaysAtTop(fixture)
        }

    @Test
    fun `selecting a cover result cut off at the bottom`() = runAniComposeUiTest {
        val fixture = showSearchPage()

        val target = clickResultCutOffAtBottom(fixture) { coverCard(it) }

        assertSelectionOpenedDetailPane(fixture, target)
    }

    // #3846
    @Test
    fun `selecting a result cut off at the bottom after clearing the selection`() = runAniComposeUiTest {
        val fixture = showSearchPage()
        coverCard(3).performClick()
        waitForIdle()
        onNodeWithText("Detail of 3").assertIsDisplayed()
        clearSelection(fixture)
        onNodeWithText("Detail of 3").assertDoesNotExist()
        runOnIdle { assertTrue(fixture.columnCount() > 1) }

        val target = clickResultCutOffAtBottom(fixture)

        assertSelectionOpenedDetailPane(fixture, target)
    }

    // #3846
    @Test
    fun `selecting a result cut off at the bottom after switching to the preview layout`() = runAniComposeUiTest {
        val fixture = showSearchPage()
        onNodeWithContentDescription(SearchResultLayoutKind.COVER.name).performClick() // 切换布局的按钮
        waitForIdle()
        runOnIdle { assertTrue(fixture.columnCount() > 1) }

        val target = clickResultCutOffAtBottom(fixture)

        assertSelectionOpenedDetailPane(fixture, target)
    }

    @Test
    fun `selecting a fully shown result after switching to the preview layout`() = runAniComposeUiTest {
        val fixture = showSearchPage()
        onNodeWithContentDescription(SearchResultLayoutKind.COVER.name).performClick()
        waitForIdle()

        // 完整显示的结果中最后一个. 列表变成一列后, 它会被挤到列表下方, 看不到
        val target = runOnIdle {
            assertTrue(fixture.columnCount() > 1)
            fixture.visibleResults().keys.filter { shownFraction(it) > 0.99f }.max()
        }
        previewCard(target).performMouseInput { click() }
        waitForIdle()

        assertSelectionOpenedDetailPane(fixture, target)
    }

    @Test
    fun `selecting the last fully shown cover result`() = runAniComposeUiTest {
        val fixture = showSearchPage()

        // 完整显示的封面中最后一个. 换成一列 PREVIEW 后, 它会被挤到列表下方, 看不到
        val target = runOnIdle {
            assertTrue(fixture.columnCount() > 1)
            fixture.visibleResults().keys.filter { shownFraction(coverCard(it)) > 0.99f }.max()
        }
        coverCard(target).performMouseInput { click() }
        waitForIdle()

        assertSelectionOpenedDetailPane(fixture, target)
    }

    @Test
    fun `selecting a result cut off at the bottom while the detail pane is open scrolls it into view`() =
        runAniComposeUiTest {
            val fixture = showSearchPage()
            coverCard(3).performClick()
            waitForIdle()
            onNodeWithText("Detail of 3").assertIsDisplayed()

            val target = clickResultCutOffAtBottom(fixture)

            runOnIdle { assertEquals(target - 1, fixture.state.selectedItemIndex) }
            onNodeWithText("Detail of $target").assertIsDisplayed()
            runOnIdle {
                assertEquals(1f, shownFraction(target), 0.01f, "Subject $target should be scrolled into view")
            }
        }
}
