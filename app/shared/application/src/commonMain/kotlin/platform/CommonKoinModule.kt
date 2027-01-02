/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.platform

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import me.him188.ani.app.data.models.preference.PikPakConfig
import me.him188.ani.app.data.network.AniAnnouncementService
import me.him188.ani.app.data.network.AniApiProvider
import me.him188.ani.app.data.network.AniCommentReportService
import me.him188.ani.app.data.network.AniEpisodeCommentService
import me.him188.ani.app.data.network.AniFeatureFlagService
import me.him188.ani.app.data.network.AniNotificationService
import me.him188.ani.app.data.network.AniPersonCommentService
import me.him188.ani.app.data.network.AniSubjectRelationIndexService
import me.him188.ani.app.data.network.AniSubjectSearchService
import me.him188.ani.app.data.network.AnimeScheduleService
import me.him188.ani.app.data.network.BangumiBangumiCommentServiceImpl
import me.him188.ani.app.data.network.BangumiCommentService
import me.him188.ani.app.data.network.BangumiRelatedPeopleService
import me.him188.ani.app.data.network.DefaultWatchTogetherApiService
import me.him188.ani.app.data.network.EpisodeService
import me.him188.ani.app.data.network.EpisodeServiceImpl
import me.him188.ani.app.data.network.RemoteSubjectService
import me.him188.ani.app.data.network.SubjectService
import me.him188.ani.app.data.network.WatchTogetherApiService
import me.him188.ani.app.data.persistent.dataStores
import me.him188.ani.app.data.persistent.database.AniDatabase
import me.him188.ani.app.data.persistent.database.MIGRATION_19_20
import me.him188.ani.app.data.persistent.database.createDatabaseBuilder
import me.him188.ani.app.data.repository.media.MediaSourceSaves
import me.him188.ani.app.data.repository.media.MediaSourceSubscriptionRepository
import me.him188.ani.app.data.repository.episode.EpisodeCollectionRepository
import me.him188.ani.app.data.repository.episode.EpisodeSubjectRepository
import me.him188.ani.app.data.repository.episode.EpisodeCollectionSyncer
import me.him188.ani.app.data.repository.player.PlaybackHistorySyncer
import me.him188.ani.app.data.repository.subject.SubjectCollectionRepository
import me.him188.ani.app.data.repository.repositoryModules
import me.him188.ani.app.data.repository.torrent.peer.PeerFilterSubscriptionRepository
import me.him188.ani.app.data.repository.user.AccessTokenSession
import me.him188.ani.app.data.repository.user.SettingsRepository
import me.him188.ani.app.data.repository.user.UserRepository
import me.him188.ani.app.domain.bilibili.BilibiliImporter
import me.him188.ani.app.domain.cast.CastDanmakuSupport
import me.him188.ani.app.domain.cast.CastDeviceDiscovery
import me.him188.ani.app.domain.cast.CastPlayerFactory
import me.him188.ani.app.domain.cast.DlnaCastService
import me.him188.ani.app.domain.torrent.TorrentEngineType
import me.him188.ani.app.domain.torrent.engines.PikPakEngine
import me.him188.ani.torrent.pikpak.PikPakCredentials
import me.him188.ani.torrent.pikpak.PikPakSessionStoreAdapter
import me.him188.ani.utils.io.inSystem
import me.him188.ani.app.domain.featureflag.FeatureFlagManager
import me.him188.ani.app.domain.foundation.AniInstallIdFeatureHandler
import me.him188.ani.app.domain.foundation.ConvertSendCountExceedExceptionFeature
import me.him188.ani.app.domain.foundation.ConvertSendCountExceedExceptionFeatureHandler
import me.him188.ani.app.domain.foundation.CookieJarFeatureHandler
import me.him188.ani.app.domain.foundation.WebSourceIdentityFeatureHandler
import me.him188.ani.app.domain.foundation.DefaultHttpClientProvider
import me.him188.ani.app.domain.foundation.DefaultHttpClientProvider.HoldingInstanceMatrix
import me.him188.ani.app.domain.foundation.DefaultVersionExpiryService
import me.him188.ani.app.domain.foundation.EngineDispatcherFeatureHandler
import me.him188.ani.app.domain.foundation.DistributionChannelFeatureHandler
import me.him188.ani.app.domain.foundation.GlobalHttpEventBus
import me.him188.ani.app.domain.foundation.GlobalHttpEvents
import me.him188.ani.app.domain.foundation.HttpClientProvider
import me.him188.ani.app.domain.foundation.MaxRequestsPerHostFeatureHandler
import me.him188.ani.app.domain.foundation.ScopedHttpClientUserAgent
import me.him188.ani.app.domain.foundation.ServerListFeature
import me.him188.ani.app.domain.foundation.ServerListFeatureConfig
import me.him188.ani.app.domain.foundation.ServerListFeatureHandler
import me.him188.ani.app.domain.foundation.SseFeatureHandler
import me.him188.ani.app.domain.foundation.UseAniTokenFeatureHandler
import me.him188.ani.app.domain.foundation.UserAgentFeature
import me.him188.ani.app.domain.foundation.UserAgentFeatureHandler
import me.him188.ani.app.domain.foundation.VersionExpiryFeatureHandler
import me.him188.ani.app.domain.foundation.VersionExpiryService
import me.him188.ani.app.domain.foundation.get
import me.him188.ani.app.domain.foundation.withValue
import me.him188.ani.app.domain.install.InstallIdRepository
import me.him188.ani.app.domain.install.InstallReporter
import me.him188.ani.app.domain.media.download.DownloadOperations
import me.him188.ani.app.domain.media.download.MediaDownloadManager
import me.him188.ani.app.domain.mediasource.web.PageEvaluator
import me.him188.ani.app.domain.mediasource.web.captcha.BrowserImageCaptchaSolver
import me.him188.ani.app.domain.mediasource.web.captcha.CaptchaBrowserFactory
import me.him188.ani.app.domain.mediasource.web.captcha.ImageCaptchaRecognizer
import me.him188.ani.app.domain.mediasource.web.captcha.MacCmsImageCaptchaSolver
import me.him188.ani.app.domain.mediasource.web.captcha.WebSessionManager
import me.him188.ani.app.domain.notification.NotificationBadgeManager
import me.him188.ani.app.domain.notification.NotificationBadgeManagerImpl
import me.him188.ani.app.domain.mediasource.web.captcha.WebSourceCookieJar
import me.him188.ani.app.domain.mediasource.web.captcha.WebSourceIdentityRegistry
import me.him188.ani.app.domain.media.cache.PikPakWebM3uCacheMigration
import me.him188.ani.app.domain.media.cache.DeleteSubjectCachesWhenDoneUseCase
import me.him188.ani.app.domain.media.cache.DeleteSubjectCachesWhenDoneUseCaseImpl
import me.him188.ani.app.domain.media.cache.engine.HttpMediaCacheEngine
import me.him188.ani.app.domain.media.cache.engine.KtorPersistentHttpDownloader
import me.him188.ani.app.domain.media.cache.engine.getMediaDownloadClient
import me.him188.ani.app.domain.media.cache.engine.AlwaysUseTorrentEngineAccess
import me.him188.ani.app.domain.media.cache.engine.MediaCacheEngineKey
import me.him188.ani.app.domain.media.cache.engine.TorrentMediaCacheEngine
import me.him188.ani.app.domain.media.cache.storage.HttpMediaCacheStorage
import me.him188.ani.app.domain.media.cache.storage.MediaSaveDirProvider
import me.him188.ani.app.domain.media.cache.storage.TorrentMediaCacheStorage
import me.him188.ani.app.domain.media.fetch.MediaSourceManager
import me.him188.ani.app.domain.media.fetch.MediaSourceManagerImpl
import me.him188.ani.app.domain.mediasource.codec.MediaSourceCodecManager
import me.him188.ani.app.domain.mediasource.subscription.MediaSourceSubscriptionRequesterImpl
import me.him188.ani.app.domain.mediasource.subscription.MediaSourceSubscriptionUpdater
import me.him188.ani.app.domain.session.AniSessionRefresher
import me.him188.ani.app.domain.session.SessionManager
import me.him188.ani.app.domain.session.SessionStateProvider
import me.him188.ani.app.domain.settings.ProxyProvider
import me.him188.ani.app.domain.settings.SettingsBasedProxyProvider
import me.him188.ani.app.domain.settings.SystemProxyProvider
import me.him188.ani.app.domain.torrent.TorrentManager
import me.him188.ani.app.domain.update.UpdateManager
import me.him188.ani.app.domain.watchtogether.LocalPlaybackBridge
import me.him188.ani.app.domain.watchtogether.PlaybackAutomationGate
import me.him188.ani.app.domain.episode.PlayingEpisodeRegistry
import me.him188.ani.datasources.api.topic.UnifiedCollectionType
import me.him188.ani.app.domain.watchtogether.WatchTogetherManager
import me.him188.ani.app.domain.usecase.useCaseModules
import me.him188.ani.app.ui.subject.details.state.DefaultSubjectDetailsStateFactory
import me.him188.ani.app.ui.subject.details.state.SubjectDetailsStateFactory
import me.him188.ani.utils.coroutines.IO_
import me.him188.ani.utils.coroutines.childScope
import me.him188.ani.utils.coroutines.childScopeContext
import me.him188.ani.utils.httpdownloader.HttpDownloader
import me.him188.ani.utils.io.resolve
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.warn
import org.koin.core.KoinApplication
import org.koin.core.scope.Scope
import org.koin.dsl.module

private val Scope.database get() = get<AniDatabase>()
private val Scope.settingsRepository get() = get<SettingsRepository>()
private val Scope.aniApiProvider get() = get<AniApiProvider>()

/**
 * 各端共享的 Koin 装配，默认包含完整缓存/BT 模块。
 *
 * [enableMediaCache] 为 false 时只绑定空存储的 [MediaDownloadManager]，不注册 [HttpDownloader]。
 */
fun KoinApplication.getCommonKoinModule(
    getContext: () -> Context,
    coroutineScope: CoroutineScope,
    enableMediaCache: Boolean = true,
) = listOf(
    useCaseModules(),
    repositoryModules(getContext, coroutineScope),
    otherModules(getContext, coroutineScope, enableMediaCache),
)

private fun KoinApplication.otherModules(
    getContext: () -> Context,
    coroutineScope: CoroutineScope,
    enableMediaCache: Boolean,
) = module {
    // Application services
    single { SystemProxyProvider(coroutineScope) }
    single<ProxyProvider> { SettingsBasedProxyProvider(get(), coroutineScope, get()) }
    single<SessionManager> {
        SessionManager(
            tokenRepository = get(),
            coroutineScope = coroutineScope,
            refreshSession = AniSessionRefresher { aniApiProvider.userAuthApi },
            newLoginListener = SessionManager.NewLoginListener { userId ->
                get<InstallReporter>().beforeNewLogin(userId)
            },
        )
    }
    single<SessionStateProvider> {
        get<SessionManager>().stateProvider
    }
    single<ServerSelector> {
        ServerSelector(
            settingsRepository.danmakuSettings.flow.map { it.useGlobal },
            proxyProvider = get(),
            coroutineScope,
        )
    }
    single<InstallIdRepository> { InstallIdRepository(getContext().dataStores.installInfoStore) }
    single<HttpClientProvider> {
        val sessionManager by inject<SessionManager>()
        val installIdRepository = get<InstallIdRepository>()
        DefaultHttpClientProvider(
            get(), coroutineScope,
            featureHandlers = listOf(
                UserAgentFeatureHandler,
                UseAniTokenFeatureHandler(
                    sessionManager.sessionFlow.map {
                        (it as? AccessTokenSession)?.tokens?.aniAccessToken
                    },
                    onRefresh = { null },
                ),
                AniInstallIdFeatureHandler { installIdRepository.currentId },
                ServerListFeatureHandler(
                    get<ServerSelector>().flow,
                ),
                DistributionChannelFeatureHandler { currentAniBuildConfig.distroChannel },
                ConvertSendCountExceedExceptionFeatureHandler,
                VersionExpiryFeatureHandler, // handle 426 Upgrade Required -> show blocking dialog
                SseFeatureHandler,
                CookieJarFeatureHandler, // web 数据源统一 cookie jar (构造时注入)
                WebSourceIdentityFeatureHandler, // web 数据源 per-host UA 对齐
                MaxRequestsPerHostFeatureHandler,
                EngineDispatcherFeatureHandler,
            ),
        )
    }
    // Web 数据源验证码处理 (docs/contributing/code/media/web-captcha.md)
    single<WebSourceCookieJar> { WebSourceCookieJar() }
    single<WebSourceIdentityRegistry> { WebSourceIdentityRegistry() }
    single<WebSessionManager> {
        val browserFactory = get<CaptchaBrowserFactory>()
        val evaluator = PageEvaluator()
        val recognizer = get<ImageCaptchaRecognizer>()
        val settingsRepository = get<SettingsRepository>()
        WebSessionManager(
            browserFactory = browserFactory,
            evaluator = evaluator,
            cookieJar = get(),
            identityRegistry = get(),
            client = get<HttpClientProvider>().get(
                userAgent = ScopedHttpClientUserAgent.BROWSER,
                cookieJar = get(),
                identityRegistry = get(),
            ),
            backgroundScope = coroutineScope,
            solvers = listOf(
                MacCmsImageCaptchaSolver(recognizer),
                BrowserImageCaptchaSolver(recognizer),
            ),
            solverEnabled = {
                settingsRepository.mediaSelectorSettings.flow.first().enableImageCaptchaAutoSolve
            },
            maxSessions = browserFactory.recommendedMaxSessions,
        )
    }
    single<VersionExpiryService> { DefaultVersionExpiryService() }
    // Wire Global HTTP event bus to VersionExpiryService
    run {
        val service = koin.inject<VersionExpiryService>()
        GlobalHttpEventBus = object : GlobalHttpEvents {
            override fun onVersionExpired(latestVersion: String?) {
                service.value.onVersionExpired(latestVersion)
            }
        }
    }
    single<AniApiProvider> {
        AniApiProvider(get<HttpClientProvider>().get(useAniToken = true, useAniInstallId = true))
    }
    single<WatchTogetherApiService> {
        DefaultWatchTogetherApiService(
            provider = get(),
            eventsClient = get<HttpClientProvider>().get(useAniToken = true, useAniInstallId = true, useSse = true),
        )
    }
    single<LocalPlaybackBridge> { LocalPlaybackBridge() }
    single<PlaybackAutomationGate> { PlaybackAutomationGate() }
    single<PlayingEpisodeRegistry> { PlayingEpisodeRegistry() }
    single<DeleteSubjectCachesWhenDoneUseCase> {
        val subjectCollections = get<SubjectCollectionRepository>()
        DeleteSubjectCachesWhenDoneUseCaseImpl(
            settings = get<SettingsRepository>().mediaCacheSettings,
            downloadManager = get(),
            downloadOperations = get(),
            playingEpisodes = get(),
            isSubjectDone = { subjectId ->
                subjectCollections.subjectCollectionFlow(subjectId).first().collectionType == UnifiedCollectionType.DONE
            },
            scope = coroutineScope,
        )
    }
    single { DlnaCastService(get(), get(), coroutineScope) }
    single<CastDeviceDiscovery> { get<DlnaCastService>().discovery }
    single<CastPlayerFactory> { get<DlnaCastService>().playerFactory }
    single<CastDanmakuSupport> { get<DlnaCastService>().danmakuSupport }
    single(createdAtStart = true) {
        WatchTogetherManager(
            scope = coroutineScope,
            api = get(),
            settings = get<SettingsRepository>().watchTogetherSettings,
            sessionStateProvider = get(),
            playbackBridge = get(),
            automationGate = get(),
        ).also { it.start() }
    }

    single<AniSubjectSearchService> {
        AniSubjectSearchService(
            subjectApi = aniApiProvider.subjectApi,
        )
    }

    // Data layer network services
    single<SubjectService> {
        RemoteSubjectService(
            aniApiProvider.subjectApi,
            sessionManager = get(),
        )
    }
    single<EpisodeService> {
        EpisodeServiceImpl(
            subjectApi = aniApiProvider.subjectApi,
            bangumiClient = get<HttpClientProvider>().get(ScopedHttpClientUserAgent.NONE),
        )
    }
    single { EpisodeSubjectRepository(aniApiProvider.episodesApi) }

    single<BangumiRelatedPeopleService> { BangumiRelatedPeopleService(get<AniApiProvider>().subjectApi) }
    single<BangumiCommentService> { BangumiBangumiCommentServiceImpl(get<AniApiProvider>().subjectApi) }
    single<AniEpisodeCommentService> { AniEpisodeCommentService(get<AniApiProvider>().episodesApi) }
    single<AniCommentReportService> { AniCommentReportService(get<AniApiProvider>().commentsApi) }
    single<AniNotificationService> { AniNotificationService(aniApiProvider.notificationsApi) }
    single<AniAnnouncementService> { AniAnnouncementService(aniApiProvider.announcementsApi) }
    single<AniFeatureFlagService> { AniFeatureFlagService(aniApiProvider.featureFlagsApi) }
    single<NotificationBadgeManager>(createdAtStart = true) {
        NotificationBadgeManagerImpl(
            notificationService = get(),
            sessionStateProvider = get(),
            scope = coroutineScope,
            notificationSettings = get<SettingsRepository>().notificationSettings.flow,
        ).also { it.start() }
    }
    single<AniPersonCommentService> {
        AniPersonCommentService(
            personsApi = get<AniApiProvider>().personsApi,
            charactersApi = get<AniApiProvider>().charactersApi,
        )
    }
    single(createdAtStart = true) {
        EpisodeCollectionSyncer(
            repository = get<EpisodeCollectionRepository>(),
            api = aniApiProvider.subjectApi,
            sessionStateProvider = get(),
            scope = coroutineScope,
        ).also { it.start() }
    }
    single(createdAtStart = true) {
        PlaybackHistorySyncer(
            repository = get(),
            api = aniApiProvider.playbackHistoryApi,
            sessionStateProvider = get(),
            scope = coroutineScope,
        ).also { it.start() }
    }
    single(createdAtStart = true) {
        InstallReporter(
            store = getContext().dataStores.installInfoStore,
            playHistoryRepository = get(),
            api = aniApiProvider.userProfileApi,
            sessionStateProvider = get(),
            currentUserId = get<UserRepository>().selfInfoFlow.map { it?.id?.toString() },
            scope = coroutineScope,
        ).also { it.start() }
    }
    // 功能开关: 先用上次的快照, 登录状态确定后拉取, 身份变化时再拉取 (见 docs/contributing/code/feature-flags.md)
    single(createdAtStart = true) {
        FeatureFlagManager(
            store = getContext().dataStores.featureFlagStore,
            service = get(),
            sessionStateProvider = get(),
            currentUserId = get<UserRepository>().selfInfoFlow.map { it?.id?.toString() },
            scope = coroutineScope,
        ).also { it.start() }
    }
    single<AniSubjectRelationIndexService> {
        val provider = get<AniApiProvider>()
        AniSubjectRelationIndexService(provider.subjectRelationsApi)
    }

    single<AnimeScheduleService> { AnimeScheduleService(get<AniApiProvider>().scheduleApi) }
    single<BilibiliImporter> {
        BilibiliImporter(
            animeScheduleService = get(),
            subjectCollectionRepository = get(),
            episodeCollectionRepository = get(),
            applicationScope = coroutineScope.childScope(),
        )
    }

    single<UpdateManager> {
        UpdateManager(
            // Android FileProvider 共享整个 updates/ 目录, 见 file_paths.xml
            rootDir = getContext().files.cacheDir.resolve("updates"),
        )
    }

    single<AniDatabase> {
        getContext().createDatabaseBuilder()
            .fallbackToDestructiveMigrationOnDowngrade(true)
            .fallbackToDestructiveMigrationFrom(
                dropAllTables = true,
                startVersions = buildList {
                    addAll(1..15) // 16 is destructive
                }.toIntArray(),
            )
            .addMigrations(MIGRATION_19_20)
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO_)
            .build()
    }

    // Bound even without media cache: SettingsViewModel, which TV also uses, injects it lazily.
    single<PikPakEngine> {
        val settings = get<SettingsRepository>()

        // Cache restoration reads isSupported synchronously; a default placeholder could discard valid records.
        val savedConfig = runBlocking { settings.pikpakConfig.flow.first() }
        val configState = settings.pikpakConfig.flow
            .stateIn(coroutineScope, SharingStarted.Eagerly, savedConfig)
        fun PikPakConfig.toCredentials() = takeIf {
            it.enabled && it.username.isNotEmpty() && (it.password.isNotEmpty() || it.refreshToken.isNotEmpty())
        }?.let { PikPakCredentials(it.username, it.password) }
        val credentials = configState
            .map { it.toCredentials() }
            .stateIn(coroutineScope, SharingStarted.Eagerly, savedConfig.toCredentials())

        PikPakEngine(
            config = configState,
            credentials = credentials,
            sessionStore = PikPakSessionStoreAdapter(
                readRefreshToken = { account ->
                    configState.value.takeIf { it.username == account }?.refreshToken.orEmpty()
                },
                // A request started before an account switch must not replace the new account's token.
                writeRefreshToken = { account, rt ->
                    settings.pikpakConfig.update {
                        if (username == account) copy(refreshToken = rt) else this
                    }
                },
            ),
            client = get<HttpClientProvider>().get(ScopedHttpClientUserAgent.NONE),
            saveDir = Path(get<MediaSaveDirProvider>().saveDir, TorrentEngineType.PikPak.id).inSystem,
            parentCoroutineContext = coroutineScope.coroutineContext,
        )
    }

    single {
        DownloadOperations(
            downloadManager = get(),
            deleteCache = get(),
            executionScope = coroutineScope.childScope(),
        )
    }

    if (enableMediaCache) {
        single<HttpDownloader> {
            val queueModeFlow = settingsRepository.mediaCacheSettings.flow
                .map { it.downloadQueueMode }
                .distinctUntilChanged()
            // 恢复持久化下载前就需要生效, 避免恢复时以默认模式起跑一批任务.
            val initialQueueMode = runBlocking { queueModeFlow.first() }
            KtorPersistentHttpDownloader(
                dao = database.httpCacheDownloadStateDao(),
                client = get<HttpClientProvider>().getMediaDownloadClient(),
                fileSystem = SystemFileSystem,
                baseSaveDir = get<MediaSaveDirProvider>().saveDir
                    .let { Path(it).resolve(HttpMediaCacheEngine.MEDIA_CACHE_DIR) },
                scope = coroutineScope,
                initialQueueMode = initialQueueMode,
            ).also { downloader ->
                coroutineScope.launch {
                    queueModeFlow.collect { mode ->
                        downloader.setQueueMode(mode)
                    }
                }
            }
        }

        single<MediaDownloadManager> {
            val id = MediaDownloadManager.LOCAL_FS_MEDIA_SOURCE_ID
            val engines = get<TorrentManager>().engines
            val metadataStore = getContext().dataStores.mediaCacheMetadataStore

            MediaDownloadManager(
                storages = buildList(capacity = engines.size) {
                    /*if (currentAniBuildConfig.isDebug) {
                        // 注意, 这个必须要在第一个, 见 [DefaultTorrentManager.engines] 注释
                        add(
                            @Suppress("DEPRECATION")
                            TorrentMediaCacheStorage(
                                mediaSourceId = "test-in-memory",
                                store = metadataStore,
                                engine = DummyMediaCacheEngine("test-in-memory"),
                                "[debug]dummy",
                                coroutineScope.childScopeContext(),
                            ),
                        )
                    }*/
                    for (engine in engines) {
                        val isPikPak = engine.type == TorrentEngineType.PikPak
                        add(
                            @Suppress("DEPRECATION")
                            TorrentMediaCacheStorage(
                                mediaSourceId = id,
                                store = metadataStore,
                                torrentEngine = TorrentMediaCacheEngine(
                                    mediaSourceId = id,
                                    engineKey = MediaCacheEngineKey(engine.type.id),
                                    torrentEngine = engine,
                                    // PikPak runs in-process and must not start Android's BT foreground service.
                                    engineAccess = if (isPikPak) AlwaysUseTorrentEngineAccess else get(),
                                    dao = database.torrentCacheInfoDao(),
                                    baseSaveDirProvider = get(),
                                ),
                                displayName = "LocalTorrent",
                                parentCoroutineContext = coroutineScope.childScopeContext(),
                                engineAvailability = (engine as? PikPakEngine)?.availability ?: flowOf(true),
                                shareRatioLimitFlow = if (isPikPak) flowOf(0f)
                                else settingsRepository.anitorrentConfig.flow.map { it.shareRatioLimit },
                            ),
                        )
                    }
                    add(
                        @Suppress("DEPRECATION")
                        HttpMediaCacheStorage(
                            mediaSourceId = id,
                            store = metadataStore,
                            dao = database.httpCacheDownloadStateDao(),
                            httpEngine = get<HttpMediaCacheEngine>(),
                            displayName = "LocalWebM3u",
                            coroutineScope.childScopeContext(),
                        ),
                    )
                },
                backgroundScope = coroutineScope.childScope(),
                queueOrderStore = getContext().dataStores.downloadQueueOrderStore,
            )
        }
    } else {
        single<MediaDownloadManager> {
            MediaDownloadManager(
                storages = emptyList(),
                backgroundScope = coroutineScope.childScope(),
            )
        }
    }

    // Media source services
    single<MediaSourceCodecManager> {
        MediaSourceCodecManager()
    }
    single<MediaSourceManager> {
        MediaSourceManagerImpl(
            additionalSources = {
                get<MediaDownloadManager>().storages.map { it.cacheMediaSource }
            },
        )
    }
    single<MediaSourceSubscriptionUpdater> {
        val settings = koin.get<ProxyProvider>()
        val client = get<HttpClientProvider>().get(ScopedHttpClientUserAgent.ANI)
        MediaSourceSubscriptionUpdater(
            get<MediaSourceSubscriptionRepository>(),
            get<MediaSourceManager>(),
            get<MediaSourceCodecManager>(),
            requester = MediaSourceSubscriptionRequesterImpl(client, get<AniApiProvider>().subscriptionApi),
        )
    }

    // Caching
    single<MeteredNetworkDetector> { createMeteredNetworkDetector(getContext()) }
    single<SubjectDetailsStateFactory> { DefaultSubjectDetailsStateFactory() }
}

/**
 * 会在非 preview 环境调用. 用来初始化一些模块
 */
fun KoinApplication.startCommonKoinModule(
    context: Context,
    coroutineScope: CoroutineScope,
): KoinApplication {
    // Start the proxy provider very soon (before initialization of any other components)
    runBlocking {
        koin.get<SessionManager>().clearSessionIfAccessTokenExpired()
        // 在任何请求之前加载, 让发往 Ani 服务器的请求都带上安装 ID
        try {
            koin.get<InstallIdRepository>().load()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger("ani-startup").warn(e) { "Failed to load install id" }
        }
        // We have to block here to read the saved proxy settings
        when (val proxyProvider = koin.get<HttpClientProvider>()) {
            // compile-safe type cast
            is DefaultHttpClientProvider -> proxyProvider.startProxyListening(holdingInstanceMatrixSequence())
        }
    }
    // Now, the proxy settings is ready. Other components can use http clients.

    coroutineScope.launch {
        // Without media cache (TV) there is no HttpDownloader, and nothing below applies.
        val httpDownloader = koin.getOrNull<HttpDownloader>() ?: return@launch
        val startupLogger = logger("ani-startup")
        httpDownloader.init() // restore http download states first

        // Migration changes engine ownership and must finish before cache restoration dispatches
        // records. A migration failure is isolated so records remain restorable by their current engine.
        try {
            PikPakWebM3uCacheMigration(
                metadataStore = context.dataStores.mediaCacheMetadataStore,
                httpDao = koin.get<AniDatabase>().httpCacheDownloadStateDao(),
                torrentDao = koin.get<AniDatabase>().torrentCacheInfoDao(),
                baseSaveDirProvider = koin.get(),
                pikpakSaveDir = koin.get<PikPakEngine>().saveDir,
            ).migrate()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            startupLogger.warn(e) { "Failed to migrate legacy PikPak caches; restoring them as they are." }
        }

        try {
            koin.get<PikPakEngine>().sweepLeftoversOnStartup()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            startupLogger.warn(e) { "Failed to sweep leftover PikPak cloud objects on startup." }
        }

        val manager = koin.get<MediaDownloadManager>()
        for (storage in manager.storages) {
            storage.restorePersistedCaches()
        }
    }

    coroutineScope.launch {
        koin.get<MediaSourceSubscriptionUpdater>().updatePeriodically()
    }

    coroutineScope.launch {
        val currentSaves = context.dataStores.mediaSourceSaveStore.data.first()
        val defaultInstanceIds = MediaSourceSaves.Default.instances.map { it.instanceId }
        // 如果当前的数据源列表的 instance ids 都在默认列表里, 说明用户没有自定义过数据源, 直接写入默认源
        if (currentSaves.instances.all { it.instanceId in defaultInstanceIds }) {
            context.dataStores.mediaSourceSaveStore.updateData { MediaSourceSaves.Default }
        }
    }

    coroutineScope.launch {
        val peerFilterRepo = koin.get<PeerFilterSubscriptionRepository>()
        peerFilterRepo.updateOrLoadAll()
    }

    koin.get<SessionManager>().startBackgroundJob()
    return this
}

/**
 * 需要一直持有的 http client 实例列表
 */
private fun holdingInstanceMatrixSequence() = sequence {
    for (userAgent in ScopedHttpClientUserAgent.entries) {
        yield(
            HoldingInstanceMatrix(
                setOf(
                    UserAgentFeature.withValue(userAgent),
                    ServerListFeature.withValue(ServerListFeatureConfig.Default),
                    ConvertSendCountExceedExceptionFeature.withValue(true),
                ),
            ),
        )
    }

    yield(
        HoldingInstanceMatrix(
            setOf(
                UserAgentFeature.withValue(ScopedHttpClientUserAgent.ANI),
                ServerListFeature.withValue(ServerListFeatureConfig.Default),
                ConvertSendCountExceedExceptionFeature.withValue(true),
            ),
        ),
    )
}

fun createAppRootCoroutineScope(): CoroutineScope {
    val logger = logger("ani-root")
    return CoroutineScope(
        CoroutineExceptionHandler { coroutineContext, throwable ->
            logger.warn(throwable) {
                "Uncaught exception in coroutine $coroutineContext"
            }
        } + SupervisorJob() + Dispatchers.Default,
    )
}
