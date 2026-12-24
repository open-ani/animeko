/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 */

package me.him188.ani.tv.ui.episode

import me.him188.ani.app.data.models.episode.EpisodeInfo
import me.him188.ani.app.data.models.subject.ContentLanguage
import me.him188.ani.app.data.models.subject.SubjectInfo
import me.him188.ani.datasources.api.EpisodeType
import kotlin.test.Test
import kotlin.test.assertEquals

class TvEpisodeDisplayNamesTest {
    private val subjectInfo = SubjectInfo.Empty.copy(
        name = "葬送のフリーレン",
        nameCn = "葬送的芙莉莲",
        aliases = listOf("Frieren: Beyond Journey's End"),
    )
    private val episodeInfo = EpisodeInfo(
        episodeId = 1,
        type = EpisodeType.MainStory,
        name = "旅立ちの朝",
        nameCn = "启程的早晨",
    )

    @Test
    fun titleUsesChineseNamesInChinese() {
        val title = TvEpisodeTitle(subjectInfo = subjectInfo, episodeInfo = episodeInfo)
        assertEquals("葬送的芙莉莲", title.subjectDisplayName(useOriginalTitle = false, ContentLanguage.CHINESE))
        assertEquals("启程的早晨", title.episodeDisplayName(useOriginalTitle = false, ContentLanguage.CHINESE))
    }

    @Test
    fun titlePrefersEnglishAliasForSubjectAndOriginalEpisodeNameInEnglish() {
        val title = TvEpisodeTitle(subjectInfo = subjectInfo, episodeInfo = episodeInfo)
        assertEquals("Frieren: Beyond Journey's End", title.subjectDisplayName(useOriginalTitle = false, ContentLanguage.ENGLISH))
        assertEquals("旅立ちの朝", title.episodeDisplayName(useOriginalTitle = false, ContentLanguage.ENGLISH))
    }

    @Test
    fun titleUsesOriginalNamesWhenShowOriginalTitleIsEnabled() {
        val title = TvEpisodeTitle(subjectInfo = subjectInfo, episodeInfo = episodeInfo)
        assertEquals("葬送のフリーレン", title.subjectDisplayName(useOriginalTitle = true, ContentLanguage.CHINESE))
        assertEquals("旅立ちの朝", title.episodeDisplayName(useOriginalTitle = true, ContentLanguage.CHINESE))
    }

    @Test
    fun precomputedTitleStringsRemainFallbackWithoutRawInfo() {
        val title = TvEpisodeTitle("测试番剧", "5", "死者的幻影")
        assertEquals("测试番剧", title.subjectDisplayName(useOriginalTitle = false, ContentLanguage.ENGLISH))
        assertEquals("死者的幻影", title.episodeDisplayName(useOriginalTitle = false, ContentLanguage.ENGLISH))
    }

    @Test
    fun stripTitleFollowsLanguageWhenRawEpisodeInfoIsAvailable() {
        val chinese = TvStripEpisode(1, "1", "启程的早晨", false, episodeInfo = episodeInfo)
        assertEquals("启程的早晨", chinese.displayTitle(useOriginalTitle = false, ContentLanguage.CHINESE))
        assertEquals("旅立ちの朝", chinese.displayTitle(useOriginalTitle = false, ContentLanguage.ENGLISH))

        val precomputed = TvStripEpisode(1, "1", "第 1 集", false)
        assertEquals("第 1 集", precomputed.displayTitle(useOriginalTitle = false, ContentLanguage.ENGLISH))
    }
}
