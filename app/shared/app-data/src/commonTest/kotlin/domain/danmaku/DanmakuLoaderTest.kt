/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.danmaku

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.him188.ani.app.data.models.episode.EpisodeInfo
import me.him188.ani.app.data.models.subject.SplitSeasonTestData.ReZero
import me.him188.ani.app.data.models.subject.SubjectInfo
import me.him188.ani.app.data.repository.danmaku.SearchDanmakuRequest
import me.him188.ani.danmaku.api.DanmakuContent
import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.DanmakuLocation
import me.him188.ani.danmaku.api.DanmakuServiceId
import me.him188.ani.danmaku.api.provider.DanmakuFetchRequest
import me.him188.ani.danmaku.api.provider.DanmakuFetchResult
import me.him188.ani.danmaku.api.provider.DanmakuMatchInfo
import me.him188.ani.danmaku.api.provider.DanmakuMatchMethod
import me.him188.ani.danmaku.api.provider.DanmakuProviderId
import me.him188.ani.datasources.api.EpisodeSort
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.fail

class DanmakuLoaderTest {
    @Test
    fun `empty completion and failure terminate loading without a source`() = runTest {
        val error = IllegalStateException("fetch failed")
        for (failure in listOf(error, null)) {
            val loader = createLoader(emptyFlow(), flow { if (failure != null) throw failure })
            val result = loader.loadFlow.first { it.state != DanmakuLoadingState.Loading }
            assertEquals(emptyList(), result.results)
            if (failure == null) {
                assertEquals(DanmakuLoadingState.Success, result.state)
            } else {
                assertEquals(failure.message, assertIs<DanmakuLoadingState.Failed>(result.state).cause.message)
            }
        }
    }

    @Test
    fun `a later failure retains an earlier source`() = runTest {
        val source = cachedResult()
        val failRemote = CompletableDeferred<Unit>()
        val loader = createLoader(
            flow { emit(listOf(source)) },
            flow {
                failRemote.await()
                error("another source failed")
            },
        )
        loader.loadFlow.test {
            assertEquals(DanmakuLoadingState.Loading, awaitItem().state)
            assertEquals(listOf(source), awaitItem().results)
            failRemote.complete(Unit)
            val failed = awaitItem()
            assertIs<DanmakuLoadingState.Failed>(failed.state)
            assertEquals(listOf(source), failed.results)
        }
    }

    @Test
    fun `remote no match does not override local cache`() = runTest {
        val localResults = MutableSharedFlow<List<DanmakuFetchResult>>()
        val remoteResults = MutableSharedFlow<List<DanmakuFetchResult>>()
        val loader = createLoader(localResults, remoteResults)

        loader.fetchResultFlow.test {
            assertEquals(emptyList(), awaitItem())

            localResults.emit(listOf(cachedResult()))
            assertResultIds(listOf("cached"), awaitItem())

            remoteResults.emit(noMatchResults())
            assertResultIds(listOf("cached"), awaitItem())
        }
    }

    @Test
    fun `ani result preserves cached dandanplay until its own update arrives`() = runTest {
        val localResults = MutableSharedFlow<List<DanmakuFetchResult>>()
        val remoteResults = MutableSharedFlow<List<DanmakuFetchResult>>()
        val loader = createLoader(localResults, remoteResults)

        loader.fetchResultFlow.test {
            assertEquals(emptyList(), awaitItem())

            localResults.emit(listOf(cachedResult()))
            assertResultIds(listOf("cached"), awaitItem())

            remoteResults.emit(listOf(remoteResult()))
            assertResultIds(listOf("cached", "remote"), awaitItem())

            remoteResults.emit(listOf(dandanplayResult("filtered")))
            assertResultIds(listOf("filtered", "remote"), awaitItem())
        }
    }

    @Test
    fun `local cache can recover after remote no match emits first`() = runTest {
        val localResults = MutableSharedFlow<List<DanmakuFetchResult>>()
        val remoteResults = MutableSharedFlow<List<DanmakuFetchResult>>()
        val loader = createLoader(localResults, remoteResults)

        loader.fetchResultFlow.test {
            assertEquals(emptyList(), awaitItem())

            remoteResults.emit(noMatchResults())
            assertResultIds(emptyList(), awaitItem())

            localResults.emit(listOf(cachedResult()))
            assertResultIds(listOf("cached"), awaitItem())
        }
    }

    @Test
    fun `late filtered cache supersedes direct comments but never a fresh pool`() = runTest {
        val local = MutableSharedFlow<List<DanmakuFetchResult>>()
        val remote = MutableSharedFlow<List<DanmakuFetchResult>>()
        val loader = createLoader(local, remote)
        val filtered = cachedResult(filteredEpisodeId = 42)
        val direct = DanmakuFetchResult(
            DanmakuProviderId.Dandanplay, filtered.matchInfo,
            listOf(danmakuInfo("direct", DanmakuServiceId.Dandanplay)),
        )

        loader.fetchResultFlow.test {
            assertEquals(emptyList(), awaitItem())
            remote.emit(listOf(direct))
            assertEquals(listOf(direct), awaitItem())
            local.emit(listOf(filtered))
            assertEquals(listOf(filtered), awaitItem())
            remote.emit(listOf(dandanplayResult()))
            assertResultIds(emptyList(), awaitItem())
            local.emit(listOf(filtered))
            remote.emit(listOf(remoteResult()))
            assertResultIds(listOf("remote"), awaitItem())
        }
    }

    @Test
    fun `late local data cannot replace a successful empty pool`() = runTest {
        val local = MutableSharedFlow<List<DanmakuFetchResult>>()
        val remote = MutableSharedFlow<List<DanmakuFetchResult>>()
        val loader = createLoader(local, remote)

        loader.fetchResultFlow.test {
            assertEquals(emptyList(), awaitItem())
            remote.emit(listOf(dandanplayResult()))
            assertResultIds(emptyList(), awaitItem())
            local.emit(listOf(cachedResult()))
            remote.emit(listOf(remoteResult()))
            assertResultIds(listOf("remote"), awaitItem())
        }
    }

    @Test
    fun `either remote provider can display before the other`() = runTest {
        for (dandanplayFirst in listOf(true, false)) {
            val remote = MutableSharedFlow<List<DanmakuFetchResult>>()
            val loader = createLoader(MutableSharedFlow(), remote)
            val results = listOf(remoteResult(), dandanplayResult("pool")).let {
                if (dandanplayFirst) it.reversed() else it
            }

            loader.fetchResultFlow.test {
                assertEquals(emptyList(), awaitItem())
                remote.emit(results.take(1))
                assertEquals(results.take(1), awaitItem())
                remote.emit(results.drop(1))
                assertEquals(results, awaitItem())
            }
        }
    }

    @Test
    fun `manual override survives resubscription`() = runTest {
        val localResults = MutableSharedFlow<List<DanmakuFetchResult>>()
        val remoteResults = MutableSharedFlow<List<DanmakuFetchResult>>()
        val loader = createLoader(localResults, remoteResults)

        loader.fetchResultFlow.test {
            assertEquals(emptyList(), awaitItem())

            remoteResults.emit(listOf(remoteResult()))
            assertResultIds(listOf("remote"), awaitItem())

            loader.overrideResults(SUBJECT_ID, EPISODE_ID, DanmakuProviderId.Animeko, listOf(overrideResult()))
            assertResultIds(listOf("override"), awaitItem())
        }

        // UI 停止收集后重新订阅 (切换全屏、进出内嵌详情页等), 手动匹配的结果不应丢失
        loader.fetchResultFlow.test {
            awaitResultIds(listOf("override"))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `manual override is dropped after switching episode`() = runTest {
        val localResults = MutableSharedFlow<List<DanmakuFetchResult>>()
        val remoteResults = MutableSharedFlow<List<DanmakuFetchResult>>()
        val requestFlow = MutableStateFlow(createRequest())
        val loader = createLoader(localResults, remoteResults, requestFlow)

        loader.fetchResultFlow.test {
            assertEquals(emptyList(), awaitItem())

            loader.overrideResults(SUBJECT_ID, EPISODE_ID, DanmakuProviderId.Animeko, listOf(overrideResult()))
            assertResultIds(listOf("override"), awaitItem())

            requestFlow.value = createRequest(episodeId = OTHER_EPISODE_ID)
            awaitResultIds(emptyList())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `fetch request carries split season`() = runTest {
        val fetchRequests = mutableListOf<DanmakuFetchRequest>()
        val request = createRequest().copy(
            episodeInfo = EpisodeInfo.Empty.copy(episodeId = EPISODE_ID, sort = EpisodeSort(82), ep = EpisodeSort(5)),
            splitSeason = ReZero.splitSeason(633836),
        )
        val loader = createLoader(
            MutableSharedFlow(),
            MutableSharedFlow(),
            MutableStateFlow(request),
            onFetchRemote = { fetchRequests += it },
        )

        loader.fetchResultFlow.test {
            assertEquals(emptyList(), awaitItem())
            runCurrent()
            assertEquals(listOf(547888), assertNotNull(fetchRequests.single().splitSeason).previousPartSubjectIds)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `changing files and correcting a title match clear only direct comments`() = runTest {
        val remote = MutableSharedFlow<List<DanmakuFetchResult>>()
        val loader = createLoader(MutableSharedFlow(), remote)
        loader.fetchResultFlow.test {
            awaitItem()
            remote.emit(listOf(remoteResult()))
            awaitResultIds(listOf("remote"))
            for (method in listOf(
                DanmakuMatchMethod.Fuzzy("release A", "episode"),
                DanmakuMatchMethod.Exact("title", "episode"),
            )) {
                val direct = DanmakuFetchResult(
                    DanmakuProviderId.Dandanplay,
                    DanmakuMatchInfo(DanmakuServiceId.Dandanplay, 1, method),
                    listOf(danmakuInfo("direct", DanmakuServiceId.Dandanplay)),
                    directDandanplayEpisodeId = 99, isProvisional = true,
                )
                remote.emit(listOf(direct))
                awaitResultIds(listOf("remote", "direct"))
                remote.emit(listOf(DanmakuFetchResult.noMatch(DanmakuProviderId.Dandanplay, DanmakuServiceId.Dandanplay)))
                awaitResultIds(listOf("remote"))
            }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `revoking a stale local pool preserves Ani and accepts the corrected episode`() = runTest {
        val remote = MutableSharedFlow<List<DanmakuFetchResult>>()
        val loader = createLoader(MutableSharedFlow(), remote)
        loader.fetchResultFlow.test {
            awaitItem()
            remote.emit(listOf(remoteResult(), cachedResult(99)))
            awaitResultIds(listOf("remote", "cached"))
            remote.emit(listOf(DanmakuFetchResult.noMatch(DanmakuProviderId.Local, DanmakuServiceId.Dandanplay)))
            awaitResultIds(listOf("remote"))
            remote.emit(listOf(dandanplayResult("correct")))
            awaitResultIds(listOf("remote", "correct"))
        }
    }

    @Test
    fun `confirming the same provisional group avoids replaying comments`() = runTest {
        val remote = MutableSharedFlow<List<DanmakuFetchResult>>()
        val loader = createLoader(MutableSharedFlow(), remote)
        val group = cachedResult()
        fun direct(provisional: Boolean) = DanmakuFetchResult(
            DanmakuProviderId.Dandanplay, group.matchInfo, group.list,
            directDandanplayEpisodeId = 99, isProvisional = provisional,
        )
        loader.fetchResultFlow.test {
            awaitItem()
            remote.emit(listOf(direct(true)))
            awaitResultIds(listOf("cached"))
            remote.emit(listOf(direct(false)))
            remote.emit(listOf(remoteResult()))
            assertResultIds(listOf("cached", "remote"), awaitItem())
        }
    }

    private fun TestScope.createLoader(
        localResults: Flow<List<DanmakuFetchResult>>,
        remoteResults: Flow<List<DanmakuFetchResult>>,
        requestFlow: Flow<SearchDanmakuRequest?> = MutableStateFlow(createRequest()),
        onFetchRemote: (DanmakuFetchRequest) -> Unit = {},
    ): DanmakuLoaderImpl {
        return DanmakuLoaderImpl(
            requestFlow = requestFlow,
            flowScope = backgroundScope,
            fetchUpdates = {
                onFetchRemote(it.toFetchRequest())
                merge(localResults, remoteResults)
            },
            cacheManualResults = { _, _, _ -> },
        )
    }

    private fun assertResultIds(expected: List<String>, actual: List<DanmakuFetchResult>?) {
        assertEquals(expected, actual.orEmpty().flatMap { result -> result.list.map { it.id } })
    }

    /**
     * 等待直到收到 [expected]. 切换剧集与重新订阅都可能先重放上一个状态, 这些中间值不是本测试关心的.
     */
    private suspend fun ReceiveTurbine<List<DanmakuFetchResult>?>.awaitResultIds(expected: List<String>) {
        repeat(10) {
            val actual = awaitItem().orEmpty().flatMap { result -> result.list.map { it.id } }
            if (actual == expected) return
        }
        fail("Expected $expected but never received it")
    }

    private fun createRequest(episodeId: Int = EPISODE_ID): SearchDanmakuRequest {
        return SearchDanmakuRequest(
            subjectInfo = SubjectInfo.createPlaceholder(SUBJECT_ID, "Subject", image = ""),
            episodeInfo = EpisodeInfo.Empty.copy(episodeId = episodeId, name = "Episode 1"),
            episodeId = episodeId,
        )
    }

    private fun cachedResult(filteredEpisodeId: Long? = null): DanmakuFetchResult {
        return DanmakuFetchResult(
            providerId = DanmakuProviderId.Local,
            matchInfo = DanmakuMatchInfo(
                serviceId = DanmakuServiceId.Dandanplay,
                count = 1,
                method = DanmakuMatchMethod.ExactId(SUBJECT_ID, EPISODE_ID),
            ),
            list = listOf(danmakuInfo("cached", DanmakuServiceId.Dandanplay)),
            filteredDandanplayEpisodeId = filteredEpisodeId,
        )
    }

    private fun remoteResult(): DanmakuFetchResult {
        return DanmakuFetchResult(
            providerId = DanmakuProviderId.Animeko,
            matchInfo = DanmakuMatchInfo(
                serviceId = DanmakuServiceId.Animeko,
                count = 1,
                method = DanmakuMatchMethod.ExactId(SUBJECT_ID, EPISODE_ID),
            ),
            list = listOf(danmakuInfo("remote", DanmakuServiceId.Animeko)),
        )
    }

    private fun dandanplayResult(vararg ids: String): DanmakuFetchResult = DanmakuFetchResult(
        DanmakuProviderId.Dandanplay,
        DanmakuMatchInfo(DanmakuServiceId.Dandanplay, ids.size, DanmakuMatchMethod.ExactId(SUBJECT_ID, EPISODE_ID)),
        ids.map { danmakuInfo(it, DanmakuServiceId.Dandanplay) },
        filteredDandanplayEpisodeId = 42,
    )

    private fun overrideResult(): DanmakuFetchResult {
        return DanmakuFetchResult(
            providerId = DanmakuProviderId.Animeko,
            matchInfo = DanmakuMatchInfo(
                serviceId = DanmakuServiceId.Animeko,
                count = 1,
                method = DanmakuMatchMethod.ExactId(SUBJECT_ID, EPISODE_ID),
            ),
            list = listOf(danmakuInfo("override", DanmakuServiceId.Animeko)),
        )
    }

    private fun noMatchResults(): List<DanmakuFetchResult> {
        return listOf(
            DanmakuFetchResult.noMatch(DanmakuProviderId.Animeko, DanmakuServiceId.Animeko),
            DanmakuFetchResult.noMatch(DanmakuProviderId.Dandanplay, DanmakuServiceId.Dandanplay),
        )
    }

    private fun danmakuInfo(id: String, serviceId: DanmakuServiceId): DanmakuInfo {
        return DanmakuInfo(
            id = id,
            serviceId = serviceId,
            senderId = "sender",
            content = DanmakuContent(
                playTimeMillis = 0,
                color = 0,
                text = id,
                location = DanmakuLocation.NORMAL,
            ),
        )
    }

    private companion object {
        private const val SUBJECT_ID = 101
        private const val EPISODE_ID = 202
        private const val OTHER_EPISODE_ID = 203
    }
}
