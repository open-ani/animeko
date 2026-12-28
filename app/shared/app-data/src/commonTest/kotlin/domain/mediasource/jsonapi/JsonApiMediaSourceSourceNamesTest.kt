/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.mediasource.jsonapi

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import me.him188.ani.app.domain.mediasource.web.InMemoryWebSearchSessionCacheDao
import me.him188.ani.datasources.api.DefaultMedia
import me.him188.ani.datasources.api.EpisodeSort
import me.him188.ani.datasources.api.source.MediaFetchRequest
import me.him188.ani.datasources.api.source.SubjectSourceNames
import me.him188.ani.datasources.api.topic.EpisodeRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

/**
 * 服务端下发的数据源名字 ([SubjectSourceNames]) 在 JSON API 数据源上的行为.
 */
class JsonApiMediaSourceSourceNamesTest {
    /**
     * 模拟站点: 只认「芙莉莲」「魔法」两个关键词.
     *
     * - 「芙莉莲」搜到第一季 (26) 和第二季 (3252). 第一季的页面末尾附有一集特别篇 `SP01`, 它在 Bangumi 上是另一个条目.
     * - 「魔法」搜到剧场版 (77), 页面上唯一的一集叫「HD中字」, 没有集号.
     */
    private class Site {
        val requests = mutableListOf<HttpRequestData>()

        val engine = MockEngine { request ->
            requests += request
            val url = request.url.toString()
            val body = request.bodyText.orEmpty()
            when {
                url == "https://api.example.com/search" -> respondJson(
                    when {
                        "\"keyword\":\"芙莉莲\"" in body -> SampleSite.SEARCH_RESPONSE
                        "\"keyword\":\"魔法\"" in body -> """[{"id": 77, "title": "芙莉莲剧场版：魔法的尽头"}]"""
                        else -> "[]"
                    },
                )

                url.startsWith("https://api.example.com/episodes?anime_id=26") -> respondJson(
                    """
                    [{"id": 2601, "episode_number": 1.0, "title": "冒险的结束", "kind": "main"},
                     {"id": 2602, "episode_number": 2.0, "title": "魔法并不一定要有用", "kind": "main"},
                     {"id": 2699, "episode_number": 1.0, "title": "SP01", "kind": "sp"}]
                    """.trimIndent(),
                )

                url.startsWith("https://api.example.com/episodes?anime_id=3252") -> respondJson(SampleSite.EPISODES_RESPONSE)
                url.startsWith("https://api.example.com/episodes?anime_id=77") ->
                    respondJson("""[{"id": 7701, "title": "HD中字", "kind": "movie"}]""")

                else -> respondError(HttpStatusCode.NotFound)
            }
        }

        val searchKeywords
            get() = requests.filter { it.url.encodedPath.endsWith("/search") }
                .map { Regex("\"keyword\":\"([^\"]*)\"").find(it.bodyText.orEmpty())!!.groupValues[1] }
        val episodeRequests get() = requests.filter { it.url.encodedPath.endsWith("/episodes") }.map { it.url.toString() }
    }

    // 剧集的显示名称直接用站点的名称, 映射按它来写
    private val config = SampleSite.config.copy(
        requestInterval = Duration.ZERO,
        subject = SampleSite.config.subject.copy(
            episodes = SampleSite.config.subject.episodes.copy(nameTemplate = ""),
        ),
    )

    /**
     * 一个只有一集正片的条目, 它的条目名在站点上搜不到.
     */
    private fun request(sourceNames: SubjectSourceNames?) = MediaFetchRequest(
        subjectId = "400602",
        episodeId = "900",
        subjectNames = listOf("葬送的芙莉莲 ～●●的魔法～"),
        episodeSort = EpisodeSort(1),
        episodeName = "",
        episodes = listOf(MediaFetchRequest.Episode(episodeId = "900", sort = EpisodeSort(1), ep = EpisodeSort(1), name = "")),
        sourceNames = sourceNames,
    )

    private suspend fun JsonApiMediaSource.fetchMedia(request: MediaFetchRequest): List<DefaultMedia> =
        fetch(request).results.toList().map { it.media as DefaultMedia }

    private val sharedPage = SubjectSourceNames(
        searchKeywords = listOf("芙莉莲"),
        names = listOf(
            SubjectSourceNames.SourceName(
                name = "葬送的芙莉莲",
                episodes = listOf(SubjectSourceNames.EpisodeMapping(episodeId = "900", sorts = listOf("SP01"))),
            ),
        ),
    )

    @Test
    fun `without source names the subject is not found`() = runTest {
        val site = Site()
        val source = createTestJsonApiMediaSource(config, site.engine)

        assertEquals(emptyList(), source.fetchMedia(request(sourceNames = null)))
        assertTrue(site.episodeRequests.isEmpty())
    }

    @Test
    fun `a source keyword is searched verbatim and pages of other works are not loaded`() = runTest {
        val site = Site()
        val source = createTestJsonApiMediaSource(config, site.engine)

        val media = source.fetchMedia(request(sharedPage))

        // 关键词搜到了下发的页面, 不再用条目名搜索; 同时搜到的第二季不是下发的名字, 不为它请求剧集
        assertEquals(listOf("芙莉莲"), site.searchKeywords)
        assertEquals(listOf("https://api.example.com/episodes?anime_id=26"), site.episodeRequests)
        assertTrue(media.isNotEmpty())
        assertTrue(media.all { it.properties.subjectName == "葬送的芙莉莲" })
    }

    @Test
    fun `a page under the subject name is loaded next to the named page`() = runTest {
        val site = Site()
        val source = createTestJsonApiMediaSource(config, site.engine)

        // 站点在共用页面之外还有一个按条目名收录的页面: 两个页面都是这个条目的资源
        val media = source.fetchMedia(request(sharedPage).copy(subjectNames = listOf("葬送的芙莉莲 第二季")))

        assertEquals(listOf("芙莉莲"), site.searchKeywords)
        assertEquals(
            listOf("https://api.example.com/episodes?anime_id=26", "https://api.example.com/episodes?anime_id=3252"),
            site.episodeRequests,
        )
        assertEquals(setOf("葬送的芙莉莲", "葬送的芙莉莲 第二季"), media.map { it.properties.subjectName }.toSet())
        // 共用页面上仍然只有映射的那一集
        assertEquals(setOf("2699"), media.filter { it.properties.subjectName == "葬送的芙莉莲" }.map { it.mediaId.substringAfterLast('-') }.toSet())
    }

    @Test
    fun `a shared page yields only the mapped episode numbered as the subject numbers it`() = runTest {
        val site = Site()
        val source = createTestJsonApiMediaSource(config, site.engine)

        val media = source.fetchMedia(request(sharedPage))

        // 页面上第 1 集是第一季的, 不属于本条目; SP01 才是本条目的第 1 集
        assertEquals(setOf("2699"), media.map { it.mediaId.substringAfterLast('-') }.toSet())
        assertTrue(media.all { it.episodeRange == EpisodeRange.single(EpisodeSort(1)) })
    }

    @Test
    fun `a shared page read from the search cache keeps its mapping`() = runTest {
        val site = Site()
        val source = createTestJsonApiMediaSource(
            config, site.engine, cacheDao = InMemoryWebSearchSessionCacheDao(), cacheTtl = 1.hours,
            getTimeMillis = { testScheduler.currentTime },
        )

        val first = source.fetchMedia(request(sharedPage))
        val cached = source.fetchMedia(request(sharedPage))

        assertEquals(1, site.searchKeywords.size)
        assertEquals(first.map { it.mediaId }, cached.map { it.mediaId })
        assertEquals(setOf("2699"), cached.map { it.mediaId.substringAfterLast('-') }.toSet())
    }

    @Test
    fun `the only episode of a dedicated page is the only episode of the subject whatever the site calls it`() = runTest {
        val site = Site()
        val source = createTestJsonApiMediaSource(config, site.engine)
        val dedicated = SubjectSourceNames(
            searchKeywords = listOf("魔法"),
            names = listOf(SubjectSourceNames.SourceName(name = "芙莉莲剧场版 魔法的尽头")),
        )

        val media = source.fetchMedia(request(dedicated))

        // 页名与下发的名字只差标点
        assertEquals(listOf("魔法"), site.searchKeywords)
        assertEquals(setOf("7701"), media.map { it.mediaId.substringAfterLast('-') }.toSet())
        assertTrue(media.all { it.episodeRange == EpisodeRange.single(EpisodeSort(1)) })
    }

    @Test
    fun `a keyword that finds no named page gives way to the subject names`() = runTest {
        val site = Site()
        val source = createTestJsonApiMediaSource(config, site.engine)
        // 站点改了页名: 下发的名字已经对不上任何页面
        val stale = SubjectSourceNames(
            searchKeywords = listOf("芙莉莲"),
            names = listOf(SubjectSourceNames.SourceName(name = "葬送的芙莉莲 特别篇")),
        )

        val media = source.fetchMedia(request(stale))

        assertEquals(emptyList(), media)
        // 下发的关键词之后照常用条目名搜索
        assertEquals("芙莉莲", site.searchKeywords.first())
        assertTrue(site.searchKeywords.size > 1)
        assertTrue(site.episodeRequests.isEmpty())
    }
}
