/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.danmaku

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.plugin
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import me.him188.ani.app.data.models.danmaku.DanmakuFilterConfig
import me.him188.ani.app.data.models.danmaku.DanmakuQualityFilter
import me.him188.ani.app.data.models.danmaku.DanmakuTextConversionOverrides
import me.him188.ani.app.data.models.preference.AnalyticsSettings
import me.him188.ani.app.data.models.preference.AnitorrentConfig
import me.him188.ani.app.data.models.preference.DanmakuCacheStrategy
import me.him188.ani.app.data.models.preference.DanmakuSettings
import me.him188.ani.app.data.models.preference.DebugSettings
import me.him188.ani.app.data.models.preference.MediaCacheSettings
import me.him188.ani.app.data.models.preference.MediaPreference
import me.him188.ani.app.data.models.preference.MediaSelectorSettings
import me.him188.ani.app.data.models.preference.NotificationSettings
import me.him188.ani.app.data.models.preference.OneshotActionConfig
import me.him188.ani.app.data.models.preference.PikPakConfig
import me.him188.ani.app.data.models.preference.PlayerKernelConfig
import me.him188.ani.app.data.models.preference.ProfileSettings
import me.him188.ani.app.data.models.preference.ProxySettings
import me.him188.ani.app.data.models.preference.ThemeSettings
import me.him188.ani.app.data.models.preference.TorrentPeerConfig
import me.him188.ani.app.data.models.preference.UISettings
import me.him188.ani.app.data.models.preference.UpdateSettings
import me.him188.ani.app.data.models.preference.VideoResolverSettings
import me.him188.ani.app.data.models.preference.VideoScaffoldConfig
import me.him188.ani.app.data.models.preference.WatchTogetherSettings
import me.him188.ani.app.data.models.subject.SubjectSeriesInfo
import me.him188.ani.app.data.models.subject.TestSubjectCollections
import me.him188.ani.app.data.persistent.database.dao.DanmakuDao
import me.him188.ani.app.data.persistent.database.dao.DanmakuEntity
import me.him188.ani.app.data.persistent.database.dao.FilteredDanmakuItemEntity
import me.him188.ani.app.data.persistent.database.dao.FilteredDanmakuPool
import me.him188.ani.app.data.persistent.database.dao.FilteredDanmakuPoolEntity
import me.him188.ani.app.data.repository.user.Settings
import me.him188.ani.app.data.repository.user.SettingsRepository
import me.him188.ani.app.domain.episode.EpisodeDanmakuLoader
import me.him188.ani.app.domain.episode.GetSubjectEpisodeInfoBundleFlowUseCase
import me.him188.ani.app.domain.episode.SubjectEpisodeInfoBundle
import me.him188.ani.app.domain.foundation.DefaultHttpClientProvider
import me.him188.ani.app.domain.foundation.HttpClientProvider
import me.him188.ani.app.domain.foundation.ScopedHttpClientFeatureHandler
import me.him188.ani.app.domain.foundation.ScopedHttpClientUserAgent
import me.him188.ani.app.domain.foundation.UserAgentFeature
import me.him188.ani.app.domain.media.cache.GetMediaCacheUseCase
import me.him188.ani.app.domain.media.cache.MediaCache
import me.him188.ani.app.domain.media.cache.MediaCacheState
import me.him188.ani.app.domain.player.extension.loadMedia
import me.him188.ani.app.domain.settings.NoProxyProvider
import me.him188.ani.client.apis.DanmakuAniApi
import me.him188.ani.danmaku.api.DanmakuContent
import me.him188.ani.danmaku.api.DanmakuEvent
import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.DanmakuLocation
import me.him188.ani.danmaku.api.DanmakuServiceId
import me.him188.ani.danmaku.api.provider.DanmakuFetchRequest
import me.him188.ani.danmaku.api.provider.DanmakuFetchResult
import me.him188.ani.danmaku.api.provider.DanmakuMatchInfo
import me.him188.ani.danmaku.api.provider.DanmakuMatchMethod
import me.him188.ani.danmaku.api.provider.DanmakuProviderId
import me.him188.ani.danmaku.ui.DanmakuConfig
import me.him188.ani.danmaku.ui.DanmakuTextConversion
import me.him188.ani.datasources.api.CachedMedia
import me.him188.ani.datasources.api.EpisodeSort
import me.him188.ani.datasources.api.PackedDate
import me.him188.ani.datasources.api.topic.UnifiedCollectionType
import me.him188.ani.utils.ktor.ApiInvoker
import me.him188.ani.utils.ktor.asScopedHttpClient
import org.openani.mediamp.test.TestMediampPlayer
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class DanmakuCacheTest {
    @Test
    fun `first successful display already includes the arriving sources`() = runTest {
        val dao = TestDanmakuDao().apply {
            entries = List(3000) {
                DanmakuEntity(
                    "$it", SUBJECT_ID, EPISODE_ID, DanmakuServiceId.Animeko, DanmakuServiceId.Animeko, "user",
                    DanmakuContent(100, 0, "cached $it", DanmakuLocation.NORMAL),
                )
            }
        }
        val repository = createRepository(
            DanmakuCacheStrategy.CACHE_ON_MEDIA_CACHE, true, UnifiedCollectionType.WISH, dao,
            api = object : ApiInvoker<DanmakuAniApi> {
                override suspend fun <R> invoke(action: suspend DanmakuAniApi.() -> R): R = awaitCancellation()
            },
            serverPoolEnabled = { true },
        )
        val player = TestMediampPlayer(StandardTestDispatcher(testScheduler))
        try {
            val loader = EpisodeDanmakuLoader(
                player, flowOf(null), flowOf(createBundle(UnifiedCollectionType.WISH, SUBJECT_ID, EPISODE_ID)),
                repository, { flowOf(emptyList()) }, backgroundScope,
            )
            val first = loader.displayFlow.first { !it.isLoading }
            assertEquals(DanmakuLoadingState.Success, first.loadingState)
            assertEquals(DanmakuServiceId.Animeko, first.sources.single().serviceId)
            assertEquals(3000, first.timeline.items.size)
        } finally {
            player.close()
        }
    }

    @Test
    fun `DON_NOT_CACHE never saves`() = runTest {
        val dao = TestDanmakuDao()
        val repository = createRepository(
            strategy = DanmakuCacheStrategy.DON_NOT_CACHE,
            hasMediaCache = true,
            collectionType = UnifiedCollectionType.DOING,
            danmakuDao = dao,
        )

        repository.cacheDanmakuIfNeeded(SUBJECT_ID, EPISODE_ID, createFetchResults()).join()

        assertEquals(0, dao.upsertCalls.size)
    }

    @Test
    fun `CACHE_ON_MEDIA_CACHE requires cache`() = runTest {
        val dao = TestDanmakuDao()
        val repository = createRepository(
            strategy = DanmakuCacheStrategy.CACHE_ON_MEDIA_CACHE,
            hasMediaCache = false,
            collectionType = UnifiedCollectionType.DOING,
            danmakuDao = dao,
        )

        repository.cacheDanmakuIfNeeded(SUBJECT_ID, EPISODE_ID, createFetchResults()).join()

        assertEquals(0, dao.upsertCalls.size)
    }

    @Test
    fun `CACHE_ON_MEDIA_CACHE saves when cache exists`() = runTest {
        val dao = TestDanmakuDao()
        val repository = createRepository(
            strategy = DanmakuCacheStrategy.CACHE_ON_MEDIA_CACHE,
            hasMediaCache = true,
            collectionType = UnifiedCollectionType.WISH,
            danmakuDao = dao,
        )

        repository.cacheDanmakuIfNeeded(SUBJECT_ID, EPISODE_ID, createFetchResults()).join()

        assertEquals(0, dao.upsertCalls.single().single().quality)
    }

    @Test
    fun `CACHE_ON_COLLECTION_DOING_MEDIA_PLAY saves when doing`() = runTest {
        val dao = TestDanmakuDao()
        val repository = createRepository(
            strategy = DanmakuCacheStrategy.CACHE_ON_COLLECTION_DOING_MEDIA_PLAY,
            hasMediaCache = false,
            collectionType = UnifiedCollectionType.DOING,
            danmakuDao = dao,
        )

        repository.cacheDanmakuIfNeeded(SUBJECT_ID, EPISODE_ID, createFetchResults()).join()

        assertEquals(1, dao.upsertCalls.single().size)
    }

    @Test
    fun `CACHE_ON_COLLECTION_DOING_MEDIA_PLAY saves when cache exists`() = runTest {
        val dao = TestDanmakuDao()
        val repository = createRepository(
            strategy = DanmakuCacheStrategy.CACHE_ON_COLLECTION_DOING_MEDIA_PLAY,
            hasMediaCache = true,
            collectionType = UnifiedCollectionType.WISH,
            danmakuDao = dao,
        )

        repository.cacheDanmakuIfNeeded(SUBJECT_ID, EPISODE_ID, createFetchResults()).join()

        assertEquals(1, dao.upsertCalls.single().size)
    }

    @Test
    fun `CACHE_ON_COLLECTION_DOING_MEDIA_PLAY skips when not doing and no cache`() = runTest {
        val dao = TestDanmakuDao()
        val repository = createRepository(
            strategy = DanmakuCacheStrategy.CACHE_ON_COLLECTION_DOING_MEDIA_PLAY,
            hasMediaCache = false,
            collectionType = UnifiedCollectionType.WISH,
            danmakuDao = dao,
        )

        repository.cacheDanmakuIfNeeded(SUBJECT_ID, EPISODE_ID, createFetchResults()).join()

        assertEquals(0, dao.upsertCalls.size)
    }

    @Test
    fun `cached filtered sources can open manual matching while the pool is offline`() = runTest {
        val dao = TestDanmakuDao().apply {
            automaticPool = FilteredDanmakuPool(
                FilteredDanmakuPoolEntity(SUBJECT_ID, EPISODE_ID, 42, isAutomatic = true, snapshotId = 1),
                emptyList(),
            )
        }
        val repository = createRepository(
            DanmakuCacheStrategy.CACHE_ON_MEDIA_CACHE, true, UnifiedCollectionType.WISH, dao,
            serverPoolEnabled = { true },
        )
        val player = TestMediampPlayer(StandardTestDispatcher(testScheduler))
        try {
            val loader = EpisodeDanmakuLoader(
                player, flowOf(null), flowOf(createBundle(UnifiedCollectionType.WISH, SUBJECT_ID, EPISODE_ID)),
                repository, { flowOf(emptyList()) }, backgroundScope,
            )
            val sources = loader.fetchResults.first { results ->
                results.any { it.serviceId == DanmakuServiceId.Dandanplay } &&
                        results.any { it.serviceId == DanmakuServiceId.Animeko }
            }
            val cached = sources.single { it.serviceId == DanmakuServiceId.Dandanplay }
            assertEquals(0, cached.matchInfo.count)
            assertEquals(DanmakuProviderId.Dandanplay, loader.getInteractiveDanmakuFetcherOrNull(cached.providerId)?.providerId)
            assertNull(loader.getInteractiveDanmakuFetcherOrNull(sources.single { it.serviceId == DanmakuServiceId.Animeko }.providerId))
        } finally {
            player.close()
        }
    }

    @Test
    fun `quality identity survives subscription restarts and ignores source settings`() = runTest {
        val player = TestMediampPlayer(StandardTestDispatcher(testScheduler))
        val quality = MutableStateFlow(DanmakuQualityFilter.STANDARD)
        val conversion = MutableStateFlow(DanmakuTextConversionSettings.Default)
        val repository = createRepository(
            DanmakuCacheStrategy.DON_NOT_CACHE, false, UnifiedCollectionType.WISH, TestDanmakuDao(),
        )
        try {
            val loader = EpisodeDanmakuLoader(
                player, flowOf(null), flowOf(null), repository, { flowOf(emptyList()) }, backgroundScope,
                sharingStarted = SharingStarted.WhileSubscribed(5_000),
                qualityFilter = quality, danmakuTextConversion = conversion,
            )
            val standard = loader.displayFlow.first()
            advanceTimeBy(10_001)
            quality.value = DanmakuQualityFilter.HIGH_ONLY
            val updated = loader.displayFlow.first { it.qualityFilter == DanmakuQualityFilter.HIGH_ONLY }
            assertNotEquals(standard.timeline.displayRevision, updated.timeline.displayRevision)
            loader.setEnabled(DanmakuServiceId.Animeko, false)
            loader.setShiftMillis(DanmakuServiceId.Dandanplay, 500)
            conversion.value = DanmakuTextConversionSettings(DanmakuTextConversion.TAIWAN)
            val converted = loader.displayFlow.first { it.textConversion == conversion.value }
            assertEquals(updated.timeline.displayRevision, converted.timeline.displayRevision)
        } finally {
            player.close()
        }
    }

    @Test
    fun `source toggles and timing changes keep incremental repopulation`() = runTest {
        withReadyPools(
            ani = listOf("one" to 1), dandanplay = listOf("two" to 2),
        ) { loader, _ ->
            val frames = loader.danmakuEventFlow.filterIsInstance<DanmakuEvent.Repopulate>().produceIn(this)
            frames.receiveAsFlow().first { it.list.size == 2 }
            loader.setShiftMillis(DanmakuServiceId.Animeko, 500)
            val shifted = frames.receiveAsFlow().first { frame -> frame.list.any { it.playTimeMillis == 600L } }
            assertFalse(shifted.replaceExisting)
            loader.setEnabled(DanmakuServiceId.Dandanplay, false)
            val single = frames.receiveAsFlow().first { it.list.size == 1 }
            assertEquals("one", single.list.single().text)
            assertFalse(single.replaceExisting)
        }
    }

    @Test
    fun `paused player alone replaces the current window on every quality change without refetching`() = runTest {
        withReadyPools(
            ani = listOf("zero" to 0, "one" to 1),
            dandanplay = listOf("unrated" to null, "two" to 2),
        ) { loader, quality ->
            val frames = loader.danmakuEventFlow.filterIsInstance<DanmakuEvent.Repopulate>().produceIn(this)
            val initial = frames.receiveAsFlow().first { it.list.size == 3 }
            assertEquals(listOf("one", "two", "unrated"), initial.list.map { it.text }.sorted())

            quality.value = DanmakuQualityFilter.HIGH_ONLY
            val high = frames.receive()
            assertTrue(high.replaceExisting)
            assertEquals(initial.playTimeMillis, high.playTimeMillis)
            assertEquals(listOf("two"), high.list.map { it.text })

            quality.value = DanmakuQualityFilter.ALL
            val all = frames.receive()
            assertTrue(all.replaceExisting)
            assertEquals(initial.playTimeMillis, all.playTimeMillis)
            assertEquals(listOf("one", "two", "unrated", "zero"), all.list.map { it.text }.sorted())
        }
    }

    @Test
    fun `player and list recover filtered pools using valid text from enabled sources only`() = runTest {
        withReadyPools(
            ani = listOf(" zero " to 0, "   " to 1),
            dandanplay = listOf("unrated" to null, "hidden" to null),
            regex = listOf("hidden"),
        ) { loader, quality ->
            val frames = loader.danmakuEventFlow.filterIsInstance<DanmakuEvent.Repopulate>().produceIn(this)
            val snapshots = loader.displayFlow.produceIn(this)
            val initial = snapshots.receiveAsFlow().first { it.sources.size == 2 }
            assertNull(initial.recoveryFilter)
            assertEquals(listOf("unrated", "hidden"), loader.allDanmakuFlow.first().map { it.text })
            val playing = frames.receiveAsFlow().first { it.list.isNotEmpty() }
            assertEquals("unrated", playing.list.single().text)

            quality.value = DanmakuQualityFilter.HIGH_ONLY
            val empty = snapshots.receive()
            assertEquals(DanmakuQualityFilter.HIGH_ONLY, empty.qualityFilter)
            assertEquals(DanmakuQualityFilter.STANDARD, empty.recoveryFilter)
            assertEquals(emptyList(), empty.timeline.items)
            assertEquals(initial.sources, empty.sources)
            assertEquals(listOf(2, 2), empty.sources.map { it.matchInfo.count })
            assertEquals(emptyList(), frames.receiveAsFlow().first { it.replaceExisting }.list)

            loader.setEnabled(DanmakuServiceId.Dandanplay, false)
            val onlyZero = snapshots.receive()
            assertEquals(DanmakuQualityFilter.ALL, onlyZero.recoveryFilter)
            loader.setEnabled(DanmakuServiceId.Animeko, false)
            assertNull(snapshots.receive().recoveryFilter)
            loader.setEnabled(DanmakuServiceId.Animeko, true)
            assertEquals(DanmakuQualityFilter.ALL, snapshots.receive().recoveryFilter)

            loader.setShiftMillis(DanmakuServiceId.Animeko, 250)
            val shifted = snapshots.receive()
            quality.value = checkNotNull(shifted.recoveryFilter)
            val recovered = snapshots.receive()
            assertNull(recovered.recoveryFilter)
            val item = recovered.timeline.items.single()
            assertEquals("zero", item.text)
            assertEquals(350L, item.playTimeMillis)
            assertEquals(listOf(item), loader.allDanmakuFlow.first())
            assertEquals(listOf(item), frames.receiveAsFlow().first { it.list.isNotEmpty() }.list)
        }
    }

    @Test
    fun `empty READY pools stay matched and offer no quality recovery`() = runTest {
        withReadyPools(ani = emptyList(), dandanplay = emptyList()) { loader, quality ->
            val snapshots = loader.displayFlow.produceIn(this)
            val initial = snapshots.receiveAsFlow().first { it.sources.size == 2 }
            assertEquals(DanmakuLoadingState.Success, loader.danmakuLoadingStateFlow.value)
            assertNull(initial.recoveryFilter)
            val pool = initial.sources.single { it.serviceId == DanmakuServiceId.Dandanplay }
            assertEquals(0, pool.matchInfo.count)
            assertIs<DanmakuMatchMethod.ExactId>(pool.matchInfo.method)
            for (filter in listOf(DanmakuQualityFilter.HIGH_ONLY, DanmakuQualityFilter.ALL)) {
                quality.value = filter
                val snapshot = snapshots.receive()
                assertEquals(filter, snapshot.qualityFilter)
                assertEquals(initial.sources, snapshot.sources)
                assertEquals(emptyList(), snapshot.timeline.items)
                assertNull(snapshot.recoveryFilter)
            }
        }
    }

    private suspend fun TestScope.withReadyPools(
        ani: List<Pair<String, Int?>>,
        dandanplay: List<Pair<String, Int?>>,
        regex: List<String> = emptyList(),
        test: suspend CoroutineScope.(EpisodeDanmakuLoader, MutableStateFlow<DanmakuQualityFilter>) -> Unit,
    ) {
        val base = "/v2/danmaku/episodes/$EPISODE_ID"
        val engine = MockEngine { request ->
            val (origin, pool) = when (request.url.encodedPath) {
                "$base/ani" -> "ANIMEKO" to ani
                "$base/dandanplay" -> "DANDANPLAY" to dandanplay
                else -> error("Unexpected request ${request.url}")
            }
            val items = pool.mapIndexed { id, (text, score) ->
                """{"id":"$id","playTime":100,"color":0,"location":"NORMAL","text":"$text","origin":"$origin","senderId":"u","quality":$score}"""
            }.joinToString(",")
            respond(
                """{"status":"READY","dandanplayEpisodeId":42,"items":[$items]}""",
                headers = headersOf("Content-Type", "application/json"),
            )
        }
        val client = HttpClient(engine) { install(ContentNegotiation) { json() } }
        val player = TestMediampPlayer(StandardTestDispatcher(testScheduler))
        val direct = CompletableDeferred<Unit>()
        try {
            player.loadMedia(durationMs = 60_000, startPositionMillis = 1_000)
            val repository = createRepository(
                DanmakuCacheStrategy.DON_NOT_CACHE, false, UnifiedCollectionType.WISH, TestDanmakuDao(),
                api = ApiInvoker(client.asScopedHttpClient()) { DanmakuAniApi("https://test.invalid", it) },
                serverPoolEnabled = { true },
                httpClientProvider = rejectDirectRequests(direct),
            )
            withContext(Dispatchers.Default) {
                withTimeout(10.seconds) {
                    val quality = MutableStateFlow(DanmakuQualityFilter.STANDARD)
                    val loader = EpisodeDanmakuLoader(
                        player, flowOf(null), flowOf(createBundle(UnifiedCollectionType.WISH, SUBJECT_ID, EPISODE_ID)),
                        repository, { flowOf(regex) }, this, qualityFilter = quality,
                    )
                    try {
                        test(loader, quality)
                    } finally {
                        coroutineContext.cancelChildren()
                    }
                }
            }
            assertEquals(
                listOf("$base/ani", "$base/dandanplay"),
                engine.requestHistory.map { it.url.encodedPath }.sorted(),
            )
            assertFalse(direct.isCompleted, "Unexpected direct Dandanplay request")
        } finally {
            player.close()
            client.close()
            engine.close()
        }
    }

    private fun TestScope.rejectDirectRequests(direct: CompletableDeferred<Unit>): HttpClientProvider =
        DefaultHttpClientProvider(
            NoProxyProvider, backgroundScope,
            featureHandlers = listOf(object : ScopedHttpClientFeatureHandler<ScopedHttpClientUserAgent>(UserAgentFeature) {
                override fun applyToConfig(config: HttpClientConfig<*>, value: ScopedHttpClientUserAgent) {
                    direct.complete(Unit)
                    error("Unexpected direct Dandanplay request")
                }
            }),
        )

    @Test
    fun `legacy direct cache stays hidden while Ani cache and the filtered pool load`() = runTest {
        val content = DanmakuContent(0, 0xFFFFFF, "cached", DanmakuLocation.NORMAL)
        val dao = TestDanmakuDao().apply {
            entries = listOf(
                DanmakuEntity(
                    "ani", SUBJECT_ID, EPISODE_ID, DanmakuServiceId.Animeko, DanmakuServiceId.Animeko, "u", content,
                ),
                DanmakuEntity(
                    "old", SUBJECT_ID, EPISODE_ID, DanmakuServiceId.Dandanplay, DanmakuServiceId.Bilibili, "u", content,
                ),
            )
        }
        val aniDisplayed = CompletableDeferred<Unit>()
        val engine = MockEngine { request ->
            aniDisplayed.await()
            val pool = request.url.encodedPath.endsWith("/dandanplay")
            val body = if (pool) """{"status":"READY","items":[],"dandanplayEpisodeId":42}"""
            else """{"status":"READY","items":[]}"""
            respond(body, headers = headersOf("Content-Type", "application/json"))
        }
        val client = HttpClient(engine) { install(ContentNegotiation) { json() } }
        try {
            val repository = createRepository(
                DanmakuCacheStrategy.DON_NOT_CACHE, false, UnifiedCollectionType.WISH, dao,
                api = ApiInvoker(client.asScopedHttpClient()) { DanmakuAniApi("https://test.invalid", it) },
                serverPoolEnabled = { true },
            )
            val batches = withContext(Dispatchers.Default) {
                withTimeout(10.seconds) {
                    repository.fetchUpdates(request()).onEach { results ->
                        if (results.any { it.matchInfo.serviceId == DanmakuServiceId.Animeko }) aniDisplayed.complete(Unit)
                    }.toList()
                }
            }
            assertEquals(listOf("ani"), batches.flatten().flatMap { it.list }.map { it.id })
            assertEquals(listOf(42L), batches.flatten().mapNotNull { it.filteredDandanplayEpisodeId })
        } finally {
            client.close()
            engine.close()
        }
    }

    private fun request() = DanmakuFetchRequest(
        SUBJECT_ID, "subject", listOf("subject"), PackedDate.Invalid, EPISODE_ID, EpisodeSort(1), null, "episode",
        filename = null, fileHash = null, fileSize = null, videoDuration = Duration.ZERO,
    )

    @Test
    fun `manual direct comments leave the automatic cache intact`() = runTest {
        val dao = TestDanmakuDao()
        val repository = createRepository(
            DanmakuCacheStrategy.CACHE_ON_MEDIA_CACHE, true, UnifiedCollectionType.WISH, dao,
        )
        val service = DanmakuServiceId.Bilibili
        val content = DanmakuContent(0, 0xFFFFFF, "cached", DanmakuLocation.NORMAL)
        dao.entries = listOf(DanmakuEntity("auto", SUBJECT_ID, EPISODE_ID, service, service, "u", content))
        val selected = DanmakuFetchResult(
            DanmakuProviderId.Dandanplay,
            DanmakuMatchInfo(service, 1, DanmakuMatchMethod.Exact("subject", "selected")),
            listOf(DanmakuInfo("manual", service, "u", content.copy(text = "selected"))),
        )

        repository.cacheDanmakuIfNeeded(SUBJECT_ID, EPISODE_ID, listOf(selected), isAutomatic = false).join()

        assertEquals(listOf("auto"), dao.entries.map { it.id })
        assertEquals(0, dao.upsertCalls.size)
    }

    @Test
    fun `a failed corrected request cannot leave provisional comments in the cache`() = runTest {
        val dao = fetchWithLateMapping(42)
        assertEquals(listOf("ani"), dao.entries.map { it.content.text })
        assertEquals(listOf("ani"), dao.upsertCalls.flatten().map { it.content.text })
    }

    @Test
    fun `direct comments are cached when the server agrees or has no mapping`() = runTest {
        for (serverId in listOf(99L, null)) {
            launch {
                val dao = fetchWithLateMapping(serverId)
                assertEquals(listOf("99", "ani"), dao.entries.map { it.content.text }.sorted(), "serverId=$serverId")
            }
        }
    }

    @Test
    fun `corrected mapping retires a stale automatic pool even if direct fails`() = runTest {
        for (offline in listOf(false, true)) {
            val dao = fetchWithLateMapping(42, cachedId = 99, offline = offline)
            val replay = dao.getLocalResults(SUBJECT_ID, EPISODE_ID)
            assertNull(dao.getAutomaticPoolId(SUBJECT_ID, EPISODE_ID))
            val expected = if (offline) listOf("ani") else listOf("42", "ani")
            assertEquals(expected, replay.flatMap { it.list }.map { it.text }.sorted())
        }
    }

    private suspend fun TestScope.fetchWithLateMapping(
        serverId: Long?,
        cachedId: Long? = null,
        offline: Boolean = true,
    ): TestDanmakuDao {
        val dao = TestDanmakuDao()
        if (cachedId != null) {
            dao.automaticPool = FilteredDanmakuPool(
                FilteredDanmakuPoolEntity(SUBJECT_ID, EPISODE_ID, cachedId, isAutomatic = true, snapshotId = 1),
                emptyList(),
            )
        }
        val displayed = CompletableDeferred<Unit>()
        val engine = MockEngine { http ->
            val body = when (val path = http.url.encodedPath) {
                "/v2/danmaku/episodes/$EPISODE_ID/ani" -> {
                    val item = """{"id":"ani","playTime":10,"color":0,"location":"NORMAL","text":"ani","origin":"ANIMEKO","senderId":"u"}"""
                    """{"status":"READY","items":[$item]}"""
                }
                "/v2/danmaku/episodes/$EPISODE_ID/dandanplay" -> {
                    displayed.await()
                    """{"status":"UNAVAILABLE","items":[],"dandanplayEpisodeId":$serverId}"""
                }
                "/api/v2/bangumi/bgmtv/$SUBJECT_ID" ->
                    """{"bangumi":{"type":"tvseries","animeTitle":"subject","episodes":[{"episodeId":99,"episodeTitle":"episode","episodeNumber":"1","lastWatched":null,"airDate":null}]}}"""
                "/api/v2/comment/99" -> """{"count":1,"comments":[{"cid":1,"p":"1,1,16777215,123","m":"99"}]}"""
                "/api/v2/comment/42" -> {
                    if (offline) return@MockEngine respond("offline", HttpStatusCode.ServiceUnavailable)
                    """{"count":1,"comments":[{"cid":2,"p":"1,1,16777215,123","m":"42"}]}"""
                }
                else -> error("Unexpected request to $path")
            }
            respond(body, headers = headersOf("Content-Type", "application/json"))
        }
        val mock = HttpClient(engine) {
            expectSuccess = true
            install(ContentNegotiation) { json() }
        }
        val direct = DefaultHttpClientProvider(
            NoProxyProvider, backgroundScope,
            featureHandlers = listOf(object : ScopedHttpClientFeatureHandler<ScopedHttpClientUserAgent>(UserAgentFeature) {
                override fun applyToClient(client: HttpClient, value: ScopedHttpClientUserAgent) {
                    client.plugin(HttpSend).intercept { request -> mock.get(request.url.build()).call }
                }
            }),
        )
        try {
            val repository = createRepository(
                DanmakuCacheStrategy.CACHE_ON_MEDIA_CACHE, true, UnifiedCollectionType.WISH, dao,
                api = ApiInvoker(mock.asScopedHttpClient()) { DanmakuAniApi("https://test.invalid", it) },
                serverPoolEnabled = { true },
                httpClientProvider = direct,
            )
            val batches = withContext(Dispatchers.Default) {
                withTimeout(10.seconds) {
                    repository.fetchUpdates(request()).onEach { results ->
                        if (results.any { it.filteredDandanplayEpisodeId == 99L || it.list.any { item -> item.text == "99" } }) {
                            displayed.complete(Unit)
                        }
                    }.toList()
                }
            }
            val results = batches.flatten().filter { it.providerId == DanmakuProviderId.Dandanplay }
            if (cachedId == null) assertEquals("99", results.first().list.single().text)
            val requested = engine.requestHistory.map { it.url.encodedPath }.filter { it.startsWith("/api/v2/comment/") }
            if (serverId == 42L) {
                val provisional = if (cachedId == null) listOf("/api/v2/comment/99") else emptyList()
                val corrected = List(if (offline) 2 else 1) { "/api/v2/comment/42" }
                assertEquals(provisional + corrected, requested)
                if (offline) assertEquals(DanmakuMatchMethod.NoMatch, results.last().matchInfo.method)
            } else {
                assertEquals(listOf("/api/v2/comment/99"), requested)
            }
            return dao
        } finally {
            direct.forceReleaseAll()
            mock.close()
            engine.close()
        }
    }

    @Test
    fun `both v2 requests start before either completes and publish in response order`() = runTest {
        val request = request()
        val paths = listOf("ani", "dandanplay")
        for (order in listOf(paths, paths.reversed())) {
            val started = paths.associateWith { CompletableDeferred<Unit>() }
            val release = paths.associateWith { CompletableDeferred<Unit>() }
            val engine = MockEngine { http ->
                val source = paths.single { http.url.encodedPath == "/v2/danmaku/episodes/$EPISODE_ID/$it" }
                check(started.getValue(source).complete(Unit))
                release.getValue(source).await()
                val origin = if (source == "ani") "ANIMEKO" else "DANDANPLAY"
                val item = """{"id":"id","playTime":10,"color":0,"location":"NORMAL","text":"$source","origin":"$origin","senderId":"u"}"""
                respond(
                    """{"status":"READY","dandanplayEpisodeId":42,"items":[$item]}""",
                    headers = headersOf("Content-Type", "application/json"),
                )
            }
            val client = HttpClient(engine) { install(ContentNegotiation) { json() } }
            try {
                val direct = CompletableDeferred<Unit>()
                val repository = createRepository(
                    DanmakuCacheStrategy.DON_NOT_CACHE, false, UnifiedCollectionType.WISH, TestDanmakuDao(),
                    api = ApiInvoker(client.asScopedHttpClient()) { DanmakuAniApi("https://test.invalid", it) },
                    serverPoolEnabled = { true },
                    httpClientProvider = rejectDirectRequests(direct),
                )
                withContext(Dispatchers.Default) {
                    withTimeout(10.seconds) {
                        val batches = Channel<String>(Channel.UNLIMITED)
                        val collector = launch {
                            repository.fetchUpdates(request).collect { results ->
                                batches.send(results.flatMap { it.list }.single().text)
                            }
                        }
                        started.values.forEach { it.await() }
                        for (source in order) {
                            release.getValue(source).complete(Unit)
                            assertEquals(source, batches.receive())
                        }
                        collector.join()
                    }
                }
                assertFalse(direct.isCompleted, "Unexpected direct Dandanplay request")
            } finally {
                client.close()
                engine.close()
            }
        }
    }

    private fun TestScope.createRepository(
        strategy: DanmakuCacheStrategy,
        hasMediaCache: Boolean,
        collectionType: UnifiedCollectionType,
        danmakuDao: DanmakuDao,
        api: ApiInvoker<DanmakuAniApi> = UnusedApiInvoker,
        serverPoolEnabled: () -> Boolean = { false },
        httpClientProvider: HttpClientProvider = backgroundScope.run { TestHttpClientProvider() },
    ): DanmakuRepository {
        val settingsRepository = TestSettingsRepository(strategy)
        val mediaCacheUseCase = TestGetMediaCacheUseCase(hasMediaCache)
        val subjectInfoBundleUseCase = TestGetSubjectEpisodeInfoBundleFlowUseCase(collectionType)

        return DanmakuRepository(
            parentCoroutineContext = backgroundScope.coroutineContext,
            danmakuApi = api,
            danmakuDao = danmakuDao,
            httpClientProvider = httpClientProvider,
            serverPoolEnabled = serverPoolEnabled,
            getMediaCacheUseCase = mediaCacheUseCase,
            getSubjectEpisodeInfoBundleFlowUseCase = subjectInfoBundleUseCase,
            settingsRepository = settingsRepository,
        )
    }

    @Suppress("TestFunctionName")
    private fun TestScope.TestHttpClientProvider(): HttpClientProvider {
        return DefaultHttpClientProvider(NoProxyProvider, this).apply {
            backgroundScope.coroutineContext.job.invokeOnCompletion {
                launch(NonCancellable) {
                    forceReleaseAll()
                }
            }
        }
    }

    private fun createFetchResults(
        subjectId: Int = SUBJECT_ID,
        episodeId: Int = EPISODE_ID,
    ): List<DanmakuFetchResult> = listOf(
        DanmakuFetchResult(
            providerId = DanmakuProviderId.Animeko,
            matchInfo = DanmakuMatchInfo(
                serviceId = DanmakuServiceId.Animeko,
                count = 1,
                method = DanmakuMatchMethod.ExactId(subjectId, episodeId),
            ),
            list = listOf(
                DanmakuInfo(
                    id = "id-$subjectId-$episodeId",
                    serviceId = DanmakuServiceId.Animeko,
                    senderId = "sender",
                    quality = 0,
                    content = DanmakuContent(
                        playTimeMillis = 0,
                        color = 0,
                        text = "Hello",
                        location = DanmakuLocation.NORMAL,
                    ),
                ),
            ),
        ),
    )

    private class TestGetMediaCacheUseCase(
        private val hasCache: Boolean,
    ) : GetMediaCacheUseCase {
        override suspend fun invoke(subjectId: Int, episodeId: Int): List<MediaCache> {
            return if (hasCache) listOf(TestMediaCache) else emptyList()
        }
    }

    private class TestGetSubjectEpisodeInfoBundleFlowUseCase(
        private val collectionType: UnifiedCollectionType,
    ) : GetSubjectEpisodeInfoBundleFlowUseCase {
        override fun invoke(idsFlow: Flow<GetSubjectEpisodeInfoBundleFlowUseCase.SubjectIdAndEpisodeId>): Flow<SubjectEpisodeInfoBundle> {
            return idsFlow.map { (subjectId, episodeId) ->
                createBundle(collectionType, subjectId, episodeId)
            }
        }
    }

    private class TestSettingsRepository(
        initialStrategy: DanmakuCacheStrategy,
    ) : SettingsRepository {
        private val mediaCacheState = MutableStateFlow(MediaCacheSettings(danmakuCacheStrategy = initialStrategy))

        override val mediaCacheSettings: Settings<MediaCacheSettings> = object : Settings<MediaCacheSettings> {
            override val flow: Flow<MediaCacheSettings> = mediaCacheState
            override suspend fun set(value: MediaCacheSettings) {
                mediaCacheState.value = value
            }
        }

        override val danmakuEnabled: Settings<Boolean> by lazy { error("no implemented") }
        override val danmakuConfig: Settings<DanmakuConfig> by lazy { error("no implemented") }
        override val danmakuFilterConfig: Settings<DanmakuFilterConfig> by lazy { error("no implemented") }
        override val danmakuTextConversionOverrides: Settings<DanmakuTextConversionOverrides> by lazy { error("no implemented") }
        override val mediaSelectorSettings: Settings<MediaSelectorSettings> by lazy { error("no implemented") }
        override val defaultMediaPreference: Settings<MediaPreference> by lazy { error("no implemented") }
        override val profileSettings: Settings<ProfileSettings> by lazy { error("no implemented") }
        override val proxySettings: Settings<ProxySettings> by lazy { error("no implemented") }
        override val danmakuSettings: Settings<DanmakuSettings> by lazy { error("no implemented") }
        override val uiSettings: Settings<UISettings> by lazy { error("no implemented") }
        override val themeSettings: Settings<ThemeSettings> by lazy { error("no implemented") }
        override val updateSettings: Settings<UpdateSettings> by lazy { error("no implemented") }
        override val videoScaffoldConfig: Settings<VideoScaffoldConfig> by lazy { error("no implemented") }
        override val playerKernelConfig: Settings<PlayerKernelConfig> by lazy { error("no implemented") }
        override val videoResolverSettings: Settings<VideoResolverSettings> by lazy { error("no implemented") }
        override val anitorrentConfig: Settings<AnitorrentConfig> by lazy { error("no implemented") }
        override val pikpakConfig: Settings<PikPakConfig> by lazy { error("no implemented") }
        override val torrentPeerConfig: Settings<TorrentPeerConfig> by lazy { error("no implemented") }
        override val oneshotActionConfig: Settings<OneshotActionConfig> by lazy { error("no implemented") }
        override val analyticsSettings: Settings<AnalyticsSettings> by lazy { error("no implemented") }
        override val debugSettings: Settings<DebugSettings> by lazy { error("no implemented") }
        override val watchTogetherSettings: Settings<WatchTogetherSettings> by lazy { error("no implemented") }
        override val notificationSettings: Settings<NotificationSettings> by lazy { error("no implemented") }
    }

    @Test
    fun `successful empty source removes old items but preserves unavailable sources`() = runTest {
        val dao = TestDanmakuDao()
        val content = DanmakuContent(0, 0xFFFFFF, "cached", DanmakuLocation.NORMAL)
        dao.entries = listOf(
            DanmakuEntity(
                "ani",
                SUBJECT_ID,
                EPISODE_ID,
                DanmakuServiceId.Animeko,
                DanmakuServiceId.Animeko,
                "user",
                content,
            ),
            DanmakuEntity(
                "ddp",
                SUBJECT_ID,
                EPISODE_ID,
                DanmakuServiceId.Dandanplay,
                DanmakuServiceId.Baha,
                "user",
                content,
            ),
        )
        dao.replaceSources(SUBJECT_ID, EPISODE_ID, setOf(DanmakuServiceId.Animeko), emptyList())
        assertEquals(listOf("ddp"), dao.entries.map { it.id })
        dao.replaceSources(SUBJECT_ID, EPISODE_ID, setOf(DanmakuServiceId.Baha), emptyList())
        assertEquals(emptyList(), dao.entries)
    }

    private class TestDanmakuDao : DanmakuDao {
        var automaticPool: FilteredDanmakuPool? = null
        val upsertCalls = mutableListOf<List<DanmakuEntity>>()
        var entries = emptyList<DanmakuEntity>()

        override fun countBySubjectAndEpisode(subjectId: Int, episodeId: Int): Flow<Int> = MutableStateFlow(0)

        override suspend fun getDanmaku(subjectId: Int, episodeId: Int): List<DanmakuEntity> {
            return entries
        }

        override suspend fun upsertAll(danmaku: List<DanmakuEntity>) {
            upsertCalls += danmaku
            entries = entries.filterNot { old -> danmaku.any { it.id == old.id } } + danmaku
        }

        override suspend fun deleteSources(subjectId: Int, episodeId: Int, services: Set<DanmakuServiceId>) {
            entries = entries.filterNot {
                it.subjectId == subjectId && it.episodeId == episodeId && it.presentationServiceId in services
            }
        }

        override suspend fun getAutomaticPool(subjectId: Int, episodeId: Int): FilteredDanmakuPool? =
            automaticPool?.takeIf { it.pool.subjectId == subjectId && it.pool.episodeId == episodeId }
        override suspend fun getPoolByDandanplayId(dandanplayEpisodeId: Long): FilteredDanmakuPool? = null
        override suspend fun getAutomaticPoolId(subjectId: Int, episodeId: Int): Long? =
            getAutomaticPool(subjectId, episodeId)?.pool?.dandanplayEpisodeId
        override suspend fun clearAutomaticMapping(subjectId: Int, episodeId: Int, previousId: Long) {
            if (getAutomaticPoolId(subjectId, episodeId) == previousId) automaticPool = null
        }
        override suspend fun replacePool(pool: FilteredDanmakuPoolEntity): Long = error("Unexpected pool write")
        override suspend fun insertPoolItems(items: List<FilteredDanmakuItemEntity>) = error("Unexpected pool write")
        override suspend fun deletePoolsBySubject(subjectId: Int) = Unit
        override suspend fun deletePoolsByEpisode(subjectId: Int, episodeId: Int) = Unit
        override suspend fun deleteOrdinaryBySubject(subjectId: Int) {
            entries = entries.filterNot { it.subjectId == subjectId }
        }
        override suspend fun deleteOrdinaryByEpisode(subjectId: Int, episodeId: Int) {
            entries = entries.filterNot { it.subjectId == subjectId && it.episodeId == episodeId }
        }
    }

    private object TestMediaCache : MediaCache {
        override val cacheId: String = "dummy-cache"
        override val origin: me.him188.ani.datasources.api.Media
            get() = error("origin not expected")
        override val metadata: me.him188.ani.datasources.api.MediaCacheMetadata
            get() = error("metadata not expected")
        override val state: Flow<MediaCacheState> = MutableStateFlow(MediaCacheState.IN_PROGRESS)
        override val fileStats: MutableStateFlow<MediaCache.FileStats> =
            MutableStateFlow(MediaCache.FileStats.Unspecified)
        override val sessionStats: MutableStateFlow<MediaCache.SessionStats> =
            MutableStateFlow(MediaCache.SessionStats.Unspecified)
        override val isDeleted: MutableStateFlow<Boolean> = MutableStateFlow(false)
        override suspend fun getCachedMedia(): CachedMedia = error("getCachedMedia not expected")
        override suspend fun pause() = Unit
        override suspend fun close() = Unit
        override suspend fun resume() = Unit
        override suspend fun closeAndDeleteFiles() = Unit
    }

    private object UnusedApiInvoker : ApiInvoker<DanmakuAniApi> {
        override suspend fun <R> invoke(action: suspend DanmakuAniApi.() -> R): R {
            error("ApiInvoker not expected in tests")
        }
    }

    private companion object {
        private const val SUBJECT_ID = 101
        private const val EPISODE_ID = 202

        private fun createBundle(
            collectionType: UnifiedCollectionType,
            subjectId: Int,
            episodeId: Int,
        ): SubjectEpisodeInfoBundle {
            val subjectCollection = TestSubjectCollections.first().let { base ->
                base.copy(
                    collectionType = collectionType,
                    subjectInfo = base.subjectInfo.copy(subjectId = subjectId),
                    episodes = base.episodes.map { episode ->
                        episode.copy(episodeInfo = episode.episodeInfo.copy(episodeId = episodeId))
                    },
                )
            }
            return SubjectEpisodeInfoBundle(
                subjectId = subjectId,
                episodeId = episodeId,
                subjectCollectionInfo = subjectCollection,
                episodeCollectionInfo = subjectCollection.episodes.first(),
                seriesInfo = SubjectSeriesInfo.Fallback,
                subjectCompleted = false,
            )
        }
    }
}
