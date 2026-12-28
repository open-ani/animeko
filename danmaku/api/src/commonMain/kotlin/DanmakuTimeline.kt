/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.danmaku.api

import kotlin.time.Duration.Companion.seconds
import me.him188.ani.danmaku.api.provider.DanmakuMatchInfo

/**
 * 一个剧集的播放列表。[sourceRevision] 标识可在播放中被接替的一组来源。
 * [continuesFrom] 匹配当前版本时，[services] 和被接替来源中已播的部分滚动完毕，随后播放新版本。
 */
data class DanmakuTimeline(
    val items: List<DanmakuInfo>,
    val sourceRevision: DanmakuMatchInfo? = null,
    val continuesFrom: DanmakuMatchInfo? = null,
    val services: Set<DanmakuServiceId> = emptySet(),
    /** 跨订阅稳定的质量档位标识。切换档位时，旧窗口中的弹幕也要重新筛选。 */
    val displayRevision: Int = 0,
    /** 来源开关、时间偏移和文字转换等影响交接窗口的设置，按值比较。 */
    val handoffKey: Any? = null,
)

/** 在连续播放期间保存交接前的回填窗口。跳转或重新应用显示设置时使用完整的新列表。 */
internal class PlayingDanmakuTimeline(private val initialDisplayRevision: Int?) {
    private var current: DanmakuTimeline? = null
    private var retained: List<DanmakuInfo> = emptyList()
    private var retainedServices: Set<DanmakuServiceId> = emptySet()
    private var throughMillis: Long? = null

    fun reset(state: DanmakuSessionFlowState, replaceExisting: Boolean = false) {
        throughMillis = null
        retained = emptyList()
        retainedServices = emptySet()
        state.updateList(current?.items.orEmpty())
        state.requestRepopulate(replaceExisting)
    }

    fun update(next: DanmakuTimeline, state: DanmakuSessionFlowState) {
        val old = current
        current = next
        val previousRevision = old?.displayRevision ?: initialDisplayRevision
        val replaceExisting = previousRevision != null && previousRevision != next.displayRevision
        if (old == null || replaceExisting || old.handoffKey != next.handoffKey) {
            reset(state, replaceExisting)
            return
        }
        val handoff = next.continuesFrom != null && next.continuesFrom === old.sourceRevision &&
                state.lastTime.isFinite() && state.curTimeShared.isFinite() && !isSeeking(state)
        if (handoff) {
            val played = state.lastTime.inWholeMilliseconds
            throughMillis = played
            retainedServices = old.services + next.services
            val from = played - state.repopulateDistance().inWholeMilliseconds
            retained = state.list.filter { it.serviceId in retainedServices && it.playTimeMillis in from..played }
        } else if (next.sourceRevision !== old.sourceRevision) {
            reset(state)
            return
        }

        val cutoff = throughMillis
        if (cutoff == null) {
            state.updateList(next.items)
        } else {
            val remaining = next.items.filter { it.serviceId !in retainedServices || it.playTimeMillis > cutoff }
            state.updateList((retained + remaining).sortedBy { it.playTimeMillis })
            if (handoff && otherServices(old) == otherServices(next)) {
                // 只有正在交接的来源变化，屏幕无需重新装填。从尚未播放的第一条开始。
                state.lastIndex = state.list.indexOfLast { it.playTimeMillis <= cutoff }
                return
            }
        }
        state.requestRepopulate()
    }

    fun restoreOnSeek(state: DanmakuSessionFlowState) {
        if (throughMillis == null || !state.lastTime.isFinite() || !state.curTimeShared.isFinite()) return
        if (isSeeking(state)) reset(state)
    }

    private fun isSeeking(state: DanmakuSessionFlowState): Boolean {
        val delta = state.curTimeShared - state.lastTime
        return delta.isNegative() || delta >= state.repopulateThreshold().coerceAtLeast(3.seconds)
    }

    private fun otherServices(timeline: DanmakuTimeline): List<DanmakuInfo> =
        timeline.items.filter { it.serviceId !in retainedServices }
}
