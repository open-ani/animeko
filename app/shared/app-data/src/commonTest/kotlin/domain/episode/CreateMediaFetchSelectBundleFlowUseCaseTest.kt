/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.episode

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.him188.ani.app.data.models.episode.EpisodeCollectionInfo
import me.him188.ani.app.data.models.preference.MediaPreference
import me.him188.ani.app.data.models.subject.SubjectSeriesInfo
import me.him188.ani.app.data.models.subject.TestSubjectCollections
import me.him188.ani.app.data.persistent.createTestPreferencesDataStore
import me.him188.ani.app.data.persistent.database.dao.createMemoryPreferredWebMediaSourceDao
import me.him188.ani.app.data.repository.media.EpisodePreferencesRepository
import me.him188.ani.app.data.repository.media.EpisodePreferencesRepositoryImpl
import me.him188.ani.app.data.repository.user.SettingsRepository
import me.him188.ani.app.domain.media.TestMediaList
import me.him188.ani.app.domain.media.fetch.MediaFetchSession
import me.him188.ani.app.domain.media.fetch.MediaFetcher
import me.him188.ani.app.domain.media.fetch.MediaFetcherConfig
import me.him188.ani.app.domain.media.fetch.MediaSourceManager
import me.him188.ani.app.domain.media.fetch.MediaSourceMediaFetcher
import me.him188.ani.datasources.api.EpisodeSort
import me.him188.ani.datasources.api.Media
import me.him188.ani.datasources.api.source.MediaFetchRequest
import me.him188.ani.datasources.api.source.SubjectSourceNames
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame

/**
 * [CreateMediaFetchSelectBundleFlowUseCaseImpl] 在条目信息变化时何时重建查询会话与选择器.
 */
class CreateMediaFetchSelectBundleFlowUseCaseTest {
    @Test
    fun `info change after a media is selected keeps the bundle and does not query again`() = runBundleTest {
        val bundle = assertNotNull(bundles.last())
        bundle.mediaSelector.select(media)

        info.value = infoWithNewEpisode
        testScope.runCurrent()

        assertSame(bundle, bundles.last())
        assertSame(media, bundle.mediaSelector.selected.value)
        assertEquals(1, fetcher.sessions.size)
    }

    @Test
    fun `info reload after a media is selected keeps the bundle and does not query again`() = runBundleTest {
        val bundle = assertNotNull(bundles.last())
        bundle.mediaSelector.select(media)

        info.value = null
        testScope.runCurrent()
        info.value = infoWithNewEpisode
        testScope.runCurrent()

        assertSame(bundle, bundles.last())
        assertEquals(1, fetcher.sessions.size)
    }

    @Test
    fun `info change before any media is selected rebuilds the bundle with a new query`() = runBundleTest {
        val first = assertNotNull(bundles.last())

        info.value = infoWithNewEpisode
        testScope.runCurrent()

        val second = assertNotNull(bundles.last())
        assertNotSame(first, second)
        assertEquals(2, fetcher.sessions.size)
        assertSame(fetcher.sessions[1], second.mediaFetchSession)
    }

    @Test
    fun `source names change before any media is selected rebuilds the bundle with a new query`() = runBundleTest {
        val first = assertNotNull(bundles.last())

        info.value = infoWithSourceNames
        testScope.runCurrent()

        val second = assertNotNull(bundles.last())
        assertNotSame(first, second)
        assertEquals(2, fetcher.sessions.size)
        assertSame(fetcher.sessions[1], second.mediaFetchSession)
        assertEquals(sourceNames, second.mediaFetchSession.request.first().sourceNames)
    }

    @Test
    fun `info reload before any media is selected rebuilds the selector on the same query`() = runBundleTest {
        val first = assertNotNull(bundles.last())

        info.value = null
        testScope.runCurrent()
        assertNull(bundles.last())

        info.value = initialInfo
        testScope.runCurrent()

        val second = assertNotNull(bundles.last())
        assertNotSame(first.mediaSelector, second.mediaSelector)
        assertSame(first.mediaFetchSession, second.mediaFetchSession)
        assertEquals(1, fetcher.sessions.size)
    }

    @Test
    fun `info change after the selection is cleared rebuilds the bundle`() = runBundleTest {
        val first = assertNotNull(bundles.last())
        first.mediaSelector.select(media)
        first.mediaSelector.unselect()

        info.value = infoWithNewEpisode
        testScope.runCurrent()

        assertNotSame(first, bundles.last())
        assertEquals(2, fetcher.sessions.size)
    }

    private class BundleTestContext(
        val testScope: TestScope,
        val info: MutableStateFlow<SubjectEpisodeInfoBundle?>,
        val initialInfo: SubjectEpisodeInfoBundle,
        /** 与 [initialInfo] 是同一集, 条目多了一集: 查询请求随之变化. */
        val infoWithNewEpisode: SubjectEpisodeInfoBundle,
        /** 与 [initialInfo] 相同, 多了服务端下发的 [sourceNames]: 查询请求随之变化. */
        val infoWithSourceNames: SubjectEpisodeInfoBundle,
        val sourceNames: SubjectSourceNames,
        /** 用例发出的全部 bundle, 按发出顺序. */
        val bundles: List<MediaFetchSelectBundle?>,
        val fetcher: RecordingMediaFetcher,
        val media: Media,
    )

    /**
     * 以 [BundleTestContext.initialInfo] 启动用例并收集它发出的 bundle, 进入 [block] 时首个 bundle 已经发出.
     */
    private fun runBundleTest(block: suspend BundleTestContext.() -> Unit) = runTest {
        val dispatcher = coroutineContext[ContinuationInterceptor] as CoroutineContext
        val fetcher = RecordingMediaFetcher(
            MediaSourceMediaFetcher(
                configProvider = { MediaFetcherConfig.Default },
                mediaSources = emptyList(),
                flowContext = dispatcher,
            ),
        )

        startKoin {
            modules(
                module {
                    single<MediaSourceManager> { BundleTestMediaSourceManager(emptyList(), fetcher) }
                    single<EpisodePreferencesRepository> {
                        EpisodePreferencesRepositoryImpl(
                            store = createTestPreferencesDataStore(),
                            preferredWebMediaSourceDao = createMemoryPreferredWebMediaSourceDao(),
                            defaultMediaPreference = MutableStateFlow(MediaPreference.Empty),
                        )
                    }
                    single<SettingsRepository> { BundleTestSettingsRepository() }
                },
            )
        }
        try {
            val useCase = CreateMediaFetchSelectBundleFlowUseCaseImpl(flowContext = dispatcher)
            val collection = TestSubjectCollections[0]
            val initialInfo = createInfoBundle(collection.episodes)
            val newEpisode = collection.episodes.last().run {
                copy(episodeInfo = episodeInfo.copy(episodeId = 99999, sort = EpisodeSort(99), ep = EpisodeSort(99)))
            }
            val sourceNames = SubjectSourceNames(
                searchKeywords = listOf("站点上的名字"),
                names = listOf(SubjectSourceNames.SourceName("站点上的名字")),
            )
            val info = MutableStateFlow<SubjectEpisodeInfoBundle?>(initialInfo)
            val bundles = mutableListOf<MediaFetchSelectBundle?>()
            backgroundScope.launch { useCase(info).collect { bundles += it } }
            runCurrent()

            BundleTestContext(
                testScope = this,
                info = info,
                initialInfo = initialInfo,
                infoWithNewEpisode = createInfoBundle(collection.episodes + newEpisode),
                infoWithSourceNames = createInfoBundle(collection.episodes, sourceNames),
                sourceNames = sourceNames,
                bundles = bundles,
                fetcher = fetcher,
                media = TestMediaList[0],
            ).block()
        } finally {
            stopKoin()
        }
    }

    private fun createInfoBundle(
        episodes: List<EpisodeCollectionInfo>,
        sourceNames: SubjectSourceNames? = null,
    ): SubjectEpisodeInfoBundle {
        val base = TestSubjectCollections[0]
        val collection = base.copy(
            subjectInfo = base.subjectInfo.copy(sourceNames = sourceNames),
            episodes = episodes,
        )
        val episode = collection.episodes[0]
        return SubjectEpisodeInfoBundle(
            collection.subjectInfo.subjectId,
            episode.episodeInfo.episodeId,
            collection,
            episode,
            seriesInfo = SubjectSeriesInfo.Fallback,
            subjectCompleted = false,
        )
    }

    /**
     * 记录创建过的查询会话: 每创建一个会话, 数据源就全部查询一次.
     */
    private class RecordingMediaFetcher(private val delegate: MediaFetcher) : MediaFetcher {
        val sessions = mutableListOf<MediaFetchSession>()

        override fun newSession(
            requestLazy: Flow<MediaFetchRequest>,
            flowContext: CoroutineContext,
        ): MediaFetchSession = delegate.newSession(requestLazy, flowContext).also { sessions += it }
    }
}
