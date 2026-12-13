/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.models.subject

import me.him188.ani.app.data.models.episode.EpisodeInfo
import me.him188.ani.app.data.models.episode.displayNameIn as episodeDisplayNameIn
import me.him188.ani.app.data.models.recommend.displayNameIn as recommendedDisplayNameIn
import me.him188.ani.app.data.models.recommend.RecommendedSubjectInfo
import me.him188.ani.datasources.api.PackedDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * 覆盖角色、人物、职位、角色定位、标签与剧集名称按内容语言选择.
 */
class RelatedContentLocalizationTest {
    private val character = CharacterInfo(
        id = 86246,
        name = "フリーレン",
        nameCn = "芙莉莲",
        actors = emptyList(),
        imageMedium = "",
        imageLarge = "",
    )

    private val person = PersonInfo(
        id = 27114,
        name = "谷口顕也",
        type = PersonType.Individual,
        careers = emptyList(),
        imageLarge = "",
        imageMedium = "",
        summary = "",
        locked = null,
        nameCn = "谷口显也",
    )

    @Test
    fun `character names follow the content language`() {
        assertEquals("芙莉莲", character.displayNameIn(ContentLanguage.CHINESE))
        assertEquals("フリーレン", character.displayNameIn(ContentLanguage.JAPANESE))
        assertEquals("フリーレン", character.displayNameIn(ContentLanguage.ENGLISH))
    }

    @Test
    fun `person names follow the content language`() {
        assertEquals("谷口显也", person.displayNameIn(ContentLanguage.CHINESE))
        assertEquals("谷口顕也", person.displayNameIn(ContentLanguage.ENGLISH))
    }

    @Test
    fun `character role names are localized`() {
        assertEquals("主角", CharacterRole.MAIN.localizedNameIn(ContentLanguage.CHINESE))
        assertEquals(characterRoleEnglishNames[CharacterRole.MAIN.id], CharacterRole.MAIN.localizedNameIn(ContentLanguage.ENGLISH))
        assertNotNull(CharacterRole.SUPPORTING.localizedNameIn(ContentLanguage.ENGLISH))
        assertNotNull(CharacterRole.GUEST.localizedNameIn(ContentLanguage.ENGLISH))
    }

    @Test
    fun `staff position names are localized`() {
        val position = PersonPosition.AnimationWork
        assertEquals("动画制作", position.localizedNameIn(ContentLanguage.CHINESE))
        assertEquals(staffPositionEnglishNames[position.id], position.localizedNameIn(ContentLanguage.ENGLISH))
        assertNotNull(position.localizedNameIn(ContentLanguage.ENGLISH))
    }

    /** 客户端没有英文名的职位回退中文名; 两者都没有时为 null. */
    @Test
    fun `unknown staff position falls back to the chinese name`() {
        val unknown = PersonPosition(999)
        assertEquals(null, unknown.localizedNameIn(ContentLanguage.CHINESE))
        assertEquals(null, unknown.localizedNameIn(ContentLanguage.ENGLISH))
    }

    @Test
    fun `canonical tag names are localized`() {
        val tag = Tag("日常", 100)
        assertEquals("日常", tag.localizedNameIn(ContentLanguage.CHINESE))
        assertEquals(canonicalTagEnglishNames["日常"], tag.localizedNameIn(ContentLanguage.ENGLISH))
        assertNotNull(tag.localizedNameIn(ContentLanguage.ENGLISH))
    }

    /** 用户自定义标签没有译名, 任何语言下都保留原文. */
    @Test
    fun `custom tag names keep the original text`() {
        val tag = Tag("某位用户自定义标签", 1)
        assertEquals("某位用户自定义标签", tag.localizedNameIn(ContentLanguage.CHINESE))
        assertEquals("某位用户自定义标签", tag.localizedNameIn(ContentLanguage.ENGLISH))
    }

    @Test
    fun `episode names follow the content language`() {
        val episode = EpisodeInfo(
            episodeId = 1,
            type = null,
            name = "旅立ちの朝",
            nameCn = "启程的早晨",
            airDate = PackedDate.Invalid,
        )
        assertEquals("启程的早晨", episode.episodeDisplayNameIn(ContentLanguage.CHINESE))
        assertEquals("旅立ちの朝", episode.episodeDisplayNameIn(ContentLanguage.JAPANESE))
        assertEquals("旅立ちの朝", episode.episodeDisplayNameIn(ContentLanguage.ENGLISH))
    }

    @Test
    fun `related subject names follow the content language`() {
        val related = RelatedSubjectInfo(
            subjectId = 400602,
            relation = SubjectRelation.SEQUEL,
            name = "葬送のフリーレン",
            nameCn = "葬送的芙莉莲",
            image = null,
        )
        assertEquals("葬送的芙莉莲", related.displayNameIn(ContentLanguage.CHINESE))
        assertEquals("葬送のフリーレン", related.displayNameIn(ContentLanguage.ENGLISH))
    }

    @Test
    fun `recommended subject names follow the content language`() {
        val recommended = RecommendedSubjectInfo(
            bangumiId = 400602,
            nameCn = "葬送的芙莉莲",
            name = "葬送のフリーレン",
            imageLarge = "",
        )
        assertEquals("葬送的芙莉莲", recommended.recommendedDisplayNameIn(ContentLanguage.CHINESE))
        assertEquals("葬送のフリーレン", recommended.recommendedDisplayNameIn(ContentLanguage.ENGLISH))
    }

    @Test
    fun `blank original names fall back to the chinese name`() {
        val blankOriginal = person.copy(name = "")
        assertEquals("谷口显也", blankOriginal.displayNameIn(ContentLanguage.ENGLISH))
        assertNull(SubjectInfo.Empty.englishAlternateName)
    }
}
