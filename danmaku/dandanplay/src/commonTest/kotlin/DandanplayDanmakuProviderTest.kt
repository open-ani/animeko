/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.danmaku.dandanplay

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.ServerResponseException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpResponseData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import me.him188.ani.danmaku.api.DanmakuContent
import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.DanmakuLocation
import me.him188.ani.danmaku.api.DanmakuServiceId
import me.him188.ani.danmaku.api.provider.DanmakuEpisode
import me.him188.ani.danmaku.api.provider.DanmakuFetchRequest
import me.him188.ani.danmaku.api.provider.DanmakuFetchResult
import me.him188.ani.danmaku.api.provider.DanmakuMatchInfo
import me.him188.ani.danmaku.api.provider.DanmakuMatchMethod
import me.him188.ani.danmaku.api.provider.DanmakuProviderId
import me.him188.ani.danmaku.api.provider.DanmakuSplitSeasonMatcher
import me.him188.ani.danmaku.api.provider.DanmakuSubject
import me.him188.ani.danmaku.dandanplay.data.DandanplayMatchVideoResponse
import me.him188.ani.datasources.api.EpisodeSort
import me.him188.ani.datasources.api.PackedDate
import me.him188.ani.utils.ktor.asScopedHttpClient
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class DandanplayDanmakuProviderTest {
    @Test
    fun `fetchAutomatic uses Bangumi subject id mapping before existing matching`() = runTest {
        val seenPaths = mutableListOf<String>()
        val provider = createProvider { path ->
            seenPaths += path
            when (path) {
                "/api/v2/bangumi/bgmtv/113906" -> respondJson(
                    """
                    {
                      "success": true,
                      "errorCode": 0,
                      "errorMessage": "",
                      "bangumi": {
                        "animeTitle": "网球优等生 第二期",
                        "type": "tvseries",
                        "episodes": [
                          {
                            "episodeId": 108470001,
                            "episodeTitle": "第1话 世界与鸿沟",
                            "episodeNumber": "1",
                            "lastWatched": null,
                            "airDate": "2015-04-05T00:00:00"
                          }
                        ]
                      }
                    }
                    """.trimIndent(),
                )

                "/api/v2/comment/108470001" -> respondJson("""{"count":0,"comments":[]}""")
                else -> error("Unexpected request: $path")
            }
        }

        val result = provider.fetchAutomatic(
            request(
                subjectId = 113906,
                subjectName = "ベイビーステップ 第2シリーズ",
                episodeSort = EpisodeSort(1),
                episodeName = "世界と壁",
            ),
        ).single()

        val method = assertIs<DanmakuMatchMethod.Exact>(result.matchInfo.method)
        assertEquals("网球优等生 第二期", method.subjectTitle)
        assertEquals("第1话 世界与鸿沟", method.episodeTitle)
        assertEquals(
            listOf(
                "/api/v2/bangumi/bgmtv/113906",
                "/api/v2/comment/108470001",
            ),
            seenPaths,
        )
    }

    @Test
    fun `fetchAutomatic falls back to existing matching when Bangumi subject id mapping is missing`() = runTest {
        val seenPaths = mutableListOf<String>()
        val provider = createProvider { path ->
            seenPaths += path
            when (path) {
                "/api/v2/bangumi/bgmtv/999999999" -> respondJson(
                    """
                    {
                      "success": false,
                      "errorCode": 7,
                      "errorMessage": "无法找到指定的资源",
                      "bangumi": null
                    }
                    """.trimIndent(),
                )

                "/api/v2/search/episodes" -> respondJson(
                    """
                    {
                      "success": true,
                      "errorCode": 0,
                      "errorMessage": "",
                      "hasMore": false,
                      "animes": [
                        {
                          "animeId": 1,
                          "animeTitle": "fallback subject",
                          "episodes": [
                            {
                              "episodeId": 123456,
                              "episodeTitle": "fallback episode",
                              "episodeNumber": "1"
                            }
                          ]
                        }
                      ]
                    }
                    """.trimIndent(),
                )

                "/api/v2/comment/123456" -> respondJson("""{"count":0,"comments":[]}""")
                else -> error("Unexpected request: $path")
            }
        }

        val result = provider.fetchAutomatic(
            request(
                subjectId = 999999999,
                subjectName = "fallback subject",
                episodeSort = EpisodeSort(1),
                episodeName = "fallback episode",
            ),
        ).single()

        val method = assertIs<DanmakuMatchMethod.Exact>(result.matchInfo.method)
        assertEquals("fallback subject", method.subjectTitle)
        assertEquals("fallback episode", method.episodeTitle)
        assertEquals(
            listOf(
                "/api/v2/bangumi/bgmtv/999999999",
                "/api/v2/search/episodes",
                "/api/v2/comment/123456",
            ),
            seenPaths,
        )
    }

    /**
     * 弹弹 play 把 Re:Zero 第四季的丧失篇和夺还篇合并为一个番剧 (1-19 话), 只映射到丧失篇的 Bangumi 条目.
     * 夺还篇的 Bangumi 条目没有映射, 只能走剧集搜索; 搜索结果没有集数, 且中文名与弹弹的日文标题不同.
     */
    @Test
    fun `fetchAutomatic matches merged split cour episode by original title from episode search`() = runTest {
        val provider = createProvider { path ->
            when (path) {
                "/api/v2/bangumi/bgmtv/633836" -> respondJson(
                    """{"success": false, "errorCode": 7, "errorMessage": "无法找到指定的资源", "bangumi": null}""",
                )

                "/api/v2/search/episodes" -> respondJson(
                    """
                    {
                      "success": true, "errorCode": 0, "errorMessage": "", "hasMore": false,
                      "animes": [
                        {
                          "animeId": 19242,
                          "animeTitle": "Re：从零开始的异世界生活 第四季",
                          "episodes": [
                            {"episodeId": 192420007, "episodeTitle": "第7话 コンビニを出ると, そこは不思議の世界でした"},
                            {"episodeId": 192420009, "episodeTitle": "第9话 残骸"},
                            {"episodeId": 192420018, "episodeTitle": "第18话 ラム"},
                            {"episodeId": 192420019, "episodeTitle": "第19话"}
                          ]
                        }
                      ]
                    }
                    """.trimIndent(),
                )

                "/api/v2/comment/192420018" -> respondJson("""{"count":0,"comments":[]}""")
                else -> error("Unexpected request: $path")
            }
        }

        val result = provider.fetchAutomatic(
            request(
                subjectId = 633836,
                subjectName = "Re：从零开始的异世界生活 第四季 夺还篇",
                episodeSort = EpisodeSort(84),
                episodeEp = EpisodeSort(7),
                episodeName = "拉姆",
                episodeNames = listOf("ラム", "拉姆"),
            ),
        ).single()

        val method = assertIs<DanmakuMatchMethod.Exact>(result.matchInfo.method)
        assertEquals("第18话 ラム", method.episodeTitle)
    }

    /**
     * 条目的几个名字都搜到同一部番剧. 重复的结果不能让标题匹配以为有多个候选.
     */
    @Test
    fun `fetchAutomatic matches title when several names find the same anime`() = runTest {
        val provider = createProvider { path ->
            when (path) {
                "/api/v2/bangumi/bgmtv/633836" -> respondJson(NO_MAPPING_RESPONSE)
                "/api/v2/search/episodes" -> respondJson(
                    """
                    {
                      "success": true, "errorCode": 0, "errorMessage": "", "hasMore": false,
                      "animes": [
                        {
                          "animeId": 19242,
                          "animeTitle": "Re：从零开始的异世界生活 第四季",
                          "episodes": [
                            {"episodeId": 192420005, "episodeTitle": "第5话 棒振り"},
                            {"episodeId": 192420012, "episodeTitle": "第12话 これからの話"}
                          ]
                        }
                      ]
                    }
                    """.trimIndent(),
                )

                "/api/v2/comment/192420012" -> respondJson("""{"count":0,"comments":[]}""")
                else -> error("Unexpected request: $path")
            }
        }

        val result = provider.fetchAutomatic(
            request(
                subjectId = 633836,
                subjectName = "Re：从零开始的异世界生活 第四季 夺还篇",
                episodeSort = EpisodeSort(78),
                episodeEp = EpisodeSort(1),
                episodeName = "接下来的事",
                episodeNames = listOf("これからの話", "接下来的事"),
                subjectNames = listOf("Re：从零开始的异世界生活 第四季 夺还篇", "Re：從零開始的異世界生活 第四季 奪還篇"),
            ),
        ).single()

        val method = assertIs<DanmakuMatchMethod.Exact>(result.matchInfo.method)
        assertEquals("第12话 これからの話", method.episodeTitle)
    }

    @Test
    fun `fetchAutomatic prefers title over episode number when Bangumi mapping covers merged cours`() = runTest {
        val provider = createProvider { path ->
            when (path) {
                "/api/v2/bangumi/bgmtv/633836" -> respondJson(
                    """
                    {
                      "success": true, "errorCode": 0, "errorMessage": "",
                      "bangumi": {
                        "animeTitle": "Re：从零开始的异世界生活 第四季",
                        "type": "tvseries",
                        "episodes": [
                          {"episodeId": 192420007, "episodeTitle": "第7话 コンビニを出ると, そこは不思議の世界でした", "episodeNumber": "7", "lastWatched": null, "airDate": "2026-09-23T00:00:00"},
                          {"episodeId": 192420018, "episodeTitle": "第18话 ラム", "episodeNumber": "18", "lastWatched": null, "airDate": "2026-09-23T00:00:00"}
                        ]
                      }
                    }
                    """.trimIndent(),
                )

                "/api/v2/comment/192420018" -> respondJson("""{"count":0,"comments":[]}""")
                else -> error("Unexpected request: $path")
            }
        }

        val result = provider.fetchAutomatic(
            request(
                subjectId = 633836,
                subjectName = "Re：从零开始的异世界生活 第四季 夺还篇",
                episodeSort = EpisodeSort(84),
                episodeEp = EpisodeSort(7),
                episodeName = "拉姆",
                episodeNames = listOf("ラム", "拉姆"),
            ),
        ).single()

        val method = assertIs<DanmakuMatchMethod.Exact>(result.matchInfo.method)
        assertEquals("第18话 ラム", method.episodeTitle)
    }

    @Test
    fun `fetchAutomatic falls back to episode number when title is unknown`() = runTest {
        val provider = createProvider { path ->
            when (path) {
                "/api/v2/bangumi/bgmtv/633836" -> respondJson(
                    """
                    {
                      "success": true, "errorCode": 0, "errorMessage": "",
                      "bangumi": {
                        "animeTitle": "Re：从零开始的异世界生活 第四季",
                        "type": "tvseries",
                        "episodes": [
                          {"episodeId": 192420007, "episodeTitle": "第7话 コンビニを出ると, そこは不思議の世界でした", "episodeNumber": "7", "lastWatched": null, "airDate": "2026-09-23T00:00:00"},
                          {"episodeId": 192420019, "episodeTitle": "第19话", "episodeNumber": "19", "lastWatched": null, "airDate": "2026-09-23T00:00:00"}
                        ]
                      }
                    }
                    """.trimIndent(),
                )

                "/api/v2/comment/192420007" -> respondJson("""{"count":0,"comments":[]}""")
                else -> error("Unexpected request: $path")
            }
        }

        val result = provider.fetchAutomatic(
            request(
                subjectId = 633836,
                subjectName = "Re：从零开始的异世界生活 第四季 夺还篇",
                episodeSort = EpisodeSort(84),
                episodeEp = EpisodeSort(7),
                episodeName = "",
                episodeNames = emptyList(),
            ),
        ).single()

        val method = assertIs<DanmakuMatchMethod.Exact>(result.matchInfo.method)
        assertEquals("第7话 コンビニを出ると, そこは不思議の世界でした", method.episodeTitle)
    }

    /**
     * 夺还篇的条目在弹弹没有映射, 合并的番剧关联在丧失篇上. 第 6 集在合并番剧上是第 17 话, 弹弹还没有它的标题.
     */
    @Test
    fun `fetchAutomatic matches split season episode by season number on merged anime of previous part`() = runTest {
        val seenPaths = mutableListOf<String>()
        val provider = createProvider { path ->
            seenPaths += path
            when (path) {
                "/api/v2/bangumi/bgmtv/633836" -> respondJson(NO_MAPPING_RESPONSE)
                "/api/v2/bangumi/bgmtv/547888" -> respondJson(REZERO_S4_MERGED_RESPONSE)
                "/api/v2/comment/192420017" -> respondJson("""{"count":0,"comments":[]}""")
                else -> error("Unexpected request: $path")
            }
        }
        val splitSeason = ReZeroS4Part2Matcher(seasonNumber = 17)

        val result = provider.fetchAutomatic(
            request(
                subjectId = 633836,
                subjectName = "Re：从零开始的异世界生活 第四季 夺还篇",
                episodeSort = EpisodeSort(83),
                episodeEp = EpisodeSort(6),
                episodeName = "Good Loser",
                episodeNames = listOf("グッドルーザー", "Good Loser"),
                splitSeason = splitSeason,
            ),
        ).single()

        val method = assertIs<DanmakuMatchMethod.Exact>(result.matchInfo.method)
        assertEquals("第17话", method.episodeTitle)
        assertEquals(
            listOf(
                "/api/v2/bangumi/bgmtv/633836",
                "/api/v2/bangumi/bgmtv/547888",
                "/api/v2/comment/192420017",
            ),
            seenPaths,
        )
        // 特别篇不算正片集号
        assertEquals(listOf(setOf(1, 5, 6, 8, 16, 17)), splitSeason.seenPages.distinct())
    }

    @Test
    fun `fetchAutomatic passes Bangumi mapping of current subject as mapped to self`() = runTest {
        val provider = createProvider { path ->
            when (path) {
                "/api/v2/bangumi/bgmtv/633836" -> respondJson(
                    """
                    {
                      "success": true, "errorCode": 0, "errorMessage": "",
                      "bangumi": {
                        "animeTitle": "Re：从零开始的异世界生活 第四季 夺还篇",
                        "type": "tvseries",
                        "episodes": [
                          {"episodeId": 200000005, "episodeTitle": "第5话", "episodeNumber": "5", "lastWatched": null, "airDate": "2026-09-23T00:00:00"},
                          {"episodeId": 200000006, "episodeTitle": "第6话", "episodeNumber": "6", "lastWatched": null, "airDate": "2026-09-23T00:00:00"}
                        ]
                      }
                    }
                    """.trimIndent(),
                )

                "/api/v2/comment/200000006" -> respondJson("""{"count":0,"comments":[]}""")
                else -> error("Unexpected request: $path")
            }
        }

        val result = provider.fetchAutomatic(
            request(
                subjectId = 633836,
                subjectName = "Re：从零开始的异世界生活 第四季 夺还篇",
                episodeSort = EpisodeSort(83),
                episodeEp = EpisodeSort(6),
                episodeName = "Good Loser",
                splitSeason = ReZeroS4Part2Matcher(seasonNumber = 17, ownEp = 6),
            ),
        ).single()

        val method = assertIs<DanmakuMatchMethod.Exact>(result.matchInfo.method)
        assertEquals("第6话", method.episodeTitle)
    }

    /**
     * 合并番剧上还没有当前集时, 按集号或集名模糊匹配都会选到前半的同号集. 拆分季宁可匹配不到.
     */
    @Test
    fun `fetchAutomatic does not fall back to episode number or fuzzy name for split season`() = runTest {
        val seenPaths = mutableListOf<String>()
        val provider = createProvider { path ->
            seenPaths += path
            when (path) {
                "/api/v2/bangumi/bgmtv/633836" -> respondJson(NO_MAPPING_RESPONSE)
                "/api/v2/bangumi/bgmtv/547888" -> respondJson(REZERO_S4_MERGED_RESPONSE)
                "/api/v2/search/episodes" -> respondJson(
                    """
                    {
                      "success": true, "errorCode": 0, "errorMessage": "", "hasMore": false,
                      "animes": [
                        {
                          "animeId": 1,
                          "animeTitle": "Re：从零开始的异世界生活",
                          "episodes": [
                            {"episodeId": 10019, "episodeTitle": "第19话 白鯨攻略戦"}
                          ]
                        },
                        {
                          "animeId": 19242,
                          "animeTitle": "Re：从零开始的异世界生活 第四季",
                          "episodes": [
                            {"episodeId": 192420008, "episodeTitle": "第8话 オマエハダレダ"},
                            {"episodeId": 192420017, "episodeTitle": "第17话"},
                            {"episodeId": 192429001, "episodeTitle": "S1 Re:ゼロから始める休憩時間[ブレイクタイム] #1 エミリア陣営奮闘記"}
                          ]
                        }
                      ]
                    }
                    """.trimIndent(),
                )

                "/api/v2/match" -> respondJson(
                    """
                    {
                      "isMatched": false,
                      "matches": [
                        {
                          "episodeId": 192420008, "animeId": 19242, "animeTitle": "Re：从零开始的异世界生活 第四季",
                          "episodeTitle": "第8话 オマエハダレダ", "type": "tvseries", "typeDescription": "TV动画",
                          "shift": 0, "imageUrl": "https://example.com/19242.jpg"
                        }
                      ],
                      "errorCode": 0, "success": true, "errorMessage": ""
                    }
                    """.trimIndent(),
                )

                else -> error("Unexpected request: $path")
            }
        }

        val result = provider.fetchAutomatic(
            request(
                subjectId = 633836,
                subjectName = "Re：从零开始的异世界生活 第四季 夺还篇",
                episodeSort = EpisodeSort(86),
                episodeEp = EpisodeSort(8),
                episodeName = "白鯨攻略戦",
                filename = "Re：从零开始的异世界生活 第四季 夺还篇 第08集",
                splitSeason = ReZeroS4Part2Matcher(seasonNumber = 20),
            ),
        ).single()

        assertEquals(DanmakuMatchMethod.NoMatch, result.matchInfo.method)
        assertEquals(
            listOf(
                "/api/v2/bangumi/bgmtv/633836",
                "/api/v2/bangumi/bgmtv/547888",
                "/api/v2/search/episodes",
                "/api/v2/match",
            ),
            seenPaths,
        )
    }

    @Test
    fun `switching files retries unmatched files without repeating episode lookups`() = runTest {
        for (usePool in listOf(false, true)) {
            var episodeLookups = 0
            var fileLookups = 0
            val pool = FakePool(DandanplayPoolResult.Unmatched, DandanplayPoolResult.Ready(42, emptyList()))
            val provider = createProvider(pool.takeIf { usePool }) { path ->
                when (path) {
                    "/api/v2/bangumi/bgmtv/1" -> {
                        episodeLookups++
                        respondJson("""{"success":false,"errorCode":7,"bangumi":null}""")
                    }
                    "/api/v2/search/episodes" -> respondJson(EMPTY_EPISODE_SEARCH_RESPONSE)
                    "/api/v2/match" -> {
                        fileLookups++
                        if (fileLookups == 2 || fileLookups == 4 || fileLookups == 5) {
                            respondJson("""{"success":true,"errorCode":0,"isMatched":true,"matches":[{"episodeId":42,"animeId":1,"animeTitle":"title","episodeTitle":"episode","type":"tvseries","typeDescription":"TV","shift":0,"imageUrl":""}]}""")
                        } else {
                            respondJson(REJECTED_MATCH_RESPONSE)
                        }
                    }
                    "/api/v2/comment/42" -> {
                        if (fileLookups == 4) error("Comment request failed")
                        respondJson("""{"count":0,"comments":[]}""")
                    }
                    else -> error("Unexpected request: $path")
                }
            }
            fun file(name: String) = request(1, "title", EpisodeSort(1), "episode", filename = name)
            val files = Channel<DanmakuFetchRequest>()
            val updates = provider.fetchAutomaticUpdates(file("A"), fileMatchRequests = files.receiveAsFlow())
                .produceIn(backgroundScope)
            files.send(file("A"))
            assertIs<DanmakuMatchMethod.NoMatch>(updates.receive().single().matchInfo.method)
            files.send(file("B"))
            assertIs<DanmakuMatchMethod.Fuzzy>(updates.receive().single().matchInfo.method)
            files.send(file("C"))
            assertIs<DanmakuMatchMethod.NoMatch>(updates.receive().single().matchInfo.method)
            if (!usePool) {
                files.send(file("D"))
                assertIs<DanmakuMatchMethod.NoMatch>(updates.receive().single().matchInfo.method)
                files.send(file("E"))
                assertIs<DanmakuMatchMethod.Fuzzy>(updates.receive().single().matchInfo.method)
            }
            files.close()
            assertEquals(1, episodeLookups)
            assertEquals(if (usePool) 3 else 5, fileLookups)
            if (usePool) {
                assertEquals(1, pool.byEpisodeCalls)
                assertEquals(listOf(42L), pool.byIdCalls)
            }
        }
    }

    @Test
    fun `DandanplayMatchVideoResponse accepts null matches when match request is rejected`() {
        val response = json.decodeFromString<DandanplayMatchVideoResponse>(REJECTED_MATCH_RESPONSE)

        assertFalse(response.success)
        assertFalse(response.isMatched)
        assertEquals(2, response.errorCode)
        assertEquals("一个或多个参数不符合规则", response.errorMessage)
        assertNull(response.matches)
    }

    @Test
    fun `fetchAutomatic returns no match when file match request is rejected`() = runTest {
        val seenPaths = mutableListOf<String>()
        val provider = createProvider { path ->
            seenPaths += path
            when (path) {
                "/api/v2/bangumi/bgmtv/999999999" -> respondJson(
                    """{"success": false, "errorCode": 7, "errorMessage": "无法找到指定的资源", "bangumi": null}""",
                )

                "/api/v2/search/episodes" -> respondJson(EMPTY_EPISODE_SEARCH_RESPONSE)
                "/api/v2/match" -> respondJson(REJECTED_MATCH_RESPONSE)
                else -> error("Unexpected request: $path")
            }
        }

        val result = provider.fetchAutomatic(
            request(
                subjectId = 999999999,
                subjectName = "unknown subject",
                episodeSort = EpisodeSort(1),
                episodeName = "unknown episode",
                filename = "[Group] unknown subject - 01 [1080P]",
            ),
        ).single()

        assertEquals(DanmakuMatchMethod.NoMatch, result.matchInfo.method)
        assertEquals(
            listOf(
                "/api/v2/bangumi/bgmtv/999999999",
                "/api/v2/search/episodes",
                "/api/v2/match",
            ),
            seenPaths,
        )
    }

    @Test
    fun `fetchAutomatic uses file match when other matching fails`() = runTest {
        val provider = createProvider { path ->
            when (path) {
                "/api/v2/bangumi/bgmtv/999999999" -> respondJson(
                    """{"success": false, "errorCode": 7, "errorMessage": "无法找到指定的资源", "bangumi": null}""",
                )

                "/api/v2/search/episodes" -> respondJson(EMPTY_EPISODE_SEARCH_RESPONSE)
                "/api/v2/match" -> respondJson(
                    """
                    {
                      "isMatched": false,
                      "matches": [
                        {
                          "episodeId": 176170001, "animeId": 17617, "animeTitle": "葬送的芙莉莲",
                          "episodeTitle": "第1话 冒险的结束", "type": "tvseries", "typeDescription": "TV动画",
                          "shift": 0, "imageUrl": "https://example.com/17617.jpg"
                        }
                      ],
                      "errorCode": 0, "success": true, "errorMessage": ""
                    }
                    """.trimIndent(),
                )

                "/api/v2/comment/176170001" -> respondJson("""{"count":0,"comments":[]}""")
                else -> error("Unexpected request: $path")
            }
        }

        val result = provider.fetchAutomatic(
            request(
                subjectId = 999999999,
                subjectName = "葬送的芙莉莲",
                episodeSort = EpisodeSort(1),
                episodeName = "冒险的结束",
                filename = "[Group] Sousou no Frieren - 01 [1080P]",
            ),
        ).single()

        val method = assertIs<DanmakuMatchMethod.Fuzzy>(result.matchInfo.method)
        assertEquals("葬送的芙莉莲", method.subjectTitle)
        assertEquals("第1话 冒险的结束", method.episodeTitle)
    }

    @Test
    fun `normalizeEpisodeTitle strips number prefix and unifies width and spaces`() {
        assertEquals("ラム", normalizeEpisodeTitle("第18话 ラム"))
        assertEquals("ラム", normalizeEpisodeTitle("ラム"))
        assertEquals("", normalizeEpisodeTitle("第19话"))
        assertEquals(
            normalizeEpisodeTitle("君を連れ出す理由／ゴージャス・タイガー・リローデッド"),
            normalizeEpisodeTitle("第1话 君を連れ出す理由 / ゴージャス・タイガー・リローデッド"),
        )
        assertEquals("straightbet", normalizeEpisodeTitle("第14话 STRAIGHT BET"))
    }

    @Test
    fun `server ready uses explicit origins without direct requests`() = runTest {
        val item = DanmakuInfo(
            "id",
            DanmakuServiceId.Baha,
            "123",
            DanmakuContent(0, 0xFFFFFF, "hello", DanmakuLocation.NORMAL),
        )
        val pool = FakePool(DandanplayPoolResult.Ready(99, listOf(item)))
        val provider = createProvider(pool) { error("must not request direct") }
        val results = provider.fetchAutomatic(request(1, "name", EpisodeSort(1), "episode"))
        assertEquals(
            setOf(DanmakuServiceId.Baha, DanmakuServiceId.Dandanplay),
            results.map { it.matchInfo.serviceId }.toSet(),
        )
        assertEquals(listOf(item), results.first { it.matchInfo.serviceId == DanmakuServiceId.Baha }.list.toList())
        assertIs<DanmakuMatchMethod.ExactId>(results.first().matchInfo.method)
        assertEquals(setOf(99L), results.map { it.filteredDandanplayEpisodeId }.toSet())
    }

    @Test
    fun `empty server ready does not fall back`() = runTest {
        val provider =
            createProvider(FakePool(DandanplayPoolResult.Ready(99, emptyList()))) { error("must not request direct") }
        val result = provider.fetchAutomatic(request(1, "name", EpisodeSort(1), "episode")).single()
        assertEquals(0, result.list.size)
        assertEquals(0, result.matchInfo.count)
        assertIs<DanmakuMatchMethod.ExactId>(result.matchInfo.method)
    }

    @Test
    fun `unmatched uses client mapping then server pool`() = runTest {
        val pool = FakePool(DandanplayPoolResult.Unmatched, DandanplayPoolResult.Ready(99, emptyList()))
        val paths = mutableListOf<String>()
        val provider = createProvider(pool) { path ->
            paths += path
            respondJson("""{"success":true,"errorCode":0,"bangumi":{"type":"tvseries","animeTitle":"name","episodes":[{"episodeId":99,"episodeTitle":"episode","episodeNumber":"1","lastWatched":null,"airDate":null}]}}""")
        }
        provider.fetchAutomatic(request(1, "name", EpisodeSort(1), "episode"))
        assertEquals(listOf("/api/v2/bangumi/bgmtv/1"), paths)
        assertEquals(listOf(99L), pool.byIdCalls)
    }

    @Test
    fun `unavailable uses direct matching and comments`() = runTest {
        val pool = FakePool(null)
        val paths = mutableListOf<String>()
        val provider = createProvider(pool) { path ->
            paths += path
            when (path) {
                "/api/v2/bangumi/bgmtv/1" -> respondJson("""{"success":true,"errorCode":0,"bangumi":{"type":"tvseries","animeTitle":"name","episodes":[{"episodeId":99,"episodeTitle":"episode","episodeNumber":"1","lastWatched":null,"airDate":null}]}}""")
                "/api/v2/comment/99" -> respondJson("""{"count":0,"comments":[]}""")
                else -> error(path)
            }
        }
        provider.fetchAutomatic(request(1, "name", EpisodeSort(1), "episode"))
        assertEquals(listOf("/api/v2/bangumi/bgmtv/1", "/api/v2/comment/99"), paths)
        assertEquals(emptyList(), pool.byIdCalls)
    }

    @Test
    fun `transient comment failures retry only the matched episode once`() = runTest {
        for (networkFailure in listOf(false, true)) {
            val paths = mutableListOf<String>()
            val pool = FakePool(null)
            val provider = createProvider(pool, dispatcher = StandardTestDispatcher(testScheduler)) { path ->
                paths += path
                when (path) {
                    "/api/v2/bangumi/bgmtv/1" -> respondJson(EPISODE_99)
                    "/api/v2/comment/99" -> when {
                        paths.size > 2 -> respondJson(EMPTY_COMMENTS)
                        networkFailure -> throw IOException("Connection reset")
                        else -> respond("Busy", HttpStatusCode.ServiceUnavailable)
                    }
                    else -> error(path)
                }
            }
            val result = provider.fetchAutomatic(request(1, "name", EpisodeSort(1), "episode"))
            assertIs<DanmakuMatchMethod.Exact>(result.single().matchInfo.method)
            assertEquals(listOf("/api/v2/bangumi/bgmtv/1", "/api/v2/comment/99", "/api/v2/comment/99"), paths)
            assertEquals(1, pool.byEpisodeCalls)
        }
    }

    @Test
    fun `manual direct requests retry server errors once and never retry rate limits`() = runTest {
        for (status in listOf(HttpStatusCode.BadGateway, HttpStatusCode.TooManyRequests)) {
            var requests = 0
            val provider = createProvider(dispatcher = StandardTestDispatcher(testScheduler)) { path ->
                assertEquals("/api/v2/comment/99", path)
                requests++
                respond("Unavailable", status)
            }
            suspend fun fetch() = provider.fetchDanmakuList(DanmakuSubject("1", "name"), DanmakuEpisode("99", "episode"))
            if (status == HttpStatusCode.BadGateway) {
                assertFailsWith<ServerResponseException> { fetch() }
                assertEquals(2, requests)
            } else {
                assertFailsWith<ClientRequestException> { fetch() }
                assertEquals(1, requests)
            }
        }
    }

    @Test
    fun `manual choice uses pool and falls back if unavailable`() = runTest {
        val subject = DanmakuSubject("1", "name")
        val episode = DanmakuEpisode("99", "episode")
        val ready = FakePool(null, DandanplayPoolResult.Ready(99, emptyList()))
        createProvider(ready) { error("must not request direct") }.fetchDanmakuList(subject, episode)
        assertEquals(listOf(99L), ready.byIdCalls)
        var calls = 0
        createProvider(FakePool(null)) { calls++; respondJson("""{"count":0,"comments":[]}""") }
            .fetchDanmakuList(subject, episode)
        assertEquals(1, calls)
    }

    @Test
    fun `direct fallback uses server episode id while the pool is pending`() = runTest {
        val paths = mutableListOf<String>()
        val directStarted = CompletableDeferred<Unit>()
        val pool = object : DandanplayPoolSource {
            override suspend fun byEpisode(bangumiEpisodeId: Int, onEpisodeMatched: (Long) -> Unit): DandanplayPoolResult? {
                onEpisodeMatched(99)
                directStarted.await()
                return null
            }

            override suspend fun byDandanplayEpisode(dandanplayEpisodeId: Long): Nothing = error("Unexpected pool lookup")
        }
        val provider = createProvider(pool, dispatcher = StandardTestDispatcher(testScheduler)) { path ->
            paths += path
            directStarted.complete(Unit)
            respondJson("""{"count":0,"comments":[]}""")
        }
        val results = provider.fetchAutomatic(request(1, "name", EpisodeSort(1), "episode"))
        assertEquals(listOf("/api/v2/comment/99"), paths)
        assertIs<DanmakuMatchMethod.ExactId>(results.single().matchInfo.method)
    }

    @Test
    fun `late server mapping bypasses a stalled title lookup before the pool finishes`() = runTest(timeout = 10.seconds) {
        val lookupStarted = CompletableDeferred<Unit>()
        val commentsStarted = CompletableDeferred<Unit>()
        val pool = FakePool(null) { matched ->
            lookupStarted.await()
            matched(42)
            commentsStarted.await()
        }
        val paths = mutableListOf<String>()
        val provider = createProvider(pool, dispatcher = StandardTestDispatcher(testScheduler)) { path ->
            paths += path
            when (path) {
                "/api/v2/bangumi/bgmtv/1" -> {
                    lookupStarted.complete(Unit)
                    awaitCancellation()
                }
                "/api/v2/comment/42" -> {
                    commentsStarted.complete(Unit)
                    respondJson(EMPTY_COMMENTS)
                }
                else -> error(path)
            }
        }
        val result = provider.fetchAutomatic(request(1, "name", EpisodeSort(1), "episode")).single()
        assertIs<DanmakuMatchMethod.ExactId>(result.matchInfo.method)
        assertEquals(listOf("/api/v2/bangumi/bgmtv/1", "/api/v2/comment/42"), paths)
    }

    @Test
    fun `late server mapping supersedes a pending or failed request for another episode`() = runTest(timeout = 10.seconds) {
        for (fail in listOf(false, true)) {
            val requested = CompletableDeferred<Unit>()
            val pool = FakePool(null) { matched ->
                requested.await()
                if (fail) delay(100)
                matched(42)
            }
            val paths = mutableListOf<String>()
            val provider = createProvider(pool, dispatcher = StandardTestDispatcher(testScheduler)) { path ->
                paths += path
                when (path) {
                    "/api/v2/bangumi/bgmtv/1" -> respondJson(EPISODE_99)
                    "/api/v2/comment/99" -> {
                        requested.complete(Unit)
                        if (fail) error("Temporary failure")
                        awaitCancellation()
                    }
                    "/api/v2/comment/42" -> respondJson(EMPTY_COMMENTS)
                    else -> error(path)
                }
            }
            val updates = provider.fetchAutomaticUpdates(request(1, "name", EpisodeSort(1), "episode")).toList()
            assertIs<DanmakuMatchMethod.ExactId>(updates.single().single().matchInfo.method)
            assertEquals(listOf("/api/v2/bangumi/bgmtv/1", "/api/v2/comment/99", "/api/v2/comment/42"), paths)
        }
    }

    @Test
    fun `late mapping replaces provisional comments only when the episode changes`() = runTest(timeout = 10.seconds) {
        for (confirmed in listOf(42L, 99L)) {
            val displayed = CompletableDeferred<Unit>()
            val pool = FakePool(null) { matched ->
                displayed.await()
                matched(confirmed)
            }
            val comments = mutableListOf<String>()
            val provider = createProvider(pool, dispatcher = StandardTestDispatcher(testScheduler)) { path ->
                if (path == "/api/v2/bangumi/bgmtv/1") return@createProvider respondJson(EPISODE_99)
                val id = path.substringAfterLast('/')
                comments += id
                respondJson("""{"count":1,"comments":[{"cid":1,"p":"1,1,16777215,123","m":"$id"}]}""")
            }
            val updates = provider.fetchAutomaticUpdates(request(1, "name", EpisodeSort(1), "episode"))
                .onEach { displayed.complete(Unit) }
                .toList()
            val expected = if (confirmed == 42L) listOf("99", "42") else listOf("99")
            assertEquals(expected, comments)
            assertTrue(updates.first().single().isProvisional)
            assertFalse(updates.last().single().isProvisional)
            assertEquals(confirmed.toString(), updates.last().single().list.single().text)
            if (confirmed == 42L) {
                assertIs<DanmakuMatchMethod.NoMatch>(updates[1].single().matchInfo.method)
            } else {
                assertEquals(updates.first().single().matchInfo, updates.last().single().matchInfo)
            }
        }
    }

    @Test
    fun `a second server mapping supersedes the first pending episode without another title search`() = runTest(timeout = 10.seconds) {
        val displayed = CompletableDeferred<Unit>()
        val pool = FakePool(null) { report ->
            report(99)
            displayed.await()
            report(99)
            report(42)
        }
        val paths = mutableListOf<String>()
        val provider = createProvider(pool, dispatcher = StandardTestDispatcher(testScheduler)) { path ->
            paths += path
            val id = path.substringAfterLast('/')
            respondJson("""{"count":1,"comments":[{"cid":1,"p":"1,1,16777215,123","m":"$id"}]}""")
        }
        val knownIds = mutableListOf<Long>()
        val updates = provider.fetchAutomaticUpdates(
            request(1, "name", EpisodeSort(1), "episode"),
            onServerEpisode = { knownIds += it },
        ).onEach { displayed.complete(Unit) }.toList().map { it.single() }
        assertEquals(listOf(99L, 42L), knownIds)
        assertEquals(listOf("/api/v2/comment/99", "/api/v2/comment/42"), paths)
        assertEquals(listOf("99", null, "42"), updates.map { it.list.singleOrNull()?.text })
        assertTrue(updates.first().isProvisional)
        assertIs<DanmakuMatchMethod.NoMatch>(updates[1].matchInfo.method)
        assertFalse(updates.last().isProvisional)
    }

    @Test
    fun `ready pool continues only comments from its own episode`() = runTest(timeout = 10.seconds) {
        for (episodeId in listOf(99L, 42L)) {
            val displayed = CompletableDeferred<Unit>()
            val pool = FakePool(DandanplayPoolResult.Ready(episodeId, emptyList())) { displayed.await() }
            val paths = mutableListOf<String>()
            val provider = createProvider(pool, dispatcher = StandardTestDispatcher(testScheduler)) { path ->
                paths += path
                when (path) {
                    "/api/v2/bangumi/bgmtv/1" -> respondJson(EPISODE_99)
                    "/api/v2/comment/99" -> respondJson("""{"count":1,"comments":[{"cid":1,"p":"1,1,16777215,123","m":"99"}]}""")
                    else -> error(path)
                }
            }
            val values = provider.fetchAutomaticUpdates(request(1, "name", EpisodeSort(1), "episode"))
                .onEach { displayed.complete(Unit) }.toList().map { it.single() }
            assertEquals(2, values.size)
            assertTrue(values.first().isProvisional)
            assertEquals(episodeId, values.last().filteredDandanplayEpisodeId)
            assertEquals(if (episodeId == 99L) values.first().matchInfo else null, values.last().continuesFrom)
            assertEquals(listOf("/api/v2/bangumi/bgmtv/1", "/api/v2/comment/99"), paths)
        }
    }

    @Test
    fun `disabled pool preserves a slow cache on direct failure and prefers successful direct`() = runTest {
        for (fail in listOf(true, false)) {
            val requested = CompletableDeferred<Unit>()
            val provider = createProvider(dispatcher = StandardTestDispatcher(testScheduler)) { path ->
                when (path) {
                    "/api/v2/bangumi/bgmtv/1" -> respondJson(EPISODE_99)
                    "/api/v2/comment/99" -> {
                        requested.complete(Unit)
                        if (fail) error("offline")
                        respondJson(EMPTY_COMMENTS)
                    }
                    else -> error(path)
                }
            }
            val cached = DanmakuFetchResult(
                DanmakuProviderId.Local, DanmakuMatchInfo(DanmakuServiceId.Dandanplay, 0, DanmakuMatchMethod.ExactId(1, 1)),
                emptyList(), 99,
            )
            val updates = provider.fetchAutomaticUpdates(
                request(1, "name", EpisodeSort(1), "episode"),
                cachedResults = { requested.await(); delay(3000); listOf(cached) },
            ).catch { assertEquals("offline", it.message) }.toList()
            if (fail) assertEquals(listOf(listOf(cached)), updates)
            else assertEquals(DanmakuProviderId.Dandanplay, updates.last().single().providerId)
        }
    }

    @Test
    fun `wrong episode is cleared before the corrected request can fail`() = runTest(timeout = 10.seconds) {
        val displayed = CompletableDeferred<Unit>()
        val cleared = CompletableDeferred<Unit>()
        val pool = FakePool(null) { matched ->
            displayed.await()
            matched(42)
        }
        val provider = createProvider(pool, dispatcher = StandardTestDispatcher(testScheduler)) { path ->
            when (path) {
                "/api/v2/bangumi/bgmtv/1" -> respondJson(EPISODE_99)
                "/api/v2/comment/99" -> respondJson("""{"count":1,"comments":[{"cid":1,"p":"1,1,16777215,123","m":"99"}]}""")
                "/api/v2/comment/42" -> {
                    cleared.await()
                    error("Offline")
                }
                else -> error(path)
            }
        }
        val snapshots = mutableListOf<DanmakuFetchResult>()
        val failure = assertFailsWith<IllegalStateException> {
            provider.fetchAutomaticUpdates(request(1, "name", EpisodeSort(1), "episode")).collect { groups ->
                snapshots += groups.single()
                if (snapshots.size == 1) displayed.complete(Unit) else cleared.complete(Unit)
            }
        }
        assertEquals("Offline", failure.message)
        assertEquals(2, snapshots.size)
        assertEquals("99", snapshots.first().list.single().text)
        assertIs<DanmakuMatchMethod.NoMatch>(snapshots.last().matchInfo.method)
    }

    @Test
    fun `a failed title match can still use a later server id`() = runTest(timeout = 10.seconds) {
        val failed = CompletableDeferred<Unit>()
        val split = object : DanmakuSplitSeasonMatcher by ReZeroS4Part2Matcher(seasonNumber = 1) {
            override fun isOtherSeason(subjectName: String): Boolean {
                failed.complete(Unit)
                error("Invalid mapping")
            }
        }
        val pool = FakePool(null) { matched ->
            failed.await()
            delay(100)
            matched(42)
        }
        val paths = mutableListOf<String>()
        val provider = createProvider(pool, dispatcher = StandardTestDispatcher(testScheduler)) { path ->
            paths += path
            when (path) {
                "/api/v2/bangumi/bgmtv/1" -> respondJson(EPISODE_99)
                "/api/v2/comment/42" -> respondJson(EMPTY_COMMENTS)
                else -> error(path)
            }
        }
        val result = provider.fetchAutomatic(request(1, "name", EpisodeSort(1), "episode", splitSeason = split))
        assertIs<DanmakuMatchMethod.ExactId>(result.single().matchInfo.method)
        assertEquals(listOf("/api/v2/bangumi/bgmtv/1", "/api/v2/comment/42"), paths)
    }

    @Test
    fun `automatic matching error leaves the episode pool running`() = runTest {
        val failed = CompletableDeferred<Unit>()
        val split = object : DanmakuSplitSeasonMatcher by ReZeroS4Part2Matcher(seasonNumber = 1) {
            override fun isOtherSeason(subjectName: String): Boolean {
                failed.complete(Unit)
                error("Invalid mapping")
            }
        }
        val pool = object : DandanplayPoolSource {
            override suspend fun byEpisode(bangumiEpisodeId: Int, onEpisodeMatched: (Long) -> Unit): DandanplayPoolResult {
                failed.await()
                delay(100)
                return DandanplayPoolResult.Ready(42, emptyList())
            }

            override suspend fun byDandanplayEpisode(dandanplayEpisodeId: Long): Nothing = error("Unexpected request")
        }
        val provider = createProvider(pool, dispatcher = StandardTestDispatcher(testScheduler)) { path ->
            assertEquals("/api/v2/bangumi/bgmtv/1", path)
            respondJson("""{"success":true,"errorCode":0,"bangumi":{"type":"tvseries","animeTitle":"name","episodes":[{"episodeId":42,"episodeTitle":"episode","episodeNumber":"1","lastWatched":null,"airDate":null}]}}""")
        }
        val result = provider.fetchAutomatic(request(1, "name", EpisodeSort(1), "episode", splitSeason = split))
        assertEquals(42L, result.single().filteredDandanplayEpisodeId)
    }

    @Test
    fun `unmatched and timed direct fallback share episode lookup`() = runTest {
        val directStarted = CompletableDeferred<Unit>()
        val pool = object : DandanplayPoolSource {
            override suspend fun byEpisode(bangumiEpisodeId: Int, onEpisodeMatched: (Long) -> Unit) = DandanplayPoolResult.Unmatched
            override suspend fun byDandanplayEpisode(dandanplayEpisodeId: Long): DandanplayPoolResult {
                directStarted.await()
                return DandanplayPoolResult.Ready(dandanplayEpisodeId, emptyList())
            }
        }
        val paths = mutableListOf<String>()
        val provider = createProvider(pool, dispatcher = StandardTestDispatcher(testScheduler)) { path ->
            paths += path
            when (path) {
                "/api/v2/bangumi/bgmtv/1" -> respondJson("""{"success":true,"errorCode":0,"bangumi":{"type":"tvseries","animeTitle":"name","episodes":[{"episodeId":99,"episodeTitle":"episode","episodeNumber":"1","lastWatched":null,"airDate":null}]}}""")
                "/api/v2/comment/99" -> {
                    directStarted.complete(Unit)
                    respondJson("""{"count":0,"comments":[]}""")
                }
                else -> error(path)
            }
        }
        val snapshots = provider.fetchAutomaticUpdates(request(1, "name", EpisodeSort(1), "episode"),
            fileMatchRequests = flow { error("File matching is unnecessary after exact episode match") },
        ).toList()
        assertEquals(99L, snapshots.last().single().filteredDandanplayEpisodeId)
        assertEquals(listOf("/api/v2/bangumi/bgmtv/1", "/api/v2/comment/99"), paths)
    }

    @Test
    fun `manual selection prefers filtered cache for selected id on pool failure`() = runTest {
        val cached = listOf(
            DanmakuFetchResult(
                DanmakuProviderId.Local, DanmakuMatchInfo(DanmakuServiceId.Dandanplay, 0, DanmakuMatchMethod.Exact("name", "ep")),
                emptyList(), 99,
            ),
        )
        val pool = FakePool(null)
        val cachedIds = mutableListOf<Long>()
        var directRequests = 0
        val provider = createProvider(pool, getFilteredCacheById = { id ->
            cachedIds += id
            cached
        }) {
            directRequests++
            respondJson("""{"count":0,"comments":[]}""")
        }
        val updates = provider.fetchDanmakuListUpdates(DanmakuSubject("1", "name"), DanmakuEpisode("99", "ep")).toList()
        assertEquals(listOf(cached), updates)
        assertEquals(listOf(99L), pool.byIdCalls)
        assertEquals(listOf(99L), cachedIds)
        assertEquals(0, directRequests)
    }

    private class FakePool(
        val automatic: DandanplayPoolResult?,
        val byId: DandanplayPoolResult? = null,
        val beforeResult: suspend (onEpisodeMatched: (Long) -> Unit) -> Unit = {},
    ) : DandanplayPoolSource {
        val byIdCalls = mutableListOf<Long>()
        var byEpisodeCalls = 0
        override suspend fun byEpisode(bangumiEpisodeId: Int, onEpisodeMatched: (Long) -> Unit): DandanplayPoolResult? {
            byEpisodeCalls++
            beforeResult(onEpisodeMatched)
            return automatic
        }
        override suspend fun byDandanplayEpisode(dandanplayEpisodeId: Long): DandanplayPoolResult? {
            byIdCalls += dandanplayEpisodeId
            return byId
        }
    }

    private fun createProvider(
        poolSource: DandanplayPoolSource? = null,
        dispatcher: CoroutineContext = Dispatchers.Default,
        getFilteredCacheById: suspend (Long) -> List<DanmakuFetchResult>? = { null },
        handler: suspend MockRequestHandleScope.(path: String) -> HttpResponseData,
    ): DandanplayDanmakuProvider {
        val engine = MockEngine { request ->
            assertEquals("app-id", request.headers["X-AppId"])
            handler(request.url.encodedPath)
        }
        val client = HttpClient(engine) {
            expectSuccess = true
            install(HttpRequestRetry)
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true })
            }
        }
        return DandanplayDanmakuProvider(
            dandanplayAppId = "app-id",
            dandanplayAppSecret = "app-secret",
            client = client.asScopedHttpClient(),
            poolSource = poolSource,
            defaultDispatcher = dispatcher,
            getFilteredCacheById = getFilteredCacheById,
        )
    }

    private fun MockRequestHandleScope.respondJson(content: String) = respond(
        content = content,
        status = HttpStatusCode.OK,
        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
    )

    private fun request(
        subjectId: Int,
        subjectName: String,
        episodeSort: EpisodeSort,
        episodeName: String,
        subjectNames: List<String> = listOf(subjectName),
        episodeEp: EpisodeSort? = null,
        episodeNames: List<String> = listOf(episodeName),
        filename: String? = null,
        splitSeason: DanmakuSplitSeasonMatcher? = null,
    ) = DanmakuFetchRequest(
        subjectId = subjectId,
        subjectPrimaryName = subjectName,
        subjectNames = subjectNames,
        subjectPublishDate = PackedDate.Invalid,
        episodeId = 1,
        episodeSort = episodeSort,
        episodeEp = episodeEp,
        episodeName = episodeName,
        episodeNames = episodeNames,
        filename = filename,
        fileHash = null,
        fileSize = null,
        videoDuration = 24.minutes,
        splitSeason = splitSeason,
    )

    /**
     * Re:0 第四季夺还篇的拆分季规则: 番剧名是季名的合并番剧认季内序号 [seasonNumber], 关联到当前条目的番剧认 [ownEp],
     * 第一季是其他季. 记下被询问过的番剧的集号.
     */
    private class ReZeroS4Part2Matcher(
        private val seasonNumber: Int,
        private val ownEp: Int? = null,
    ) : DanmakuSplitSeasonMatcher {
        val seenPages = mutableListOf<Set<Int>>()

        override val previousPartSubjectIds: List<Int> get() = listOf(547888)

        override fun isOtherSeason(subjectName: String): Boolean = subjectName == "Re：从零开始的异世界生活"

        override fun isCurrentEpisode(subjectName: String, numbers: Set<Int>, number: Int, mappedToSelf: Boolean): Boolean {
            check(!isOtherSeason(subjectName)) { "Other season must be excluded before numbering: $subjectName" }
            seenPages += numbers
            return when {
                mappedToSelf -> number == ownEp
                subjectName == "Re：从零开始的异世界生活 第四季" -> number == seasonNumber
                else -> false
            }
        }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }

        const val EPISODE_99 =
            """{"success":true,"errorCode":0,"bangumi":{"type":"tvseries","animeTitle":"name","episodes":[{"episodeId":99,"episodeTitle":"episode","episodeNumber":"1","lastWatched":null,"airDate":null}]}}"""

        const val EMPTY_COMMENTS = """{"count":0,"comments":[]}"""

        /**
         * 弹弹 play 拒绝匹配请求时的真实响应, `matches` 为 `null`.
         */
        const val REJECTED_MATCH_RESPONSE =
            """{"isMatched":false,"matches":null,"errorCode":2,"success":false,"errorMessage":"一个或多个参数不符合规则"}"""

        const val NO_MAPPING_RESPONSE =
            """{"success": false, "errorCode": 7, "errorMessage": "无法找到指定的资源", "bangumi": null}"""

        /**
         * 弹弹把丧失篇和夺还篇合成的番剧, 关联在丧失篇上. 第 17 话还没有标题, S1 是特别篇.
         */
        const val REZERO_S4_MERGED_RESPONSE = """
            {
              "success": true, "errorCode": 0, "errorMessage": "",
              "bangumi": {
                "animeTitle": "Re：从零开始的异世界生活 第四季",
                "type": "tvseries",
                "episodes": [
                  {"episodeId": 192420001, "episodeTitle": "第1话 君を連れ出す理由", "episodeNumber": "1", "lastWatched": null, "airDate": "2026-04-08T00:00:00"},
                  {"episodeId": 192420005, "episodeTitle": "第5话 棒振り", "episodeNumber": "5", "lastWatched": null, "airDate": "2026-05-06T00:00:00"},
                  {"episodeId": 192420006, "episodeTitle": "第6话 ユリウス・ユークリウス", "episodeNumber": "6", "lastWatched": null, "airDate": "2026-05-13T00:00:00"},
                  {"episodeId": 192420008, "episodeTitle": "第8话 オマエハダレダ", "episodeNumber": "8", "lastWatched": null, "airDate": "2026-05-27T00:00:00"},
                  {"episodeId": 192420016, "episodeTitle": "第16话 ナツキ・スバル", "episodeNumber": "16", "lastWatched": null, "airDate": "2026-09-09T00:00:00"},
                  {"episodeId": 192420017, "episodeTitle": "第17话", "episodeNumber": "17", "lastWatched": null, "airDate": "2026-09-16T00:00:00"},
                  {"episodeId": 192429001, "episodeTitle": "S1 Re:ゼロから始める休憩時間[ブレイクタイム] #1", "episodeNumber": "S1", "lastWatched": null, "airDate": "2026-04-15T00:00:00"}
                ]
              }
            }
        """

        const val EMPTY_EPISODE_SEARCH_RESPONSE =
            """{"success": true, "errorCode": 0, "errorMessage": "", "hasMore": false, "animes": []}"""
    }
}
