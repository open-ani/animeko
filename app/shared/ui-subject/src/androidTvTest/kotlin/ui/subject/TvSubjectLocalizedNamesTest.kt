/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 */

package me.him188.ani.tv.ui.subject

import me.him188.ani.app.data.models.subject.ContentLanguage
import me.him188.ani.app.data.models.subject.SubjectInfo
import me.him188.ani.app.data.models.subject.Tag
import me.him188.ani.datasources.api.PackedDate
import me.him188.ani.tv.ui.subject.details.detailsMainTag
import me.him188.ani.tv.ui.subject.person.TvPeopleProfile
import me.him188.ani.tv.ui.subject.person.displayNameIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TvSubjectLocalizedNamesTest {
    @Test
    fun mainTagKeepsBangumiTagNameInChinese() {
        val info = subject(tags = listOf(Tag("2024年5月", 100), Tag("运动", 80)))
        assertEquals("运动", detailsMainTag(info, ContentLanguage.CHINESE))
    }

    @Test
    fun mainTagUsesCanonicalEnglishTagNameInEnglish() {
        val info = subject(tags = listOf(Tag("2024年5月", 100), Tag("运动", 80)))
        assertEquals("Sports", detailsMainTag(info, ContentLanguage.ENGLISH))
    }

    @Test
    fun mainTagSkipsSeasonTagWhenItIsTheOnlyTag() {
        val info = subject(tags = listOf(Tag("2024年5月", 100)))
        assertNull(detailsMainTag(info, ContentLanguage.CHINESE))
        assertNull(detailsMainTag(info, ContentLanguage.ENGLISH))
    }

    @Test
    fun peopleProfileUsesChineseNameInChineseAndOriginalNameElsewhere() {
        val profile = TvPeopleProfile("芙莉莲", "フリーレン", image = "", summary = "", infobox = emptyList(), collects = 0)
        assertEquals("芙莉莲", profile.displayNameIn(ContentLanguage.CHINESE))
        assertEquals("フリーレン", profile.displayNameIn(ContentLanguage.JAPANESE))
        assertEquals("フリーレン", profile.displayNameIn(ContentLanguage.ENGLISH))
    }

    @Test
    fun peopleProfileFallsBackToChineseNameWhenOriginalNameIsBlank() {
        val profile = TvPeopleProfile("芙莉莲", "", image = "", summary = "", infobox = emptyList(), collects = 0)
        assertEquals("芙莉莲", profile.displayNameIn(ContentLanguage.ENGLISH))
    }

    private fun subject(tags: List<Tag>) = SubjectInfo.Empty.copy(
        name = "葬送のフリーレン",
        nameCn = "葬送的芙莉莲",
        airDate = PackedDate(2024, 5, 24),
        tags = tags,
    )
}
