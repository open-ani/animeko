/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.danmaku.ui

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import kotlin.math.absoluteValue
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 用可以任意指定帧时间戳的帧时钟驱动 [DanmakuHostState.interpolateFrameLoop], 验证弹幕时钟每帧的步长.
 */
class DanmakuFrameLoopTest {
    private companion object {
        const val PERIOD_60HZ = 16_666_667L
    }

    private fun assertStep(actual: Long, message: String) {
        assertTrue(
            (actual - PERIOD_60HZ).absoluteValue <= PERIOD_60HZ * 0.02,
            "$message: step ${actual / 1e6}ms deviates from ${PERIOD_60HZ / 1e6}ms by more than 2%",
        )
    }

    @Test
    fun `step stays constant when the first interval after a restart is long`() = runAniComposeUiTest {
        val state = DanmakuHostState()
        setContent {
            val measurer = rememberTextMeasurer()
            val density = LocalDensity.current
            SideEffect { state.setUIContext(TextStyle(), measurer, density) }
        }
        waitForIdle()

        val frameClock = BroadcastFrameClock()
        // Unconfined: 帧循环在 sendFrame 返回前就处理完这一帧
        val scope = CoroutineScope(Dispatchers.Unconfined + frameClock + Job())
        var now = 0L

        /** 送出一帧, 返回弹幕时钟在这一帧走过的步长. */
        fun frame(rawDeltaNanos: Long): Long {
            val before = state.elapsedFrameTimeNanos
            now += rawDeltaNanos
            frameClock.sendFrame(now)
            return state.elapsedFrameTimeNanos - before
        }

        try {
            var loop = scope.launch { state.interpolateFrameLoop() }
            frame(PERIOD_60HZ) // 帧循环的第一帧只用来取时间基准
            repeat(120) { assertStep(frame(PERIOD_60HZ), "frame $it") }

            // 暂停后恢复播放时帧循环会重启. 重启后的头一个间隔跨了三个刷新周期
            loop.cancel()
            loop = scope.launch { state.interpolateFrameLoop() }
            frame(PERIOD_60HZ)
            assertStep(frame(PERIOD_60HZ * 3), "first frame after the restart")
            repeat(120) { assertStep(frame(PERIOD_60HZ), "frame $it after the restart") }
        } finally {
            scope.cancel()
        }
    }
}
