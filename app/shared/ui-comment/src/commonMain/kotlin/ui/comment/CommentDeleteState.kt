/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.comment

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import me.him188.ani.app.domain.foundation.LoadError
import me.him188.ani.app.ui.foundation.widgets.LocalToaster
import me.him188.ani.app.ui.foundation.widgets.showLoadError
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.comment_delete
import me.him188.ani.app.ui.lang.comment_delete_cancel
import me.him188.ani.app.ui.lang.comment_delete_confirm_text
import me.him188.ani.app.ui.lang.comment_delete_confirm_text_with_replies
import me.him188.ani.app.ui.lang.comment_delete_confirm_title
import me.him188.ani.app.ui.lang.comment_deleted
import me.him188.ani.utils.coroutines.runCatchingCancellable
import org.jetbrains.compose.resources.stringResource

/**
 * 一次删除评论的请求.
 *
 * @property rootStableId [comment] 是楼中楼回复时, 它所在楼的根评论的稳定 id; 根评论为 `null`.
 *   删除成功后据此决定要更新的是评论列表还是打开着的 thread.
 */
@Immutable
data class CommentDeleteRequest(
    val comment: UIComment,
    val rootStableId: String? = null,
)

/**
 * 删除自己的评论: 记录等待确认的那条评论, 确认后提交, 并把结果透出给 UI 提示.
 *
 * 由 [CommentDeleteHost] 消费; 各评论列表把 [show] 挂到菜单的删除入口上, 只对 [UIComment.canDelete] 的评论提供.
 *
 * @param onDelete 在服务端删除评论, 并在成功后更新本地的列表. 失败时抛出异常.
 */
@Stable
class CommentDeleteState(
    private val onDelete: suspend (request: CommentDeleteRequest) -> Unit,
    private val backgroundScope: CoroutineScope,
) {
    /**
     * 等待用户确认的删除请求, `null` 表示确认框关闭.
     */
    var pending: CommentDeleteRequest? by mutableStateOf(null)
        private set

    private val resultChannel = Channel<Result<Unit>>(Channel.BUFFERED)

    /**
     * 每次删除完成后发出一个结果.
     */
    val results: Flow<Result<Unit>> = resultChannel.receiveAsFlow()

    /**
     * 请求删除 [comment], 弹出确认框.
     *
     * @param rootStableId 见 [CommentDeleteRequest.rootStableId]
     */
    fun show(comment: UIComment, rootStableId: String? = null) {
        pending = CommentDeleteRequest(comment, rootStableId)
    }

    fun dismiss() {
        pending = null
    }

    /**
     * 用户确认删除 [request].
     */
    fun confirm(request: CommentDeleteRequest) {
        backgroundScope.launch {
            resultChannel.trySend(runCatchingCancellable { onDelete(request) })
        }
    }
}

object CommentDeleteDialogTestTags {
    const val Dialog = "CommentDeleteDialog"
    const val Confirm = "CommentDeleteDialog:confirm"
    const val Cancel = "CommentDeleteDialog:cancel"
}

/**
 * 展示 [CommentDeleteState] 对应的确认框, 并在删除完成后 toast 结果.
 * 与 [CommentReportHost] 一样, 每个页面挂一个.
 */
@Composable
fun CommentDeleteHost(state: CommentDeleteState) {
    val toaster = LocalToaster.current
    val deletedText = stringResource(Lang.comment_deleted)
    LaunchedEffect(state) {
        state.results.collect { result ->
            result.fold(
                onSuccess = { toaster.toast(deletedText) },
                onFailure = { toaster.showLoadError(LoadError.fromException(it)) },
            )
        }
    }
    state.pending?.let { request ->
        CommentDeleteDialog(
            replyCount = request.comment.replyCount,
            onConfirm = {
                state.confirm(request)
                state.dismiss()
            },
            onDismissRequest = { state.dismiss() },
        )
    }
}

/**
 * 删除评论的确认框.
 *
 * @param replyCount 评论下的回复数. 大于 0 时提示这些回复也会一并不再显示.
 */
@Composable
fun CommentDeleteDialog(
    replyCount: Int,
    onConfirm: () -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = modifier.testTag(CommentDeleteDialogTestTags.Dialog),
        title = { Text(stringResource(Lang.comment_delete_confirm_title)) },
        text = {
            Text(
                if (replyCount > 0) {
                    stringResource(Lang.comment_delete_confirm_text_with_replies, replyCount)
                } else {
                    stringResource(Lang.comment_delete_confirm_text)
                },
            )
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.testTag(CommentDeleteDialogTestTags.Confirm),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text(stringResource(Lang.comment_delete))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest, Modifier.testTag(CommentDeleteDialogTestTags.Cancel)) {
                Text(stringResource(Lang.comment_delete_cancel))
            }
        },
    )
}
