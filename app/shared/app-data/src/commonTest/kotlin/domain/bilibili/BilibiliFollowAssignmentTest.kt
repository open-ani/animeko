/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.bilibili

import kotlin.test.Test
import kotlin.test.assertEquals

class BilibiliFollowAssignmentTest {
    private fun follow(mediaId: Long, status: BilibiliFollowStatus, progress: String = "") = BilibiliFollow(
        mediaId = mediaId, seasonId = mediaId, title = "t$mediaId", status = status, progress = progress,
        totalCount = null, coverUrl = null,
    )

    @Test
    fun `unmatched follows are listed`() {
        val a = follow(1, BilibiliFollowStatus.DONE)
        val result = assignBilibiliFollows(listOf(a to emptyList()))
        assertEquals(emptyList(), result.toFetch)
        assertEquals(listOf<BilibiliImportEntry>(BilibiliImportEntry.Unmatched(a)), result.entries)
    }

    @Test
    fun `watching a media with several subjects is ambiguous`() {
        val doing = follow(1, BilibiliFollowStatus.DOING, "看到第3话")
        val done = follow(2, BilibiliFollowStatus.DONE)
        val result = assignBilibiliFollows(listOf(doing to listOf(10, 11), done to listOf(20, 21)))
        assertEquals(listOf(20 to done, 21 to done), result.toFetch)
        assertEquals(listOf<BilibiliImportEntry>(BilibiliImportEntry.Ambiguous(doing, listOf(10, 11))), result.entries)
    }

    @Test
    fun `follows of the same subject import the furthest one`() {
        val wish = follow(1, BilibiliFollowStatus.WISH)
        val doing3 = follow(2, BilibiliFollowStatus.DOING, "看到第3话")
        val doing7 = follow(3, BilibiliFollowStatus.DOING, "看到第7话")
        val result = assignBilibiliFollows(listOf(wish to listOf(10), doing3 to listOf(10), doing7 to listOf(10)))
        assertEquals(listOf(10 to doing7), result.toFetch)
        assertEquals(
            listOf<BilibiliImportEntry>(
                BilibiliImportEntry.Duplicate(wish, 10, doing7),
                BilibiliImportEntry.Duplicate(doing3, 10, doing7),
            ),
            result.entries,
        )
    }

    @Test
    fun `done wins over doing for the same subject`() {
        val doing = follow(1, BilibiliFollowStatus.DOING, "看到第12话")
        val done = follow(2, BilibiliFollowStatus.DONE)
        assertEquals(listOf(10 to done), assignBilibiliFollows(listOf(doing to listOf(10), done to listOf(10))).toFetch)
    }

    @Test
    fun `entry keys are unique`() {
        val a = follow(1, BilibiliFollowStatus.DONE)
        val keys = listOf(
            BilibiliImportEntry.Failed(a, 10),
            BilibiliImportEntry.Failed(a, 11),
            BilibiliImportEntry.Duplicate(a, 10, a),
            BilibiliImportEntry.Unmatched(a),
            BilibiliImportEntry.Ambiguous(a, listOf(10, 11)),
        ).map { it.key }
        assertEquals(keys.size, keys.toSet().size)
    }
}
