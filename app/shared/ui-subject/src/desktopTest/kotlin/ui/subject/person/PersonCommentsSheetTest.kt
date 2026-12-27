/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.person

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.CoroutineScope
import me.him188.ani.app.data.models.UserInfo
import me.him188.ani.app.data.models.person.PersonCommentTarget
import me.him188.ani.app.domain.comment.CommentContext
import me.him188.ani.app.domain.comment.CommentImageStatusResult
import me.him188.ani.app.domain.comment.CommentImageUploadResult
import me.him188.ani.app.domain.comment.CommentSendResult
import me.him188.ani.app.ui.comment.CommentContextMenuTestTags
import me.him188.ani.app.ui.comment.CommentDeleteDialogTestTags
import me.him188.ani.app.ui.comment.CommentDeleteHost
import me.him188.ani.app.ui.comment.CommentDeleteRequest
import me.him188.ani.app.ui.comment.CommentDeleteState
import me.him188.ani.app.ui.comment.CommentEditorState
import me.him188.ani.app.ui.comment.CommentItemTestTags
import me.him188.ani.app.ui.comment.CommentReportState
import me.him188.ani.app.ui.comment.UIComment
import me.him188.ani.app.ui.comment.UICommentSource
import me.him188.ani.app.ui.comment.UIRichText
import me.him188.ani.app.ui.comment.createTestCommentState
import me.him188.ani.app.ui.comment.createTestCommentThreadState
import me.him188.ani.app.ui.comment.thread.CommentThreadHost
import me.him188.ani.app.ui.comment.thread.onCommentDeleted
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.foundation.stateOf
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.app.ui.richtext.UIRichElement
import me.him188.ani.utils.platform.annotations.TestOnly
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 人物评论 sheet 的交互: "写评论" 与点击 Ani 评论回复都把编辑器指向正确的目标; Bangumi 评论只读; 自己的评论可以删除.
 */
@OptIn(TestOnly::class)
class PersonCommentsSheetTest {
    private val target = PersonCommentTarget.Person(42)

    private val deleted = mutableListOf<CommentDeleteRequest>()

    private fun createState(scope: CoroutineScope, comments: List<UIComment>): PeopleCommentsState {
        val commentState = createTestCommentState(scope, comments)
        val threadHost = CommentThreadHost { key, snapshot ->
            createTestCommentThreadState(scope, key = key, root = snapshot, replies = emptyList(), snapshot = snapshot)
        }
        return PeopleCommentsState(
            target = target,
            commentState = commentState,
            reportState = CommentReportState(onSubmitReport = { _, _, _ -> }, backgroundScope = scope),
            // 与 view model 的接线一致: 服务端删除成功后更新列表与打开着的 thread
            deleteState = CommentDeleteState(
                onDelete = { request ->
                    deleted += request
                    threadHost.onCommentDeleted(request, listState = commentState, refreshList = {})
                },
                backgroundScope = scope,
            ),
            editorState = CommentEditorState(
                showExpandEditCommentButton = false,
                initialEditExpanded = false,
                panelTitle = stateOf("Person 42"),
                stickers = stateOf(emptyList()),
                richTextRenderer = { UIRichText(emptyList()) },
                onSend = { _, _ -> CommentSendResult.Ok },
                onUploadImage = { CommentImageUploadResult.Ready("https://example.com/image.webp") },
                onCheckImageStatus = { CommentImageStatusResult.Ok(emptyMap()) },
                backgroundScope = scope,
            ),
            originalCommentsUrl = "https://bgm.tv/person/42",
            threadHost = threadHost,
            onRefresh = {},
        )
    }

    private fun androidx.compose.ui.test.ComposeUiTest.setSheet(comments: List<UIComment>): () -> PeopleCommentsState {
        lateinit var state: PeopleCommentsState
        setContent {
            ProvideCompositionLocalsForPreview {
                val scope = rememberCoroutineScope()
                state = remember { createState(scope, comments) }
                PersonCommentsSheetContent(state, onClickImage = {})
                // 确认框由页面级宿主渲染, 不在 sheet 内容里
                CommentDeleteHost(state.deleteState)
            }
        }
        return { state }
    }

    @Test
    fun `write comment button starts a new comment for the target`() = runAniComposeUiTest {
        val state = setSheet(listOf(aniComment(), bangumiComment()))

        onNodeWithTag(PersonCommentsSheetTestTags.WriteComment).performClick()
        waitForIdle()

        assertEquals(CommentContext.PersonComment(target), state().editorState.currentSendTarget)
    }

    @Test
    fun `clicking an ani comment starts a reply to it`() = runAniComposeUiTest {
        val state = setSheet(listOf(aniComment(), bangumiComment()))
        assertNull(state().editorState.currentSendTarget)

        onNodeWithText(ANI_CONTENT, substring = true).performClick()
        waitForIdle()

        assertEquals(CommentContext.PersonCommentReply(target, "ani-uuid"), state().editorState.currentSendTarget)
    }

    @Test
    fun `bangumi comments are read-only`() = runAniComposeUiTest {
        val state = setSheet(listOf(bangumiComment()))

        // 只读: 没有点赞/贴纸等操作行, 点击正文也不会进入回复
        onAllNodesWithTag(CommentItemTestTags.Actions).assertCountEquals(0)
        onNodeWithText(BANGUMI_CONTENT, substring = true).performClick()
        waitForIdle()

        assertNull(state().editorState.currentSendTarget)
    }

    @Test
    fun `own comment offers delete instead of report and leaves the list once deleted`() = runAniComposeUiTest {
        setSheet(listOf(aniComment(canDelete = true), bangumiComment()))

        // 只有 Ani 评论有操作行, 所以 "更多" 按钮只有一个
        onNodeWithTag(CommentItemTestTags.MoreButton).performClick()
        waitForIdle()
        onAllNodesWithTag(CommentContextMenuTestTags.Report).assertCountEquals(0)
        onNodeWithTag(CommentContextMenuTestTags.Delete).performClick()
        waitForIdle()
        // 确认之前不删除
        assertEquals(emptyList(), deleted)
        onNodeWithTag(CommentDeleteDialogTestTags.Confirm).performClick()

        waitUntil(timeoutMillis = 10_000) {
            onAllNodesWithText(ANI_CONTENT, substring = true).fetchSemanticsNodes().isEmpty()
        }
        assertEquals(listOf("ani-uuid" to null), deleted.map { it.comment.sourceCommentId to it.rootStableId })
        onNodeWithText(BANGUMI_CONTENT, substring = true).assertExists()
        onAllNodesWithTag(CommentDeleteDialogTestTags.Dialog).assertCountEquals(0)
    }

    @Test
    fun `cancelling the confirmation keeps the comment`() = runAniComposeUiTest {
        setSheet(listOf(aniComment(canDelete = true)))

        onNodeWithTag(CommentItemTestTags.MoreButton).performClick()
        waitForIdle()
        onNodeWithTag(CommentContextMenuTestTags.Delete).performClick()
        waitForIdle()
        onNodeWithTag(CommentDeleteDialogTestTags.Cancel).performClick()
        waitForIdle()

        assertEquals(emptyList(), deleted)
        onAllNodesWithTag(CommentDeleteDialogTestTags.Dialog).assertCountEquals(0)
        onNodeWithText(ANI_CONTENT, substring = true).assertExists()
    }

    @Test
    fun `comments of other users offer report but not delete`() = runAniComposeUiTest {
        setSheet(listOf(aniComment()))

        onNodeWithTag(CommentItemTestTags.MoreButton).performClick()
        waitForIdle()
        onNodeWithTag(CommentContextMenuTestTags.Report).assertExists()
        onAllNodesWithTag(CommentContextMenuTestTags.Delete).assertCountEquals(0)
    }

    private fun aniComment(canDelete: Boolean = false) = UIComment(
        id = 1,
        stableId = "ani:ani-uuid",
        author = UserInfo(id = "user-1", username = null, nickname = "Ani 用户"),
        content = text(ANI_CONTENT),
        createdAt = 1_700_000_000_000L,
        reactions = emptyList(),
        briefReplies = emptyList(),
        replyCount = 0,
        rating = null,
        source = UICommentSource.ANI,
        sourceCommentId = "ani-uuid",
        canReply = true,
        rawContent = ANI_CONTENT,
        canDelete = canDelete,
    )

    private fun bangumiComment() = UIComment(
        id = 2,
        stableId = "bangumi:2",
        author = UserInfo(id = "20", username = null, nickname = "Bangumi 用户"),
        content = text(BANGUMI_CONTENT),
        createdAt = 1_700_000_000_000L,
        reactions = emptyList(),
        briefReplies = emptyList(),
        replyCount = 0,
        rating = null,
        source = UICommentSource.BANGUMI,
        sourceCommentId = "2",
        canReply = false,
        rawContent = BANGUMI_CONTENT,
    )

    private fun text(content: String) = UIRichText(
        listOf(UIRichElement.AnnotatedText(listOf(UIRichElement.Annotated.Text(content)))),
    )

    private companion object {
        const val ANI_CONTENT = "这是一条 Ani 评论"
        const val BANGUMI_CONTENT = "这是一条 Bangumi 评论"
    }
}
