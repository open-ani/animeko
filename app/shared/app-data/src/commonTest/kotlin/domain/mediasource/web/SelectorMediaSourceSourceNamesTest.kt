/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.mediasource.web

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import me.him188.ani.app.domain.mediasource.web.format.SelectorChannelFormatNoChannel
import me.him188.ani.app.domain.mediasource.web.format.SelectorSubjectFormatA
import me.him188.ani.datasources.api.EpisodeSort
import me.him188.ani.datasources.api.Media
import me.him188.ani.datasources.api.source.MediaFetchRequest
import me.him188.ani.datasources.api.source.SubjectSourceNames
import me.him188.ani.datasources.api.source.SubjectSourceNames.EpisodeMapping
import me.him188.ani.datasources.api.source.SubjectSourceNames.SourceName
import me.him188.ani.datasources.api.topic.EpisodeRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

/**
 * 服务端下发的站点页名与搜索关键词 ([MediaFetchRequest.sourceNames]) 在自动匹配里的用法.
 */
class SelectorMediaSourceSourceNamesTest {
    /**
     * 站点上有「链锯人」系列和「出包王女」系列. 剧场版的页面只有一条叫「剧场版」的资源; 「出包王女」的 OVA 列在正篇页面的末尾,
     * 搜「王女」时还能搜到 OVA 自己的页面.
     */
    private class Site {
        val searchKeywords = mutableListOf<String>()
        val openedPages = mutableListOf<String>()
        val engine = MockEngine { request ->
            val url = request.url.toString()
            val html = when {
                url.startsWith("https://example.com/search") -> {
                    val keyword = request.url.parameters["wd"].orEmpty()
                    searchKeywords += keyword
                    when (keyword) {
                        "蕾塞篇" -> searchPage("movie" to "链锯人 剧场版：蕾塞篇", "extra" to "链锯人 蕾塞篇 幕后特辑")
                        "链锯人" -> searchPage("tv" to "链锯人", "movie" to "链锯人 剧场版：蕾塞篇", "extra" to "链锯人 蕾塞篇 幕后特辑")
                        "出包王女" -> searchPage("tolove" to "出包王女", "tolove2" to "出包王女 第二季")
                        "王女" -> searchPage("tolove" to "出包王女", "tolove2" to "出包王女 第二季", "toloveova" to "出包王女 OVA")
                        else -> "<html><body><p>没有找到相关内容</p></body></html>"
                    }
                }

                url.startsWith("https://example.com/subject/") -> {
                    val page = url.substringAfterLast('/').removeSuffix(".html")
                    openedPages += page
                    when (page) {
                        "movie" -> subjectPage("剧场版")
                        "extra" -> subjectPage("第1集")
                        "tolove" -> subjectPage("第1集", "第2集", "OVA1", "OVA2")
                        else -> subjectPage("第1集", "第2集")
                    }
                }

                else -> return@MockEngine respondError(HttpStatusCode.NotFound)
            }
            respond(html, headers = headersOf(HttpHeaders.ContentType, ContentType.Text.Html.toString()))
        }
    }

    private val config = SelectorSearchConfig(
        searchUrl = "https://example.com/search?wd={keyword}",
        requestInterval = Duration.ZERO,
        subjectFormatId = SelectorSubjectFormatA.id,
        selectorSubjectFormatA = SelectorSubjectFormatA.Config(selectLists = "div.result > a"),
        channelFormatId = SelectorChannelFormatNoChannel.id,
        selectorChannelFormatNoChannel = SelectorChannelFormatNoChannel.Config(selectEpisodes = ".list > a"),
    )

    private fun movieRequest(sourceNames: SubjectSourceNames?) = MediaFetchRequest(
        subjectId = "470660",
        episodeId = "1",
        subjectNames = listOf("剧场版 链锯人 蕾塞篇", "劇場版 チェンソーマン レゼ篇"),
        episodeSort = EpisodeSort(1),
        episodeName = "",
        episodes = listOf(MediaFetchRequest.Episode("1", EpisodeSort(1))),
        sourceNames = sourceNames,
    )

    private fun ovaRequest(sourceNames: SubjectSourceNames?, episode: Int = 1) = MediaFetchRequest(
        subjectId = "3325",
        episodeId = "20$episode",
        subjectNames = listOf("出包王女 OVA"),
        episodeSort = EpisodeSort(episode),
        episodeName = "",
        episodes = (1..2).map { MediaFetchRequest.Episode("20$it", EpisodeSort(it)) },
        sourceNames = sourceNames,
    )

    private val movieNames = SubjectSourceNames(
        searchKeywords = listOf("蕾塞篇"),
        names = listOf(SourceName("链锯人 剧场版：蕾塞篇")),
    )

    private val ovaNames = SubjectSourceNames(
        searchKeywords = listOf("出包王女"),
        names = listOf(
            SourceName("出包王女", listOf(EpisodeMapping("201", listOf("OVA1")), EpisodeMapping("202", listOf("OVA2")))),
        ),
    )

    private suspend fun SelectorMediaSource.fetchMedia(request: MediaFetchRequest): List<Media> =
        fetch(request).results.toList().map { it.media }

    private fun List<Media>.describe() = map { "${it.properties.subjectName} ${it.properties.episodeName}" to it.episodeRange }

    @Test
    fun `the source keyword is searched as is and pages of other works are not opened`() = runTest {
        val site = Site()
        val source = createTestSelectorMediaSource(config, site.engine)

        val media = source.fetchMedia(movieRequest(movieNames))

        // 不取首词, 不再按条目名搜索; 「幕后特辑」的页面不打开
        assertEquals(listOf("蕾塞篇"), site.searchKeywords)
        assertEquals(listOf("movie"), site.openedPages)
        // 页面上唯一的一集就是条目的第 1 集, 虽然它叫「剧场版」
        assertEquals(listOf("链锯人 剧场版：蕾塞篇 剧场版" to EpisodeRange.single(EpisodeSort(1))), media.describe())
    }

    @Test
    fun `without source names the only episode of a movie page keeps its unparsable label`() = runTest {
        val site = Site()
        val source = createTestSelectorMediaSource(config, site.engine)

        val media = source.fetchMedia(movieRequest(null))

        assertEquals(listOf("链锯人"), site.searchKeywords)
        assertEquals(listOf("tv", "movie", "extra"), site.openedPages)
        assertEquals(
            EpisodeRange.single(EpisodeSort("剧场版")),
            media.single { it.properties.subjectName == "链锯人 剧场版：蕾塞篇" }.episodeRange,
        )
    }

    @Test
    fun `a source keyword that finds no named page opens the pages matching the subject names`() = runTest {
        val site = Site()
        val source = createTestSelectorMediaSource(config, site.engine)

        // 这个站点用的名字没有收录, 但搜到的页面里有名字能对上条目名的
        val media = source.fetchMedia(
            movieRequest(SubjectSourceNames(searchKeywords = listOf("蕾塞篇"), names = listOf(SourceName("电锯人 蕾塞篇")))).copy(
                subjectNames = listOf("链锯人 蕾塞篇 幕后特辑"),
            ),
        )

        assertEquals(listOf("蕾塞篇"), site.searchKeywords)
        assertEquals(listOf("extra"), site.openedPages)
        assertEquals(listOf("链锯人 蕾塞篇 幕后特辑"), media.map { it.properties.subjectName })
    }

    @Test
    fun `the subject names are searched when the source keyword finds nothing`() = runTest {
        val site = Site()
        val source = createTestSelectorMediaSource(config, site.engine)

        val media = source.fetchMedia(
            movieRequest(SubjectSourceNames(searchKeywords = listOf("不存在的关键词"), names = listOf(SourceName("链锯人 剧场版：蕾塞篇")))),
        )

        assertEquals(listOf("不存在的关键词", "链锯人"), site.searchKeywords)
        assertEquals(listOf("tv", "movie", "extra"), site.openedPages)
        // 按条目名搜到的页面, 页名是下发名字的同样按下发数据对集
        assertEquals(
            EpisodeRange.single(EpisodeSort(1)),
            media.single { it.properties.subjectName == "链锯人 剧场版：蕾塞篇" }.episodeRange,
        )
    }

    @Test
    fun `only the mapped episodes of a shared page are returned and numbered as the subject`() = runTest {
        val site = Site()
        val source = createTestSelectorMediaSource(config, site.engine)

        val media = source.fetchMedia(ovaRequest(ovaNames))

        assertEquals(listOf("出包王女"), site.searchKeywords)
        assertEquals(listOf("tolove"), site.openedPages)
        // 正篇的第 1, 2 集属于别的条目
        assertEquals(
            listOf(
                "出包王女 OVA1" to EpisodeRange.single(EpisodeSort(1)),
                "出包王女 OVA2" to EpisodeRange.single(EpisodeSort(2)),
            ),
            media.describe(),
        )
    }

    @Test
    fun `a page under the subject name is opened next to the named page`() = runTest {
        val site = Site()
        val source = createTestSelectorMediaSource(config, site.engine)

        // 站点在正篇页面之外还有一个 OVA 自己的页面: 两个页面都是这个条目的资源, 第二季不是
        val media = source.fetchMedia(ovaRequest(ovaNames.copy(searchKeywords = listOf("王女"))))

        assertEquals(listOf("王女"), site.searchKeywords)
        assertEquals(listOf("tolove", "toloveova"), site.openedPages)
        assertEquals(
            listOf(
                "出包王女 OVA1" to EpisodeRange.single(EpisodeSort(1)),
                "出包王女 OVA2" to EpisodeRange.single(EpisodeSort(2)),
                "出包王女 OVA 第1集" to EpisodeRange.single(EpisodeSort(1)),
                "出包王女 OVA 第2集" to EpisodeRange.single(EpisodeSort(2)),
            ),
            media.describe(),
        )
    }

    @Test
    fun `the mapping applies to a shared page found by the subject names`() = runTest {
        val site = Site()
        val source = createTestSelectorMediaSource(config, site.engine)

        val media = source.fetchMedia(ovaRequest(ovaNames.copy(searchKeywords = emptyList())))

        assertEquals(listOf("出包王女"), site.searchKeywords)
        assertEquals(listOf("tolove", "tolove2"), site.openedPages)
        assertEquals(
            listOf("OVA1", "OVA2"),
            media.filter { it.properties.subjectName == "出包王女" }.map { it.properties.episodeName },
        )
    }

    @Test
    fun `switching episodes reuses the cached page of a source keyword`() = runTest {
        val site = Site()
        val source = createTestSelectorMediaSource(
            config, site.engine, cacheDao = InMemoryWebSearchSessionCacheDao(), cacheTtl = 1.hours,
        )

        val first = source.fetchMedia(ovaRequest(ovaNames, episode = 1))
        val second = source.fetchMedia(ovaRequest(ovaNames, episode = 2))

        assertEquals(listOf("出包王女"), site.searchKeywords)
        assertEquals(listOf("tolove"), site.openedPages)
        assertEquals(first.describe(), second.describe())
    }

    @Test
    fun `a cached movie page is fresh although its label has no episode number`() = runTest {
        val site = Site()
        val source = createTestSelectorMediaSource(
            config, site.engine, cacheDao = InMemoryWebSearchSessionCacheDao(), cacheTtl = 1.hours,
        )

        source.fetchMedia(movieRequest(movieNames))
        val media = source.fetchMedia(movieRequest(movieNames))

        assertEquals(listOf("蕾塞篇"), site.searchKeywords)
        assertEquals(listOf("movie"), site.openedPages)
        assertEquals(listOf("链锯人 剧场版：蕾塞篇 剧场版" to EpisodeRange.single(EpisodeSort(1))), media.describe())
    }

    private companion object {
        fun searchPage(vararg subjects: Pair<String, String>): String = buildString {
            append("<html><body>")
            for ((id, name) in subjects) {
                append("""<div class="result"><a href="/subject/$id.html" title="$name">$name</a></div>""")
            }
            append("</body></html>")
        }

        fun subjectPage(vararg episodes: String): String = buildString {
            append("""<html><body><div class="list">""")
            episodes.forEachIndexed { index, name -> append("""<a href="/play/${index + 1}.html">$name</a>""") }
            append("</div></body></html>")
        }
    }
}
