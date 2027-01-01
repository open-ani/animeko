/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.mediasource

import me.him188.ani.app.domain.mediasource.web.WebSearchEpisodeInfo
import me.him188.ani.datasources.api.EpisodeSort
import me.him188.ani.datasources.api.EpisodeType
import me.him188.ani.datasources.api.source.MediaFetchRequest
import me.him188.ani.datasources.api.source.SubjectSourceNames
import me.him188.ani.datasources.api.source.SubjectSourceNames.EpisodeMapping
import me.him188.ani.datasources.api.source.SubjectSourceNames.SourceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SourceNameResolverTest {
    private fun request(
        sourceNames: SubjectSourceNames?,
        episodes: List<MediaFetchRequest.Episode> = listOf(MediaFetchRequest.Episode("101", EpisodeSort(1))),
    ) = MediaFetchRequest(
        subjectId = "1",
        episodeId = "101",
        subjectNames = listOf("剧场版 链锯人 蕾塞篇"),
        episodeSort = EpisodeSort(1),
        episodeName = "",
        episodes = episodes,
        sourceNames = sourceNames,
    )

    private fun episode(name: String, channel: String? = "线路A", sort: EpisodeSort? = EpisodeSort(name)) =
        WebSearchEpisodeInfo(channel = channel, name = name, episodeSortOrEp = sort, playUrl = "https://example.com/$channel/$name")

    private fun SourceNameResolver.assign(pageName: String, episodes: List<WebSearchEpisodeInfo>) =
        assignEpisodes(pageName, episodes, toInfo = { it }) { it.episodeSortOrEp?.takeIf { sort -> sort !is EpisodeSort.Unknown } }
            ?.map { (info, sort) -> info.name to sort }

    @Test
    fun `no resolver without source names`() {
        assertNull(SourceNameResolver.createOrNull(request(null)))
        assertNull(SourceNameResolver.createOrNull(request(SubjectSourceNames())))
    }

    @Test
    fun `page names are compared ignoring punctuation and whitespace`() {
        val resolver = assertNotNull(
            SourceNameResolver.createOrNull(request(SubjectSourceNames(names = listOf(SourceName("链锯人 剧场版：蕾塞篇"))))),
        )
        assertNotNull(resolver.find("链锯人剧场版 蕾塞篇"))
        assertNull(resolver.find("链锯人"))
        assertNull(resolver.find("链锯人 剧场版：蕾塞篇 国语"))
    }

    @Test
    fun `the only episode of each channel is the only main episode of the subject`() {
        val resolver = SourceNameResolver.createOrNull(
            request(SubjectSourceNames(names = listOf(SourceName("链锯人 剧场版：蕾塞篇")))),
        )!!

        val assigned = resolver.assign(
            "链锯人 剧场版：蕾塞篇",
            listOf(episode("剧场版", channel = "线路A"), episode("HD中字", channel = "线路B")),
        )

        assertEquals(listOf("剧场版" to EpisodeSort(1), "HD中字" to EpisodeSort(1)), assigned)
    }

    @Test
    fun `a channel with several episodes is parsed by number even for a single episode subject`() {
        val resolver = SourceNameResolver.createOrNull(
            request(SubjectSourceNames(names = listOf(SourceName("链锯人 剧场版：蕾塞篇")))),
        )!!

        val assigned = resolver.assign(
            "链锯人 剧场版：蕾塞篇",
            listOf(episode("01", channel = "线路A"), episode("预告", channel = "线路A"), episode("正片", channel = "线路B")),
        )

        // 线路 A 有两项, 分不清哪个是正片: "预告" 解析不出集号, 被丢弃
        assertEquals(listOf("01" to EpisodeSort(1), "正片" to EpisodeSort(1)), assigned)
    }

    @Test
    fun `a dedicated page of a multi episode subject has no special rule`() {
        val resolver = SourceNameResolver.createOrNull(
            request(
                SubjectSourceNames(names = listOf(SourceName("辉夜大小姐想让我告白 初吻不会结束"))),
                episodes = (1..4).map { MediaFetchRequest.Episode("10$it", EpisodeSort(it)) },
            ),
        )!!

        assertNull(resolver.assign("辉夜大小姐想让我告白 初吻不会结束", listOf(episode("01"), episode("02"))))
    }

    @Test
    fun `an unknown episode list does not count as a single episode subject`() {
        val resolver = SourceNameResolver.createOrNull(
            request(SubjectSourceNames(names = listOf(SourceName("链锯人 剧场版：蕾塞篇"))), episodes = emptyList()),
        )!!

        assertNull(resolver.assign("链锯人 剧场版：蕾塞篇", listOf(episode("剧场版"))))
    }

    @Test
    fun `only mapped episodes of a shared page belong to the subject`() {
        val ova = (1..2).map { MediaFetchRequest.Episode("20$it", EpisodeSort(it)) }
        val resolver = SourceNameResolver.createOrNull(
            request(
                SubjectSourceNames(
                    names = listOf(
                        SourceName(
                            "出包王女",
                            episodes = listOf(
                                EpisodeMapping("201", listOf("OVA1")),
                                EpisodeMapping("202", listOf("OVA2", "特别篇")),
                                // 不在请求的剧集列表里的映射被忽略
                                EpisodeMapping("999", listOf("OVA3")),
                            ),
                        ),
                    ),
                ),
                episodes = ova,
            ),
        )!!

        val assigned = resolver.assign(
            "出包王女",
            listOf(
                episode("01"),
                episode("02"),
                // "OVA01" 与映射里的 "OVA1" 解析为同一个集号
                episode("OVA01", sort = EpisodeSort(1, EpisodeType.OVA)),
                episode("特别篇", sort = null),
                episode("OVA03", sort = EpisodeSort(3, EpisodeType.OVA)),
            ),
        )

        assertEquals(listOf("OVA01" to EpisodeSort(1), "特别篇" to EpisodeSort(2)), assigned)
    }

    @Test
    fun `a shared page maps the current episode when the episode list is unknown`() {
        val resolver = SourceNameResolver.createOrNull(
            request(
                SubjectSourceNames(names = listOf(SourceName("出包王女", listOf(EpisodeMapping("101", listOf("OVA1")))))),
                episodes = emptyList(),
            ),
        )!!

        val assigned = resolver.assign("出包王女", listOf(episode("01"), episode("OVA1", sort = EpisodeSort(1, EpisodeType.OVA))))

        assertEquals(listOf("OVA1" to EpisodeSort(1)), assigned)
    }

    @Test
    fun `other pages are left alone`() {
        val resolver = SourceNameResolver.createOrNull(
            request(SubjectSourceNames(names = listOf(SourceName("链锯人 剧场版：蕾塞篇")))),
        )!!

        assertNull(resolver.assign("链锯人", listOf(episode("01"))))
    }

    @Test
    fun `keywords are trimmed and deduplicated`() {
        val resolver = SourceNameResolver.createOrNull(
            request(SubjectSourceNames(searchKeywords = listOf(" 蕾塞篇 ", "", "蕾塞篇", "链锯人 剧场版"))),
        )!!

        assertEquals(listOf("蕾塞篇", "链锯人 剧场版"), resolver.searchKeywords)
    }
}
