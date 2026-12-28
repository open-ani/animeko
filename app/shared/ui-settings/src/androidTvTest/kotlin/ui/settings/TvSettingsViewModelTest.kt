/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 */
package me.him188.ani.tv.ui.settings

import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import me.him188.ani.app.data.models.danmaku.DanmakuQualityFilter
import me.him188.ani.app.data.models.danmaku.DanmakuRegexFilter
import me.him188.ani.app.data.models.preference.NsfwMode
import me.him188.ani.app.data.models.preference.ProxyAuthorization
import me.him188.ani.app.data.models.preference.ProxyConfig
import me.him188.ani.app.data.models.preference.ProxyMode
import me.him188.ani.app.data.persistent.MemoryDataStore
import me.him188.ani.app.data.repository.media.MediaSourceSubscriptionRepository
import me.him188.ani.app.data.repository.media.MediaSourceSubscriptionsSaveData
import me.him188.ani.app.data.repository.player.DanmakuRegexFilterRepository
import me.him188.ani.app.data.repository.player.DanmakuRegexFilterRepositoryImpl
import me.him188.ani.app.data.repository.user.PreferencesRepositoryImpl
import me.him188.ani.app.data.repository.user.SettingsRepository
import me.him188.ani.app.data.repository.user.TokenRepository
import me.him188.ani.app.data.repository.user.TokenSave
import me.him188.ani.app.data.repository.user.UserRepository
import me.him188.ani.app.domain.foundation.DefaultHttpClientProvider
import me.him188.ani.app.domain.foundation.HttpClientProvider
import me.him188.ani.app.domain.media.fetch.MediaFetcher
import me.him188.ani.app.domain.media.fetch.MediaSourceManager
import me.him188.ani.app.domain.media.selector.MediaSelectorSourceTiers
import me.him188.ani.app.domain.mediasource.codec.MediaSourceCodecManager
import me.him188.ani.app.domain.mediasource.instance.MediaSourceInstance
import me.him188.ani.app.domain.mediasource.instance.MediaSourceSave
import me.him188.ani.app.domain.mediasource.subscription.MediaSourceSubscription
import me.him188.ani.app.domain.mediasource.subscription.MediaSourceSubscriptionUpdater
import me.him188.ani.app.domain.mediasource.subscription.SubscriptionUpdateData
import me.him188.ani.app.domain.session.InvalidSessionReason
import me.him188.ani.app.domain.session.SessionEvent
import me.him188.ani.app.domain.session.SessionManager
import me.him188.ani.app.domain.session.SessionState
import me.him188.ani.app.domain.session.SessionStateProvider
import me.him188.ani.app.domain.settings.NoProxyProvider
import me.him188.ani.app.domain.settings.SettingsBasedProxyProvider
import me.him188.ani.app.platform.GrantedPermissionManager
import me.him188.ani.app.platform.PermissionManager
import me.him188.ani.datasources.api.matcher.MediaSourceWebVideoMatcherLoader
import me.him188.ani.datasources.api.source.FactoryId
import me.him188.ani.datasources.api.source.MediaSourceConfig
import me.him188.ani.datasources.api.source.MediaSourceFactory
import me.him188.ani.utils.ktor.ApiInvoker
import me.him188.ani.utils.platform.annotations.TestOnly
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(TestOnly::class)
class TvSettingsViewModelTest {
    @BeforeTest
    fun setUp() { Dispatchers.setMain(StandardTestDispatcher()) }

    @AfterTest
    fun tearDown() { stopKoin(); Dispatchers.resetMain() }

    @Test
    fun editsPersistAcrossRepositoryRecreationAndPreserveUnrelatedFields() = runTest {
        val store = MemoryDataStore(emptyPreferences())
        val repository = PreferencesRepositoryImpl(store)
        repository.videoScaffoldConfig.update { copy(playbackSpeed = 2.5f, fastForwardSpeed = 3f, autoMarkDone = false) }
        val vm = createViewModel(
            repository, DanmakuRegexFilterRepositoryImpl(MemoryDataStore(emptyList())), TestSources(),
            MediaSourceSubscriptionRepository(MemoryDataStore(MediaSourceSubscriptionsSaveData.Default.copy(list = emptyList()))), { emptyList() },
        )
        try {
            vm.dispatchAndAwait(TvSettingsIntent.Video { copy(autoPlayNext = false) })
            vm.dispatchAndAwait(TvSettingsIntent.Video { withPlaybackSpeedRange(.5f..1.5f) })
            vm.dispatchAndAwait(TvSettingsIntent.Appearance { copy(searchSettings = searchSettings.copy(nsfwMode = NsfwMode.HIDE)) })
            vm.dispatchAndAwait(TvSettingsIntent.Appearance {
                copy(searchSettings = searchSettings.copy(ignoreDoneAndDroppedSubjects = true))
            })
            vm.dispatchAndAwait(TvSettingsIntent.Theme { copy(seedColorValue = 123uL, useDynamicTheme = false) })
            vm.onIntent(TvSettingsIntent.Filter { copy(qualityFilter = DanmakuQualityFilter.ALL) })
            vm.onIntent(TvSettingsIntent.Filter { copy(enableRegexFilter = false) })
            vm.dispatchAndAwait(TvSettingsIntent.Filter { copy(qualityFilter = DanmakuQualityFilter.HIGH_ONLY) })
            runCurrent()
            val restored = PreferencesRepositoryImpl(store)
            val video = restored.videoScaffoldConfig.flow.first()
            assertFalse(video.autoPlayNext)
            assertFalse(video.autoMarkDone)
            assertEquals(1.5f, video.playbackSpeed)
            assertEquals(1.5f, video.fastForwardSpeed)
            assertEquals(.5f, video.minPlaybackSpeed)
            assertEquals(1.5f, video.maxPlaybackSpeed)
            assertEquals(NsfwMode.HIDE, restored.uiSettings.flow.first().searchSettings.nsfwMode)
            assertTrue(restored.uiSettings.flow.first().searchSettings.ignoreDoneAndDroppedSubjects)
            assertEquals(123uL, restored.themeSettings.flow.first().seedColorValue)
            val filter = restored.danmakuFilterConfig.flow.first()
            assertEquals(DanmakuQualityFilter.HIGH_ONLY, filter.qualityFilter)
            assertFalse(filter.enableRegexFilter)
        } finally {
            vm.backgroundScope.coroutineContext.job.cancelAndJoin()
        }
    }

    @Test
    fun proxyEditsPersistAndReachTheSharedProxyProvider() = runTest {
        val store = MemoryDataStore(emptyPreferences())
        val repository = PreferencesRepositoryImpl(store)
        repository.videoScaffoldConfig.update { copy(autoPlayNext = false) }
        val original = ProxyConfig("http://old-proxy:8080", ProxyAuthorization("old-user", "old-password"))
        repository.proxySettings.update { copy(default = default.copy(mode = ProxyMode.DISABLED, customConfig = original)) }
        val vm = createViewModel(
            repository, DanmakuRegexFilterRepositoryImpl(MemoryDataStore(emptyList())), TestSources(),
            MediaSourceSubscriptionRepository(MemoryDataStore(MediaSourceSubscriptionsSaveData.Default.copy(list = emptyList()))), { emptyList() },
        )
        val provider = SettingsBasedProxyProvider(repository, vm.backgroundScope)
        try {
            vm.awaitState { it.loaded }
            assertEquals(original, vm.uiState.value.proxy.default.customConfig)
            val config = ProxyConfig("socks5://192.168.1.2:1080", ProxyAuthorization(" tv-user ", " tv-password "))
            vm.dispatchAndAwait(TvSettingsIntent.SaveProxy(ProxyMode.CUSTOM, config.copy(url = "  ${config.url}  ")))
            vm.awaitState { it.proxy.default.customConfig == config }
            withContext(Dispatchers.Default) {
                withTimeout(5_000) { assertEquals(config, provider.proxy.first { it == config }) }
            }
            val restored = PreferencesRepositoryImpl(store)
            assertEquals(ProxyMode.CUSTOM, restored.proxySettings.flow.first().default.mode)
            assertEquals(config, restored.proxySettings.flow.first().default.customConfig)
            assertFalse(restored.videoScaffoldConfig.flow.first().autoPlayNext)

            vm.dispatchAndAwait(TvSettingsIntent.SaveProxy(ProxyMode.DISABLED, config))
            vm.awaitState { it.proxy.default.mode == ProxyMode.DISABLED }
            withContext(Dispatchers.Default) {
                withTimeout(5_000) { assertNull(provider.proxy.first { it == null }) }
            }
            assertEquals(config, restored.proxySettings.flow.first().default.customConfig)
            vm.dispatchAndAwait(TvSettingsIntent.SaveProxy(ProxyMode.SYSTEM, config))
            vm.awaitState { it.proxy.default.mode == ProxyMode.SYSTEM }
            assertEquals(config, restored.proxySettings.flow.first().default.customConfig)
        } finally {
            vm.backgroundScope.coroutineContext.job.cancelAndJoin()
        }
    }

    @Test
    fun invalidCustomProxyIsRejectedButCanStillBeDisabled() = runTest {
        val repository = PreferencesRepositoryImpl(MemoryDataStore(emptyPreferences()))
        val invalid = ProxyConfig("not a proxy address")
        repository.proxySettings.update { copy(default = default.copy(mode = ProxyMode.CUSTOM, customConfig = invalid)) }
        val before = repository.proxySettings.flow.first()
        val vm = createViewModel(
            repository, DanmakuRegexFilterRepositoryImpl(MemoryDataStore(emptyList())), TestSources(),
            MediaSourceSubscriptionRepository(MemoryDataStore(MediaSourceSubscriptionsSaveData.Default.copy(list = emptyList()))), { emptyList() },
        )
        try {
            for (address in listOf("", "proxy:8080", "ftp://proxy:21", "http://proxy:99999")) {
                vm.dispatchAndAwait(TvSettingsIntent.SaveProxy(ProxyMode.CUSTOM, ProxyConfig(address)))
                assertEquals(TvSettingsEvent.SaveFailed, vm.events.first())
                assertEquals(before, repository.proxySettings.flow.first())
            }
            vm.dispatchAndAwait(TvSettingsIntent.SaveProxy(ProxyMode.DISABLED, invalid))
            assertEquals(ProxyMode.DISABLED, repository.proxySettings.flow.first().default.mode)
            assertEquals(invalid, repository.proxySettings.flow.first().default.customConfig)
            vm.dispatchAndAwait(TvSettingsIntent.SaveProxy(ProxyMode.CUSTOM, ProxyConfig("https://proxy:8443")))
            assertNull(repository.proxySettings.flow.first().default.customConfig.authorization)
        } finally {
            vm.backgroundScope.coroutineContext.job.cancelAndJoin()
        }
    }

    @Test
    fun invalidRegexIsRejectedAndImportExportUsesTheSharedFormat() = runTest {
        val regex = DanmakuRegexFilterRepositoryImpl(MemoryDataStore(emptyList()))
        val vm = createViewModel(
            PreferencesRepositoryImpl(MemoryDataStore(emptyPreferences())), regex, TestSources(),
            MediaSourceSubscriptionRepository(MemoryDataStore(MediaSourceSubscriptionsSaveData.Default.copy(list = emptyList()))), { emptyList() },
        )
        try {
            vm.dispatchAndAwait(TvSettingsIntent.SaveRegex(DanmakuRegexFilter("bad", regex = "["), true))
            runCurrent()
            assertTrue(regex.flow.first().isEmpty())
            val rule = DanmakuRegexFilter("good", "Spoilers", "spoiler.*")
            vm.dispatchAndAwait(TvSettingsIntent.SaveRegex(rule, true))
            vm.dispatchAndAwait(TvSettingsIntent.ExportRegex)
            runCurrent()
            val exported = assertIs<TvSettingsEvent.Copy>(vm.events.first()).text
            vm.dispatchAndAwait(TvSettingsIntent.ImportRegex("invalid"))
            runCurrent()
            assertEquals(TvSettingsEvent.ImportFailed, vm.events.first())
            assertEquals(listOf(rule), regex.flow.first())
            vm.dispatchAndAwait(TvSettingsIntent.RemoveRegex(rule))
            vm.dispatchAndAwait(TvSettingsIntent.ImportRegex(exported))
            runCurrent()
            assertEquals(TvSettingsEvent.ImportSucceeded, vm.events.first())
            assertEquals(listOf(rule), regex.flow.first())
        } finally {
            vm.backgroundScope.coroutineContext.job.cancelAndJoin()
        }
    }

    @Test
    fun failedLoadingCanBeRetriedWithoutReconstructingThePage() = runTest {
        var fail = true
        val sources = TestSources(flow {
            if (fail) error("source storage unavailable")
            emit(emptyList())
        })
        val vm = createViewModel(
            PreferencesRepositoryImpl(MemoryDataStore(emptyPreferences())),
            DanmakuRegexFilterRepositoryImpl(MemoryDataStore(emptyList())), sources,
            MediaSourceSubscriptionRepository(MemoryDataStore(MediaSourceSubscriptionsSaveData.Default.copy(list = emptyList()))), { emptyList() },
        )
        val collection = backgroundScope.launch(StandardTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        try {
            runCurrent()
            vm.awaitState { it.loadFailed }
            assertTrue(vm.uiState.value.loadFailed)
            fail = false
            vm.dispatchAndAwait(TvSettingsIntent.Retry)
            runCurrent()
            vm.awaitState { it.loaded }
            assertTrue(vm.uiState.value.loaded)
            assertFalse(vm.uiState.value.loadFailed)
        } finally {
            collection.cancel()
            vm.backgroundScope.coroutineContext.job.cancelAndJoin()
        }
    }

    @Test
    fun subscriptionSwitchPersistsAndUpdatesOnlyItsSourcesWhileIndividualSwitchesStayIndependent() = runTest {
        val subscriptionStore = MemoryDataStore(MediaSourceSubscriptionsSaveData.Default.copy(list = listOf(
            MediaSourceSubscription("group", "https://example.com/sources.json"),
        )))
        val subscriptions = MediaSourceSubscriptionRepository(subscriptionStore)
        val sources = TestSources(saves = listOf(source("first", "group"), source("second", "group", false), source("other", null)))
        val vm = createViewModel(
            PreferencesRepositoryImpl(MemoryDataStore(emptyPreferences())),
            DanmakuRegexFilterRepositoryImpl(MemoryDataStore(emptyList())), sources, subscriptions,
            { emptyList() },
        )
        try {
            vm.dispatchAndAwait(TvSettingsIntent.SubscriptionEnabled("group", false))
            runCurrent()
            assertEquals(listOf(false, false, true), sources.saves.map { it.isEnabled })
            assertFalse(MediaSourceSubscriptionRepository(subscriptionStore).flow.first().single().enabled)
            vm.dispatchAndAwait(TvSettingsIntent.SourceEnabled("first", true))
            runCurrent()
            assertEquals(listOf(true, false, true), sources.saves.map { it.isEnabled })
            assertFalse(subscriptions.flow.first().single().enabled)
            vm.dispatchAndAwait(TvSettingsIntent.SubscriptionEnabled("group", true))
            runCurrent()
            assertTrue(sources.saves.all { it.isEnabled })
            assertTrue(subscriptions.flow.first().single().enabled)
            vm.dispatchAndAwait(TvSettingsIntent.SourceEnabled("second", false))
            runCurrent()
            assertEquals(listOf(true, false, true), sources.saves.map { it.isEnabled })
            assertTrue(subscriptions.flow.first().single().enabled)
        } finally {
            vm.backgroundScope.coroutineContext.job.cancelAndJoin()
        }
    }

    @Test
    fun disablingASubscriptionDuringDownloadPreventsReconciliationAndFurtherRefreshes() = runTest {
        val subscriptions = MediaSourceSubscriptionRepository(MemoryDataStore(MediaSourceSubscriptionsSaveData.Default.copy(
            list = listOf(MediaSourceSubscription("group", "https://example.com/sources.json")),
        )))
        val sources = TestSources(saves = listOf(source("first", "group")))
        val downloaded = CompletableDeferred<Unit>()
        var requests = 0
        val updater = MediaSourceSubscriptionUpdater(subscriptions, sources, MediaSourceCodecManager()) {
            requests++
            downloaded.await()
            SubscriptionUpdateData(mediaSources = emptyList())
        }
        val vm = createViewModel(
            PreferencesRepositoryImpl(MemoryDataStore(emptyPreferences())),
            DanmakuRegexFilterRepositoryImpl(MemoryDataStore(emptyList())), sources, subscriptions,
            { emptyList() },
        )
        try {
            val update = launch { updater.updateAllOutdated(force = true) }
            runCurrent()
            assertEquals(1, requests)
            vm.dispatchAndAwait(TvSettingsIntent.SubscriptionEnabled("group", false))
            runCurrent()
            downloaded.complete(Unit)
            runCurrent()
            update.join()
            assertFalse(sources.saves.single().isEnabled)
            assertNull(subscriptions.flow.first().single().lastUpdated)
            updater.updateAllOutdated(force = true)
            assertEquals(1, requests)
        } finally {
            vm.backgroundScope.coroutineContext.job.cancelAndJoin()
        }
    }

    @Test
    fun failedSubscriptionSwitchReportsFailureWithoutChangingItsPersistedState() = runTest {
        val subscriptions = MediaSourceSubscriptionRepository(MemoryDataStore(MediaSourceSubscriptionsSaveData.Default.copy(
            list = listOf(MediaSourceSubscription("group", "https://example.com/sources.json")),
        )))
        val sources = TestSources(saves = listOf(source("first", "group")), failWrites = true)
        val vm = createViewModel(
            PreferencesRepositoryImpl(MemoryDataStore(emptyPreferences())),
            DanmakuRegexFilterRepositoryImpl(MemoryDataStore(emptyList())), sources, subscriptions,
            { emptyList() },
        )
        try {
            vm.dispatchAndAwait(TvSettingsIntent.SubscriptionEnabled("group", false))
            runCurrent()
            assertEquals(TvSettingsEvent.SaveFailed, vm.events.first())
            assertTrue(subscriptions.flow.first().single().enabled)
            assertTrue(sources.saves.single().isEnabled)
        } finally {
            vm.backgroundScope.coroutineContext.job.cancelAndJoin()
        }
    }

    private fun TestScope.createViewModel(
        settings: SettingsRepository,
        regex: DanmakuRegexFilterRepository,
        sources: MediaSourceManager,
        subscriptions: MediaSourceSubscriptionRepository,
        loadLibraries: suspend () -> List<ByteArray>,
    ): TvSettingsViewModel {
        startKoin { modules(module {
            single { settings }
            single { regex }
            single { sources }
            single { subscriptions }
            single<PermissionManager> { GrantedPermissionManager }
            single<HttpClientProvider> { DefaultHttpClientProvider(NoProxyProvider, backgroundScope) }
            single<SessionStateProvider> {
                object : SessionStateProvider {
                    override val stateFlow = MutableStateFlow<SessionState>(SessionState.Invalid(InvalidSessionReason.NO_TOKEN))
                    override val eventFlow = emptyFlow<SessionEvent>()
                }
            }
            single {
                UserRepository(
                    dataStore = MemoryDataStore(null),
                    sessionStateProvider = get(),
                    userApi = pendingApi(), authApi = pendingApi(), profileApi = pendingApi(),
                    bangumiApi = pendingApi(), oauthApi = pendingApi(),
                    sessionManager = SessionManager(
                        TokenRepository(MemoryDataStore(TokenSave.Initial)),
                        backgroundScope,
                        refreshSession = { awaitCancellation() },
                    ),
                    coroutineContext = backgroundScope.coroutineContext,
                )
            }
        }) }
        return TvSettingsViewModel(settings, regex, sources, subscriptions, loadLibraries)
    }

    private fun source(id: String, subscription: String?, enabled: Boolean = true) = MediaSourceSave(
        id, id, FactoryId("web-selector"), enabled, MediaSourceConfig(subscriptionId = subscription),
    )

    private class TestSources(
        override val allInstances: Flow<List<MediaSourceInstance>> = flowOf(emptyList()),
        var saves: List<MediaSourceSave> = emptyList(),
        val failWrites: Boolean = false,
    ) : MediaSourceManager {
        override val allFactories: List<MediaSourceFactory> = emptyList()
        override val allFactoryIds: List<FactoryId> = emptyList()
        override val mediaFetcher: Flow<MediaFetcher> = flowOf()
        override val webVideoMatcherLoader = MediaSourceWebVideoMatcherLoader(flowOf(emptyList()))
        override fun instanceConfigFlow(instanceId: String): Flow<MediaSourceConfig?> = flowOf(null)
        override fun mediaSourceTiersFlow() = flowOf(MediaSelectorSourceTiers.Empty)
        override suspend fun addInstance(instanceId: String, mediaSourceId: String, factoryId: FactoryId, config: MediaSourceConfig) =
            error("Read-only sources")
        override suspend fun getListBySubscriptionId(subscriptionId: String) = saves.filter { it.config.subscriptionId == subscriptionId }
        override suspend fun partiallyReorderInstances(instanceIds: List<String>) = error("Read-only sources")
        override suspend fun updateConfig(instanceId: String, config: MediaSourceConfig) = error("Read-only sources")
        override suspend fun setEnabled(instanceId: String, enabled: Boolean) = setEnabled(listOf(instanceId), enabled)
        override suspend fun setEnabled(instanceIds: Collection<String>, enabled: Boolean) {
            check(!failWrites) { "Source storage unavailable" }
            saves = saves.map { if (it.instanceId in instanceIds) it.copy(isEnabled = enabled) else it }
        }
        override suspend fun removeInstance(instanceId: String) = error("Read-only sources")
    }

    private fun <Api> pendingApi() = object : ApiInvoker<Api> {
        override suspend fun <R> invoke(action: suspend Api.() -> R): R = awaitCancellation()
    }

    private suspend fun TvSettingsViewModel.dispatchAndAwait(intent: TvSettingsIntent) = withContext(Dispatchers.Default) {
        withTimeout(5_000) {
            val existingJobs = backgroundScope.coroutineContext.job.children.toSet()
            onIntent(intent)
            backgroundScope.coroutineContext.job.children.filter { it !in existingJobs }.toList().joinAll()
        }
    }

    private suspend fun TvSettingsViewModel.awaitState(predicate: (TvSettingsUiState) -> Boolean) =
        withContext(Dispatchers.Default) { withTimeout(5_000) { uiState.first(predicate) } }
}
