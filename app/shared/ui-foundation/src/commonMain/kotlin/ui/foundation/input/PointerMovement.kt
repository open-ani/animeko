/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.foundation.input

import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput

/**
 * 判断一个指针事件相对上一个事件是否移动了指针.
 *
 * [PointerEventType.Move] 不代表指针真的动了. 布局变化后, Compose 会按鼠标上一次的位置补发一次 Move
 * 来刷新悬浮状态, 此时用户可能根本没有碰鼠标, 甚至正在用手指操作; 鼠标进入时 Enter 之后也会跟着一次同位置的 Move.
 * 需要回答「用户移动了指针」的逻辑用它排除这类事件.
 *
 * 每个 pointer input 作用域使用一个实例, 并把该作用域收到的每个事件按顺序交给 [update], 包括 Move 以外的事件.
 */
class PointerMovementTracker {
    /** 上一个事件各指针的位置, 按 `x0, y0, x1, y1, ...` 存放. */
    private var positions = FloatArray(0)

    /** 上一个事件的指针数量. `-1` 表示还没有收到过事件. */
    private var pointerCount = -1

    /**
     * 记录 [event] 的指针位置, 返回它相对上一个事件是否有指针改变了位置.
     *
     * 第一个事件, 以及指针数量与上一个事件不同的事件, 视为改变了位置.
     */
    fun update(event: PointerEvent): Boolean {
        val changes = event.changes
        val count = changes.size
        var moved = count != pointerCount
        if (positions.size < count * 2) {
            positions = FloatArray(count * 2)
        }
        for (i in 0 until count) {
            val position = changes[i].position
            if (!moved && (positions[i * 2] != position.x || positions[i * 2 + 1] != position.y)) {
                moved = true
            }
            positions[i * 2] = position.x
            positions[i * 2 + 1] = position.y
        }
        pointerCount = count
        return moved
    }
}

/**
 * 指针位置变化时调用 [onMove].
 *
 * 与监听 [PointerEventType.Move] 不同, 位置没有变化的 Move 不会触发回调, 见 [PointerMovementTracker].
 */
fun Modifier.onPointerMove(
    pass: PointerEventPass = PointerEventPass.Main,
    onMove: AwaitPointerEventScope.(event: PointerEvent) -> Unit,
): Modifier = composed {
    val currentOnMove by rememberUpdatedState(onMove)
    pointerInput(pass) {
        val movement = PointerMovementTracker()
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(pass)
                val moved = movement.update(event)
                if (moved && event.type == PointerEventType.Move) {
                    currentOnMove(event)
                }
            }
        }
    }
}
