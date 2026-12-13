/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.danmaku

import androidx.annotation.UiThread
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import me.him188.ani.danmaku.api.DanmakuContent
import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.canSendDanmaku
import kotlin.coroutines.cancellation.CancellationException

@Stable
class DanmakuEditorState(
    private val onPost: suspend (DanmakuContent) -> DanmakuInfo,
    private val onPostSuccess: suspend (DanmakuInfo) -> Unit,
    initialStyle: DanmakuSendStyle = DanmakuSendStyle.Default,
    private val onStyleChange: (DanmakuSendStyle) -> Unit = {},
    private val onPostFailure: suspend (Throwable) -> Unit = {},
) {
    var text: String by mutableStateOf("")

    /**
     * 发送弹幕使用的样式 (颜色, 位置).
     *
     * 直接赋值仅更新本地状态 (用于从设置同步), 不会触发 [onStyleChange]; 用户主动修改请用 [updateStyle].
     */
    var style: DanmakuSendStyle by mutableStateOf(initialStyle)

    /**
     * 用户主动修改样式: 立即更新本地状态, 并通过 [onStyleChange] 通知持久化.
     */
    fun updateStyle(style: DanmakuSendStyle) {
        this.style = style
        onStyleChange(style)
    }

    private val sending = MutableStateFlow(false)
    val isSending: StateFlow<Boolean> = sending.asStateFlow()

    /** 只有本次发送成功并完成回显回调时才返回 true。 */
    @UiThread
    suspend fun post(info: DanmakuContent): Boolean {
        if (!canSendDanmaku(info.text) || isSending.value) return false
        sending.value = true
        val danmaku = try {
            onPost(info).also {
                if (text == info.text) text = ""
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onPostFailure(e)
            return false
        } finally {
            sending.value = false
        }

        onPostSuccess(danmaku)
        return true
    }
}
