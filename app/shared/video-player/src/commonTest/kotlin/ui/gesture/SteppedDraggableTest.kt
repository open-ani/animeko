/*
 * Copyright (C) 2024-2025 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.ui.gesture

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertEquals

class SteppedDraggableTest {
    @Test
    fun consecutiveSwipesCanCrossTheSameThreshold() {
        val steps = mutableListOf<StepDirection>()
        val state = SteppedDraggableStateImpl({ steps.add(it) }, 10f)
        repeat(2) {
            state.onDragStarted(Offset.Zero, Orientation.Vertical)
            state.dispatchRawDelta(11f)
            state.onDragStopped(0f)
        }
        assertEquals(listOf(StepDirection.BACKWARD, StepDirection.BACKWARD), steps)
    }

    @Test
    fun repeatedSwipesStartFromZero() {
        val steps = mutableListOf<StepDirection>()
        val state = SteppedDraggableStateImpl({ steps.add(it) }, 10f)
        repeat(2) {
            state.onDragStarted(Offset(0f, 50f), Orientation.Vertical)
            state.dispatchRawDelta(-2f)
            assertEquals(it, steps.size)
            state.dispatchRawDelta(-9f)
            state.onDragStopped(0f)
        }
        assertEquals(listOf(StepDirection.FORWARD, StepDirection.FORWARD), steps)
    }
}
