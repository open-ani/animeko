/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.selector

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.withTimeout
import me.him188.ani.app.data.models.episode.EpisodeInfo
import me.him188.ani.app.data.models.preference.MediaPreference
import me.him188.ani.app.data.models.preference.MediaSelectorSettings
import me.him188.ani.app.data.models.subject.SubjectInfo
import me.him188.ani.app.domain.media.createTestDefaultMedia
import me.him188.ani.app.domain.media.createTestMediaProperties
import me.him188.ani.app.domain.media.fetch.MediaFetchSession
import me.him188.ani.app.domain.media.selector.testFramework.FetchMediaSelectorTestSuite
import me.him188.ani.app.domain.media.selector.testFramework.MediaSelectorTestSuite
import me.him188.ani.app.domain.media.selector.testFramework.buildTestMediaFetchSession
import me.him188.ani.app.domain.media.selector.testFramework.runFetchMediaSelectorTestSuite
import me.him188.ani.app.domain.media.selector.testFramework.tier
import me.him188.ani.app.domain.player.extension.PlayerLoadErrorHandler
import me.him188.ani.app.domain.player.extension.PlayerLoadErrorHandling
import me.him188.ani.app.platform.NetworkEnvironment
import me.him188.ani.datasources.api.DefaultMedia
import me.him188.ani.datasources.api.EpisodeSort
import me.him188.ani.datasources.api.WebMediaRoute
import me.him188.ani.datasources.api.source.MediaSourceKind
import me.him188.ani.datasources.api.source.MediaSourceLocation
import me.him188.ani.datasources.api.topic.EpisodeRange
import me.him188.ani.datasources.api.topic.ResourceLocation
import me.him188.ani.test.DisabledOnNative
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** 在真实选择器和查询流上验证跨集承接及失败换源，运行记录不改写用户偏好。 */
@DisabledOnNative // Native 测试运行器不支持此上下文参数夹具。
class PlaybackMemoryAutoSelectTest {
    private fun FetchMediaSelectorTestSuite.initWeb() {
        initSubject("Example Series")
        preferenceApi.savedUserPreference.value = MediaPreference.Any
        preferenceApi.mediaSelectorSettings.value = MediaSelectorSettings.AllVisible.copy(
            preferKind = MediaSourceKind.WEB, preferSeasons = false, hideSingleEpisodeForCompleted = false,
        )
    }

    private fun DefaultMedia.withRoute(channel: String = "line-1") = copy(
        properties = properties.copy(webRoute = WebMediaRoute("https://site/subject/1", channel, "config-1")),
    )

    private fun onlineMemory() = PlaybackSourceMemory().apply {
        updateEnvironment(NetworkEnvironment("wifi", isConnected = true, isValidated = true))
    }

    private fun PlaybackSourceMemory.fail(media: DefaultMedia, episode: Int = 1) {
        recordFailure(beginAttempt(episode, media), PlaybackSourceMemory.FailureReason.RESOLUTION)
    }

    context(scope: TestScope)
    private fun FetchMediaSelectorTestSuite.newSelector(session: MediaFetchSession, episode: Int): MediaSelector {
        val context = preferenceApi.mediaSelectorContext.value
        preferenceApi.mediaSelectorContext.value = context.copy(
            episodeInfo = context.episodeInfo!!.copy(episodeId = episode, sort = EpisodeSort(episode), ep = EpisodeSort(episode)),
        )
        return DefaultMediaSelector(
            preferenceApi.mediaSelectorContext, session.cumulativeResults,
            preferenceApi.savedUserPreference, preferenceApi.savedDefaultPreference, preferenceApi.mediaSelectorSettings,
            flowCoroutineContext = StandardTestDispatcher(scope.testScheduler), enableCaching = false,
        )
    }

    context(scope: TestScope)
    private suspend fun FetchMediaSelectorTestSuite.choose(
        session: MediaFetchSession, selector: MediaSelector, memory: PlaybackSourceMemory,
        preferredSourceId: String? = null,
    ): MediaAutoSelectOutcome = MediaAutoSelector(selector).select(session, MediaAutoSelector.Config(
        preferredSourceId = preferredSourceId,
        playbackMemory = memory.snapshot(),
        web = MediaAutoSelector.Web(preferenceApi.sourceTiers!!),
    ))

    @Test
    fun `three episodes inherit success and skip failed routes across selector recreation`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val webA by web { tier = 0 }
                val webB by web { tier = 1 }
                val webC by web { tier = 2 }
                val webD by web { tier = 3 }
            }
        }
        val episodes = (1..3).map { ep ->
            media(kind = MediaSourceKind.WEB, subjectName = initApi.subjectName, episodeRange = EpisodeRange.single(EpisodeSort(ep))).withRoute()
        }
        sources.webA.complete(episodes)
        sources.webB.complete(episodes.map { it.copy(mediaId = "B-${it.mediaId}") })
        sources.webC.complete(episodes.map { it.copy(mediaId = "C-${it.mediaId}") })
        sources.webD.complete(episodes.map { it.copy(mediaId = "D-${it.mediaId}") })
        val memory = PlaybackSourceMemory()
        var current = newSelector(session, 1)
        val handler = PlayerLoadErrorHandler({ MediaSourceKind.WEB }, { preferenceApi.sourceTiers!! }, memory)

        assertEquals("webA", assertIs<MediaAutoSelectOutcome.Selected>(choose(session, current, memory)).media.mediaSourceId)
        memory.fail(current.selected.value as DefaultMedia, episode = 1)
        handler.handleError(session, current)
        assertEquals("webB", current.selected.value?.mediaSourceId)
        memory.fail(current.selected.value as DefaultMedia, episode = 1)
        handler.handleError(session, current)
        assertEquals("webC", current.selected.value?.mediaSourceId)
        memory.recordSuccess(memory.beginAttempt(1, current.selected.value!!))

        current = newSelector(session, 2)
        assertEquals("webC", assertIs<MediaAutoSelectOutcome.Selected>(choose(session, current, memory)).media.mediaSourceId)
        memory.fail(current.selected.value as DefaultMedia, episode = 2)
        PlayerLoadErrorHandler({ MediaSourceKind.WEB }, { preferenceApi.sourceTiers!! }, memory).handleError(session, current)
        assertEquals("webD", current.selected.value?.mediaSourceId)
        memory.recordSuccess(memory.beginAttempt(2, current.selected.value!!))

        current = newSelector(session, 3)
        assertEquals("webD", assertIs<MediaAutoSelectOutcome.Selected>(choose(session, current, memory)).media.mediaSourceId)
        assertEquals(3, memory.snapshot().failures.size)
        assertEquals(MediaPreference.Any, preferenceApi.savedUserPreference.value)
        assertEquals(listOf(1, 1, 1, 1), listOf(sources.webA, sources.webB, sources.webC, sources.webD).map { it.fetchCount })
    }

    @Test
    fun `failed manual preferred route does not hide another channel in that source`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession { object { val webA by web { tier = 0 } } }
        val first = media(kind = MediaSourceKind.WEB, subjectName = initApi.subjectName, alliance = "line-1").withRoute()
        val other = media(kind = MediaSourceKind.WEB, subjectName = initApi.subjectName, alliance = "line-2").withRoute("line-2")
        sources.webA.complete(first, other)
        val memory = onlineMemory()
        memory.fail(first.copy(mediaSourceId = "webA"))
        preferenceApi.savedUserPreference.value = MediaPreference.Any.copy(alliance = "line-1", mediaSourceId = "webA")
        val outcome = assertIs<MediaAutoSelectOutcome.Selected>(choose(session, selector, memory, "webA"))
        assertEquals(other.mediaId, outcome.media.mediaId)
        assertEquals(MediaAutoSelectReason.PREFERRED_SOURCE, outcome.reason)
    }

    @Test
    fun `recent success has a finite wait and shares the tier deadline`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val recent by web { tier = 2 }
                val ready by web { tier = 1 }
            }
        }
        val old = media(kind = MediaSourceKind.WEB, subjectName = initApi.subjectName).withRoute().copy(mediaSourceId = "recent")
        val memory = PlaybackSourceMemory()
        memory.recordSuccess(memory.beginAttempt(1, old))
        sources.ready.complete(media(kind = MediaSourceKind.WEB, subjectName = initApi.subjectName).withRoute())
        val selection = implicit<TestScope>().async { choose(session, selector, memory) }
        implicit<TestScope>().advanceTimeBy(4_999)
        implicit<TestScope>().runCurrent()
        assertFalse(selection.isCompleted)
        implicit<TestScope>().advanceTimeBy(1)
        implicit<TestScope>().runCurrent()
        assertTrue(selection.isCompleted)
        assertEquals("ready", assertIs<MediaAutoSelectOutcome.Selected>(selection.await()).media.mediaSourceId)
    }

    @Test
    fun `failed route is tried last on the next episode when it is the only candidate`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val webA by web { tier = 0 }
                val webB by web { tier = 1 }
            }
        }
        val ep1A = media(kind = MediaSourceKind.WEB, subjectName = initApi.subjectName, episodeRange = EpisodeRange.single(EpisodeSort(1))).withRoute()
        val ep2A = media(kind = MediaSourceKind.WEB, subjectName = initApi.subjectName, episodeRange = EpisodeRange.single(EpisodeSort(2))).withRoute()
        val ep1B = ep1A.copy(mediaId = "B-ep1")
        sources.webA.complete(ep1A, ep2A)
        sources.webB.complete(ep1B)

        val memory = PlaybackSourceMemory()
        memory.fail(ep1A.copy(mediaSourceId = "webA"), episode = 1)
        memory.recordSuccess(memory.beginAttempt(1, ep1B.copy(mediaSourceId = "webB")))
        assertFalse(memory.snapshot().allows(ep2A.copy(mediaSourceId = "webA")))

        // 第二集只有 webA 有资源：失败记录排在最后，不阻止回退尝试唯一候选。
        val ep2Selector = newSelector(session, 2)
        val outcome = assertIs<MediaAutoSelectOutcome.Selected>(choose(session, ep2Selector, memory))
        assertEquals("webA", outcome.media.mediaSourceId)

        // 同一集内如果再次失败，仍由本集黑名单终止换源，不会死循环。
        val handler = PlayerLoadErrorHandler({ MediaSourceKind.WEB }, { preferenceApi.sourceTiers!! }, memory)
        val handling = assertIs<PlayerLoadErrorHandling.Attempted>(handler.handleError(session, ep2Selector))
        assertIs<MediaAutoSelectOutcome.Exhausted>(handling.outcome)
    }

    @Test
    fun `failed tier zero route waits behind a healthy lower tier candidate`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val webA by web { tier = 0 }
                val webD by web { tier = 2 }
            }
        }
        val ep1A = media(kind = MediaSourceKind.WEB, subjectName = initApi.subjectName).withRoute()
        val ep1D = ep1A.copy(mediaId = "D-ep1")
        sources.webA.complete(ep1A)
        val memory = onlineMemory()
        memory.fail(ep1A.copy(mediaSourceId = "webA"))

        val selection = implicit<TestScope>().async { choose(session, selector, memory) }
        implicit<TestScope>().advanceTimeBy(1_000)
        implicit<TestScope>().runCurrent()
        assertFalse(selection.isCompleted)

        sources.webD.complete(ep1D)
        implicit<TestScope>().runCurrent()
        assertTrue(selection.isCompleted)
        assertEquals("webD", assertIs<MediaAutoSelectOutcome.Selected>(selection.await()).media.mediaSourceId)
    }

    @Test
    fun `recent success without the requested episode falls back without recording failure`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val recent by web { tier = 0 }
                val other by web { tier = 2 }
            }
        }
        val old = media(kind = MediaSourceKind.WEB, subjectName = initApi.subjectName).withRoute()
        sources.recent.complete(old)
        sources.other.complete(media(kind = MediaSourceKind.WEB, subjectName = initApi.subjectName,
            episodeRange = EpisodeRange.single(EpisodeSort(2))).withRoute())
        val memory = PlaybackSourceMemory()
        memory.recordSuccess(memory.beginAttempt(1, old.copy(mediaSourceId = "recent")))
        assertEquals("other", assertIs<MediaAutoSelectOutcome.Selected>(choose(session, newSelector(session, 2), memory)).media.mediaSourceId)
        assertTrue(memory.snapshot().failures.isEmpty())
    }

    @Test
    fun `local cache wins over a recent successful web route`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val recent by web { tier = 0 }
                val cache by localCache()
            }
        }
        val old = media(kind = MediaSourceKind.WEB, subjectName = initApi.subjectName).withRoute()
        sources.recent.complete(old)
        sources.cache.complete(media(kind = MediaSourceKind.LocalCache, subjectName = initApi.subjectName))
        val memory = PlaybackSourceMemory()
        memory.recordSuccess(memory.beginAttempt(1, old.copy(mediaSourceId = "recent")))
        assertEquals(MediaAutoSelectReason.LOCAL_CACHE, assertIs<MediaAutoSelectOutcome.Selected>(choose(session, selector, memory)).reason)
    }

    @Test
    fun `recent success cannot enable a disabled source`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val recent by web(enabled = false) { tier = 0 }
                val other by web { tier = 2 }
            }
        }
        val old = media(kind = MediaSourceKind.WEB, subjectName = initApi.subjectName).withRoute()
        sources.recent.complete(old)
        sources.other.complete(old.copy(mediaId = "other-1"))
        val memory = PlaybackSourceMemory()
        memory.recordSuccess(memory.beginAttempt(1, old.copy(mediaSourceId = "recent")))
        assertEquals("other", assertIs<MediaAutoSelectOutcome.Selected>(choose(session, selector, memory)).media.mediaSourceId)
        assertEquals(0, sources.recent.fetchCount)
    }

    @Test
    fun `unknown network offline burst does not poison routes for the next episode`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val webA by web { tier = 0 }
                val webB by web { tier = 1 }
            }
        }
        val episodes = (1..2).map { ep ->
            media(kind = MediaSourceKind.WEB, subjectName = initApi.subjectName, episodeRange = EpisodeRange.single(EpisodeSort(ep))).withRoute()
        }
        sources.webA.complete(episodes)
        sources.webB.complete(episodes.map { it.copy(mediaId = "B-${it.mediaId}") })
        val memory = PlaybackSourceMemory()
        val ep1 = newSelector(session, 1)
        val handler = PlayerLoadErrorHandler({ MediaSourceKind.WEB }, { preferenceApi.sourceTiers!! }, memory)

        assertEquals("webA", assertIs<MediaAutoSelectOutcome.Selected>(choose(session, ep1, memory)).media.mediaSourceId)
        memory.fail(ep1.selected.value as DefaultMedia, episode = 1)
        handler.handleError(session, ep1)
        assertEquals("webB", ep1.selected.value?.mediaSourceId)
        memory.fail(ep1.selected.value as DefaultMedia, episode = 1)
        val exhausted = assertIs<PlayerLoadErrorHandling.Attempted>(handler.handleError(session, ep1))
        assertIs<MediaAutoSelectOutcome.Exhausted>(exhausted.outcome)
        assertTrue(memory.snapshot().failures.isEmpty())

        // 切到第二集时，上一集没有成功线路印证，不把 A/B 记为跨集失败，直接从高优先级 webA 开始。
        val ep2 = newSelector(session, 2)
        assertEquals("webA", assertIs<MediaAutoSelectOutcome.Selected>(choose(session, ep2, memory)).media.mediaSourceId)
    }

    @Test
    fun `recent fuzzy route waits for fuzzy permission and then wins over another fuzzy route`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val recent by web { tier = 2 }
                val other by web { tier = 0 }
                val pending by web { tier = 0 }
            }
        }
        val old = media(kind = MediaSourceKind.WEB, subjectName = "Example Series Special").withRoute()
        sources.recent.complete(old)
        sources.other.complete(old.copy(mediaId = "other-1"))
        val memory = PlaybackSourceMemory()
        memory.recordSuccess(memory.beginAttempt(1, old.copy(mediaSourceId = "recent")))
        val selection = implicit<TestScope>().async { choose(session, selector, memory) }
        implicit<TestScope>().advanceTimeBy(14_999)
        implicit<TestScope>().runCurrent()
        assertFalse(selection.isCompleted)
        implicit<TestScope>().advanceTimeBy(1)
        implicit<TestScope>().runCurrent()
        assertEquals("recent", assertIs<MediaAutoSelectOutcome.Selected>(selection.await()).media.mediaSourceId)
    }

    @Test
    fun `failed exact route wins over an unverified fuzzy route on the next episode`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val webA by web { tier = 0 }
                val webB by web { tier = 0 }
            }
        }
        val ep1A = media(kind = MediaSourceKind.WEB, subjectName = initApi.subjectName, episodeRange = EpisodeRange.single(EpisodeSort(1))).withRoute()
        val ep2A = media(kind = MediaSourceKind.WEB, subjectName = initApi.subjectName, episodeRange = EpisodeRange.single(EpisodeSort(2))).withRoute()
        val ep1B = media(kind = MediaSourceKind.WEB, subjectName = "Example Series Special", episodeRange = EpisodeRange.single(EpisodeSort(1))).withRoute()
        val ep2B = media(kind = MediaSourceKind.WEB, subjectName = "Example Series Special", episodeRange = EpisodeRange.single(EpisodeSort(2))).withRoute()
        sources.webA.complete(ep1A, ep2A)
        sources.webB.complete(ep1B, ep2B)

        val memory = onlineMemory()
        memory.fail(ep1A.copy(mediaSourceId = "webA"), episode = 1)

        // 第一集精确匹配失败、模糊匹配未播满 5 秒验证时，第二集先尝试失败过的精确匹配而非未验证模糊匹配。
        val ep2Selector = newSelector(session, 2)
        val outcome = assertIs<MediaAutoSelectOutcome.Selected>(choose(session, ep2Selector, memory))
        assertEquals("webA", outcome.media.mediaSourceId)
    }

    @Test
    fun `recent successful fuzzy route wins over a failed exact route on the next episode`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val webA by web { tier = 0 }
                val webB by web { tier = 2 }
            }
        }
        val ep1A = media(kind = MediaSourceKind.WEB, subjectName = initApi.subjectName, episodeRange = EpisodeRange.single(EpisodeSort(1))).withRoute()
        val ep2A = media(kind = MediaSourceKind.WEB, subjectName = initApi.subjectName, episodeRange = EpisodeRange.single(EpisodeSort(2))).withRoute()
        val ep1B = media(kind = MediaSourceKind.WEB, subjectName = "Example Series Special", episodeRange = EpisodeRange.single(EpisodeSort(1))).withRoute()
        val ep2B = media(kind = MediaSourceKind.WEB, subjectName = "Example Series Special", episodeRange = EpisodeRange.single(EpisodeSort(2))).withRoute()
        sources.webA.complete(ep1A, ep2A)
        sources.webB.complete(ep1B, ep2B)

        val memory = onlineMemory()
        memory.fail(ep1A.copy(mediaSourceId = "webA"), episode = 1)
        memory.recordSuccess(memory.beginAttempt(1, ep1B.copy(mediaSourceId = "webB")))

        // 第一集模糊匹配已验证播满 5 秒成为 recentSuccess 时，第二集优先该线路而非失败过的精确匹配。
        val ep2Selector = newSelector(session, 2)
        val outcome = assertIs<MediaAutoSelectOutcome.Selected>(choose(session, ep2Selector, memory))
        assertEquals("webB", outcome.media.mediaSourceId)
        assertEquals(MediaAutoSelectReason.RECENT_PLAYBACK, outcome.reason)
    }

    @Test
    fun `shared deadlines advance to fuzzy stage without stalling on multi threaded dispatcher`() = runBlocking(Dispatchers.Default) {
        val contextFlow = MutableStateFlow(
            MediaSelectorTestSuite.createMediaSelectorContextFromEmpty(
                subjectCompleted = true,
                subjectInfo = SubjectInfo.Empty.copy(nameCn = "Example Series"),
                episodeInfo = EpisodeInfo.Empty.copy(episodeId = 1, sort = EpisodeSort(1), ep = EpisodeSort(1)),
                mediaSelectorSourceTiers = MediaSelectorSourceTiers.Empty,
            ),
        )
        val settingsFlow = MutableStateFlow(
            MediaSelectorSettings.AllVisible.copy(
                preferKind = MediaSourceKind.WEB,
                preferSeasons = false,
                hideSingleEpisodeForCompleted = false,
            ),
        )
        val preferenceFlow = MutableStateFlow(MediaPreference.Any)
        val defaultPreferenceFlow = MutableStateFlow(MediaPreference.Any)
        val fuzzyCandidate = createTestDefaultMedia(
            mediaId = "fuzzy-1",
            mediaSourceId = MediaSelectorTestSuite.SOURCE_DMHY,
            originalUrl = "https://site/fuzzy/1",
            download = ResourceLocation.WebVideo("https://site/fuzzy/1"),
            originalTitle = "Example Series Special",
            publishedTime = 0L,
            properties = createTestMediaProperties(subjectName = "Example Series Special", alliance = "line-1"),
            episodeRange = EpisodeRange.single(EpisodeSort(1)),
            location = MediaSourceLocation.Online,
            kind = MediaSourceKind.WEB,
        ).withRoute()
        val failedRouteMedia = fuzzyCandidate.copy(mediaId = "failed-1", mediaSourceId = "other").withRoute("line-dead")
        val memory = onlineMemory().apply {
            recordFailure(beginAttempt(1, failedRouteMedia), PlaybackSourceMemory.FailureReason.RESOLUTION)
        }
        val config = MediaAutoSelector.Config(
            preferredSourceId = "pref",
            playbackMemory = memory.snapshot(),
            web = MediaAutoSelector.Web(
                sourceTiers = MediaSelectorSourceTiers.Empty,
                fastSelect = true,
                exactMatchAfter = 0.milliseconds,
                fuzzyMatchAfter = 1.milliseconds,
            ),
        )

        repeat(60) {
            val (_, session, sources) = buildTestMediaFetchSession(Dispatchers.Default) {
                object {
                    // 保持首选源未完成，使 priorityDeadline 与 FUZZY 定时器同时触发且 effectiveStage 依赖状态机推进。
                    val pref by web()
                    val fuzzy by web()
                }
            }
            sources.fuzzy.complete(fuzzyCandidate)
            val selector = DefaultMediaSelector(
                contextFlow,
                session.cumulativeResults,
                preferenceFlow,
                defaultPreferenceFlow,
                settingsFlow,
                flowCoroutineContext = Dispatchers.Default,
                enableCaching = false,
            )
            val outcome = withTimeout(10.seconds) {
                MediaAutoSelector(selector).select(session, config)
            }
            val selected = assertIs<MediaAutoSelectOutcome.Selected>(outcome)
            assertEquals("fuzzy", selected.media.mediaSourceId)
            assertEquals(MediaAutoSelectStage.FUZZY, selected.stage)
        }
    }
}
