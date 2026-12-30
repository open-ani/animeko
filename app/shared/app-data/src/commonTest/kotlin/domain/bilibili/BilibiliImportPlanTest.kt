/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.bilibili

import me.him188.ani.app.data.models.episode.EpisodeCollectionInfo
import me.him188.ani.app.data.models.episode.EpisodeInfo
import me.him188.ani.datasources.api.EpisodeSort
import me.him188.ani.datasources.api.EpisodeType
import me.him188.ani.datasources.api.topic.UnifiedCollectionType
import me.him188.ani.datasources.api.topic.UnifiedCollectionType.DOING
import me.him188.ani.datasources.api.topic.UnifiedCollectionType.DONE
import me.him188.ani.datasources.api.topic.UnifiedCollectionType.DROPPED
import me.him188.ani.datasources.api.topic.UnifiedCollectionType.NOT_COLLECTED
import me.him188.ani.datasources.api.topic.UnifiedCollectionType.ON_HOLD
import me.him188.ani.datasources.api.topic.UnifiedCollectionType.WISH
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BilibiliImportPlanTest {
    private fun follow(status: BilibiliFollowStatus, progress: String = "") = BilibiliFollow(
        mediaId = 1, seasonId = 1, title = "t", status = status, progress = progress, totalCount = null, coverUrl = null,
    )

    /** 本篇 [sorts] (id 等于序号) 与一个 SP (id 100). */
    private fun episodes(
        vararg sorts: Int,
        ep: (Int) -> Int? = { it },
        watched: Set<Int> = emptySet(),
    ): List<EpisodeCollectionInfo> =
        sorts.map {
            EpisodeCollectionInfo(
                EpisodeInfo(
                    episodeId = it, type = EpisodeType.MainStory, sort = EpisodeSort(it),
                    ep = ep(it)?.let { e -> EpisodeSort(e) },
                ),
                if (it in watched) DONE else NOT_COLLECTED,
            )
        } + EpisodeCollectionInfo(
            EpisodeInfo(episodeId = 100, type = EpisodeType.SP, sort = EpisodeSort(1, EpisodeType.SP)),
            NOT_COLLECTED,
        )

    private fun plan(
        status: BilibiliFollowStatus,
        current: UnifiedCollectionType,
        progress: String = "",
        episodes: List<EpisodeCollectionInfo> = episodes(1, 2, 3, 4),
    ) = planBilibiliImport(follow(status, progress), current, episodes)

    @Test
    fun `progress text gives the current episode`() {
        assertEquals(3, parseBilibiliProgressEpisode("看到第3话"))
        assertEquals(12, parseBilibiliProgressEpisode("看到第12话 15:20"))
        assertEquals(5, parseBilibiliProgressEpisode("看到第 5 集"))
        assertNull(parseBilibiliProgressEpisode(""))
        assertNull(parseBilibiliProgressEpisode("尚未观看"))
        assertNull(parseBilibiliProgressEpisode("看到PV1"))
        assertNull(parseBilibiliProgressEpisode("看到第0话"))
    }

    @Test
    fun `follow status codes`() {
        assertEquals(BilibiliFollowStatus.WISH, BilibiliFollowStatus.fromCode(1))
        assertEquals(BilibiliFollowStatus.DOING, BilibiliFollowStatus.fromCode(2))
        assertEquals(BilibiliFollowStatus.DONE, BilibiliFollowStatus.fromCode(3))
        assertEquals(BilibiliFollowStatus.UNKNOWN, BilibiliFollowStatus.fromCode(0))
    }

    @Test
    fun `wish adds a wish collection without episodes`() {
        assertEquals(BilibiliImportChange(WISH, emptyList()), plan(BilibiliFollowStatus.WISH, NOT_COLLECTED, "看到第3话"))
        assertEquals(BilibiliImportChange.None, plan(BilibiliFollowStatus.WISH, WISH))
    }

    @Test
    fun `doing marks the episodes before the current one`() {
        assertEquals(BilibiliImportChange(DOING, listOf(1, 2)), plan(BilibiliFollowStatus.DOING, NOT_COLLECTED, "看到第3话 05:00"))
        assertEquals(BilibiliImportChange(DOING, emptyList()), plan(BilibiliFollowStatus.DOING, WISH))
    }

    @Test
    fun `doing on a doing collection only adds episodes`() {
        val episodes = episodes(1, 2, 3, 4, watched = setOf(1))
        assertEquals(
            BilibiliImportChange(null, listOf(2)),
            plan(BilibiliFollowStatus.DOING, DOING, "看到第3话", episodes),
        )
        assertEquals(BilibiliImportChange.None, plan(BilibiliFollowStatus.DOING, DOING, "看到第2话", episodes))
    }

    @Test
    fun `done marks every main episode`() {
        val episodes = episodes(1, 2, 3, watched = setOf(2))
        assertEquals(BilibiliImportChange(DONE, listOf(1, 3)), plan(BilibiliFollowStatus.DONE, NOT_COLLECTED, episodes = episodes))
        assertEquals(BilibiliImportChange(DONE, listOf(1, 3)), plan(BilibiliFollowStatus.DONE, DOING, episodes = episodes))
    }

    @Test
    fun `collections are never moved back`() {
        assertEquals(BilibiliImportChange.None, plan(BilibiliFollowStatus.WISH, DOING))
        assertEquals(BilibiliImportChange.None, plan(BilibiliFollowStatus.DOING, DONE, "看到第3话"))
        assertEquals(BilibiliImportChange.None, plan(BilibiliFollowStatus.DONE, DONE))
        assertEquals(BilibiliImportChange.None, plan(BilibiliFollowStatus.DONE, ON_HOLD))
        assertEquals(BilibiliImportChange.None, plan(BilibiliFollowStatus.DOING, DROPPED, "看到第3话"))
        assertEquals(BilibiliImportChange.None, plan(BilibiliFollowStatus.UNKNOWN, NOT_COLLECTED))
    }

    @Test
    fun `series numbering is matched by sort`() {
        // 第二季, 本篇的 sort 为 13..15, ep 为 1..3
        val episodes = episodes(13, 14, 15, ep = { it - 12 })
        assertEquals(listOf(13), plan(BilibiliFollowStatus.DOING, NOT_COLLECTED, "看到第2话", episodes).episodeIds)
        assertEquals(listOf(13, 14), plan(BilibiliFollowStatus.DOING, NOT_COLLECTED, "看到第15话", episodes).episodeIds)
    }

    @Test
    fun `unknown numbering falls back to the position`() {
        val episodes = episodes(1, 2, 3, ep = { null }).map {
            if (it.episodeInfo.type == EpisodeType.MainStory) {
                it.copy(episodeInfo = it.episodeInfo.copy(sort = EpisodeSort("${it.episodeId}.5")))
            } else it
        }
        assertEquals(listOf(1, 2), plan(BilibiliFollowStatus.DOING, NOT_COLLECTED, "看到第3话", episodes).episodeIds)
        assertEquals(listOf(1, 2, 3), plan(BilibiliFollowStatus.DOING, NOT_COLLECTED, "看到第9话", episodes).episodeIds)
    }

    @Test
    fun `finished progress also marks the current episode`() {
        assertEquals(listOf(1, 2, 3), plan(BilibiliFollowStatus.DOING, NOT_COLLECTED, "已看完第3话").episodeIds)
        assertEquals(listOf(1, 2), plan(BilibiliFollowStatus.DOING, NOT_COLLECTED, "看到第3话 23:40").episodeIds)
        // 第二季按系列编号
        val episodes = episodes(13, 14, 15, ep = { it - 12 })
        assertEquals(listOf(13, 14), plan(BilibiliFollowStatus.DOING, NOT_COLLECTED, "已看完第14话", episodes).episodeIds)
    }

    @Test
    fun `numbers past the subject compare by series numbering`() {
        // 哔哩哔哩把第二季两部分放在一页, 编号 25..48; 条目是前半部分, sort 为 25..27
        val firstHalf = episodes(25, 26, 27, ep = { it - 24 })
        assertEquals(listOf(25, 26, 27), plan(BilibiliFollowStatus.DOING, NOT_COLLECTED, "看到第48话", firstHalf).episodeIds)
        // 条目是后半部分, sort 为 39..41, 哔哩哔哩的编号从第二季开头算: 对不上, 不标
        val secondHalf = episodes(39, 40, 41, ep = { it - 38 })
        assertEquals(BilibiliImportChange(DOING, emptyList()), plan(BilibiliFollowStatus.DOING, NOT_COLLECTED, "看到第18话", secondHalf))
    }
}
