/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.hls

import kotlin.math.abs

/**
 * 按时间戳连续性区分正片与插播广告.
 *
 * 采集站把广告拼进播放列表时不会重新编码正片, 正片各段的 PTS 因此仍然首尾相接, 而广告是独立转码的,
 * 其 PTS 自成一条时间轴 (实测多为 1.47 秒起). 于是"这一组的起始 PTS 是否接得上前一段正片的结尾"
 * 就足以把两者分开, 不必依赖组的大小.
 *
 * 按时长和分片数猜测的前提是"广告比正片短", 在广告插入点把正片镜头切出零星残片时会完全判反:
 * 实测一部 116 分钟的影片里, 4 段 15.8-19.1 秒的广告全部漏过, 反而删掉了两段 2.4 秒和 4.2 秒的正片.
 */
object HlsPtsContinuity {
    /**
     * 认为"接得上"的最大偏差. 实测正片组之间的偏差在 0.1 秒以内, 广告组则相差数百至数千秒,
     * 两者之间有数量级的间隔, 阈值取在哪里都一样.
     */
    private const val TOLERANCE_MILLIS = 2_000L

    /**
     * 独立转码的片段, 时间轴从这个范围内起算. 实测广告的首个 PTS 都在 1.466-1.480 秒.
     * 从正片里切出来的片段, 首个 PTS 落在原时间轴中间, 实测最小的也有 200 秒.
     */
    private const val FRESH_TIMELINE_MILLIS = 10_000L

    /**
     * @param index 组在播放列表中的序号.
     * @param durationMillis 组内各分片 `#EXTINF` 之和.
     * @param firstPtsMillis 组内首个分片的首个 PTS. 探测失败时为 `null`.
     */
    data class Group(
        val index: Int,
        val durationMillis: Long,
        val firstPtsMillis: Long?,
    )

    /**
     * 两个集合都只含探测成功的组. 探测失败的组两边都不进: 既没有证据说它是广告, 也没有证据说它是正片.
     * 不在正片链上、又不像独立转码的组 (见 [classify]) 也两边都不进.
     *
     * @property ads 判为广告的组.
     * @property main 在正片时间轴上的组.
     */
    data class Verdict(
        val ads: Set<Int>,
        val main: Set<Int>,
    ) {
        companion object {
            val Inconclusive = Verdict(emptySet(), emptySet())
        }
    }

    fun classify(groups: List<Group>): Verdict {
        if (groups.size < 2) return Verdict.Inconclusive
        // 至少要有两组探测成功才谈得上连续性
        if (groups.count { it.firstPtsMillis != null } < 2) return Verdict.Inconclusive

        val members = mainChainMembers(groups)
        val main = mutableSetOf<Int>()
        val adPositions = mutableSetOf<Int>()
        for (position in groups.indices) {
            if (groups[position].firstPtsMillis == null) continue
            when {
                members[position] -> main += groups[position].index
                // 首组的正片同样从时间轴起点开始, 仅凭时间戳分不出片头广告. 样本里没有片头广告.
                position == 0 -> Unit
                isIndependentEncode(groups, position, adPositions) -> adPositions += position
            }
        }
        return Verdict(
            ads = adPositions.mapTo(mutableSetOf()) { groups[it].index },
            main = main,
        )
    }

    /**
     * 链外的组只有像独立转码的短片时才算广告: 时间轴从头起算, 或紧接前一段广告
     * (一段插播被多出来的 `#EXT-X-DISCONTINUITY` 切成两组时, 后一组接着前一组走).
     *
     * 不在链上不等于是广告. 有的线路把正片从原时间轴上剪开重拼, 各段之间有缺口也有重叠, 链串不起来.
     * 这些正片段的首个 PTS 落在原时间轴中间; 实测曾把一段夹在两段广告之间、首个 PTS 为 1253 秒的
     * 下集预告判成了广告.
     */
    private fun isIndependentEncode(groups: List<Group>, position: Int, adPositions: Set<Int>): Boolean {
        val pts = groups[position].firstPtsMillis ?: return false
        if (pts <= FRESH_TIMELINE_MILLIS) return true
        val previous = groups[position - 1]
        val previousPts = previous.firstPtsMillis ?: return false
        return position - 1 in adPositions &&
                abs(pts - (previousPts + previous.durationMillis)) <= TOLERANCE_MILLIS
    }

    /**
     * 以每个探测成功的组为锚点向两侧贪心建链, 取覆盖时长最大的链, 平局取最早的锚点.
     * 每次匹配后, 游标由匹配组实测的 PTS 和时长决定. 因此可以直接复用该组向外的链,
     * 只为最终选中的锚点展开成员. 相邻组连续时两遍扫描都是线性的, 最坏仍为 O(n²).
     *
     * 两个已知时间戳之间探测失败的组可能混有正片和广告, 匹配时允许游标在 0 到 gap 之间浮动.
     * 每条链都包含所有探测失败的组, 所以比较覆盖时长时可以省略这部分共同的时长.
     */
    private fun mainChainMembers(groups: List<Group>): BooleanArray {
        val next = IntArray(groups.size) { -1 }
        val previous = IntArray(groups.size) { -1 }
        val forwardMillis = LongArray(groups.size)
        val backwardMillis = LongArray(groups.size)
        for (i in groups.indices.reversed()) {
            val group = groups[i]
            val pts = group.firstPtsMillis ?: continue
            val end = pts + group.durationMillis
            var gap = 0L
            for (j in i + 1 until groups.size) {
                val candidate = groups[j]
                val start = candidate.firstPtsMillis
                if (start == null) {
                    gap += candidate.durationMillis
                } else if (start >= end - TOLERANCE_MILLIS && start <= end + gap + TOLERANCE_MILLIS) {
                    next[i] = j
                    forwardMillis[i] = candidate.durationMillis + forwardMillis[j]
                    break
                }
            }
        }

        var best = -1
        var bestDuration = 0L
        for (i in groups.indices) {
            val group = groups[i]
            val start = group.firstPtsMillis ?: continue
            var gap = 0L
            for (j in i - 1 downTo 0) {
                val candidate = groups[j]
                val pts = candidate.firstPtsMillis
                if (pts == null) {
                    gap += candidate.durationMillis
                    continue
                }
                val end = pts + candidate.durationMillis
                if (end >= start - gap - TOLERANCE_MILLIS && end <= start + TOLERANCE_MILLIS) {
                    previous[i] = j
                    backwardMillis[i] = candidate.durationMillis + backwardMillis[j]
                    break
                }
            }
            val duration = backwardMillis[i] + group.durationMillis + forwardMillis[i]
            if (best == -1 || duration > bestDuration) {
                best = i
                bestDuration = duration
            }
        }

        val members = BooleanArray(groups.size)
        var cursor = best
        while (cursor >= 0) {
            members[cursor] = true
            cursor = next[cursor]
        }
        cursor = previous[best]
        while (cursor >= 0) {
            members[cursor] = true
            cursor = previous[cursor]
        }
        return members
    }
}
