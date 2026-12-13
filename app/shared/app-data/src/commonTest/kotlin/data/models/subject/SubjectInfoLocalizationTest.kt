/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.models.subject

import me.him188.ani.app.domain.search.SubjectType
import me.him188.ani.datasources.api.PackedDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 覆盖条目名称按内容语言选择, 以及英文名从 Bangumi 别名中提取的规则.
 */
class SubjectInfoLocalizationTest {
    private fun subject(
        name: String = "葬送のフリーレン",
        nameCn: String = "葬送的芙莉莲",
        aliases: List<String> = listOf(
            "Frieren: Beyond Journey's End",
            "Sousou no Frieren",
            "葬送的芙莉蓮",
        ),
    ) = SubjectInfo(
        subjectId = 400602,
        subjectType = SubjectType.ANIME,
        name = name,
        nameCn = nameCn,
        summary = "",
        nsfw = false,
        imageLarge = "",
        totalEpisodes = 0,
        airDate = PackedDate.Invalid,
        tags = emptyList(),
        aliases = aliases,
        ratingInfo = RatingInfo.Empty,
        collectionStats = SubjectCollectionStats.Zero,
        completeDate = PackedDate.Invalid,
    )

    @Test
    fun `english alias picks the first ascii alias`() {
        assertEquals("Frieren: Beyond Journey's End", subject().englishAlternateName)
    }

    @Test
    fun `english alias ignores chinese and japanese aliases`() {
        assertEquals("Cowboy Bebop", subject(aliases = listOf("星际牛仔", "カウボーイビバップ", "Cowboy Bebop")).englishAlternateName)
        assertNull(subject(aliases = listOf("星际牛仔", "カウボーイビバップ")).englishAlternateName)
    }

    @Test
    fun `chinese display name prefers the chinese title`() {
        assertEquals("葬送的芙莉莲", subject().displayNameIn(ContentLanguage.CHINESE))
    }

    @Test
    fun `japanese display name prefers the original title`() {
        assertEquals("葬送のフリーレン", subject().displayNameIn(ContentLanguage.JAPANESE))
    }

    @Test
    fun `english display name uses the english alias`() {
        assertEquals("Frieren: Beyond Journey's End", subject().displayNameIn(ContentLanguage.ENGLISH))
    }

    /** 没有拉丁别名时英文界面回退日文原名, 不回退中文名. */
    @Test
    fun `english display name falls back to the original title`() {
        val info = subject(aliases = listOf("葬送的芙莉蓮"))
        assertEquals("葬送のフリーレン", info.displayNameIn(ContentLanguage.ENGLISH))
    }

    /** 原名缺失时回退中文名. */
    @Test
    fun `english display name falls back to the chinese title when the original title is blank`() {
        val info = subject(name = "", aliases = emptyList())
        assertEquals("葬送的芙莉莲", info.displayNameIn(ContentLanguage.ENGLISH))
    }

    /** 用户开启「显示原名」时, 无论界面语言都显示原名. */
    @Test
    fun `preferred display name honours the show original title setting`() {
        assertEquals(
            "葬送のフリーレン",
            subject().preferredDisplayName(useOriginalTitle = true, language = ContentLanguage.ENGLISH),
        )
        assertEquals(
            "Frieren: Beyond Journey's End",
            subject().preferredDisplayName(useOriginalTitle = false, language = ContentLanguage.ENGLISH),
        )
    }

    /** 原名为空时「显示原名」回退中文名. */
    @Test
    fun `preferred display name falls back when the original title is blank`() {
        assertEquals(
            "葬送的芙莉莲",
            subject(name = "").preferredDisplayName(useOriginalTitle = true, language = ContentLanguage.JAPANESE),
        )
    }
}
