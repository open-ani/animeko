/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.exploration

import me.him188.ani.app.data.models.preference.NsfwMode
import me.him188.ani.app.data.models.recommend.RecommendedSubjectInfo
import me.him188.ani.app.data.models.subject.RatingInfo
import me.him188.ani.app.data.models.trending.TrendingSubjectInfo
import me.him188.ani.app.ui.exploration.recommend.recommendedSubjectTitle
import me.him188.ani.app.ui.exploration.search.SubjectPreviewItemInfo
import me.him188.ani.app.ui.exploration.search.searchResultEnglishTitle
import me.him188.ani.app.ui.exploration.trends.trendingSubjectTitle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 覆盖列表接口 (趋势/推荐/搜索) 只下发中文名时, 英文界面优先使用补全的英文显示名.
 */
class LocalizedListTitlesTest {
    private val trending = TrendingSubjectInfo(
        bangumiId = 400602,
        nameCn = "葬送的芙莉莲",
        imageLarge = "",
    )

    private val recommendation = RecommendedSubjectInfo(
        bangumiId = 253,
        nameCn = "星际牛仔",
        name = "カウボーイビバップ",
        imageLarge = "",
    )

    private val searchResult = SubjectPreviewItemInfo(
        subjectId = 1424,
        imageUrl = "",
        title = "轻音少女",
        tags = "",
        staff = null,
        actors = null,
        rating = RatingInfo.Empty,
        nsfw = false,
        nsfwMode = NsfwMode.DISPLAY,
        originalTitle = "けいおん！",
    )

    @Test
    fun `trending title prefers the enriched english name`() {
        assertEquals(
            "Frieren: Beyond Journey's End",
            trendingSubjectTitle(trending, mapOf(400602 to "Frieren: Beyond Journey's End")),
        )
        assertEquals("葬送的芙莉莲", trendingSubjectTitle(trending, emptyMap()))
    }

    @Test
    fun `recommended title uses the enriched english name when present`() {
        assertEquals("Cowboy Bebop", recommendedSubjectTitle(recommendation, mapOf(253 to "Cowboy Bebop")))
        assertNull(recommendedSubjectTitle(recommendation, emptyMap()))
    }

    @Test
    fun `search result title uses the enriched english name when present`() {
        assertEquals("K-ON!", searchResultEnglishTitle(searchResult, mapOf(1424 to "K-ON!")))
        assertNull(searchResultEnglishTitle(searchResult, emptyMap()))
    }
}
