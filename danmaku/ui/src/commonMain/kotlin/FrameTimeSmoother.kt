/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.danmaku.ui

import kotlin.math.max

/**
 * 把 `withFrameNanos` 回调时间戳之间的间隔转换成每帧推进弹幕时钟的步长, 使弹幕在屏幕上匀速运动.
 *
 * ## 为什么需要
 *
 * 弹幕的位置是弹幕时钟的线性函数, 步长一变, 屏幕上的速度就跟着变. 原始间隔不能直接当步长:
 *
 * - 在桌面端 (Skiko), 帧回调的时间戳是渲染 tick 在 EDT 上开始执行时采样的 `System.nanoTime()`,
 *   而不是这一帧实际上屏 (vsync) 的时间. 回调时刻受线程调度影响抖动很大 (例如 12ms, 21ms, 14ms, ...),
 *   但画面上屏间隔是均匀的. (Android 的 Choreographer 提供 vsync 对齐时间戳, 无此问题.)
 * - 掉帧时原始间隔是两个或更多刷新周期. 掉帧那一下的停顿无法避免; 如果再把丢掉的时间补回来,
 *   无论是一帧补齐还是在随后几帧里追赶, 停顿之后都跟着一段加速, 看起来忽快忽慢.
 *
 * ## 算法
 *
 * 步长恒等于帧间隔的估计值 [periodNanos], 与当前这一帧的原始间隔无关. 估计值是原始间隔的低通:
 *
 * 1. 平时用很小的系数 [smoothingFactor] 做 EMA, 原始间隔先钳制在估计值的 1/2 到 2 倍之间.
 *    抖动被平均掉; 一次掉帧最多让步长变化 [smoothingFactor], 欠下的一个周期在随后约 `1 / smoothingFactor` 帧里以这个幅度补回.
 *    超出钳制范围的时间 (一帧卡了多个周期) 不补.
 * 2. 连续的长帧是同一阵卡顿, 权重按 1/n 递减, 对步长的影响只比单次掉帧略大.
 * 3. 帧率变化 (刷新率切换, 或渲染持续跟不上) 的判据是连续多帧朝同一方向偏离超过 [rateChangeTolerance]:
 *    偏短只需 [shorterRunLength] 帧, 因为掉帧和卡顿只会让间隔变长; 偏长需要 [longerRunLength] 帧, 以便和一阵卡顿区分.
 *    判定后用 [trackingFactor] 快速跟到新的帧间隔.
 * 4. 超过 [snapThresholdNanos] 的间隔是真实的长间隔 (窗口遮挡/严重卡顿), 原样输出, 不参与估计.
 *
 * 弹幕时钟因此不严格跟随真实时间: 卡顿期间少走的时间大部分不补. 弹幕何时出现由播放进度决定, 不依赖这个时钟.
 *
 * 帧循环每次恢复播放都会重启, 而重启后的头几帧往往不稳定. 估计值要跨重启保留, 所以实例的生命周期跟随
 * [DanmakuHostState], 不跟随帧循环.
 *
 * 此类不是线程安全的, 应仅在 UI 帧循环中使用.
 */
internal class FrameTimeSmoother(
    /**
     * 平时估计帧间隔的 EMA 系数, 也是一次掉帧能让步长变化的最大比例.
     */
    private val smoothingFactor: Float = 1f / 64f,
    /**
     * 判定帧率变化后, 跟随新帧间隔的 EMA 系数.
     */
    private val trackingFactor: Float = 1f / 4f,
    /**
     * 原始间隔偏离估计值超过此比例, 才计入帧率变化的判定.
     */
    private val rateChangeTolerance: Float = 0.125f,
    /**
     * 跟随新帧间隔期间, 偏离不超过此比例即视为已经跟上.
     */
    private val trackingTolerance: Float = 0.03f,
    /**
     * 连续偏短多少帧判定为帧率升高.
     */
    private val shorterRunLength: Int = 4,
    /**
     * 连续偏长多少帧判定为帧率降低.
     */
    private val longerRunLength: Int = 24,
    /**
     * 超过此间隔的帧视为真实长间隔, 直接透传.
     */
    private val snapThresholdNanos: Long = 250_000_000L,
) {
    /**
     * 帧间隔的估计值. `0` 表示还未初始化.
     */
    private var periodNanos: Float = 0f

    /**
     * 已参与估计的帧数. 估计值在最初的若干帧里按累计平均收敛, 之后才是系数固定的 EMA.
     */
    private var sampleCount: Int = 0

    /**
     * 连续朝同一方向偏离的帧数. 正数表示偏长, 负数表示偏短.
     */
    private var deviationRun: Int = 0

    private val isTrackingRateChange: Boolean
        get() = deviationRun >= longerRunLength || deviationRun <= -shorterRunLength

    /**
     * 输入原始帧间隔, 返回应当用于推进动画时钟的步长. 单位均为纳秒.
     */
    fun smooth(rawDeltaNanos: Long): Long {
        if (rawDeltaNanos <= 0) return 0

        if (rawDeltaNanos >= snapThresholdNanos) {
            deviationRun = 0
            return rawDeltaNanos
        }

        if (periodNanos == 0f) {
            periodNanos = rawDeltaNanos.toFloat().coerceIn(MIN_PERIOD_NANOS, MAX_PERIOD_NANOS)
            sampleCount = 1
            return rawDeltaNanos
        }

        val deviation = rawDeltaNanos.toFloat()
            .coerceIn(periodNanos / 2f, periodNanos * 2f)
            .coerceIn(MIN_PERIOD_NANOS, MAX_PERIOD_NANOS) - periodNanos

        val tolerance = periodNanos * if (isTrackingRateChange) trackingTolerance else rateChangeTolerance
        deviationRun = when {
            deviation > tolerance -> if (deviationRun > 0) deviationRun + 1 else 1
            deviation < -tolerance -> if (deviationRun < 0) deviationRun - 1 else -1
            else -> 0
        }
        if (sampleCount < Int.MAX_VALUE) sampleCount++

        val factor = if (isTrackingRateChange) {
            trackingFactor
        } else {
            max(smoothingFactor, 1f / sampleCount) / max(deviationRun, 1)
        }
        periodNanos += deviation * factor

        return periodNanos.toLong()
    }

    private companion object {
        // 认为合理的帧间隔范围: 20Hz..500Hz
        const val MIN_PERIOD_NANOS = 2_000_000f
        const val MAX_PERIOD_NANOS = 50_000_000f
    }
}
