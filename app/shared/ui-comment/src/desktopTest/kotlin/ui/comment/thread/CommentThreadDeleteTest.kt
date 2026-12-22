/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.comment.thread

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import me.him188.ani.app.data.models.UserInfo
import me.him188.ani.app.navigation.CommentThreadTarget
import me.him188.ani.app.tools.LocalTimeFormatter
import me.him188.ani.app.tools.TimeFormatter
import me.him188.ani.app.ui.comment.CommentContextMenuTestTags
import me.him188.ani.app.ui.comment.CommentDeleteDialogTestTags
import me.him188.ani.app.ui.comment.CommentDeleteHost
import me.him188.ani.app.ui.comment.CommentDeleteRequest
import me.him188.ani.app.ui.comment.CommentDeleteState
import me.him188.ani.app.ui.comment.CommentItemTestFixtures
import me.him188.ani.app.ui.comment.CommentItemTestTags
import me.him188.ani.app.ui.comment.CommentReportState
import me.him188.ani.app.ui.comment.CommentState
import me.him188.ani.app.ui.comment.UIComment
import me.him188.ani.app.ui.comment.UICommentSource
import me.him188.ani.app.ui.comment.UIRichText
import me.him188.ani.app.ui.comment.createTestCommentState
import me.him188.ani.app.ui.comment.createTestCommentThreadState
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.app.ui.richtext.UIRichElement
import me.him188.ani.utils.platform.annotations.TestOnly
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours

/**
 * 在评论详情里删除自己的评论: 菜单入口只对可删除的评论出现, 确认后回复从楼里消失, 删掉根评论则关闭详情.
 */
@OptIn(TestOnly::class)
class CommentThreadDeleteTest {
    private val rootStableId = "ani:root"

    private fun comment(
        stableId: String,
        nickname: String,
        canDelete: Boolean = false,
        replyCount: Int = 0,
    ) = UIComment(
        id = stableId.hashCode().toLong(),
        stableId = stableId,
        author = UserInfo(id = nickname, username = nickname, nickname = nickname, avatarUrl = null),
        content = UIRichText(listOf(UIRichElement.AnnotatedText(listOf(UIRichElement.Annotated.Text("text $stableId"))))),
        createdAt = (CommentItemTestFixtures.fixedNow - 1.hours).toEpochMilliseconds(),
        reactions = emptyList(),
        briefReplies = emptyList(),
        replyCount = replyCount,
        rating = null,
        source = UICommentSource.ANI,
        sourceCommentId = stableId.substringAfter(':'),
        canReply = true,
        canDelete = canDelete,
    )

    private class Harness(
        val host: CommentThreadHost,
        val listState: CommentState,
    ) {
        val deleted = mutableListOf<CommentDeleteRequest>()
        var listRefreshes = 0
    }

    /**
     * 像评论列表所在的页面那样接线: 宿主里开着 [root] 的 thread, 删除成功后由 [onCommentDeleted] 更新列表与 thread.
     */
    private fun ComposeUiTest.setThread(root: UIComment, replies: List<UIComment>): Harness {
        lateinit var harness: Harness
        setContent {
            ProvideCompositionLocalsForPreview {
                CompositionLocalProvider(
                    LocalTimeFormatter provides TimeFormatter(getTimeNow = { CommentItemTestFixtures.fixedNow }),
                ) {
                    val scope = rememberCoroutineScope()
                    harness = remember {
                        val host = CommentThreadHost { key, snapshot ->
                            createTestCommentThreadState(scope, key = key, root = snapshot, replies = replies, snapshot = snapshot)
                        }
                        host.open(CommentThreadKey(CommentThreadTarget.Episode(1, 1), root.stableId), snapshot = root)
                        Harness(host, createTestCommentState(scope, listOf(root)))
                    }
                    val reportState = remember {
                        CommentReportState(onSubmitReport = { _, _, _ -> }, backgroundScope = scope)
                    }
                    val deleteState = remember {
                        CommentDeleteState(
                            onDelete = { request ->
                                harness.deleted += request
                                harness.host.onCommentDeleted(
                                    request,
                                    listState = harness.listState,
                                    refreshList = { harness.listRefreshes++ },
                                )
                            },
                            backgroundScope = scope,
                        )
                    }
                    harness.host.current?.let { thread ->
                        CommentThreadPane(
                            state = thread,
                            onClickUrl = {},
                            onClickImage = {},
                            onReply = {},
                            modifier = Modifier.fillMaxSize(),
                            reportState = reportState,
                            deleteState = deleteState,
                        )
                    }
                    CommentDeleteHost(deleteState)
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

    private fun ComposeUiTest.openMenuOf(itemTag: String) {
        onNode(hasTestTag(CommentItemTestTags.MoreButton) and hasAnyAncestor(hasTestTag(itemTag))).performClick()
        waitForIdle()
    }

    @Test
    fun `own reply is deleted from the thread after confirming`() = runAniComposeUiTest {
        val mine = comment("ani:2", "me", canDelete = true)
        val harness = setThread(
            root = comment(rootStableId, "author", replyCount = 2),
            replies = listOf(mine, comment("ani:3", "other")),
        )
        awaitTag(CommentThreadTestTags.reply("ani:2"))
        runOnIdle { harness.host.current?.selectReplyTarget(mine) }

        openMenuOf(CommentThreadTestTags.reply("ani:2"))
        // 自己的回复: 删除, 没有举报
        onAllNodesWithTag(CommentContextMenuTestTags.Report).assertCountEquals(0)
        onNodeWithTag(CommentContextMenuTestTags.Delete).performClick()
        awaitTag(CommentDeleteDialogTestTags.Dialog)
        runOnIdle { assertEquals(emptyList(), harness.deleted) }
        onNodeWithTag(CommentDeleteDialogTestTags.Confirm).performClick()

        awaitNoTag(CommentThreadTestTags.reply("ani:2"))
        onNodeWithTag(CommentThreadTestTags.reply("ani:3")).assertExists()
        runOnIdle {
            assertEquals(listOf(CommentDeleteRequest(mine, rootStableId)), harness.deleted)
            val thread = assertNotNull(harness.host.current)
            // 回复数减一, 被删的回复不再是回复对象; 列表刷新以更新根评论的回复数与简要回复
            assertEquals(1, thread.replyTotal)
            assertNull(thread.replyTarget)
            assertEquals(1, harness.listRefreshes)
        }
    }

    @Test
    fun `replies of other users offer report but not delete`() = runAniComposeUiTest {
        setThread(
            root = comment(rootStableId, "author", replyCount = 1),
            replies = listOf(comment("ani:3", "other")),
        )
        awaitTag(CommentThreadTestTags.reply("ani:3"))

        openMenuOf(CommentThreadTestTags.reply("ani:3"))
        onNodeWithTag(CommentContextMenuTestTags.Report).assertExists()
        onAllNodesWithTag(CommentContextMenuTestTags.Delete).assertCountEquals(0)
    }

    @Test
    fun `deleting the own root warns about its replies and closes the thread`() = runAniComposeUiTest {
        val root = comment(rootStableId, "me", canDelete = true, replyCount = 7)
        val harness = setThread(root, replies = listOf(comment("ani:3", "other")))
        awaitTag(CommentThreadTestTags.reply("ani:3"))

        openMenuOf(CommentThreadTestTags.Root)
        onNodeWithTag(CommentContextMenuTestTags.Delete).performClick()
        awaitTag(CommentDeleteDialogTestTags.Dialog)
        // 确认框提到会一并不再显示的回复数
        onNodeWithText("7", substring = true).assertExists()
        onNodeWithTag(CommentDeleteDialogTestTags.Confirm).performClick()

        awaitNoTag(CommentThreadTestTags.Pane)
        runOnIdle {
            assertEquals(listOf(CommentDeleteRequest(root, rootStableId = null)), harness.deleted)
            assertNull(harness.host.current)
            // 根评论直接从列表里去掉, 不必重新加载
            assertEquals(0, harness.listRefreshes)
        }
    }
}
