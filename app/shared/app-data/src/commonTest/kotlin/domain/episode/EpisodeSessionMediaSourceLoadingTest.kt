/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.episode

import app.cash.turbine.test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.him188.ani.app.data.repository.RepositoryNetworkException
import me.him188.ani.app.domain.media.fetch.MediaFetcherConfig
import me.him188.ani.app.domain.media.fetch.MediaSourceMediaFetcher
import me.him188.ani.app.domain.mediasource.instance.createTestMediaSourceInstance
import me.him188.ani.datasources.api.EpisodeSort
import me.him188.ani.datasources.api.paging.SizedSource
import me.him188.ani.datasources.api.paging.emptySizedSource
import me.him188.ani.datasources.api.source.ConnectionStatus
import me.him188.ani.datasources.api.source.MediaFetchRequest
import me.him188.ani.datasources.api.source.MediaMatch
import me.him188.ani.datasources.api.source.MediaSource
import me.him188.ani.datasources.api.source.MediaSourceInfo
import me.him188.ani.datasources.api.source.MediaSourceKind
import me.him188.ani.utils.platform.annotations.TestOnly
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(TestOnly::class)
class EpisodeSessionMediaSourceLoadingTest {
    @Test
    fun `mediaSourceLoadingFlow stays true while info loads and until all sources complete and returns to true on restart`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val suite = EpisodePlayerTestSuite(this)
            val infoDeferred = CompletableDeferred<SubjectEpisodeInfoBundle>()
            var fetchGate = CompletableDeferred<Unit>()

            val source = object : MediaSource {
                override val mediaSourceId: String = "test-web"
                override val kind: MediaSourceKind = MediaSourceKind.WEB
                override val info: MediaSourceInfo = MediaSourceInfo(displayName = "Test Web")
                override suspend fun checkConnection(): ConnectionStatus = ConnectionStatus.SUCCESS
                override suspend fun fetch(query: MediaFetchRequest): SizedSource<MediaMatch> {
                    fetchGate.await()
                    return emptySizedSource()
                }
                override fun close() {}
            }
            val fetcher = MediaSourceMediaFetcher(
                configProvider = { MediaFetcherConfig.Default },
                mediaSources = listOf(createTestMediaSourceInstance(source, isEnabled = true)),
                flowContext = dispatcher,
            )
            val fetchSession = fetcher.newSession(
                request = MediaFetchRequest(
                    subjectId = "1",
                    episodeId = "2",
                    subjectNameCN = "Test",
                    subjectNames = listOf("Test"),
                    episodeSort = EpisodeSort("1"),
                    episodeName = "Ep 1",
                ),
                flowContext = dispatcher,
            )

            suite.registerComponent<GetSubjectEpisodeInfoBundleFlowUseCase> {
                GetSubjectEpisodeInfoBundleFlowUseCase { idsFlow ->
                    idsFlow.map { infoDeferred.await() }
                }
            }
            suite.registerComponent<CreateMediaFetchSelectBundleFlowUseCase> {
                CreateMediaFetchSelectBundleFlowUseCase { infoBundleFlow ->
                    infoBundleFlow.map { bundle ->
                        if (bundle == null) null
                        else MediaFetchSelectBundle(
                            fetchSession,
                            suite.mediaSelectorTestBuilder.createMediaSelector(fetchSession),
                        )
                    }
                }
            }

            val session = EpisodeSession(
                subjectId = 1,
                episodeId = 2,
                koin = suite.koin,
                parentCoroutineContext = backgroundScope.coroutineContext,
            )

            session.mediaSourceLoadingFlow.distinctUntilChanged().test {
                // 剧集信息尚未返回时保持 loading = true, 避免页面刚打开就闪现手动选源提示
                assertTrue(awaitItem())

                // 剧集信息到达、查询会话创建但尚未开始收集 cumulativeResults 时, 源仍处于 Idle, 保持 loading = true
                infoDeferred.complete(createTestSubjectEpisodeInfoBundle(subjectId = 1, episodeId = 2))
                runCurrent()
                expectNoEvents()

                val collectJob = backgroundScope.launch(dispatcher) {
                    fetchSession.cumulativeResults.collect { }
                }
                runCurrent()
                expectNoEvents()

                // 全部源完成后变为 false
                fetchGate.complete(Unit)
                assertFalse(awaitItem())

                // 用户刷新或限流源自动重试后重新变为 true
                fetchGate = CompletableDeferred()
                fetchSession.restartAll()
                assertTrue(awaitItem())

                // 重试完成后再次变为 false
                fetchGate.complete(Unit)
                assertFalse(awaitItem())

                collectJob.cancel()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `mediaSourceLoadingFlow emits false when episode info fails to load`() = runTest {
        val (scope, backgroundException) = createExceptionCapturingSupervisorScope()
        val suite = EpisodePlayerTestSuite(this, scope)
        val infoGate = CompletableDeferred<Unit>()
        suite.registerComponent<GetSubjectEpisodeInfoBundleFlowUseCase> {
            GetSubjectEpisodeInfoBundleFlowUseCase { idsFlow ->
                flow {
                    idsFlow.collect {
                        infoGate.await()
                        throw RepositoryNetworkException()
                    }
                }
            }
        }
        suite.registerComponent<CreateMediaFetchSelectBundleFlowUseCase> {
            CreateMediaFetchSelectBundleFlowUseCase { infoBundleFlow ->
                infoBundleFlow.map { null }
            }
        }

        val session = EpisodeSession(
            subjectId = 1,
            episodeId = 2,
            koin = suite.koin,
            parentCoroutineContext = scope.coroutineContext,
        )

        session.mediaSourceLoadingFlow.distinctUntilChanged().test {
            assertTrue(awaitItem())
            infoGate.complete(Unit)
            assertFalse(awaitItem())
            assertIs<RepositoryNetworkException>(backgroundException.await())
            cancelAndIgnoreRemainingEvents()
        }
    }
}
