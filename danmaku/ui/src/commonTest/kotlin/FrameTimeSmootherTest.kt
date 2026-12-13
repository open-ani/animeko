/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.danmaku.ui

import kotlin.math.absoluteValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FrameTimeSmootherTest {
    private companion object {
        const val PERIOD_60HZ = 16_666_667L
        const val PERIOD_120HZ = 8_333_333L
    }

    /**
     * 已经在 [period] 上稳定运行了一段时间的平滑器.
     */
    private fun steadySmoother(period: Long = PERIOD_60HZ): FrameTimeSmoother =
        FrameTimeSmoother().apply { repeat(300) { smooth(period) } }

    private fun assertStep(expected: Long, actual: Long, tolerance: Double, message: String) {
        assertTrue(
            (actual - expected).absoluteValue <= expected * tolerance,
            "$message: step ${actual / 1e6}ms deviates from ${expected / 1e6}ms by more than ${tolerance * 100}%",
        )
    }

    @Test
    fun `constant deltas pass through unchanged`() {
        val smoother = FrameTimeSmoother()
        repeat(1000) {
            assertStep(PERIOD_60HZ, smoother.smooth(PERIOD_60HZ), 0.01, "frame $it")
        }
    }

    @Test
    fun `non-positive deltas produce zero`() {
        val smoother = FrameTimeSmoother()
        assertEquals(0, smoother.smooth(0))
        assertEquals(0, smoother.smooth(-5_000_000))
    }

    @Test
    fun `jittered deltas produce a constant step`() {
        val smoother = FrameTimeSmoother()
        // 模拟桌面端 EDT 调度抖动: 真实上屏是稳定 60Hz, 但回调时间戳在 12ms 和 21.3ms 之间交替
        repeat(2000) {
            val out = smoother.smooth(if (it % 2 == 0) 12_000_000L else 21_333_334L)
            if (it >= 100) assertStep(PERIOD_60HZ, out, 0.01, "frame $it")
        }
    }

    @Test
    fun `dropped frame does not change the step`() {
        val smoother = steadySmoother()

        // 丢一帧: 间隔翻倍. 这一帧和之后的每一帧都按原来的步长走, 既不前跳也不追赶
        assertStep(PERIOD_60HZ, smoother.smooth(PERIOD_60HZ * 2), 0.02, "the dropped frame")
        var repaid = 0L
        repeat(300) {
            val out = smoother.smooth(PERIOD_60HZ)
            assertStep(PERIOD_60HZ, out, 0.02, "frame $it after the drop")
            repaid += out - PERIOD_60HZ
        }
        assertTrue(repaid <= PERIOD_60HZ, "repaid ${repaid / 1e6}ms, more than the one period that was lost")
    }

    @Test
    fun `multi-period stall does not change the step`() {
        val smoother = steadySmoother()

        // 一帧卡了 7 个周期 (117ms), 还没到直接透传的长间隔
        assertStep(PERIOD_60HZ, smoother.smooth(PERIOD_60HZ * 7), 0.02, "the stalled frame")
        repeat(300) {
            assertStep(PERIOD_60HZ, smoother.smooth(PERIOD_60HZ), 0.02, "frame $it after the stall")
        }
    }

    @Test
    fun `stutter burst barely changes the step`() {
        val smoother = steadySmoother()

        // 连续 8 帧都只有一半帧率, 然后恢复
        repeat(8) {
            assertStep(PERIOD_60HZ, smoother.smooth(PERIOD_60HZ * 2), 0.05, "burst frame $it")
        }
        repeat(300) {
            assertStep(PERIOD_60HZ, smoother.smooth(PERIOD_60HZ), 0.05, "frame $it after the burst")
        }
    }

    @Test
    fun `long gaps snap through unchanged`() {
        val smoother = steadySmoother()

        // 窗口遮挡等真实长间隔直接透传
        val gap = 500_000_000L
        assertEquals(gap, smoother.smooth(gap))

        // 长间隔不影响之后的步长
        repeat(10) {
            assertStep(PERIOD_60HZ, smoother.smooth(PERIOD_60HZ), 0.01, "frame $it after the gap")
        }
    }

    @Test
    fun `adapts to different refresh rates`() {
        val smoother = FrameTimeSmoother()
        repeat(1000) { smoother.smooth(PERIOD_120HZ) }
        assertStep(PERIOD_120HZ, smoother.smooth(PERIOD_120HZ), 0.01, "120Hz")
    }

    @Test
    fun `refresh rate increase is followed within a few frames`() {
        val smoother = steadySmoother(PERIOD_60HZ)
        repeat(20) { smoother.smooth(PERIOD_120HZ) }
        repeat(100) {
            assertStep(PERIOD_120HZ, smoother.smooth(PERIOD_120HZ), 0.05, "frame ${it + 20} at 120Hz")
        }
    }

    @Test
    fun `sustained lower frame rate is followed`() {
        val smoother = steadySmoother(PERIOD_60HZ)
        // 渲染持续跟不上, 每帧都占两个刷新周期
        repeat(40) { smoother.smooth(PERIOD_60HZ * 2) }
        repeat(100) {
            assertStep(PERIOD_60HZ * 2, smoother.smooth(PERIOD_60HZ * 2), 0.05, "frame ${it + 40} at 30fps")
        }
    }

    @Test
    fun `alternating one and two period frames advance by their average`() {
        val smoother = steadySmoother()
        // 60Hz 屏幕上的 45fps: 每帧的步长相同, 平均速度不变
        repeat(600) {
            val out = smoother.smooth(if (it % 2 == 0) PERIOD_60HZ else PERIOD_60HZ * 2)
            if (it >= 400) assertStep(PERIOD_60HZ * 3 / 2, out, 0.02, "frame $it")
        }
    }

    @Test
    fun `long first interval is corrected within a few frames`() {
        val smoother = FrameTimeSmoother()
        smoother.smooth(PERIOD_60HZ * 3)
        repeat(16) { smoother.smooth(PERIOD_60HZ) }
        repeat(100) {
            assertStep(PERIOD_60HZ, smoother.smooth(PERIOD_60HZ), 0.05, "frame ${it + 16}")
        }
    }
}
