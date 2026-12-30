/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.episode

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import me.him188.ani.app.data.models.preference.HlsAdFilteringMode
import me.him188.ani.app.data.models.preference.VideoScaffoldConfig
import me.him188.ani.app.domain.cast.CastMediaOptions
import me.him188.ani.app.domain.cast.CastMediampPlayer
import me.him188.ani.app.domain.cast.danmaku.CastDanmaku
import me.him188.ani.app.domain.cast.isCastDeviceUnreachable
import me.him188.ani.app.domain.media.hls.HlsPlaybackOptions
import me.him188.ani.app.domain.media.hls.HlsPlaybackPreparer
import me.him188.ani.app.domain.media.hls.HlsPlaybackProxySession
import me.him188.ani.app.domain.media.player.data.MediaDataProvider
import me.him188.ani.app.domain.media.player.prefetch.MediaPrefetchController
import me.him188.ani.app.domain.media.fetch.MediaFetchSession
import me.him188.ani.app.domain.media.player.data.TorrentMediaData
import me.him188.ani.app.domain.media.resolver.EpisodeMetadata
import me.him188.ani.app.domain.media.resolver.MediaResolutionException
import me.him188.ani.app.domain.media.resolver.MediaResolver
import me.him188.ani.app.domain.media.resolver.MediaSourceOpenException
import me.him188.ani.app.domain.media.resolver.OpenFailures
import me.him188.ani.app.domain.media.resolver.ResolutionFailures
import me.him188.ani.app.domain.media.resolver.TorrentBackedMediaDataProvider
import me.him188.ani.app.domain.media.resolver.UnsupportedMediaException
import me.him188.ani.app.domain.media.selector.MediaSelector
import me.him188.ani.app.domain.mediasource.MediaSourceTags
import me.him188.ani.app.domain.mediasource.instance.GetMediaSourceInstancesUseCase
import me.him188.ani.app.domain.player.MediaLoadResult
import me.him188.ani.app.domain.player.VideoLoadingState
import me.him188.ani.app.domain.settings.GetVideoScaffoldConfigUseCase
import me.him188.ani.app.videoplayer.RoutedMediampPlayer
import me.him188.ani.datasources.api.Media
import me.him188.ani.utils.logging.error
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.warn
import org.koin.core.Koin
import org.openani.mediamp.MediampPlayer
import org.openani.mediamp.PlaybackException
import org.openani.mediamp.errorOrNull
import org.openani.mediamp.source.MediaData
import org.openani.mediamp.source.UriMediaData
import kotlin.concurrent.Volatile
import kotlin.coroutines.CoroutineContext
import kotlin.time.TimeSource

class MediaFetchSelectBundle(
    val mediaFetchSession: MediaFetchSession,
    val mediaSelector: MediaSelector,
)

// episodeId 改变, 需要全部清空
// 如果 episodeId 不变, 但是 EpisodeCollectionInfo 变了, 只需要更新一些信息.

/**
 * PlayerSession 封装对 [MediampPlayer] 的控制. 主要是解析 Media 并播放: [loadMedia].
 *
 * [player] 是 [RoutedMediampPlayer] 并且正路由到投屏设备时, 媒体交给设备播放: 不经过只供本机访问的 HLS 代理,
 * 设备如何取得媒体由 [CastMediampPlayer] 决定, 也不受打开期限 ([PlayerOpenDeadline]) 约束.
 */
class PlayerSession(
    val player: MediampPlayer,
    koin: Koin,
    backgroundScope: CoroutineScope,
    private val mainDispatcher: CoroutineContext = Dispatchers.Main.immediate,
) {
    val mediaResolver: MediaResolver by koin.inject()
    private val hlsPlaybackPreparer: HlsPlaybackPreparer by koin.inject()
    private val getVideoScaffoldConfigUseCase: GetVideoScaffoldConfigUseCase by koin.inject()
    private val getMediaSourceInstancesUseCase: GetMediaSourceInstancesUseCase by koin.inject()

    private val hlsPlaybackProxySessionFlow = MutableStateFlow<HlsPlaybackProxySession?>(null)
    private var hlsPlaybackProxySession: HlsPlaybackProxySession?
        get() = hlsPlaybackProxySessionFlow.value
        set(value) {
            hlsPlaybackProxySessionFlow.value = value
        }

    /**
     * 提前缓存指定时间范围的媒体数据 (如自动跳过 OP 后的位置), 见 [MediaPrefetchController].
     */
    val prefetchController: MediaPrefetchController = MediaPrefetchController(
        player,
        hlsPlaybackProxySessionFlow,
        backgroundScope,
    )

    private val _videoLoadingStateFlow: MutableStateFlow<VideoLoadingState> =
        MutableStateFlow(VideoLoadingState.Initial)

    /**
     * 最近一次解析的结果. [MediaDataProvider] 只描述资源的位置, 可以重复打开.
     */
    @Volatile
    private var lastResolved: ResolvedMedia? = null

    private class ResolvedMedia(
        val media: Media,
        val episode: EpisodeMetadata,
        val provider: MediaDataProvider<MediaData>,
    )

    /**
     * 当前的视频加载状态.
     */
    val videoLoadingState: StateFlow<VideoLoadingState> get() = _videoLoadingStateFlow.asStateFlow()

    private val mutableMediaLoadResult = MutableStateFlow<MediaLoadResult?>(null)

    /** 加载期间为 null，就绪或失败结果各自持有独立实例以区分重复错误。 */
    val mediaLoadResult: StateFlow<MediaLoadResult?> = mutableMediaLoadResult.asStateFlow()

    init {
        backgroundScope.launch {
            // 打开失败由 loadMedia 记录, 这里记录媒体加载成功后播放过程中的错误
            player.state.collect { state ->
                val error = state.errorOrNull ?: return@collect
                if (_videoLoadingStateFlow.value is VideoLoadingState.Succeed) {
                    logger.warn(error) { "Player error during playback" }
                }
            }
        }
    }

    /**
     * 解析 media 并从 [startPositionMillis] 开始播放这个 media.
     *
     * @param startPositionMillis 起播位置, 续播时为记忆的进度. 播放器在打开媒体时就定位到这里
     * ([MediampPlayer.setMediaData]), 而不是先从头起播、缓冲, 再跳转并重新缓冲.
     * 经 HLS 代理播放时它同时是预缓存的起点 ([HlsPlaybackPreparer.prepare]);
     * 播放器打开的是去除广告后的播放列表, 两者都在这条时间轴上.
     * @param listener 观察本次加载的各阶段与结果, 供埋点使用.
     * @param reuseResolved [media] 与上一次加载的是同一个时, 重新打开上次解析的结果而不再解析.
     * 切换播放路由 (开始或结束投屏) 时使用: 网页资源的解析要重新加载页面, 耗时且可能失败, 而新路由要播放的就是同一个地址.
     * @param displayTitle 投屏时显示在设备上的标题.
     * @param castDanmaku 投屏时画进画面的弹幕, 见 [CastMediaOptions.danmaku].
     * @param openDeadline 本机播放器打开网络资源的期限, `null` 表示不设期限. 投屏时, 以及资源不是网络资源
     * ([PlayerOpenDeadline.isNetworkMediaData]) 时不使用.
     */
    suspend fun loadMedia(
        media: Media?,
        episodeInfo: EpisodeMetadata,
        startPositionMillis: Long = 0L,
        listener: MediaLoadListener = MediaLoadListener.Noop,
        reuseResolved: Boolean = false,
        displayTitle: String? = null,
        castDanmaku: Flow<CastDanmaku?>? = null,
        openDeadline: PlayerOpenDeadline? = null,
    ) = coroutineScope {
        val backgroundScope = this
        mutableMediaLoadResult.value = null
        _videoLoadingStateFlow.value = VideoLoadingState.Initial // 避免一直显示已取消 (.Cancelled)
        stopPlayback()
        if (media == null) {
            return@coroutineScope
        }

        val start = TimeSource.Monotonic.markNow()
        var phase = MediaLoadPhase.RESOLVE
        fun fail(state: VideoLoadingState.Failed) {
            _videoLoadingStateFlow.value = state
            mutableMediaLoadResult.value = MediaLoadResult.Failed(media.mediaId, state)
            listener.onFailed(phase, state, start.elapsedNow())
        }

        var preparedHlsPlaybackProxySession: HlsPlaybackProxySession? = null
        try {
            _videoLoadingStateFlow.value = VideoLoadingState.ResolvingSource
            listener.onResolveStart(mediaResolver.resolverFor(media)?.let { it::class.simpleName })
            val source = lastResolved
                ?.takeIf { reuseResolved && it.media == media && it.episode == episodeInfo }
                ?.provider
                ?: mediaResolver.resolve(media, episodeInfo).also {
                    lastResolved = ResolvedMedia(media, episodeInfo, it)
                }
            val resolvedEngineKey = (source as? TorrentBackedMediaDataProvider)?.engineKey
            _videoLoadingStateFlow.compareAndSet(
                VideoLoadingState.ResolvingSource,
                VideoLoadingState.DecodingData(engineKey = resolvedEngineKey),
            )
            listener.onResolved(resolvedEngineKey, start.elapsedNow())

            phase = MediaLoadPhase.OPEN
            val data = source.open(scopeForCleanup = backgroundScope) // may throw MediaSourceOpenException
            // 打开阶段可能从云盘回退到本地 BT, 此时 data 才是真正承载播放的引擎;
            // 只有不产出 TorrentMediaData 的实现才退回 provider 声明的引擎.
            val openedEngineKey = (data as? TorrentMediaData)?.engineKey ?: resolvedEngineKey
            listener.onOpened(openedEngineKey, start.elapsedNow())

            val castPlayer = (player as? RoutedMediampPlayer)?.remote?.value as? CastMediampPlayer
            val preparedData = if (castPlayer != null) {
                castPlayer.mediaOptions = castMediaOptions(media, displayTitle, castDanmaku)
                data
            } else {
                prepareHlsPlaybackIfEnabled(
                    data,
                    media,
                    startPositionHintMillis = startPositionMillis.takeIf { it > 0L },
                ).also {
                    preparedHlsPlaybackProxySession = it.session
                }.data
            }

            phase = MediaLoadPhase.SET_MEDIA_DATA
            logger.info { "Set media data to player at ${startPositionMillis}ms: $preparedData" }
            val deadline = openDeadline?.takeIf { castPlayer == null && PlayerOpenDeadline.isNetworkMediaData(preparedData) }
            if (!openMedia(preparedData, startPositionMillis, deadline)) {
                logger.warn { "Player did not open the media within ${deadline?.timeout}, giving up: $preparedData" }
                fail(VideoLoadingState.OpenTimedOut())
                stopPlayback()
                return@coroutineScope
            }
            hlsPlaybackProxySession = preparedHlsPlaybackProxySession
            preparedHlsPlaybackProxySession = null

            _videoLoadingStateFlow.value = VideoLoadingState.Succeed(engineKey = openedEngineKey)
            mutableMediaLoadResult.value = MediaLoadResult.Ready(media.mediaId)
            listener.onReady(start.elapsedNow())
        } catch (e: UnsupportedMediaException) {
            logger.warn { IllegalStateException("Failed to resolve video source, unsupported media", e) }
            fail(VideoLoadingState.UnsupportedMedia)
            stopPlayback()
        } catch (e: MediaSourceOpenException) { // during playerState.setVideoSource
            logger.warn {
                IllegalStateException(
                    "Failed to resolve video source due to VideoSourceOpenException",
                    e,
                )
            }
            fail(
                when (e.reason) {
                    OpenFailures.NO_MATCHING_FILE -> VideoLoadingState.NoMatchingFile
                    OpenFailures.UNSUPPORTED_VIDEO_SOURCE -> VideoLoadingState.UnsupportedMedia
                    OpenFailures.ENGINE_DISABLED -> VideoLoadingState.UnsupportedMedia
                },
            )
            stopPlayback()
        } catch (e: MediaResolutionException) { // during MediaResolver.resolve
            logger.warn {
                IllegalStateException(
                    "Failed to resolve video source due to VideoSourceResolutionException",
                    e,
                )
            }
            fail(
                when (e.reason) {
                    ResolutionFailures.FETCH_TIMEOUT -> VideoLoadingState.ResolutionTimedOut
                    ResolutionFailures.ENGINE_ERROR -> VideoLoadingState.UnknownError(e)
                    ResolutionFailures.NETWORK_ERROR -> VideoLoadingState.NetworkError
                    ResolutionFailures.NO_MATCHING_RESOURCE -> VideoLoadingState.NoMatchingFile
                    ResolutionFailures.WEB_ENGINE_UNAVAILABLE -> VideoLoadingState.WebEngineUnavailable
                },
            )
            stopPlayback()
        } catch (e: CancellationException) { // 切换数据源 (含 MediaLoadCancellationException)
            _videoLoadingStateFlow.value = VideoLoadingState.Cancelled
            listener.onCancelled(phase, start.elapsedNow())
            throw e
        } catch (e: PlaybackException) { // during player.setMediaData, 播放器拒绝了这个媒体
            logger.warn { IllegalStateException("Player rejected the media data", e) }
            fail(if (e.isCastDeviceUnreachable) VideoLoadingState.CastDeviceUnreachable else VideoLoadingState.UnknownError(e))
            stopPlayback()
        } catch (e: Throwable) {
            logger.error { IllegalStateException("Failed to resolve video source with unknown error", e) }
            fail(VideoLoadingState.UnknownError(e))
            stopPlayback()
        } finally {
            preparedHlsPlaybackProxySession?.close()
        }
    }

    /**
     * 让播放器打开 [data]. [setMediaData][MediampPlayer.setMediaData] 挂起直到媒体真正打开, 播放意图和起播位置随打开一并生效.
     *
     * 有 [deadline] 时, 到期仍未打开: 把 [VideoLoadingState.DecodingData.slowOpen] 置为 `true`, 再问
     * [PlayerOpenDeadline.giveUpOnTimeout] 要不要放弃. 放弃则取消这次打开并返回 `false` (取消 [setMediaData][MediampPlayer.setMediaData]
     * 会中止播放器里进行中的打开); 不放弃就继续等待. 回答之前播放器打开了, 就当作已经打开. 判断出错时不放弃.
     *
     * 到期用 [withTimeoutOrNull] 而不是 `withTimeout`: 后者抛出的 [CancellationException] 会被 [loadMedia] 当作被调用方取消.
     *
     * @return 是否已经打开.
     */
    private suspend fun openMedia(data: MediaData, startPositionMillis: Long, deadline: PlayerOpenDeadline?): Boolean {
        suspend fun open() = player.setMediaData(data, playWhenReady = true, startPositionMillis = startPositionMillis)
        if (deadline == null) {
            open()
            return true
        }
        return coroutineScope {
            val opening = async(start = CoroutineStart.UNDISPATCHED) { open() }
            if (withTimeoutOrNull(deadline.timeout) { opening.await() } != null) return@coroutineScope true

            logger.info { "Player has not opened the media within ${deadline.timeout}: $data" }
            _videoLoadingStateFlow.update { state ->
                if (state is VideoLoadingState.DecodingData) state.copy(slowOpen = true) else state
            }
            val giveUp = async {
                try {
                    deadline.giveUpOnTimeout()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.error(e) { "Failed to decide whether to give up opening the media, keep waiting" }
                    false
                }
            }
            select {
                opening.onAwait {
                    giveUp.cancel()
                    true
                }
                giveUp.onAwait { shouldGiveUp ->
                    if (shouldGiveUp) {
                        opening.cancel()
                        false
                    } else {
                        logger.info { "Still waiting for the player to open the media: $data" }
                        opening.await()
                        true
                    }
                }
            }
        }
    }

    suspend fun stopPlayback() {
        stopPlayer()
        closeHlsPlaybackProxySession()
    }

    fun close() {
        closeHlsPlaybackProxySession()
        player.close()
    }

    private suspend fun stopPlayer() {
        withContext(mainDispatcher) {
            player.stopPlayback()
        }
    }

    private suspend fun prepareHlsPlaybackIfEnabled(
        data: MediaData,
        media: Media,
        startPositionHintMillis: Long?,
    ): PreparedMediaData {
        if (data !is UriMediaData) {
            return PreparedMediaData(data)
        }
        val config = getVideoScaffoldConfigUseCase.invoke().first()
        val options = HlsPlaybackOptions(
            filterSegments = shouldFilterHlsAds(config, media),
            // 自动跳过 OP/ED 需要提前缓存跳转目标处的分片, 这要求分片经由本地代理
            proxySegments = config.autoSkipOpEd,
        )
        if (!options.isEnabled) {
            return PreparedMediaData(data)
        }
        val result = hlsPlaybackPreparer.prepare(data, options, startPositionHintMillis)
        return PreparedMediaData(result.data, result.session)
    }

    private suspend fun shouldFilterHlsAds(config: VideoScaffoldConfig, media: Media): Boolean {
        return when (config.effectiveHlsAdFilteringMode) {
            HlsAdFilteringMode.ALL -> true
            HlsAdFilteringMode.SMART -> MediaSourceTags.HLS_ADS in mediaSourceTags(media.mediaSourceId)
            HlsAdFilteringMode.OFF -> false
        }
    }

    private suspend fun castMediaOptions(
        media: Media,
        displayTitle: String?,
        danmaku: Flow<CastDanmaku?>?,
    ): CastMediaOptions {
        val config = getVideoScaffoldConfigUseCase.invoke().first()
        return CastMediaOptions(
            title = displayTitle,
            filterHlsAds = shouldFilterHlsAds(config, media),
            alwaysRelay = config.castAlwaysRelay,
            danmaku = danmaku,
        )
    }

    private suspend fun mediaSourceTags(mediaSourceId: String): List<String> {
        return getMediaSourceInstancesUseCase().first()
            .find { it.mediaSourceId == mediaSourceId }
            ?.config?.tags
            .orEmpty()
    }

    private fun closeHlsPlaybackProxySession() {
        hlsPlaybackProxySession?.close()
        hlsPlaybackProxySession = null
    }

    companion object {
        private val logger = logger<PlayerSession>()
    }

    private data class PreparedMediaData(
        val data: MediaData,
        val session: HlsPlaybackProxySession? = null,
    )
}


//class EpisodeMediaFetchSelectMediator(
//    val subjectId: Int,
//    private val bundleFlow: Flow<SubjectEpisodeInfoBundle>,
//    private val flowContext: CoroutineContext = Dispatchers.Default,
//    private val koin: Koin = GlobalKoin,
//) : KoinComponent {
//    private val mediaSourceManager: MediaSourceManager by inject()
//
//    private val flowScope = CoroutineScope(flowContext)
//
//    val mediaFetchSession: SharedFlow<MediaFetchSession> = bundleFlow
////        .flatMapLatest {
////            combine(it.subjectCollectionInfoFlow, it.episodeCollectionInfoFlow) { subject, episode ->
////                MediaFetchRequest.create(subject.subjectInfo, episode.episodeInfo)
////            }
////        }
//        .map {
//            MediaFetchRequest.create(it.subjectCollectionInfo.subjectInfo, it.episodeCollectionInfo.episodeInfo)
//        }
//        .distinctUntilChanged() // re-create fetch session iff part of the infos related to fetch changes.
//        .flatMapLatest { request ->
//            mediaSourceManager.createFetchFetchSession(flowOf(request))
//        } // the above won't throw.
//        .shareIn(flowScope, SharingStarted.WhileSubscribed(), 1)
//
//    val mediaSelector: SharedFlow<MediaSelector> = mediaFetchSession
//        .map { fetchSession ->
//            MediaSelectorFactory.withKoin(getKoin())
//                .create(subjectId, fetchSession.cumulativeResults)
//        }
//        .shareIn(flowScope, SharingStarted.WhileSubscribed(), 1)
//
//    override fun getKoin(): Koin = koin
//}

//interface SubjectEpisodeCollectionSession {
//    val subjectId: Int
//
//    /**
//     * A flow of the current episode id.
//     */
//    val episodeIdFlow: StateFlow<Int>
//
//    /**
//     * A flow of the current episode info.
//     */
//    val episodeInfoFlow: Flow<EpisodeCollectionInfo>
//
//    suspend fun switchEpisode(episodeId: Int)
//
//    data class Output(
//        val subjectInfo: SubjectCollectionInfo,
//        val episodeInfo: EpisodeCollectionInfo,
//    )
//}
//
///**
// *
// */
//class SubjectEpisodeCollectionSessionImpl(
//    override val subjectId: Int,
//    initialEpisodeId: Int,
//    private val flowContext: CoroutineContext = Dispatchers.Default,
//    private val koin: Koin = GlobalKoin
//) : SubjectEpisodeCollectionSession, KoinComponent {
//    private val getEpisodeCollectionInfoFlowUseCase: GetEpisodeCollectionInfoFlowUseCase by inject()
//
//    class State(
//        val subjectId: Int,
//        val episodeId: Int,
//    )
//
//    private val stateFlow = MutableStateFlow(State(subjectId, initialEpisodeId))
//
//    override val episodeIdFlow = stateFlow.map { it.episodeId }.stateIn(
//        CoroutineScope(flowContext), SharingStarted.WhileSubscribed(), initialEpisodeId,
//    )
//
//    override val episodeInfoFlow: Flow<EpisodeCollectionInfo> = episodeIdFlow.flatMapLatest {
//        getEpisodeCollectionInfoFlowUseCase(subjectId, it)
//    }
//
//    override suspend fun switchEpisode(
//        episodeId: Int,
//    ) {
//
//    }
//
//    override fun getKoin(): Koin = koin
//}
