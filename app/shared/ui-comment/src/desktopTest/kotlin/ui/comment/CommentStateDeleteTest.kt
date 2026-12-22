/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.comment

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.paging.cachedIn
import androidx.paging.compose.collectAsLazyPagingItemsWithLifecycle
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.foundation.stateOf
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [CommentState.markDeleted] 在真实分页 (多页, `cachedIn`) 上的行为: 评论从列表里消失, 而列表不重新加载.
 */
class CommentStateDeleteTest {
    private fun comment(index: Int) = UIComment(
        id = index.toLong(),
        stableId = "ani:$index",
        author = null,
        content = UIRichText(emptyList()),
        createdAt = 0,
        reactions = emptyList(),
        briefReplies = emptyList(),
        replyCount = 0,
        rating = null,
        source = UICommentSource.ANI,
    )

    /**
     * 每页 [PAGE_SIZE] 条, 共 [total] 条. 记录加载过的页, 用来确认删除没有触发重新加载.
     */
    private inner class FakeSource(private val total: Int, private val loads: MutableList<Int>) : PagingSource<Int, UIComment>() {
        override fun getRefreshKey(state: PagingState<Int, UIComment>): Int? = null

        override suspend fun load(params: LoadParams<Int>): LoadResult<Int, UIComment> {
            val start = params.key ?: 0
            loads += start
            val end = minOf(start + PAGE_SIZE, total)
            return LoadResult.Page(
                data = (start until end).map { comment(it) },
                prevKey = null,
                nextKey = end.takeIf { it < total },
            )
        }
    }

    private class Harness(val state: CommentState, val loads: List<Int>)

    private fun ComposeUiTest.setList(total: Int): Harness {
        val loads = mutableListOf<Int>()
        lateinit var harness: Harness
        setContent {
            ProvideCompositionLocalsForPreview {
                val scope = rememberCoroutineScope()
                harness = remember {
                    Harness(
                        CommentState(
                            list = Pager(PagingConfig(pageSize = PAGE_SIZE, initialLoadSize = PAGE_SIZE)) {
                                FakeSource(total, loads)
                            }.flow.cachedIn(scope),
                            countState = stateOf(total),
                            onSubmitCommentReaction = { _, _, _ -> },
                            backgroundScope = scope,
                        ),
                        loads,
                    )
                }
                val items = harness.state.list.collectAsLazyPagingItemsWithLifecycle()
                CommentColumn(items, Modifier.fillMaxSize(), pullToRefreshEnabled = false) { _, item ->
                    Text(item.stableId, Modifier.height(48.dp).testTag(item.stableId))
                }
            }
        }
        return harness
    }

    private fun ComposeUiTest.awaitTag(tag: String) {
        waitUntil(timeoutMillis = 10_000) { onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun ComposeUiTest.awaitNoTag(tag: String) {
        waitUntil(timeoutMillis = 10_000) { onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun `deleted comments leave the paged list without reloading it`() = runAniComposeUiTest {
        val harness = setList(total = 6)
        awaitTag("ani:0")
        awaitTag("ani:5")
        val loadsBefore = runOnIdle { harness.loads.toList() }

        runOnIdle { harness.state.markDeleted("ani:1") }
        awaitNoTag("ani:1")
        onNodeWithTag("ani:0").assertExists()
        onNodeWithTag("ani:2").assertExists()

        // 再删一条: 之前删掉的那条不会回来
        runOnIdle { harness.state.markDeleted("ani:4") }
        awaitNoTag("ani:4")
        awaitNoTag("ani:1")
        onNodeWithTag("ani:5").assertExists()

        runOnIdle { assertEquals(loadsBefore, harness.loads) }
    }

    private companion object {
        const val PAGE_SIZE = 3
    }
}
