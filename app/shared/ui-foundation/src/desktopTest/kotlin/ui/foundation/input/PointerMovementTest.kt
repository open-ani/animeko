/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.foundation.input

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import me.him188.ani.app.ui.framework.AniComposeUiTest
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 位置没有变化的 Move 不算指针移动, 见 [PointerMovementTracker].
 */
class PointerMovementTest {
    private var moves = 0
    private var childExpanded by mutableStateOf(false)

    /** 一个监听指针移动的区域. 改变 [childExpanded] 会让它内部重新布局, 区域自身的位置和大小不变. */
    private fun AniComposeUiTest.setTarget(modifier: Modifier = Modifier) {
        setContent {
            Box(modifier.size(200.dp).testTag(TARGET).onPointerMove { moves++ }) {
                Box(Modifier.size(if (childExpanded) 100.dp else 50.dp))
            }
        }
    }

    /** 重新布局, 并等 Compose 按鼠标原位置补发完事件. */
    private fun AniComposeUiTest.relayout() {
        childExpanded = !childExpanded
        waitForIdle()
        mainClock.advanceTimeByFrame()
        waitForIdle()
    }

    @Test
    fun `mouse entering without moving is not a move`() = runAniComposeUiTest {
        setTarget()
        onNodeWithTag(TARGET).performMouseInput { moveTo(center) }
        runOnIdle { assertEquals(0, moves) }
    }

    @Test
    fun `mouse movement is a move`() = runAniComposeUiTest {
        setTarget()
        onNodeWithTag(TARGET).performMouseInput {
            moveTo(center)
            moveBy(Offset(10f, 0f))
            moveBy(Offset(0f, 10f))
        }
        runOnIdle { assertEquals(2, moves) }
    }

    @Test
    fun `relayout under a stationary mouse is not a move`() = runAniComposeUiTest {
        setTarget()
        onNodeWithTag(TARGET).performMouseInput {
            moveTo(center)
            moveBy(Offset(10f, 0f))
        }
        runOnIdle { assertEquals(1, moves) }

        repeat(3) { relayout() }
        runOnIdle { assertEquals(1, moves) }

        // 之后真的移动鼠标仍然算
        onNodeWithTag(TARGET).performMouseInput { moveBy(Offset(10f, 0f)) }
        runOnIdle { assertEquals(2, moves) }
    }

    @Test
    fun `mouse hovering without movement does not take over from touch`() = runAniComposeUiTest {
        val inputSource = ActiveInputSourceState()
        setTarget(Modifier.trackActiveInputSource(inputSource))

        onNodeWithTag(TARGET).performTouchInput { click() }
        runOnIdle { assertEquals(PointerType.Touch, inputSource.current) }

        // 鼠标指针出现在区域内但没有移动: 只有 Enter 和一次同位置的 Move
        onNodeWithTag(TARGET).performMouseInput { moveTo(center) }
        runOnIdle { assertEquals(PointerType.Touch, inputSource.current) }

        // 鼠标指针停着不动, 重新布局时补发的 Move 也不算
        repeat(3) { relayout() }
        runOnIdle { assertEquals(PointerType.Touch, inputSource.current) }

        // 真的移动鼠标才切换过去
        onNodeWithTag(TARGET).performMouseInput { moveBy(Offset(10f, 0f)) }
        runOnIdle { assertEquals(PointerType.Mouse, inputSource.current) }
    }

    private companion object {
        const val TARGET = "target"
    }
}
