/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.selector

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.serialization.json.Json
import me.him188.ani.app.data.models.preference.MediaPreference
import me.him188.ani.app.data.models.preference.MediaSelectorSettings
import me.him188.ani.app.domain.media.fetch.MediaFetchSession
import me.him188.ani.app.domain.media.selector.testFramework.FetchMediaSelectorTestSuite
import me.him188.ani.app.domain.media.selector.testFramework.MediaSelectorTestSuite.Companion.SOURCE_DMHY
import me.him188.ani.app.domain.media.selector.testFramework.runFetchMediaSelectorTestSuite
import me.him188.ani.app.domain.media.selector.testFramework.tier
import me.him188.ani.app.domain.mediasource.jsonapi.JsonApiSearchConfig
import me.him188.ani.app.domain.mediasource.jsonapi.createTestJsonApiMediaSource
import me.him188.ani.app.domain.mediasource.web.SelectorSearchConfig
import me.him188.ani.app.domain.mediasource.web.createTestSelectorMediaSource
import me.him188.ani.app.domain.player.PlaybackSourceObserver
import me.him188.ani.app.domain.player.extension.PlayerLoadErrorHandler
import me.him188.ani.datasources.api.DefaultMedia
import me.him188.ani.datasources.api.EpisodeSort
import me.him188.ani.datasources.api.source.MediaFetchRequest
import me.him188.ani.datasources.api.source.MediaSourceKind
import me.him188.ani.test.DisabledOnNative
import org.openani.mediamp.PlaybackErrorCode
import org.openani.mediamp.PlaybackException
import org.openani.mediamp.source.UriMediaData
import org.openani.mediamp.test.TestMediampPlayer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration

/** 使用官方 animeko-subs 源配置结构在离线 MockEngine 下验证跨集线路记忆与自动选择。 */
@DisabledOnNative // Native 测试运行器不支持此上下文参数夹具。
class OfficialSubsPlaybackMemoryTest {
    private val json = Json { ignoreUnknownKeys = true }

    private val girigiriConfig: SelectorSearchConfig = json.decodeFromString(
        SelectorSearchConfig.serializer(),
        """
        {
          "searchUrl": "https://m3u8.girigirilove.com/api.php/Vod/get_list?offset=0&limit=24&vod_name={keyword}",
          "rawBaseUrl": "https://bg.girigirilove.com",
          "requestInterval": 0,
          "subjectFormatId": "json-path-indexed",
          "selectorSubjectFormatJsonPathIndexed": {
            "selectLinks": "$.info.rows[*].vod_id",
            "selectNames": "$.info.rows[*].vod_name",
            "linkTemplate": "/GV{value}/"
          },
          "channelFormatId": "index-grouped",
          "selectorChannelFormatFlattened": {
            "selectChannelNames": ".anthology-tab > .swiper-wrapper > a",
            "matchChannelName": "^(?<ch>.+?)(?:\\s*\\d+)?$",
            "selectEpisodeLists": ".anthology-list > .anthology-list-box",
            "selectEpisodesFromList": ".anthology-list-play a[href]",
            "matchEpisodeSortFromName": "^(?:第\\s*)?(?<ep>\\d+(?:\\.\\d+)?)(?:\\s*[话集])?$"
          },
          "matchVideo": {
            "enableNestedUrl": false,
            "matchNestedUrl": "",
            "matchVideoUrl": "(?i)(?:^|[?&]url=)(?<v>https?://[^?#\\s\"'<>]+?\\.(?:m3u8|mp4))",
            "cookies": "",
            "addHeadersToVideo": {
              "referer": "https://ani.girigirilove.com/"
            }
          }
        }
        """.trimIndent(),
    ).copy(requestInterval = Duration.ZERO)

    private val xifanNextConfig: JsonApiSearchConfig = json.decodeFromString(
        JsonApiSearchConfig.serializer(),
        """
        {
          "baseUrl": "https://api.xifanacg.com",
          "headers": "apikey: test-key\nAuthorization: Bearer test-key",
          "requestInterval": 0,
          "searchCacheTtl": 7200000,
          "defaultResolution": "1080P",
          "defaultSubtitleLanguage": "CHS",
          "autoMatch": {
            "enabled": true,
            "searchUseSubjectNamesCount": 3
          },
          "search": {
            "request": {
              "url": "https://api.xifanacg.com/rest/v1/rpc/search_animes",
              "method": "POST",
              "body": "{\"search_term\":\"{keyword}\",\"page_number\":{page},\"items_per_page\":{pageSize}}",
              "headers": ""
            },
            "pageSize": 50,
            "selectItems": "$[*]",
            "selectName": "$.title",
            "selectId": "$.id",
            "subjectUrlTemplate": "https://next.xifanacg.com/anime/{id}"
          },
          "subject": {
            "request": {
              "url": "https://api.xifanacg.com/rest/v1/rpc/get_anime_detail",
              "method": "POST",
              "body": "{\"p_id\":{id}}",
              "headers": ""
            },
            "channelFormatId": "grouped",
            "channelFormatGrouped": {
              "selectChannels": "$.sources[*]",
              "selectChannelName": "$.name"
            },
            "episodes": {
              "selectEpisodes": "$.episodes[*]",
              "selectName": "$.title",
              "selectId": "$.id",
              "selectSort": "$.episode_number",
              "selectType": "$.kind",
              "typeMapping": "main=MainStory\nsp=SP\nova=OVA\noad=OAD\nmovie=MainStory\nex=SP",
              "nameTemplate": "{sort} {name}",
              "episodeUrlTemplate": "https://next.xifanacg.com/anime/{subjectId}/play/{id}"
            }
          },
          "play": {
            "request": {
              "url": "https://api.xifanacg.com/functions/v1/issue-web-playback",
              "method": "POST",
              "body": "{\"episode_id\":{id}}",
              "headers": ""
            }
          }
        }
        """.trimIndent(),
    ).copy(requestInterval = Duration.ZERO)

    private val girigiriMockEngine = MockEngine { request ->
        when (request.url.host) {
            "m3u8.girigirilove.com" -> respond(
                """{"info":{"rows":[{"vod_id":1234,"vod_name":"葬送的芙莉莲"}]}}""",
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )

            "bg.girigirilove.com" -> respond(
                """
                <html><body>
                  <div class="anthology-tab"><div class="swiper-wrapper">
                    <a>简中1</a>
                    <a>繁中2</a>
                  </div></div>
                  <div class="anthology-list">
                    <div class="anthology-list-box"><ul class="anthology-list-play">
                      <li><a href="/play/1234-1-1/">第1集</a></li>
                      <li><a href="/play/1234-1-2/">第2集</a></li>
                      <li><a href="/play/1234-1-3/">第3集</a></li>
                    </ul></div>
                    <div class="anthology-list-box"><ul class="anthology-list-play">
                      <li><a href="/play/1234-2-1/">第1集</a></li>
                      <li><a href="/play/1234-2-2/">第2集</a></li>
                      <li><a href="/play/1234-2-3/">第3集</a></li>
                    </ul></div>
                  </div>
                </body></html>
                """.trimIndent(),
                headers = headersOf(HttpHeaders.ContentType, ContentType.Text.Html.toString()),
            )

            else -> respondError(HttpStatusCode.NotFound)
        }
    }

    private val xifanMockEngine = MockEngine { request ->
        val path = request.url.encodedPath
        when {
            path.endsWith("/search_animes") -> respond(
                """[{"id":26,"title":"葬送的芙莉莲"}]""",
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )

            path.endsWith("/get_anime_detail") -> respond(
                """
                {
                  "sources": [
                    {
                      "name": "稀饭旧番主线-1",
                      "episodes": [
                        {"id": 101, "episode_number": 1, "title": "旅程的终点", "kind": "main"},
                        {"id": 102, "episode_number": 2, "title": "那不必是魔法", "kind": "main"},
                        {"id": 103, "episode_number": 3, "title": "杀人魔法", "kind": "main"}
                      ]
                    },
                    {
                      "name": "稀饭备用-1",
                      "episodes": [
                        {"id": 201, "episode_number": 1, "title": "旅程的终点", "kind": "main"},
                        {"id": 202, "episode_number": 2, "title": "那不必是魔法", "kind": "main"},
                        {"id": 203, "episode_number": 3, "title": "杀人魔法", "kind": "main"}
                      ]
                    }
                  ]
                }
                """.trimIndent(),
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )

            else -> respondError(HttpStatusCode.NotFound)
        }
    }

    private fun fetchRequest(episode: Int = 1) = MediaFetchRequest(
        subjectId = "400602",
        episodeId = episode.toString(),
        subjectNames = listOf("葬送的芙莉莲"),
        episodeSort = EpisodeSort(episode),
        episodeName = if (episode == 1) "旅程的终点" else "",
    )

    context(scope: TestScope)
    private fun FetchMediaSelectorTestSuite.newSelector(session: MediaFetchSession, episode: Int): MediaSelector {
        val context = preferenceApi.mediaSelectorContext.value
        preferenceApi.mediaSelectorContext.value = context.copy(
            episodeInfo = context.episodeInfo!!.copy(episodeId = episode, sort = EpisodeSort(episode), ep = EpisodeSort(episode)),
        )
        return DefaultMediaSelector(
            preferenceApi.mediaSelectorContext,
            session.cumulativeResults,
            preferenceApi.savedUserPreference,
            preferenceApi.savedDefaultPreference,
            preferenceApi.mediaSelectorSettings,
            flowCoroutineContext = StandardTestDispatcher(scope.testScheduler),
            enableCaching = false,
        )
    }

    context(scope: TestScope)
    private suspend fun FetchMediaSelectorTestSuite.choose(
        session: MediaFetchSession,
        selector: MediaSelector,
        memory: PlaybackSourceMemory,
    ): MediaAutoSelectOutcome.Selected = assertIs(
        MediaAutoSelector(selector).select(
            session,
            MediaAutoSelector.Config(
                preferredSourceId = null,
                playbackMemory = memory.snapshot(),
                web = MediaAutoSelector.Web(preferenceApi.sourceTiers!!),
            ),
        ),
    )

    context(scope: TestScope)
    private suspend fun confirmFiveSeconds(memory: PlaybackSourceMemory, episode: Int, media: DefaultMedia) {
        val observer = PlaybackSourceObserver(memory, scope.testScheduler.timeSource)
        val attempt = memory.beginAttempt(episode, media)
        val player = TestMediampPlayer(StandardTestDispatcher(scope.testScheduler))
        player.setMediaData(UriMediaData("https://stream.example.invalid/$episode.m3u8"), playWhenReady = true)
        val job = scope.backgroundScope.launch { observer.observe(player, attempt) }
        scope.runCurrent()
        for (second in 1..5) {
            scope.advanceTimeBy(1_000)
            player.injectPosition(second * 1_000L)
            scope.runCurrent()
        }
        assertTrue(memory.snapshot().isRecentSuccess(media))
        job.cancel()
        player.close()
    }

    @Test
    fun `official selector and json api configs carry working route across episodes`() = runFetchMediaSelectorTestSuite {
        verifyOfficialConfigs()
    }

    context(scope: TestScope)
    private suspend fun FetchMediaSelectorTestSuite.verifyOfficialConfigs() {
        initSubject("葬送的芙莉莲")
        preferenceApi.savedUserPreference.value = MediaPreference.Any
        preferenceApi.mediaSelectorSettings.value = MediaSelectorSettings.AllVisible.copy(
            preferKind = MediaSourceKind.WEB,
            preferSeasons = false,
            hideSingleEpisodeForCompleted = false,
        )

        val girigiri = scope.createTestSelectorMediaSource(girigiriConfig, girigiriMockEngine, mediaSourceId = "girigiriSource")
        val xifan = scope.createTestJsonApiMediaSource(xifanNextConfig, xifanMockEngine, mediaSourceId = "xifanSource")

        val girigiriMedia = girigiri.fetch(fetchRequest()).results.toList().map { it.media as DefaultMedia }
        val xifanMedia = (1..3).flatMap { ep ->
            xifan.fetch(fetchRequest(ep)).results.toList().map { it.media as DefaultMedia }
        }
        assertTrue(girigiriMedia.all { it.properties.webRoute != null })
        assertTrue(xifanMedia.all { it.properties.webRoute != null })
        assertEquals(6, girigiriMedia.size)
        assertEquals(6, xifanMedia.size)

        val (_, session, sources) = configureFetchSession {
            object {
                val girigiriSource by web { tier = 0 }
                val xifanSource by web { tier = 1 }
            }
        }
        sources.girigiriSource.complete(girigiriMedia.map { it.copy(mediaSourceId = SOURCE_DMHY) })
        sources.xifanSource.complete(xifanMedia.map { it.copy(mediaSourceId = SOURCE_DMHY) })

        val memory = PlaybackSourceMemory()
        val errorHandler = PlayerLoadErrorHandler({ MediaSourceKind.WEB }, { preferenceApi.sourceTiers!! }, memory)

        // Episode 1: girigiri 简中 fails resolution, girigiri 繁中 fails playback, xifan 稀饭备用-1 plays 5s.
        var selector = newSelector(session, 1)
        val firstPick = choose(session, selector, memory)
        assertEquals("girigiriSource", firstPick.media.mediaSourceId)
        val firstChannel = firstPick.media.properties.alliance
        memory.recordFailure(memory.beginAttempt(1, firstPick.media), PlaybackSourceMemory.FailureReason.RESOLUTION)
        errorHandler.handleError(session, selector)
        val secondPick = assertNotNull(selector.selected.value as? DefaultMedia)
        assertEquals("girigiriSource", secondPick.mediaSourceId)
        assertTrue(secondPick.properties.alliance != firstChannel)
        memory.recordFailure(memory.beginAttempt(1, secondPick), PlaybackSourceMemory.FailureReason.PLAYBACK)
        errorHandler.handleError(session, selector)

        val ep1Working = assertNotNull(selector.selected.value as? DefaultMedia)
        assertEquals("xifanSource", ep1Working.mediaSourceId)
        val ep1WorkingChannel = ep1Working.properties.alliance
        val siblingChannel = if (ep1WorkingChannel == "稀饭旧番主线-1") "稀饭备用-1" else "稀饭旧番主线-1"
        confirmFiveSeconds(memory, 1, ep1Working)

        // Episode 2: selects the working official route directly while sibling channel remains eligible.
        selector = newSelector(session, 2)
        val ep2Pick = choose(session, selector, memory)
        assertEquals(MediaAutoSelectReason.RECENT_PLAYBACK, ep2Pick.reason)
        assertEquals("xifanSource", ep2Pick.media.mediaSourceId)
        assertEquals(ep1WorkingChannel, ep2Pick.media.properties.alliance)

        // Mid-play error on ep2Working revokes it and switches to the healthy sibling channel.
        val observer = PlaybackSourceObserver(memory, scope.testScheduler.timeSource)
        val ep2Attempt = memory.beginAttempt(2, ep2Pick.media)
        val ep2Player = TestMediampPlayer(StandardTestDispatcher(scope.testScheduler))
        ep2Player.setMediaData(UriMediaData("https://stream.example.invalid/2.m3u8"), playWhenReady = true)
        val ep2Job = scope.backgroundScope.launch { observer.observe(ep2Player, ep2Attempt) }
        scope.runCurrent()
        ep2Player.injectError(PlaybackException(PlaybackErrorCode.IO, "stream died"))
        scope.runCurrent()
        assertTrue(ep2Job.isCompleted)
        ep2Player.close()

        errorHandler.handleError(session, selector)
        val ep2Fallback = assertNotNull(selector.selected.value as? DefaultMedia)
        assertEquals("xifanSource", ep2Fallback.mediaSourceId)
        assertEquals(siblingChannel, ep2Fallback.properties.alliance)
        confirmFiveSeconds(memory, 2, ep2Fallback)

        // Episode 3: selects the newly confirmed sibling channel directly.
        selector = newSelector(session, 3)
        val ep3Pick = choose(session, selector, memory)
        assertEquals(MediaAutoSelectReason.RECENT_PLAYBACK, ep3Pick.reason)
        assertEquals("xifanSource", ep3Pick.media.mediaSourceId)
        assertEquals(siblingChannel, ep3Pick.media.properties.alliance)
    }
}
