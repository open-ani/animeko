/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.episode

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.him188.ani.app.data.models.episode.displayName
import me.him188.ani.app.data.repository.media.SelectorMediaSourceEpisodeCacheRepository
import me.him188.ani.app.data.repository.player.EpisodePlayHistoryRepository
import me.him188.ani.app.domain.cast.CastDevice
import me.him188.ani.app.domain.cast.CastPlayerFactory
import me.him188.ani.app.domain.cast.danmaku.CastDanmaku
import me.him188.ani.app.domain.foundation.LoadError
import me.him188.ani.app.domain.media.fetch.MediaFetchSession
import me.him188.ani.app.domain.media.fetch.MediaSourceManager
import me.him188.ani.app.domain.media.fetch.createFetchFetchSession
import me.him188.ani.app.domain.media.resolver.toEpisodeMetadata
import me.him188.ani.app.domain.media.selector.MediaSelector
import me.him188.ani.app.domain.media.selector.MediaSelectorSourceTiers
import me.him188.ani.app.domain.media.selector.PlaybackSourceMemory
import me.him188.ani.app.domain.media.selector.SelectOrigin
import me.him188.ani.app.domain.mediasource.GetMediaSelectorSourceTiersUseCase
import me.him188.ani.app.domain.player.ExtensionException
import me.him188.ani.app.domain.player.PlaybackSourceObserver
import me.him188.ani.app.domain.player.PlayerExtensionManager
import me.him188.ani.app.domain.player.VideoLoadingState
import me.him188.ani.app.domain.player.analytics.EpisodeFlowExtension
import me.him188.ani.app.domain.player.analytics.PlayFlowFetchObserver
import me.him188.ani.app.domain.player.analytics.PlayFlowMediaLoadListener
import me.him188.ani.app.domain.player.analytics.PlayFlowRecorder
import me.him188.ani.app.domain.player.analytics.PlayFlowStep
import me.him188.ani.app.domain.player.analytics.PlaybackFlowExtension
import me.him188.ani.app.domain.player.extension.EpisodePlayerExtensionFactory
import me.him188.ani.app.domain.player.extension.ExtensionBackgroundTaskScope
import me.him188.ani.app.domain.player.extension.PlayerExtension
import me.him188.ani.app.domain.player.extension.PlayerExtensionEvent
import me.him188.ani.app.domain.player.extension.SwitchMediaOnPlayerErrorExtension
import me.him188.ani.app.domain.usecase.GlobalKoin
import me.him188.ani.app.domain.watchtogether.PlaybackAutomationGate
import me.him188.ani.app.platform.MeteredNetworkDetector
import me.him188.ani.app.videoplayer.RoutedMediampPlayer
import me.him188.ani.datasources.api.Media
import me.him188.ani.utils.analytics.Analytics
import me.him188.ani.utils.analytics.AnalyticsEvent.Companion.EpisodeSwitch
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.warn
import org.koin.core.Koin
import org.openani.mediamp.MediaStatus
import org.openani.mediamp.MediampPlayer
import kotlin.concurrent.Volatile
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.TimeSource


/**
 * 用于管理单个番剧集数（episode）的数据获取、媒体资源选择与播放流程，并在内部协调这些流程的切换和更新。
 *
 * 要查看有关剧集 查询-选择-播放 架构的详细信息，请参阅 PR 文档 [#1439](https://github.com/open-ani/animeko/pull/1439).
 *
 * ### 主要功能
 * - **获取与维护 Episode 数据**：通过 [EpisodeSession] 提供 [SubjectEpisodeInfoBundle]、[MediaFetchSession]、[MediaSelector] 等播放时需要的数据.
 * - **播放器扩展管理**：可在播放流程中加载多个 [EpisodePlayerExtensionFactory] 提供的扩展, 例如自动连播. 详见 [PlayerExtension]
 * - **切换 Episode**：调用 [switchEpisode] 切换到新的 `episodeId`，会关闭旧的 [EpisodeSession] 并重置播放器状态。
 * - **投屏**：调用 [castTo] 把播放交给一台投屏设备或收回本机, 当前资源在新的路由上从原位置继续播放。
 * - **UI 生命周期对接**：在 [onUIReady] 时机启动需要依赖 UI 就绪的后台任务，例如部分扩展初始化。
 *
 * ### 生命周期
 * 1. **初始化**：初始化提供 [isInitialized], 将会为它创建一个 [EpisodeSession]. 但不会立即启动任何后台任务. 需要等待 [onUIReady] 时才会启动.
 * 2. **切换 episode**：在需要切换到新的 episode 时调用 [switchEpisode]。旧的 [EpisodeSession] 及其所有后台协程会被停止，新的 episode 会重新开始资源加载与播放流程。
 *
 * ### 注意 [UnsafeEpisodeSessionApi]
 * 如果在 `combine` 多个 flow 时（例如 [episodeSessionFlow]、[infoBundleFlow]、[mediaFetchSessionFlow] 等），要注意可能会出现数据不一致的情况。
 * 当 [switchEpisode] 被调用后，一些 Flow 可能仍在处理旧的数据或在协程中引用旧的 `episodeId`。若要安全地组合多个 Flow，请务必在同一个 [EpisodeSession] 上进行或参照注解文档 [UnsafeEpisodeSessionApi]。
 */
class EpisodeFetchSelectPlayState(
    val subjectId: Int,
    initialEpisodeId: Int,
    player: MediampPlayer,
    private val backgroundScope: CoroutineScope,
    extensions: List<EpisodePlayerExtensionFactory<*>>,
    private val koin: Koin = GlobalKoin,
    private val sharingStarted: SharingStarted = SharingStarted.WhileSubscribed(),
    private val mainDispatcher: CoroutineContext = Dispatchers.Main.immediate,
    private val analyticsContext: AnalyticsContext = object : AnalyticsContext {},
    /**
     * 本播放页的加载流程埋点记录器. 页面 (ViewModel) 创建它并在进入页面时记录 `enter`; 这里为每个 [EpisodeSession] 分配剧集尝试.
     */
    val playFlow: PlayFlowRecorder = PlayFlowRecorder(subjectId),
    /**
     * 本机播放器打开网络资源的期限 ([PlayerOpenDeadline.timeout]), 每次加载资源时读取; 返回 `null` 表示不设期限.
     *
     * 只有打开网络资源可能永远不结束的播放器后端 (mpv) 需要它, 其他后端用默认值. 到期后是放弃并换源还是只提示连接较慢,
     * 见 [shouldGiveUpOpening]. 只有页面装有 [SwitchMediaOnPlayerErrorExtension] 时才会放弃, 由它在超时后换源.
     */
    private val playerOpenTimeout: () -> Duration? = { null },
    private val playbackTimeSource: TimeSource = TimeSource.Monotonic,
) {
    /** 本播放页共享的在线线路运行记录，生命周期长于单集会话。 */
    val playbackSourceMemory = PlaybackSourceMemory()

    interface AnalyticsContext {
        suspend fun isFullscreen(): Boolean? = false
    }

    private val selectorCacheRepo by koin.inject<SelectorMediaSourceEpisodeCacheRepository>()
    private val mediaSourceManager by koin.inject<MediaSourceManager>()
    private val playHistoryRepository by koin.inject<EpisodePlayHistoryRepository>()
    private val automationGate by koin.inject<PlaybackAutomationGate>()
    private val getSourceTiers: GetMediaSelectorSourceTiersUseCase? by lazy { koin.getOrNull<GetMediaSelectorSourceTiersUseCase>() }
    private val castPlayerFactory: CastPlayerFactory? by lazy { koin.getOrNull<CastPlayerFactory>() }

    /**
     * 可以切换播放路由的播放器. 传入的播放器不是 [RoutedMediampPlayer] 时不支持投屏.
     */
    private val routedPlayer: RoutedMediampPlayer? = player as? RoutedMediampPlayer

    /**
     * 请求的播放路由. [LoadMediaOnSelectExtension] 在加载资源前把它应用到 [routedPlayer].
     *
     * @param generation 每次 [castTo] 递增, 对同一台设备重新投屏也算一次新的请求.
     */
    private data class CastRoute(val generation: Int, val device: CastDevice?)

    private val castRouteFlow = MutableStateFlow(CastRoute(generation = 0, device = null))

    /** 已应用到 [routedPlayer] 的 [CastRoute.generation]. 只在加载资源的协程里读写. */
    private var appliedCastRouteGeneration = 0

    /** 投屏时画进画面的弹幕, 见 [setCastDanmaku]. 加载资源时读取. */
    @Volatile
    private var castDanmaku: Flow<CastDanmaku?>? = null

    private val _castDeviceFlow = MutableStateFlow<CastDevice?>(null)

    /**
     * 正在投屏到的设备, 在本机播放时为 `null`. [castTo] 后立即更新, 此时设备可能尚未开始播放:
     * 加载状态与错误照常通过 [PlayerSession.videoLoadingState] 和播放器状态给出.
     */
    val castDeviceFlow: StateFlow<CastDevice?> = _castDeviceFlow.asStateFlow()

    /**
     * 是否支持投屏, 即 [castTo] 是否有效.
     */
    val isCastSupported: Boolean get() = routedPlayer != null && castPlayerFactory != null

    /**
     * 把播放交给 [device], 传 `null` 收回本机.
     *
     * 当前资源在新的路由上从原位置继续播放; 之后切换资源或剧集也都在这个路由上播放, 直到再次调用本方法.
     * 对正在投屏的设备再次调用会重新连接它. 还没有选择资源时只记下路由, 选择资源后生效.
     */
    fun castTo(device: CastDevice?) {
        if (!isCastSupported) return
        if (device == null && castRouteFlow.value.device == null) return
        _castDeviceFlow.value = device
        castRouteFlow.update { it.copy(generation = it.generation + 1, device = device) }
    }

    /**
     * 设置投屏时画进画面的弹幕, 传 `null` 表示不带弹幕. 流里的 `null` 表示弹幕还在加载.
     *
     * 带不带弹幕决定了设备拿到的是哪一个地址 (转码的结果, 或者原来的媒体), 所以正在投屏时改变它会重新加载当前资源,
     * 从原位置继续播放. 流里的弹幕更新则不需要重新加载: 转码会用上新的弹幕.
     */
    fun setCastDanmaku(danmaku: Flow<CastDanmaku?>?) {
        if (castDanmaku === danmaku) return
        castDanmaku = danmaku
        // 在本机播放时与弹幕无关, 不重新加载; 下次投屏时自然用上
        castRouteFlow.update { if (it.device == null) it else it.copy(generation = it.generation + 1) }
    }

    /**
     * 最新的数据源阶级, 供埋点读取. 从 [onUIReady] 起收集.
     */
    private val latestSourceTiers = MutableStateFlow<MediaSelectorSourceTiers?>(null)

    /**
     * 观察条目级查询会话, 记录每轮查询的逐源结果.
     */
    private val fetchObserver = PlayFlowFetchObserver(playFlow, backgroundScope)

    /**
     * 条目级查询会话, 各集共用: 切集只重建选择器, 不重新查询.
     */
    private val fetchSessions = SubjectMediaFetchSessions(
        backgroundScope,
        createSession = { request -> mediaSourceManager.createFetchFetchSession(flowOf(request)) },
        onSessionCreated = fetchObserver::onSessionCreated,
        onSessionReused = fetchObserver::onSessionReused,
    )

    private val _episodeSessionFlow = MutableStateFlow(
        newEpisodeSession(initialEpisodeId, EpisodeSwitchTrigger.ENTER),
    )

    /**
     * A flow of [EpisodeSession].
     * TODO Document
     */
    val episodeSessionFlow: StateFlow<EpisodeSession> = _episodeSessionFlow.asStateFlow()

    val playerSession = PlayerSession(
        player,
        koin,
        backgroundScope,
        mainDispatcher,
    )

    private val extensionManager by lazy {
        val intrinsicExtensions = listOf(
            EpisodePlayerExtensionFactory { context, _ ->
                LoadMediaOnSelectExtension { episodeId ->
                    backgroundScope.launch { context.broadcast(MediaLoadedEvent(episodeId)) }
                }
            },
            EpisodeFlowExtension.Factory(fetchObserver::describeSearchStart) { latestSourceTiers.value },
            PlaybackFlowExtension,
        )

        PlayerExtensionManager(
            intrinsicExtensions + extensions,
            this, koin,
        ) // leaking 'this', but should be fine
    }

    private val switchEpisodeLock = Mutex()

    /**
     * Switch to a new episode.
     *
     * This function flushes all background tasks and starts new ones.
     *
     * @param trigger 切集的发起方, 记入埋点. 目标与当前集相同时视为重试 ([EpisodeSwitchTrigger.RETRY]).
     */
    suspend fun switchEpisode(episodeId: Int, trigger: EpisodeSwitchTrigger = EpisodeSwitchTrigger.MANUAL) {
        val leaving = _episodeSessionFlow.value
        val isFullscreen = analyticsContext.isFullscreen()
        Analytics.recordEvent(
            EpisodeSwitch,
            buildMap {
                put("subject_id", subjectId)
                put("episode_id", episodeId)
                put("is_fullscreen", isFullscreen)
                putAll(playFlow.legacyProperties(leaving.playFlowEpisode))
            },
        )

        currentCoroutineContext()[InSwitchEpisode]?.let { element ->
            error(
                "Recursive switchEpisode call detected. " +
                        "You wanted to switch to $episodeId, while you are already switching to ${element.newEpisodeId}.",
            )
        }

        /**
         * Caution: switchEpisode maybe called from a session scope task that was launched from [PlayerExtension.onStart].
         *
         * At step 1 we close the scope. This will cancel all session scope tasks, including the current one running this line of code.
         *
         * So we launch a new coroutine to do the actual work.
         */
        backgroundScope.launch {
            switchEpisodeLock.withLock {
                withContext(InSwitchEpisode(episodeId)) {
                    // 1. 停止上一个 episode 生命周期内的所有后台任务.
                    logger.info { "SwitchEpisode($episodeId): Stopping previous scope" }
                    _episodeSessionFlow.value.sessionScope.coroutineContext.job.cancelAndJoin()

                    // 2. 暂停播放, '冻结'播放器状态. 此时还不能 stop, 因为要调用扩展.
                    logger.info { "SwitchEpisode($episodeId): Pausing player" }
                    withContext(mainDispatcher) {
                        // 按播放意图判断: 缓冲中也应当暂停 (v1 只在 PLAYING 时暂停, 是个缺陷)
                        if (player.state.value.playWhenReady) {
                            player.pause()
                        }
                    }

                    // 3. 调用扩展, 使用旧播放器的状态.
                    logger.info { "SwitchEpisode($episodeId): Calling extension onBeforeSwitchEpisode" }
                    extensionManager.call {
                        it.onBeforeSwitchEpisode(episodeId)
                    }

                    // 4. 停止播放器, 清空播放器状态.
                    logger.info { "SwitchEpisode($episodeId): Stopping player" }
                    playerSession.stopPlayback()

                    // 5. 创建新的 fetchSelectSession
                    logger.info { "SwitchEpisode($episodeId): Propagate newEpisodeSession" }
                    val newSession = newEpisodeSession(
                        episodeId,
                        if (episodeId == leaving.episodeId) EpisodeSwitchTrigger.RETRY else trigger,
                        isFullscreen,
                    )
                    _episodeSessionFlow.value = newSession

                    // 6. Suspend until background tasks are started.
                    logger.info { "SwitchEpisode($episodeId): Start background tasks" }
                    newSession.startSessionScopeTasks()

                    logger.info { "SwitchEpisode($episodeId): Complete" }
                }
            }
        }.join()
    }

    /**
     * 创建新的 [EpisodeSession], 同时开始一次新的剧集尝试并记录 `enter`.
     */
    private fun newEpisodeSession(
        episodeId: Int,
        trigger: EpisodeSwitchTrigger,
        isFullscreen: Boolean? = null,
    ): EpisodeSession {
        val episode = playFlow.nextEpisodeAttempt(episodeId)
        playFlow.record(PlayFlowStep.ENTER, episode) {
            put("trigger", trigger.analyticsValue)
            put("is_fullscreen", isFullscreen)
        }
        return EpisodeSession(
            subjectId,
            episodeId,
            koin,
            backgroundScope.coroutineContext,
            sharingStarted,
            fetchSessions,
            playFlowEpisode = episode,
        )
    }

    private val uiReady = CompletableDeferred<Unit>()

    fun onUIReady() {
        if (uiReady.complete(Unit)) {
            koin.getOrNull<MeteredNetworkDetector>()?.let { detector ->
                backgroundScope.launch {
                    detector.networkEnvironmentFlow.collect(playbackSourceMemory::updateEnvironment)
                }
            }
            getSourceTiers?.let { useCase ->
                backgroundScope.launch {
                    useCase().collect { latestSourceTiers.value = it }
                }
            }
        }

        /**
         * Check if we need to startBackgroundTasks. This is needed, because initial value of [_episodeSessionFlow] does not call startBackgroundTasks.
         */
        episodeSessionFlow.value.let { session ->
            if (!session.sessionScopeTasksStarted.value) {
                backgroundScope.launch {
                    session.startSessionScopeTasks() // Will check again if backgroundTasksStarted so thread-safe.
                }
            }
        }

        // 清除已过期的 web 源搜索缓存. 与启动查询无关 (读取本身就会过滤过期行), 因此不阻塞 session 启动.
        backgroundScope.launch {
            selectorCacheRepo.purgeExpired()
        }
    }

    /**
     * Called when view model is cleared
     */
    suspend fun onClose() {
        playbackSourceMemory.clear()
        extensionManager.call { it.onClose() }
        playerSession.stopPlayback()
        fetchObserver.close()
        fetchSessions.close()
        // 未过期的缓存会保留, 短暂退出后重进播放页仍可复用; 这里只是顺手回收已过期的行.
        selectorCacheRepo.purgeExpired()
    }

    /**
     * @see EpisodeSession.restartLoad
     */
    fun restartLoad() {
        episodeSessionFlow.value.restartLoad()
    }

    private suspend fun EpisodeSession.startSessionScopeTasks() {
        /**
         * Session-scope tasks are non-stopping, and is not aware of app lifecycle.
         * They must only be launched when the user is viewing the page.
         */
        uiReady.await()

        if (sessionScopeTasksStarted.getAndUpdate { true }) {
            return // already started
        }
        val episodeSession = this

        // We've set backgroundTasksStarted = true, so we must ensure tasks are launched (i.e. this coroutine not cancelled)
        withContext(NonCancellable) {
            // Start all extensions in session's scope.
            extensionManager.call { extension ->
                extension.onStart(episodeSession, ExtensionBackgroundTaskScopeImpl(extension, sessionScope))
            }
        }
    }

    private class ExtensionBackgroundTaskScopeImpl(
        private val extension: PlayerExtension,
        private val scope: CoroutineScope,
    ) : ExtensionBackgroundTaskScope {
        override fun launch(subName: String, block: suspend CoroutineScope.() -> Unit): Job {
            return scope.launch(
                CoroutineName(extension.name + "." + subName),
                start = CoroutineStart.UNDISPATCHED, // TODO
            ) {
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    throw ExtensionException(
                        "Unhandled exception in background scope from task '$subName' launched by extension '$extension'",
                        e,
                    )
                }
            }
        }
    }

    /**
     * An intrinsic extension that is automatically and forcefully added to the extension manager.
     *
     * This extension calls [PlayerSession.loadMedia] when a new media is selected,
     * starting at the remembered progress of the episode (see [startPositionMillis]).
     */
    private inner class LoadMediaOnSelectExtension(
        private val onMediaLoaded: (episodeId: Int) -> Unit = { }
    ) : PlayerExtension("LoadMediaOnSelect") {
        override fun onStart(episodeSession: EpisodeSession, backgroundTaskScope: ExtensionBackgroundTaskScope) {
            backgroundTaskScope.launch("LoadMediaOnSelect") {
                episodeSessionFlow.collectLatest { episodeSession ->
                    // 本集上一次加载是否因为打开超时被放弃. 下面的加载一次只有一个, 前一个结束后才开始下一个.
                    var previousLoadOpenTimedOut = false
                    episodeSession.fetchSelectFlow.collectLatest fetchSelect@{ fetchSelect ->
                        if (fetchSelect == null) return@fetchSelect

                        // `filterNotNull()` is needed. Even when media is unselect, we should not stop the player.
                        // 播放路由变化时重新加载当前资源, 让它在新的路由上播放.
                        combine(
                            fetchSelect.mediaSelector.selected.filterNotNull(),
                            castRouteFlow,
                        ) { media, route -> media to route }.collectLatest { (media, route) ->
                            val infoBundle = episodeSession.infoBundleFlow
                                .filterNotNull()
                                .first()
                            val episodeInfo = infoBundle.episodeInfo

                            val routeChanged = route.generation != appliedCastRouteGeneration
                            // 只是换了路由时接着当前位置播放, 而不是回到上次保存的进度
                            val handoffPositionMillis = if (routeChanged) loadedPositionMillisOrNull() else null
                            callOnBeforeLoadMedia(episodeSession)
                            if (routeChanged) {
                                applyCastRoute(route)
                            }
                            val attempt = playbackSourceMemory.beginAttempt(episodeInfo.episodeId, media)
                            val observer = PlaybackSourceObserver(playbackSourceMemory, playbackTimeSource)
                            val ready = CompletableDeferred<Boolean>()
                            try {
                                coroutineScope {
                                    launch {
                                        if (ready.await()) observer.observe(player, attempt)
                                    }
                                    val analytics = PlayFlowMediaLoadListener(playFlow, episodeSession.playFlowEpisode, media) {
                                        // 切集时第 1 步就取消 session scope, 此时 episodeSessionFlow 里还是旧 session; 用户换源只取消内层的收集, scope 仍然活着
                                        when {
                                            !backgroundScope.isActive -> "left_page"
                                            !episodeSession.sessionScope.isActive -> "episode_switched"
                                            else -> "user_switched"
                                        }
                                    }
                                    playerSession.loadMedia(
                                        media,
                                        episodeInfo.toEpisodeMetadata(),
                                        handoffPositionMillis ?: startPositionMillis(episodeInfo.episodeId),
                                        reuseResolved = routeChanged,
                                        displayTitle = listOf(
                                            infoBundle.subjectInfo.displayName,
                                            episodeInfo.sort.toString(),
                                            episodeInfo.displayName,
                                        ).filter { it.isNotBlank() }.joinToString(" "),
                                        castDanmaku = castDanmaku,
                                        openDeadline = openDeadlineFor(episodeSession, fetchSelect, media, previousLoadOpenTimedOut),
                                        listener = observer.loadListener(analytics, attempt, ready),
                                    )
                                    previousLoadOpenTimedOut =
                                        playerSession.videoLoadingState.value is VideoLoadingState.OpenTimedOut
                                    onMediaLoaded(episodeInfo.episodeId)
                                }
                            } finally {
                                playbackSourceMemory.finishAttempt(attempt)
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * 加载 [media] 时的打开期限 ([PlayerOpenDeadline]), 没有配置期限 ([playerOpenTimeout]) 时为 `null`. 到期后放不放弃见 [shouldGiveUpOpening].
     */
    private fun openDeadlineFor(
        episodeSession: EpisodeSession,
        fetchSelect: MediaFetchSelectBundle,
        media: Media,
        previousLoadOpenTimedOut: Boolean,
    ): PlayerOpenDeadline? {
        val timeout = playerOpenTimeout() ?: return null
        return PlayerOpenDeadline(timeout) {
            shouldGiveUpOpening(episodeSession, fetchSelect, media, previousLoadOpenTimedOut)
        }
    }

    /**
     * 播放器过了期限还没有打开 [media] 时, 是否放弃它. 在到期时判断, 三个条件都满足才放弃, 否则只提示连接较慢, 继续等待:
     *
     * - [media] 是自动选中的. 用户自己选的资源再慢也是用户要看的.
     * - 本集上一次加载不是因为打开超时被放弃的 ([previousLoadOpenTimedOut] 为 `false`). 连续两个资源都打不开,
     *   更可能是网络整体慢, 而不是资源坏了: 再放弃只会让每个资源都等满期限后被换掉, 最后什么都播不了.
     *   打开期间 mpv 不报告下载进度, 分不出慢和卡住, 所以一集里连续的超时只放弃一次.
     * - 放弃后真的会换源: [SwitchMediaOnPlayerErrorExtension] 现在能为它找到替代 ([SwitchMediaOnPlayerErrorExtension.replacementFor]),
     *   即打开了 "播放失败时自动切换", 偏好类型是在线, 并且还有没试过的在线资源. 没有可换的时候放弃没有用处,
     *   只会把一个再等等也许就能播放的资源变成报错.
     */
    private suspend fun shouldGiveUpOpening(
        episodeSession: EpisodeSession,
        fetchSelect: MediaFetchSelectBundle,
        media: Media,
        previousLoadOpenTimedOut: Boolean,
    ): Boolean {
        val keepWaitingReason = when {
            fetchSelect.mediaSelector.selectedOriginOf(media) != SelectOrigin.AUTOMATIC -> "it was not selected automatically"
            previousLoadOpenTimedOut -> "the previous media of this episode did not open in time either"
            else -> {
                val switcher = extensionManager.extensions.firstNotNullOfOrNull { it as? SwitchMediaOnPlayerErrorExtension }
                val replacement = switcher?.replacementFor(episodeSession, fetchSelect, media)
                if (replacement != null) {
                    logger.info { "Giving up opening ${media.mediaId}, it will be replaced by ${replacement.mediaId}" }
                    return true
                }
                "there is no other media to switch to"
            }
        }
        logger.info { "Keep waiting for the player to open ${media.mediaId}: $keepWaitingReason" }
        return false
    }

    /**
     * 播放器已加载媒体且尚未播完时的播放位置, 否则为 `null`.
     */
    private fun loadedPositionMillisOrNull(): Long? {
        val player = playerSession.player
        if (player.state.value.mediaStatus != MediaStatus.Ready) return null
        return player.currentPositionMillis.value
    }

    /**
     * 把 [routedPlayer] 切到 [route]. 原路由上的播放随之停止, 调用方接着在新路由上加载资源.
     */
    private suspend fun applyCastRoute(route: CastRoute) {
        val routedPlayer = routedPlayer ?: return
        withContext(mainDispatcher) {
            routedPlayer.routeTo(
                route.device?.let { castPlayerFactory?.create(it, backgroundScope.coroutineContext) },
            )
        }
        appliedCastRouteGeneration = route.generation
    }

    /**
     * 出错的扩展只记录日志: 保存进度失败等不应妨碍加载新选择的 media, 也不应跳过其他扩展.
     */
    private suspend fun callOnBeforeLoadMedia(episodeSession: EpisodeSession) {
        for (extension in extensionManager.extensions) {
            try {
                extension.onBeforeLoadMedia(episodeSession)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn(e) { "Extension ${extension.name} failed in onBeforeLoadMedia" }
            }
        }
    }

    /**
     * 起播位置: 本集记忆的播放进度. 播放器直接在这里打开, 不先从头起播再跳转 (见 [PlayerSession.loadMedia]).
     *
     * 进度只在这里读取, 并且在 [PlayerExtension.onBeforeLoadMedia] 之后: 换源时 RememberPlayProgressExtension
     * 在那里保存旧资源的进度, 新资源因此从换源时的位置继续.
     * 一起看时进度由房间同步, 不续播. 读取失败时从头播放.
     */
    private suspend fun startPositionMillis(episodeId: Int): Long {
        if (automationGate.suppressed.value) return 0L
        return try {
            playHistoryRepository.getResumePositionMillisByEpisodeId(episodeId) ?: 0L
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "Failed to read play progress of episode $episodeId, starting from the beginning" }
            0L
        }
    }

    private companion object {
        private val logger = logger<EpisodeFetchSelectPlayState>()
    }

    /**
     * Event of intrinsic [LoadMediaOnSelectExtension] to indicate that the current media is loaded into player.
     */
    class MediaLoadedEvent(val episodeId: Int) : PlayerExtensionEvent
}

/**
 * 一次剧集切换 (或进入播放页) 的发起方, 作为 `play_flow enter` 事件的 `trigger`.
 */
enum class EpisodeSwitchTrigger(val analyticsValue: String) {
    /** 进入播放页. */
    ENTER("open"),

    /** 用户在页内切集. */
    MANUAL("switch_episode"),

    /** 自动连播. */
    AUTO_NEXT("auto_next"),

    /** 重新加载当前集 (TV 的重试). */
    RETRY("retry"),
}

/**
 * A flow of the error that occurred during the loading of [infoBundleFlow].
 */
@UnsafeEpisodeSessionApi
val EpisodeFetchSelectPlayState.infoLoadErrorFlow: Flow<LoadError?> get() = episodeSessionFlow.flatMapLatest { it.infoLoadErrorStateFlow }

/**
 * Combined subject- and episode-related details.
 *
 * Flow re-emits (almost immediately) when [episode switches][EpisodeFetchSelectPlayState.switchEpisode].
 *
 * When an error occurs, the flow emits `null`, and the error can be observed from [infoLoadErrorFlow].
 */
@UnsafeEpisodeSessionApi
val EpisodeFetchSelectPlayState.infoBundleFlow get() = episodeSessionFlow.flatMapLatest { it.infoBundleFlow }

@UnsafeEpisodeSessionApi
val EpisodeFetchSelectPlayState.mediaFetchSessionFlow: Flow<MediaFetchSession?>
    get() = episodeSessionFlow.flatMapLatest { it.fetchSelectFlow }.map { it?.mediaFetchSession }

@UnsafeEpisodeSessionApi
val EpisodeFetchSelectPlayState.mediaSelectorFlow: Flow<MediaSelector?>
    get() = episodeSessionFlow.flatMapLatest { it.fetchSelectFlow }.map { it?.mediaSelector }

@UnsafeEpisodeSessionApi
val EpisodeFetchSelectPlayState.episodeIdFlow get() = episodeSessionFlow.map { it.episodeId }

val EpisodeFetchSelectPlayState.player get() = playerSession.player

/**
 * Gets the episodeId at the current moment.
 */
@UnsafeEpisodeSessionApi
suspend fun EpisodeFetchSelectPlayState.getCurrentEpisodeId(): Int {
    return episodeIdFlow.first()
}


/**
 * Marks an API as unsafe to use when collecting from multiple flows marked with this annotation.
 *
 * - If you are collecting a [EpisodeFetchSelectPlayState.episodeSessionFlow] flow, calling this method is safe, and you can opt in [UnsafeEpisodeSessionApi].
 * - If you are collecting a flatmap-ed flow from [EpisodeFetchSelectPlayState.episodeSessionFlow], it's NOT safe to call this method.
 *
 * Example of WRONG use-case:
 * ```
 * episodeSession.flatMapLatest { it.fetchSelectFlow }.collectLatest { fetchSelect ->
 *     fetchSelect.mediaSelectorFlow.filterNotNull().flatMapLatest { it.selected }.collectLatest { media ->
 *         // Selected media has changed, let's save user's preferences!
 *         val episodeId = getCurrentEpisodeId() // WRONG.
 *         savePreference(episodeId, media.mediaProperties)
 *     }
 * }
 * ```
 *
 * In the above example, your code works fine if nobody is calling [EpisodeFetchSelectPlayState.switchEpisode].
 * However, if there do, your `getCurrentEpisodeId()` may receive a new episodeId. So you end up saving the preference for the new episode.
 *
 * A correct way to do this is to `collectLatest` from [EpisodeFetchSelectPlayState.episodeSessionFlow] directly.
 *
 * ```
 * episodeSession.collectLatest { session ->
 *     session.mediaSelectorFlow.flatMapLatest { it.mediaSelector.selected }.collectLatest { media ->
 *         val episodeId = session.episodeId // Correct. We are using the episodeId from the session that you are observing mediaSelectorFlow from.
 *         savePreference(episodeId, media.mediaProperties)
 *     }
 * }
 * ```
 */
@RequiresOptIn(
    message = "This flow API is unsafe for use. When you collect from multiple flows marked with this annotation, you may see inconsistent (old) data from one flow." +
            "You must not combine these unsafe flows. If you need to combine them, use flows from fetchSelectSession",
    level = RequiresOptIn.Level.ERROR,
)
annotation class UnsafeEpisodeSessionApi


/**
 * A context element that indicates that the coroutine is in the process of switching episodes [EpisodeFetchSelectPlayState.switchEpisode].
 */
private class InSwitchEpisode(
    val newEpisodeId: Int,
) : AbstractCoroutineContextElement(InSwitchEpisode) {
    companion object Key : CoroutineContext.Key<InSwitchEpisode>
}
