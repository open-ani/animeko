/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode

import androidx.annotation.UiThread
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.paging.cachedIn
import androidx.paging.map
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import me.him188.ani.app.data.models.comment.CommentReportTargetType
import me.him188.ani.app.data.models.danmaku.DanmakuQualityFilter
import me.him188.ani.app.data.models.danmaku.DanmakuTextConversionOverrides
import me.him188.ani.app.data.models.episode.EpisodeInfo
import me.him188.ani.app.data.models.episode.displayName
import me.him188.ani.app.data.models.episode.nameOrNameCn
import me.him188.ani.app.data.models.episode.renderEpisodeEp
import me.him188.ani.app.data.models.player.playProgressByEpisodeId
import me.him188.ani.app.data.models.preference.VideoScaffoldConfig
import me.him188.ani.app.data.models.preference.parseMpvOptions
import me.him188.ani.app.data.models.subject.SubjectInfo
import me.him188.ani.app.data.models.subject.SubjectProgressInfo
import me.him188.ani.app.data.models.subject.nameCnOrName
import me.him188.ani.app.data.models.subject.nameOrNameCn
import me.him188.ani.app.data.network.AniCommentReportService
import me.him188.ani.app.data.network.AutoSkipRepository
import me.him188.ani.app.data.repository.RepositoryServiceUnavailableException
import me.him188.ani.app.data.repository.episode.EpisodeCollectionRepository
import me.him188.ani.app.data.repository.episode.EpisodeCommentRepository
import me.him188.ani.app.data.repository.media.ManualBrowseMemory
import me.him188.ani.app.data.repository.media.ManualBrowseMemoryRepository
import me.him188.ani.app.data.repository.media.SelectorMediaSourceEpisodeCacheRepository
import me.him188.ani.app.data.repository.player.DanmakuRegexFilterRepository
import me.him188.ani.app.data.repository.player.EpisodePlayHistoryRepository
import me.him188.ani.app.data.repository.subject.SetSubjectCollectionTypeOrDeleteUseCase
import me.him188.ani.app.data.repository.user.SettingsRepository
import me.him188.ani.app.domain.cast.CastDanmakuSupport
import me.him188.ani.app.domain.cast.CastDeviceDiscovery
import me.him188.ani.app.domain.cast.CastMediampPlayer
import me.him188.ani.app.domain.cast.danmaku.CastDanmaku
import me.him188.ani.app.domain.cast.supportsCasting
import me.him188.ani.app.domain.comment.PostCommentUseCase
import me.him188.ani.app.domain.comment.GetCommentImageStatusUseCase
import me.him188.ani.app.domain.comment.UploadCommentImageUseCase
import me.him188.ani.app.domain.danmaku.DanmakuRepository
import me.him188.ani.app.domain.danmaku.DanmakuTextConversionSettings
import me.him188.ani.app.domain.danmaku.SetDanmakuEnabledUseCase
import me.him188.ani.app.domain.episode.EpisodeCompletionContext.isKnownCompleted
import me.him188.ani.app.domain.episode.EpisodeDanmakuLoader
import me.him188.ani.app.domain.episode.EpisodeFetchSelectPlayState
import me.him188.ani.app.domain.episode.EpisodeSession
import me.him188.ani.app.domain.episode.GetSubjectRecommendationUseCase
import me.him188.ani.app.domain.episode.SetEpisodeCollectionTypeUseCase
import me.him188.ani.app.domain.episode.SubjectEpisodeInfoBundle
import me.him188.ani.app.domain.episode.UnsafeEpisodeSessionApi
import me.him188.ani.app.domain.episode.episodeIdFlow
import me.him188.ani.app.domain.episode.findNeighborEpisode
import me.him188.ani.app.domain.episode.getCurrentEpisodeId
import me.him188.ani.app.domain.episode.infoBundleFlow
import me.him188.ani.app.domain.episode.infoLoadErrorFlow
import me.him188.ani.app.domain.episode.mediaSelectorFlow
import me.him188.ani.app.domain.featureflag.FeatureFlag
import me.him188.ani.app.domain.featureflag.FeatureFlagManager
import me.him188.ani.app.domain.foundation.LoadError
import me.him188.ani.app.domain.media.LocalFileMedia
import me.him188.ani.app.domain.media.cache.EpisodeCacheStatus
import me.him188.ani.app.domain.media.download.MediaDownloadManager
import me.him188.ani.app.domain.media.fetch.MediaSourceManager
import me.him188.ani.app.domain.media.fetch.MediaSourceResultsFilterer
import me.him188.ani.app.domain.media.resolver.MediaResolver
import me.him188.ani.app.domain.mediasource.GetPreferredWebMediaSourceUseCase
import me.him188.ani.app.domain.mediasource.instance.GetMediaSourceInstancesUseCase
import me.him188.ani.app.domain.mediasource.web.captcha.WebSessionManager
import me.him188.ani.app.domain.player.CacheProgressProvider
import me.him188.ani.app.domain.media.selector.SelectTrigger
import me.him188.ani.app.domain.player.analytics.PlayFlowEpisode
import me.him188.ani.app.domain.player.analytics.PlayFlowRecorder
import me.him188.ani.app.domain.player.extension.AnalyticsExtension
import me.him188.ani.app.domain.player.extension.AudioStallRecoveryExtension
import me.him188.ani.app.domain.player.extension.AutoSelectExtension
import me.him188.ani.app.domain.player.extension.CacheOnBtPlayExtension
import me.him188.ani.app.domain.player.extension.EpisodeExitAnalyticsExtension
import me.him188.ani.app.domain.player.extension.EpisodePlayerExtensionFactory
import me.him188.ani.app.domain.player.extension.MarkAsWatchedExtension
import me.him188.ani.app.domain.player.extension.MediaFetchAnalyticsExtension
import me.him188.ani.app.domain.player.extension.ObserveWebMediaSourcePreferenceExtension
import me.him188.ani.app.domain.player.extension.PlaybackSpeedExtension
import me.him188.ani.app.domain.player.extension.PrioritizePlayingDownloadExtension
import me.him188.ani.app.domain.player.extension.RememberPlayProgressExtension
import me.him188.ani.app.domain.player.extension.RememberSubtitlePreferenceExtension
import me.him188.ani.app.domain.player.extension.SaveMediaPreferenceExtension
import me.him188.ani.app.domain.player.extension.SwitchMediaOnPlayerErrorExtension
import me.him188.ani.app.domain.player.extension.SwitchNextEpisodeExtension
import me.him188.ani.app.domain.player.extension.WatchTogetherPlayerExtension
import me.him188.ani.app.navigation.CommentThreadTarget
import me.him188.ani.app.platform.PermissionManager
import me.him188.ani.app.ui.comment.UIComment
import me.him188.ani.app.ui.comment.thread.CommentThreadHost
import me.him188.ani.app.ui.comment.thread.CommentThreadKey
import me.him188.ani.app.ui.comment.thread.episodeCommentThreadState
import me.him188.ani.app.ui.comment.thread.onCommentDeleted
import me.him188.ani.app.ui.subject.episode.analytics.PlayFlowManualBrowseListener
import me.him188.ani.app.ui.subject.episode.analytics.PlayFlowMediaSelectorListener
import me.him188.ani.app.ui.subject.episode.analytics.PlayFlowUserAction
import me.him188.ani.app.ui.subject.episode.analytics.recordUserAction
import me.him188.ani.app.ui.subject.episode.cast.EpisodeCastState
import me.him188.ani.app.videoplayer.RoutedMediampPlayer
import me.him188.ani.utils.analytics.Analytics
import me.him188.ani.utils.analytics.AnalyticsEvent.Companion.EpisodeEnter
import me.him188.ani.app.domain.settings.GetDanmakuRegexFilterListFlowUseCase
import me.him188.ani.app.domain.settings.GetMediaSelectorSettingsUseCase
import me.him188.ani.app.domain.usecase.GlobalKoin
import me.him188.ani.app.domain.watchtogether.PlaybackAutomationGate
import me.him188.ani.app.navigation.EpisodeNavigationGuardRegistry
import me.him188.ani.app.platform.Context
import me.him188.ani.app.tools.MonoTasker
import me.him188.ani.app.ui.comment.BangumiCommentSticker
import me.him188.ani.app.ui.comment.CommentDeleteState
import me.him188.ani.app.ui.comment.CommentEditorState
import me.him188.ani.app.ui.comment.CommentMapperContext
import me.him188.ani.app.ui.comment.CommentMapperContext.parseToUIComment
import me.him188.ani.app.ui.comment.CommentMapperContext.toCommentVoteValue
import me.him188.ani.app.ui.comment.CommentReportState
import me.him188.ani.app.ui.comment.CommentState
import me.him188.ani.app.ui.comment.EditCommentSticker
import me.him188.ani.app.ui.comment.UICommentSource
import me.him188.ani.app.ui.comment.reportSnapshotText
import me.him188.ani.app.ui.comment.toDataReason
import me.him188.ani.app.ui.danmaku.DanmakuSendStyle
import me.him188.ani.app.ui.danmaku.UIDanmakuEvent
import me.him188.ani.app.ui.danmaku.toDanmakuSendStyle
import me.him188.ani.app.ui.episode.PlayingEpisodeSummary
import me.him188.ani.app.ui.episode.danmaku.MatchingDanmakuPresenter
import me.him188.ani.app.ui.episode.danmaku.MatchingDanmakuUiState
import me.him188.ani.app.ui.episode.share.MediaShareData
import me.him188.ani.app.ui.foundation.AbstractViewModel
import me.him188.ani.app.ui.foundation.HasBackgroundScope
import me.him188.ani.app.ui.foundation.launchInBackground
import me.him188.ani.app.ui.foundation.lists.PaginatedGroup
import me.him188.ani.app.ui.foundation.stateOf
import me.him188.ani.app.ui.mediafetch.MediaSelectorState
import me.him188.ani.app.ui.mediafetch.MediaSourceInfoProvider
import me.him188.ani.app.ui.mediafetch.MediaSourceResultListPresentation
import me.him188.ani.app.ui.mediafetch.MediaSourceResultListPresenter
import me.him188.ani.app.ui.mediafetch.MediaSourceResultPresentation
import me.him188.ani.app.ui.mediafetch.createTestMediaSelectorState
import me.him188.ani.app.ui.mediaselect.MediaSelectorMode
import me.him188.ani.app.ui.mediaselect.WatchingEpisode
import me.him188.ani.app.ui.mediaselect.bt.BtFilterState
import me.him188.ani.app.ui.mediaselect.manual.ManualBrowseState
import me.him188.ani.app.ui.mediaselect.manual.ManualBrowseTarget
import me.him188.ani.app.ui.mediaselect.toWatchingEpisode
import me.him188.ani.app.ui.mediaselect.summary.MediaSelectorSummary
import me.him188.ani.app.ui.mediaselect.summary.MediaSelectorSummaryStateProducer
import me.him188.ani.app.ui.settings.danmaku.DanmakuRegexFilterState
import me.him188.ani.app.ui.subject.AiringLabelState
import me.him188.ani.app.ui.subject.collection.components.EditableSubjectCollectionTypeState
import me.him188.ani.app.ui.subject.details.state.SubjectDetailsStateFactory
import me.him188.ani.app.ui.subject.details.state.SubjectDetailsStateLoader
import me.him188.ani.app.ui.subject.episode.details.DanmakuListState
import me.him188.ani.app.ui.subject.episode.details.DanmakuListStateProducer
import me.him188.ani.app.ui.subject.episode.details.EpisodeCarouselState
import me.him188.ani.app.ui.subject.episode.details.EpisodeDetailsState
import me.him188.ani.app.ui.subject.episode.statistics.DanmakuStatistics
import me.him188.ani.app.ui.subject.episode.statistics.VideoStatistics
import me.him188.ani.app.ui.subject.episode.statistics.VideoStatisticsCollector
import me.him188.ani.app.ui.subject.episode.video.PlayerSkipOpEdState
import me.him188.ani.app.ui.subject.episode.video.sidesheet.EpisodeSelectorState
import me.him188.ani.app.ui.user.SelfInfoStateProducer
import me.him188.ani.app.ui.user.SelfInfoUiState
import me.him188.ani.app.videoplayer.player.applyMpvOptions
import me.him188.ani.app.videoplayer.player.installMpvExtraSubtitles
import me.him188.ani.app.videoplayer.player.isMpv
import me.him188.ani.app.videoplayer.player.mpvAudioStallControl
import me.him188.ani.app.videoplayer.ui.ControllerVisibility
import me.him188.ani.app.videoplayer.ui.PlayerControllerState
import me.him188.ani.app.videoplayer.videoenhancement.createVideoEnhancementController
import me.him188.ani.app.videoplayer.videoenhancement.toVideoEnhancementMode
import me.him188.ani.danmaku.api.DanmakuContent
import me.him188.ani.danmaku.api.DanmakuEvent
import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.DanmakuServiceId
import me.him188.ani.danmaku.api.provider.DanmakuProviderId
import me.him188.ani.danmaku.ui.DanmakuConfig
import me.him188.ani.danmaku.ui.DanmakuHostState
import me.him188.ani.danmaku.ui.DanmakuPresentation
import me.him188.ani.danmaku.ui.DanmakuTrackProperties
import me.him188.ani.danmaku.ui.DanmakuTextConversion
import me.him188.ani.datasources.api.Media
import me.him188.ani.datasources.api.PackedDate
import me.him188.ani.datasources.api.source.MediaFetchRequest
import me.him188.ani.datasources.api.source.MediaSourceKind
import me.him188.ani.datasources.api.topic.isDoneOrDropped
import me.him188.ani.utils.coroutines.SingleTaskExecutor
import me.him188.ani.utils.coroutines.flows.FlowRestarter
import me.him188.ani.utils.coroutines.flows.flowOfEmptyList
import me.him188.ani.utils.coroutines.flows.flowOfNull
import me.him188.ani.utils.coroutines.flows.restartable
import me.him188.ani.utils.coroutines.flows.shareTransparentlyIn
import me.him188.ani.utils.coroutines.sampleWithInitial
import me.him188.ani.utils.io.SystemPath
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.warn
import me.him188.ani.utils.platform.annotations.TestOnly
import me.him188.ani.utils.platform.currentPlatform
import org.koin.core.Koin
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.openani.mediamp.InternalMediampApi
import org.openani.mediamp.MediampPlayer
import org.openani.mediamp.MediampPlayerFactory
import org.openani.mediamp.features.PlaybackSpeed
import org.openani.mediamp.features.chapters
import org.openani.mediamp.metadata.Chapter
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds


private const val OP_ED_AUTO_SKIP_BASE_SAMPLE_INTERVAL_MILLIS = 1_000L

private fun opEdAutoSkipSampleIntervalMillis(playbackSpeed: Float): Long {
    val effectiveSpeed = playbackSpeed.takeIf { it.isFinite() && it > 0f } ?: 1f
    return (OP_ED_AUTO_SKIP_BASE_SAMPLE_INTERVAL_MILLIS / effectiveSpeed).toLong().coerceAtLeast(1L)
}

/** 延迟发出 `false`, 避免全部数据源刚完成、自动选源随即写回选中结果的瞬间闪现无结果提示. */
internal fun Flow<Boolean>.holdLoadingEnded(delayDuration: Duration = 1.seconds): Flow<Boolean> =
    distinctUntilChanged()
        .transformLatest { loading ->
            if (!loading) delay(delayDuration)
            emit(loading)
        }
        .onStart { emit(true) }
        .distinctUntilChanged()


@Stable
data class EpisodePageState(
    val selfInfo: SelfInfoUiState,
    val mediaSelectorState: MediaSelectorState,
    val mediaSourceResultListPresentation: MediaSourceResultListPresentation,
    val danmakuStatistics: DanmakuStatistics,
    val subjectPresentation: SubjectPresentation,
    val episodePresentation: EpisodePresentation,
    val danmakuEnabled: Boolean,
    val danmakuConfig: DanmakuConfig,
    val isLoading: Boolean = false,
    val loadError: EpisodePageLoadError? = null,
    val isPlaceholder: Boolean = false,
    val playingEpisodeSummary: PlayingEpisodeSummary?, // null means placeholder TODO: should distinguish placeholder
    val mediaSelectorSummary: MediaSelectorSummary,
    /**
     * preferKind == BitTorrent && mediaSourceResultListPresentation.btSources.isNotEmpty() → BT, 否则 AUTO (null / WEB / LocalCache / iOS 都是 AUTO).
     */
    val initialMediaSelectorMode: MediaSelectorMode,
    /**
     * subjectEpisodeBundle?.episodeInfo?.toWatchingEpisode(); 会话未就绪为 null.
     */
    val watchingEpisode: WatchingEpisode?,
    val matchingDanmakuPresenter: MatchingDanmakuPresenter?,
    val matchingDanmakuUiState: MatchingDanmakuUiState?,
    val fetchRequest: MediaFetchRequest?,
    val shareData: MediaShareData,
    /** 全部数据源已查询完成且尚未选中任何资源. */
    val autoSelectEnded: Boolean = false,
)

/**
 * 播放页的加载错误
 */
sealed class EpisodePageLoadError {
    /**
     * 关键的条目和剧集信息加载错误.
     *
     * 这只包含 [SubjectEpisodeInfoBundle.subjectInfo] 和 [SubjectEpisodeInfoBundle.episodeInfo].
     *
     * 这两个信息是极其关键的信息, 如果加载错误就无法显示整个页面.
     */
    data class SubjectError(
        val loadError: LoadError,
    ) : EpisodePageLoadError()

    /**
     * [SubjectEpisodeInfoBundle.seriesInfo] 或者 [SubjectEpisodeInfoBundle.subjectCompleted] 等用来让查询更准确的信息加载错误.
     *
     * 缺少这些信息仍然可以继续查询和播放, 只是不太准确.
     * 注意, 这可能会在离线播放时发生.
     */
    data class SeriesError(
        val loadError: LoadError,
    ) : EpisodePageLoadError()
}

/**
 * 要查看有关剧集播放页的详细信息，请参阅 PR 文档 [#1439](https://github.com/open-ani/animeko/pull/1439).
 *
 * @see EpisodeFetchSelectPlayState
 */
@Stable
open class EpisodeViewModel(
    val subjectId: Int,
    initialEpisodeId: Int,
    initialIsFullscreen: Boolean = false,
    context: Context,
    val getCurrentDate: () -> PackedDate = { PackedDate.now() },
    private val koin: Koin = GlobalKoin,
) : KoinComponent, AbstractViewModel(), HasBackgroundScope, LocalVideoFilePickerHost {
    // region dependencies
    private val playerStateFactory: MediampPlayerFactory<*> by inject()
    private val episodeCollectionRepository: EpisodeCollectionRepository by inject()
    private val downloadManager: MediaDownloadManager by inject()
    private val danmakuRepository: DanmakuRepository by inject()
    private val settingsRepository: SettingsRepository by inject()
    private val featureFlagManager: FeatureFlagManager by inject()
    private val danmakuRegexFilterRepository: DanmakuRegexFilterRepository by inject()
    private val episodePlayHistoryRepository: EpisodePlayHistoryRepository by inject()
    private val mediaSourceManager: MediaSourceManager by inject()
    private val episodeCommentRepository: EpisodeCommentRepository by inject()
    private val commentReportService: AniCommentReportService by inject()
    private val subjectDetailsStateFactory: SubjectDetailsStateFactory by inject()
    private val setDanmakuEnabledUseCase: SetDanmakuEnabledUseCase by inject()
    private val postCommentUseCase: PostCommentUseCase by inject()
    private val uploadCommentImageUseCase: UploadCommentImageUseCase by inject()
    private val getCommentImageStatusUseCase: GetCommentImageStatusUseCase by inject()
    private val autoSkipRepository: AutoSkipRepository by inject()
    private val getMediaSelectorSettings: GetMediaSelectorSettingsUseCase by inject()
    private val getMediaSourceInstances: GetMediaSourceInstancesUseCase by inject()
    private val selectorEpisodeCacheRepository: SelectorMediaSourceEpisodeCacheRepository by inject()
    val setEpisodeCollectionType: SetEpisodeCollectionTypeUseCase by inject()
    private val getSubjectRecommendations: GetSubjectRecommendationUseCase by inject()
    private val getDanmakuRegexFilterListFlowUseCase: GetDanmakuRegexFilterListFlowUseCase by inject()
    private val setSubjectCollectionTypeOrDeleteUseCase: SetSubjectCollectionTypeOrDeleteUseCase by inject()
    private val getPreferredWebMediaSource: GetPreferredWebMediaSourceUseCase by inject()
    private val webSessionManager: WebSessionManager by inject()
    private val playbackAutomationGate: PlaybackAutomationGate by inject()
    private val manualBrowseMemoryRepository: ManualBrowseMemoryRepository by inject()
    private val permissionManager: PermissionManager by inject()
    val playbackAutomationSuppressed get() = playbackAutomationGate.suppressed

    /** 平台交互状态对自动跳过的额外约束。 */
    protected open val isAutoSkipOpEdAllowed: Boolean get() = true
    // endregion

    private val tasker = SingleTaskExecutor(backgroundScope.coroutineContext)

    /**
     * 本机的播放器后端. 视频画面, 以及只与本机播放有关的行为 (切后台暂停, 画中画) 使用它.
     */
    val localPlayer: MediampPlayer = playerStateFactory
        .create(context, backgroundScope.coroutineContext)
        .apply {
            if (!isMpv()) return@apply
            // datastore 读取很快, 可以接受这里的 blocking coroutine
            runBlocking { applyCustomOptions() }
            installMpvExtraSubtitles(backgroundScope)
        }

    /**
     * 播放页使用的播放器: 平时就是 [localPlayer], 投屏时状态与命令都路由到电视. 见 [RoutedMediampPlayer].
     */
    val player: MediampPlayer = RoutedMediampPlayer(localPlayer)

    val videoEnhancement = createVideoEnhancementController(
        localPlayer,
        settingsRepository.playerKernelConfig.flow,
        backgroundScope.coroutineContext,
    )

    /** `null` 表示本次播放尚未调整过倍速, 此时跟随配置. */
    private val playbackSpeedOverride = MutableStateFlow<Float?>(null)

    /**
     * 当前生效的倍速. 作用域为一次播放 (本 ViewModel 的生命周期), 播放页内切集保持.
     */
    private val playbackSpeedFlow: Flow<Float> = combine(
        settingsRepository.videoScaffoldConfig.flow,
        playbackSpeedOverride,
    ) { config, override ->
        override ?: config.playbackSpeed
    }.distinctUntilChanged()

    /**
     * 本播放页的加载流程埋点记录器. 与本 ViewModel 同生命周期, 持有本次播放会话的 `play_session_id`.
     * 是否向 Analytics 发送由功能开关 `play_flow_report` 的 `threshold` 决定 (默认不发送): 进入页面时读一次缓存的配置并抽一次签
     * ([PlayFlowRecorder.shouldReport]), 一次播放会话内保持一致, 同时后台再拉取一次供下次播放用.
     */
    val playFlow: PlayFlowRecorder = PlayFlowRecorder(
        subjectId,
        enabled = PlayFlowRecorder.shouldReport(featureFlagManager.consume(FeatureFlag.PLAY_FLOW_REPORT)),
    ).also {
        Analytics.recordEvent(
            EpisodeEnter,
            buildMap {
                put("subject_id", subjectId)
                put("episode_id", initialEpisodeId)
                put("is_fullscreen", initialIsFullscreen)
                putAll(it.legacyProperties(attempt = 1L))
            },
        )
    }

    /** 音频设备无响应且已静音续播时的播放器内提示显隐状态. */
    val showAudioStallMutedHint: MutableStateFlow<Boolean> = MutableStateFlow(false)

    @OptIn(UnsafeEpisodeSessionApi::class)
    protected val fetchPlayState = EpisodeFetchSelectPlayState(
        subjectId, initialEpisodeId, player, backgroundScope,
        extensions = listOfNotNull(
            AnalyticsExtension,
            EpisodeExitAnalyticsExtension,
            MediaFetchAnalyticsExtension,
            PlaybackSpeedExtension.Factory(playbackSpeedFlow),
            RememberPlayProgressExtension,
            WatchTogetherPlayerExtension,
            MarkAsWatchedExtension,
            CacheOnBtPlayExtension,
            PrioritizePlayingDownloadExtension,
            SwitchNextEpisodeExtension.Factory(
                getNextEpisode = { currentEpisodeId ->
                    val subject = subjectCollectionFlow.first()
                    episodeCollectionsFlow.first()
                        .findNeighborEpisode(currentEpisodeId, offset = 1)
                        ?.takeIf { it.episodeInfo.isKnownCompleted(subject.recurrence) }
                        ?.episodeId
                },
            ),
            SwitchMediaOnPlayerErrorExtension,
            AutoSelectExtension,
            SaveMediaPreferenceExtension,
            RememberSubtitlePreferenceExtension,
            ObserveWebMediaSourcePreferenceExtension,
            localPlayer.mpvAudioStallControl()?.let { control ->
                EpisodePlayerExtensionFactory { ctx, _ -> AudioStallRecoveryExtension(ctx, control, showAudioStallMutedHint) }
            },
        ),
        koin,
        sharingStarted = SharingStarted.WhileSubscribed(5_000),
        analyticsContext = object : EpisodeFetchSelectPlayState.AnalyticsContext {
            override suspend fun isFullscreen(): Boolean? {
                return withContext(Dispatchers.Main) { this@EpisodeViewModel.isFullscreen }
            }
        },
        playFlow = playFlow,
        playerOpenTimeout = playerOpenTimeoutFor(localPlayer) { featureFlagManager.config(FeatureFlag.PLAYER_OPEN_TIMEOUT) },
    )

    /**
     * 当前剧集尝试, 供页面层用户操作的埋点归属.
     */
    protected val currentPlayFlowEpisode: PlayFlowEpisode? get() = fetchPlayState.episodeSessionFlow.value.playFlowEpisode

    val mediaResolver: MediaResolver get() = fetchPlayState.playerSession.mediaResolver

    /**
     * 投屏的界面状态. 当前平台不支持投屏时为 `null`, 此时不显示投屏入口.
     */
    val castState: EpisodeCastState? = run {
        val discovery = koin.getOrNull<CastDeviceDiscovery>()
        if (discovery == null || !fetchPlayState.isCastSupported || !currentPlatform().supportsCasting()) {
            return@run null
        }
        EpisodeCastState(
            device = fetchPlayState.castDeviceFlow,
            discoveredDevices = discovery.devices,
            castPlayer = (player as RoutedMediampPlayer).remote
                .map { it as? CastMediampPlayer }
                .stateIn(backgroundScope, SharingStarted.Eagerly, null),
            alwaysRelay = settingsRepository.videoScaffoldConfig.flow.map { it.castAlwaysRelay }.distinctUntilChanged(),
            danmaku = settingsRepository.videoScaffoldConfig.flow.map { it.castDanmaku }.distinctUntilChanged(),
            danmakuSupported = flow { emit(koin.getOrNull<CastDanmakuSupport>()?.isSupported() == true) },
            onCast = fetchPlayState::castTo,
            onSetAlwaysRelay = { value ->
                launchInBackground { settingsRepository.videoScaffoldConfig.update { copy(castAlwaysRelay = value) } }
            },
            onSetDanmaku = { value ->
                launchInBackground { settingsRepository.videoScaffoldConfig.update { copy(castDanmaku = value) } }
            },
            permissionManager = permissionManager,
        )
    }

    /**
     * 当前资源能否投屏. 电视读不到 Android 的 `content://` 文件.
     */
    @OptIn(UnsafeEpisodeSessionApi::class)
    val canCastMedia: Flow<Boolean> = fetchPlayState.mediaSelectorFlow
        .flatMapLatest { it?.selected ?: flowOf(null) }
        .map { media -> media == null || !LocalFileMedia.isContentUri(media) }
        .distinctUntilChanged()

    /**
     * 选择器模式, 会话内保持; null = 尚未锁存, 宿主用 `vm.mediaSelectorMode ?: page.initialMediaSelectorMode`.
     * 锁存: 宿主打开选择器时 `if (vm.mediaSelectorMode == null && !page.isLoading) vm.mediaSelectorMode = page.initialMediaSelectorMode`,
     * 锁存后 [EpisodePageState.initialMediaSelectorMode] 的异步翻转 (btSources 就绪) 对已打开的容器无效; 加载中打开则不锁存, 由宿主的 LaunchedEffect(mode) 响应翻转.
     */
    var mediaSelectorMode: MediaSelectorMode? by mutableStateOf(null)

    /**
     * 全屏播放器的手动查找 / BT 容器是否可见. 放 VM 而不是 EpisodeVideo 的 rememberSaveable:
     * 容器从侧边栏页面打开, 侧边栏页面被 closeSideSheet 销毁后容器仍要保留.
     */
    var fullscreenSelectorVisible: Boolean by mutableStateOf(false)

    /**
     * BT 页会话内 UI 状态, 传给每次重建的 [MediaSelectorState] (占位分支也传同一实例).
     */
    val btFilterState: BtFilterState = BtFilterState()

    /**
     * 构造一次, 三个宿主共用. 声明位置必须在 [fetchPlayState] 与所有 `by inject()` 之后: Kotlin 按声明顺序初始化.
     */
    @OptIn(UnsafeEpisodeSessionApi::class)
    val manualBrowseState: ManualBrowseState = ManualBrowseState(
        browsableSources = getMediaSourceInstances().map { instances ->
            instances.filter { it.isEnabled && it.source.supportsBrowsing }
        },
        webSessionManager = webSessionManager,
        target = fetchPlayState.episodeSessionFlow.flatMapLatest { it.infoBundleFlow }.map { bundle ->
            bundle?.let {
                ManualBrowseTarget(
                    subjectId = subjectId,
                    subjectName = it.subjectInfo.nameCnOrName,
                    episodeSort = it.episodeInfo.sort,
                    episodeSortText = it.episodeInfo.sort.toString(),
                    subjectNames = it.subjectInfo.allNames,
                    episodeEp = it.episodeInfo.ep,
                    splitSeason = it.seriesInfo.splitSeason,
                )
            }
        }.distinctUntilChanged(),
        preferredSourceId = combine(
            manualBrowseMemoryRepository.flow(subjectId),
            getPreferredWebMediaSource(subjectId),
        ) { memory, preferred -> memory?.mediaSourceId ?: preferred },
        rememberSelection = settingsRepository.mediaSelectorSettings.flow.map { it.rememberManualSelection }.distinctUntilChanged(),
        onRememberSelectionChange = { remember ->
            settingsRepository.mediaSelectorSettings.update { copy(rememberManualSelection = remember) }
            // 关掉「记住选择」也结束本条目已有的记忆, 否则下一集仍会按旧记忆回放.
            if (!remember) forgetBrowseMemory()
        },
        onPlay = { pick, memory -> playBrowsedMedia(pick.media, memory) },
        backgroundScope = backgroundScope,
        listener = PlayFlowManualBrowseListener(playFlow) { currentPlayFlowEpisode },
    )

    // region Subject and episode data info flows
    @UnsafeEpisodeSessionApi
    private val episodeIdFlow get() = fetchPlayState.episodeIdFlow

    @UnsafeEpisodeSessionApi
    private val subjectEpisodeInfoBundleFlow: Flow<SubjectEpisodeInfoBundle?> get() = fetchPlayState.infoBundleFlow

    @UnsafeEpisodeSessionApi
    private val subjectEpisodeInfoBundleLoadErrorFlow = fetchPlayState.infoLoadErrorFlow
        .filterNotNull()
        .stateIn(backgroundScope, SharingStarted.WhileSubscribed(), null)

    @UnsafeEpisodeSessionApi
    protected val subjectCollectionFlow =
        subjectEpisodeInfoBundleFlow.filterNotNull().map { it.subjectCollectionInfo }
            .distinctUntilChanged()

    @UnsafeEpisodeSessionApi
    private val subjectInfoFlow = subjectCollectionFlow.map { it.subjectInfo }.distinctUntilChanged()

    @UnsafeEpisodeSessionApi
    private val episodeCollectionFlow = subjectEpisodeInfoBundleFlow.map { it?.episodeCollectionInfo }
        .distinctUntilChanged()

    protected val episodeCollectionsFlow = episodeCollectionRepository.subjectEpisodeCollectionInfosFlow(subjectId)
        .shareInBackground()

    @UnsafeEpisodeSessionApi
    private val episodeInfoFlow = episodeCollectionFlow.map { it?.episodeInfo }.distinctUntilChanged()
    // endregion


    val playerControllerState = PlayerControllerState(ControllerVisibility.Invisible)
    private val mediaSourceInfoProvider: MediaSourceInfoProvider = MediaSourceInfoProvider(
        getSourceInfoFlow = { mediaSourceManager.infoFlowByMediaSourceId(it) },
    )

    val cacheProgressInfoFlow = CacheProgressProvider(
        player, backgroundScope,
        prefetchProgress = fetchPlayState.playerSession.prefetchController.prefetchProgress,
    ).cacheProgressInfoFlow

    /**
     * "视频统计" bottom sheet 显示内容
     */
    @OptIn(UnsafeEpisodeSessionApi::class)
    val videoStatisticsFlow: Flow<VideoStatistics> = VideoStatisticsCollector(
        fetchPlayState.mediaSelectorFlow
            .filterNotNull(), // // TODO: 2025/1/3 check filterNotNull
        fetchPlayState.playerSession.videoLoadingState,
        player,
        mediaSourceInfoProvider,
        mediaSourceLoading = fetchPlayState.episodeSessionFlow.flatMapLatest { it.mediaSourceLoadingFlow },
        backgroundScope,
    ).videoStatisticsFlow

    val videoScaffoldConfig: VideoScaffoldConfig by settingsRepository.videoScaffoldConfig
        .flow.produceState(VideoScaffoldConfig.Default)

    /** 当前生效的用户倍速范围. */
    val playbackSpeedRange: ClosedFloatingPointRange<Float>
        get() = videoScaffoldConfig.minPlaybackSpeed..videoScaffoldConfig.maxPlaybackSpeed

    /** 总是对本次播放生效; 仅在开启「记住播放倍速」时才另外写回配置. */
    fun setPlaybackSpeed(speed: Float) {
        playbackSpeedOverride.value = speed
        launchInBackground {
            if (settingsRepository.videoScaffoldConfig.flow.first().rememberPlaybackSpeed) {
                settingsRepository.videoScaffoldConfig.update {
                    copy(playbackSpeed = speed)
                }
            }
        }
    }

    /**
     * 桌面端: 用户是否通过播放器内按钮开启了窗口置顶. 退出播放页时需要自动取消置顶.
     */
    var desktopAlwaysOnTopSetByPlayer: Boolean = false

    val playerVolumeFlow: Flow<VideoScaffoldConfig.PlayerVolume> =
        settingsRepository.videoScaffoldConfig.flow.map { it.playerVolume }

    val danmakuRegexFilterState = DanmakuRegexFilterState(
        list = danmakuRegexFilterRepository.flow.produceState(emptyList()),
        add = {
            launchInBackground { danmakuRegexFilterRepository.add(it) }
        },
        edit = { regex, filter ->
            launchInBackground {
                danmakuRegexFilterRepository.update(filter.id, filter.copy(regex = regex))
            }
        },
        remove = {
            launchInBackground { danmakuRegexFilterRepository.remove(it) }
        },
        switch = {
            launchInBackground {
                danmakuRegexFilterRepository.update(it.id, it.copy(enabled = !it.enabled))
            }
        },
        onExport = { danmakuRegexFilterRepository.export() },
        onImport = { danmakuRegexFilterRepository.import(it) },
    )


    private val selfInfoFlow = SelfInfoStateProducer(koin = getKoin()).flow

    /**
     * @see EpisodePageState.initialMediaSelectorMode
     */
    private fun initialMediaSelectorModeFlow(
        mediaSourceResultsFlow: Flow<List<MediaSourceResultPresentation>>,
    ): Flow<MediaSelectorMode> = combine(
        settingsRepository.mediaSelectorSettings.flow,
        mediaSourceResultsFlow,
    ) { settings, results ->
        if (settings.preferKind == MediaSourceKind.BitTorrent && results.any { it.kind == MediaSourceKind.BitTorrent }) {
            MediaSelectorMode.BT
        } else {
            MediaSelectorMode.AUTO
        }
    }.distinctUntilChanged()


    @OptIn(UnsafeEpisodeSessionApi::class)
    protected val recommendationsFlow = subjectInfoFlow.map { getSubjectRecommendations(it.subjectId) }
        .shareTransparentlyIn(backgroundScope, SharingStarted.WhileSubscribed(5_000), replay = 1)

    @OptIn(UnsafeEpisodeSessionApi::class)
    val episodeDetailsState: EpisodeDetailsState = run {
        EpisodeDetailsState(
            subjectInfo = subjectInfoFlow.produceState(SubjectInfo.Empty),
            airingLabelState = AiringLabelState(
                subjectCollectionFlow.map { it.airingInfo }.produceState(null),
                subjectCollectionFlow.map {
                    SubjectProgressInfo.compute(it.subjectInfo, it.episodes, getCurrentDate(), it.recurrence)
                }
                    .produceState(null),
            ),
            recommendations = recommendationsFlow.produceState(emptyList()),
            subjectDetailsStateLoader = SubjectDetailsStateLoader(subjectDetailsStateFactory, backgroundScope),
        )
    }

    /**
     * 剧集列表分页分组
     */
    @OptIn(UnsafeEpisodeSessionApi::class)
    val episodeGroups = episodeCollectionsFlow.map { episodes ->
        episodes.chunked(100).mapIndexed { groupIndex, chunk ->
            val startItemIndex = groupIndex * 100
            val startEp = groupIndex * 100 + 1
            val endEp = startEp + chunk.size - 1
            PaginatedGroup(
                title = "第 $startEp-$endEp 话",
                items = chunk,
                startIndex = startItemIndex,
                groupIndex = groupIndex,
            )
        }
    }.produceState(emptyList())

    /**
     * 剧集列表
     */
    @OptIn(UnsafeEpisodeSessionApi::class)
    val episodeCarouselState: EpisodeCarouselState = run {
        val episodeCacheStatusListState by episodeCollectionsFlow.flatMapLatest { list ->
            if (list.isEmpty()) {
                return@flatMapLatest flowOfEmptyList()
            }
            combine(
                list.map { collection ->
                    downloadManager.downloadStatusForEpisode(subjectId, collection.episodeId).map {
                        collection.episodeId to it
                    }
                },
            ) {
                it.toList()
            }
        }.produceState(emptyList())

        // 只订阅本条目剧集的播放记录, 换算成按剧集 id 索引的进度
        val playProgressByEpisodeId by episodeCollectionsFlow
            .map { list -> list.map { it.episodeId } }
            .distinctUntilChanged()
            .flatMapLatest { episodeIds -> episodePlayHistoryRepository.flowByEpisodeIds(episodeIds) }
            .map { it.playProgressByEpisodeId() }
            .produceState(emptyMap())

        val collectionButtonEnabled = MutableStateFlow(false)
        EpisodeCarouselState(
            episodes = episodeCollectionsFlow.produceState(emptyList()),
            playProgress = { playProgressByEpisodeId[it.episodeId] },
            playingEpisode = episodeIdFlow.combine(episodeCollectionsFlow) { id, collections ->
                collections.firstOrNull { it.episodeId == id }
            }.produceState(null),
            cacheStatus = {
                episodeCacheStatusListState.firstOrNull { status ->
                    status.first == it.episodeInfo.episodeId
                }?.second ?: EpisodeCacheStatus.NotCached
            },
            onSelect = {
                launchInBackground {
                    switchEpisode(it.episodeInfo.episodeId)
                }
            },
            onChangeCollectionType = { episode, it ->
                collectionButtonEnabled.value = false
                launchInBackground {
                    try {
                        episodeCollectionRepository.setEpisodeCollectionType(
                            subjectId,
                            episodeId = episode.episodeInfo.episodeId,
                            collectionType = it,
                        )
                    } finally {
                        collectionButtonEnabled.value = true
                    }
                }
            },
            backgroundScope = backgroundScope,
            groupsState = episodeGroups,
        )
    }

    @OptIn(UnsafeEpisodeSessionApi::class)
    val editableSubjectCollectionTypeState: EditableSubjectCollectionTypeState =
        EditableSubjectCollectionTypeState(
            selfCollectionTypeFlow = subjectCollectionFlow
                .map { it.collectionType },
            hasAnyUnwatched = {
                val collections =
                    episodeCollectionsFlow.firstOrNull() ?: return@EditableSubjectCollectionTypeState true
                collections.any { !it.collectionType.isDoneOrDropped() }
            },
            onSetSelfCollectionType = { setSubjectCollectionTypeOrDeleteUseCase(subjectId, it) },
            onSetAllEpisodesWatched = {
                episodeCollectionRepository.setAllEpisodesWatched(subjectId)
            },
            backgroundScope,
        )

    var isFullscreen: Boolean by mutableStateOf(initialIsFullscreen)
    private val sidebarState = EpisodeSidebarState { isFullscreen }
    var sidebarVisible: Boolean by sidebarState::isVisible
    val commentLazyGirdState: LazyGridState = LazyGridState()

    /**
     * 播放器内切换剧集
     */
    @OptIn(UnsafeEpisodeSessionApi::class)
    val episodeSelectorState: EpisodeSelectorState = EpisodeSelectorState(
        itemsFlow = episodeCollectionsFlow.combine(subjectCollectionFlow) { list, subject ->
            list.map {
                it.toPresentation(subject.recurrence)
            }
        },
        onSelect = {
            launchInBackground {
                switchEpisode(it.episodeId)
            }
        },
        currentEpisodeId = episodeIdFlow,
        parentCoroutineContext = backgroundScope.coroutineContext,
    )


    /**
     * 弹幕文字转换设置流: 全局目标来自 [SettingsRepository.danmakuConfig],
     * 按来源的覆盖来自 [SettingsRepository.danmakuTextConversionOverrides] (持久保存).
     */
    private val danmakuTextConversionFlow: Flow<DanmakuTextConversionSettings> = combine(
        settingsRepository.danmakuConfig.flow,
        settingsRepository.danmakuTextConversionOverrides.flow,
    ) { config, overrides ->
        DanmakuTextConversionSettings(
            global = config.textConversion,
            overrides = overrides.overrides.mapKeys { DanmakuServiceId(it.key) },
        )
    }

    val danmakuQualityFilterFlow = settingsRepository.danmakuFilterConfig.flow
        .map { it.qualityFilter }
        .distinctUntilChanged()

    private val danmakuFilterWrites = MonoTasker(backgroundScope)

    fun setDanmakuQualityFilter(filter: DanmakuQualityFilter) {
        danmakuFilterWrites.launchNext {
            settingsRepository.danmakuFilterConfig.update { copy(qualityFilter = filter) }
        }
    }

    fun setDanmakuTextConversionOverride(serviceId: DanmakuServiceId, target: DanmakuTextConversion?) {
        launchInBackground {
            settingsRepository.danmakuTextConversionOverrides.update {
                copy(
                    overrides = if (target == null) {
                        overrides - serviceId.value
                    } else {
                        overrides + (serviceId.value to target)
                    },
                )
            }
        }
    }

    fun setDanmakuTextConversionGlobal(target: DanmakuTextConversion) {
        launchInBackground {
            settingsRepository.danmakuConfig.update { copy(textConversion = target) }
        }
    }

    fun resetDanmakuTextConversionOverrides() {
        launchInBackground {
            settingsRepository.danmakuTextConversionOverrides.update { DanmakuTextConversionOverrides.Default }
        }
    }

    @OptIn(UnsafeEpisodeSessionApi::class)
    protected val episodeDanmakuLoader = EpisodeDanmakuLoader(
        player = player,
        // TODO: 2025/1/6 this is not very good. May see old data.
        selectedMedia = fetchPlayState.mediaSelectorFlow.transformLatest {
            if (it == null) {
                emit(null)
            } else {
                emitAll(it.selected)
            }
        },
        bundleFlow = fetchPlayState.infoBundleFlow,
        danmakuRepository = danmakuRepository,
        getDanmakuRegexFilterListFlowUseCase = getDanmakuRegexFilterListFlowUseCase,
        danmakuTextConversion = danmakuTextConversionFlow,
        qualityFilter = danmakuQualityFilterFlow,
        backgroundScope = backgroundScope,
        sharingStarted = SharingStarted.WhileSubscribed(5_000),
    )

    /**
     * 投屏时画进画面的弹幕. 不缓存最近的值: 换到下一集后, 收集方不应先拿到上一集的弹幕.
     */
    private val castDanmakuFlow: Flow<CastDanmaku?> =
        episodeDanmakuLoader.castDanmakuFlow(settingsRepository.danmakuConfig.flow)

    /**
     * Danmaku event flow to be processed by UI DanmakuHost.
     */
    val uiDanmakuEventFlow = danmakuRepository.selfId.flatMapLatest { selfId ->
        fun createDanmakuPresentation(
            data: DanmakuInfo,
            selfId: String?,
        ) = DanmakuPresentation(data, isSelf = selfId == data.senderId)

        episodeDanmakuLoader.danmakuEventFlow.mapNotNull { event ->
            when (event) {
                is DanmakuEvent.Add -> {
                    val data = event.danmaku
                    if (data.text.isBlank()) {
                        null
                    } else {
                        UIDanmakuEvent.Add(createDanmakuPresentation(data, selfId))
                    }
                }

                is DanmakuEvent.Repopulate -> {
                    UIDanmakuEvent.Repopulate(
                        event.list
                            .filter { it.text.any { c -> !c.isWhitespace() } }
                            .map { createDanmakuPresentation(it, selfId) },
                        withContext(Dispatchers.Main) {
                            player.currentPositionMillis.value
                        },
                        replaceExisting = event.replaceExisting,
                    )
                }
            }
        }
    }.shareInBackground(
        started = SharingStarted.WhileSubscribed(5000), // Must be some time, because when switching full-screen (i.e. configuration change), UI may stop collect for some milliseconds.
        replay = 1,
    ) // This is lazy. If user puts app into background, queries will abort.

    val danmakuListState = DanmakuListStateProducer(
        displayFlow = episodeDanmakuLoader.displayFlow,
        selfId = danmakuRepository.selfId,
    ).stateFlow.stateIn(
        backgroundScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = DanmakuListState.Loading,
    )

    private val commentStateRestarter = FlowRestarter()
    private val commentLoadFailureChannel = Channel<Throwable>(Channel.BUFFERED)

    @OptIn(UnsafeEpisodeSessionApi::class)
    val episodeCommentsPager = episodeIdFlow
        .restartable(commentStateRestarter)
        .flatMapLatest { episodeId ->
            episodeCommentRepository.subjectEpisodeCommentsPager(
                episodeId.toLong(),
                // Ani 评论正常但服务端没取到 Bangumi 评论: 列表照常显示, 额外提示一次, 免得看起来像"没有评论"
                onBangumiUnavailable = {
                    commentLoadFailureChannel.trySend(
                        RepositoryServiceUnavailableException("Bangumi episode comments unavailable"),
                    )
                },
            )
        }.cachedIn(backgroundScope)

    @OptIn(UnsafeEpisodeSessionApi::class)
    val episodeCommentState: CommentState = CommentState(
        list = episodeCommentsPager.map { page -> page.map { it.parseToUIComment() } }.cachedIn(backgroundScope),
        countState = stateOf(null),
        onSubmitCommentReaction = { comment, value, selected ->
            // Bangumi 评论只读, 不支持提交表情回应
            if (comment.source == UICommentSource.ANI) {
                episodeCommentRepository.submitReaction(
                    // 用评论所属集而非当前播放集: 自动连播/页内切集后两者可能不一致
                    episodeId = comment.episodeId ?: episodeIdFlow.first().toLong(),
                    commentId = comment.sourceCommentId,
                    value = value,
                    selected = selected,
                )
            }
        },
        backgroundScope = backgroundScope,
        commentLoadFailures = commentLoadFailureChannel.receiveAsFlow(),
        onSubmitCommentVote = { comment, vote ->
            // Bangumi 评论只读, 不支持点赞
            if (comment.source == UICommentSource.ANI) {
                episodeCommentRepository.submitVote(
                    episodeId = comment.episodeId ?: episodeIdFlow.first().toLong(),
                    commentId = comment.sourceCommentId,
                    vote = vote?.toCommentVoteValue(),
                )
            }
        },
    )

    @OptIn(UnsafeEpisodeSessionApi::class)
    val commentReportState: CommentReportState = CommentReportState(
        onSubmitReport = { comment, reason, detail ->
            commentReportService.createReport(
                targetType = CommentReportTargetType.EPISODE_COMMENT,
                targetId = comment.sourceCommentId,
                reason = reason.toDataReason(),
                commentAuthorId = comment.author?.id,
                detail = detail.takeIf { it.isNotEmpty() },
                contentSnapshot = comment.reportSnapshotText(),
                subjectId = subjectId.toLong(),
                // 举报里的 episodeId 必须是评论所属集
                episodeId = comment.episodeId ?: episodeIdFlow.first().toLong(),
            )
        },
        backgroundScope = backgroundScope,
    )

    @OptIn(UnsafeEpisodeSessionApi::class)
    val commentEditorState: CommentEditorState = CommentEditorState(
        showExpandEditCommentButton = true,
        initialEditExpanded = false,
        panelTitle = subjectInfoFlow
            .combine(episodeInfoFlow) { sub, epi -> "${sub.displayName} ${epi?.renderEpisodeEp()}" }
            .produceState(null),
        stickers = flowOf(BangumiCommentSticker.map { EditCommentSticker(it.first, it.second) })
            .produceState(emptyList()),
        richTextRenderer = { text ->
            withContext(Dispatchers.Default) {
                with(CommentMapperContext) { parseBBCode(text) }
            }
        },
        onSend = { context, content -> postCommentUseCase(context, content) },
        onUploadImage = { uploadCommentImageUseCase(it) },
        onCheckImageStatus = { getCommentImageStatusUseCase(it) },
        backgroundScope = backgroundScope,
    )

    /**
     * 评论 tab 里原地打开的评论 thread. 状态放在这里, 旋转屏幕不丢; 切集时由页面关掉.
     */
    val commentThreadHost: CommentThreadHost = CommentThreadHost { key, snapshot ->
        episodeCommentThreadState(
            key = key,
            target = key.target as CommentThreadTarget.Episode,
            snapshot = snapshot,
            repository = episodeCommentRepository,
            backgroundScope = backgroundScope,
        )
    }

    /**
     * 删除自己的评论. 删除成功后不重新加载列表, 只把这条评论从列表或打开着的 thread 里去掉.
     */
    @OptIn(UnsafeEpisodeSessionApi::class)
    val commentDeleteState: CommentDeleteState = CommentDeleteState(
        onDelete = { request ->
            episodeCommentRepository.deleteComment(
                // 用评论所属集而非当前播放集: 自动连播/页内切集后两者可能不一致
                episodeId = request.comment.episodeId ?: episodeIdFlow.first().toLong(),
                commentId = request.comment.sourceCommentId,
            )
            commentThreadHost.onCommentDeleted(
                request,
                listState = episodeCommentState,
                refreshList = { commentStateRestarter.restart() },
            )
        },
        backgroundScope = backgroundScope,
    )

    /**
     * 从评论列表打开 [comment] 的 thread, 列表里已有的这条评论作为快照先显示.
     */
    @OptIn(UnsafeEpisodeSessionApi::class)
    suspend fun openCommentThread(comment: UIComment) {
        val episodeId = comment.episodeId?.toInt() ?: fetchPlayState.getCurrentEpisodeId()
        commentThreadHost.open(
            CommentThreadKey(CommentThreadTarget.Episode(subjectId, episodeId), comment.stableId),
            snapshot = comment,
        )
    }

    /**
     * 评论或回复发送成功后刷新评论列表; 打开着 thread 时 thread 也一并刷新, 让新内容立刻出现.
     */
    fun refreshComments() {
        commentStateRestarter.restart()
        commentThreadHost.current?.onReplySent()
    }

    // Combine original chapters with AutoSkip rules fetched from server
    @OptIn(UnsafeEpisodeSessionApi::class, InternalMediampApi::class)
    private val autoSkipChaptersFlow: Flow<List<Chapter>> = combine(
        fetchPlayState.episodeSessionFlow.flatMapLatest { session ->
            autoSkipRepository.rulesFlow(session.episodeId)
        },
        player.mediaProperties.mapNotNull { it?.durationMillis?.milliseconds },
        settingsRepository.videoScaffoldConfig.flow
            .map { it.opEdSkipDuration }
            .distinctUntilChanged(),
    ) { millisecondTimes, videoLength, opEdSkipDuration ->
        val durationMillis = when {
            videoLength > 20.minutes -> opEdSkipDuration.inWholeMilliseconds
            videoLength > 10.minutes -> 55_000L
            else -> 0L
        }
        if (durationMillis == 0L) {
            emptyList()
        } else {
            millisecondTimes.mapIndexed { index, t ->
                val name = if (millisecondTimes.size == 2) {
                    val anotherIndex = if (index == 0) 1 else 0
                    if (t <= millisecondTimes[anotherIndex]) {
                        "OP"
                    } else {
                        "ED"
                    }
                } else {
                    "Ch ${index + 1}"
                }
                Chapter(
                    name,
                    durationMillis,
                    t,
                )
            }
        }
    }.catch {
        logger.warn(it) { "Failed to fetch AutoSkip chapters" }
    }


    private val combinedChaptersFlow: Flow<List<Chapter>> =
        combine(
            (player.chapters ?: flowOf(emptyList())),
            flow {
                emit(emptyList()) // 先给个空列表, 避免刚开始时因为等待网络而没有进度
                emitAll(autoSkipChaptersFlow)
            },
        ) { a, b -> if (b.isEmpty()) a else (a + b) }

    // Chapters to be displayed on progress slider (merged with AutoSkip rules)
    val progressChaptersFlow: Flow<List<Chapter>> = combinedChaptersFlow

    val playerSkipOpEdState: PlayerSkipOpEdState = PlayerSkipOpEdState(
        chapters = combinedChaptersFlow.produceState(emptyList()),
        onSkip = {
            launchInBackground(Dispatchers.Main) {
                player.seekTo(it)
            }
        },
        videoLength = player.mediaProperties.mapNotNull { it?.durationMillis?.milliseconds }
            .produceState(0.milliseconds),
    )

    private val matchingDanmakuPresenter = MutableStateFlow<MatchingDanmakuPresenter?>(null)
    private var matchingDanmakuJob: Job? = null

    val pageState = fetchPlayState.episodeSessionFlow.transformLatest { episodeSession ->
        logger.info { "Switching to new episodeSession ${episodeSession.episodeId}" }
        coroutineScope {
            emitAll(createPageStateFlow(episodeSession))
            awaitCancellation()
        }
    }.stateIn(backgroundScope, started = SharingStarted.WhileSubscribed(5_000), null)

    private val danmakuConfigState = mutableStateOf(DanmakuConfig.Default)
    val danmakuHostState = DanmakuHostState(danmakuConfigState, DanmakuTrackProperties.Default)

    private fun CoroutineScope.createPageStateFlow(episodeSession: EpisodeSession): Flow<EpisodePageState> {
        // 保证数据源会一直查询, 否则会显示许多 CANCELLED 日志
        episodeSession.fetchSelectFlow.flatMapLatest {
            it?.mediaFetchSession?.cumulativeResults ?: flowOfEmptyList()
        }.launchIn(this)

        val filteredSourceResults = MediaSourceResultsFilterer(
            results = episodeSession.fetchSelectFlow.map {
                it?.mediaFetchSession?.mediaSourceResults ?: emptyList()
            },
            settings = settingsRepository.mediaSelectorSettings.flow,
            flowScope = this,
        ).filteredSourceResults
            .shareIn(this, started = SharingStarted.Lazily, replay = 1)

        val mediaSourceResultsFlow = MediaSourceResultListPresenter(
            filteredSourceResults,
            getPreferredWebMediaSource(subjectId),
            includedMediaFlow = episodeSession.fetchSelectFlow.flatMapLatest {
                it?.mediaSelector?.filteredCandidatesMedia ?: flowOfEmptyList()
            },
        ).presentationFlow
            .shareIn(this, SharingStarted.Lazily, replay = 1)

        val mediaSourceLoadingFlow = episodeSession.mediaSourceLoadingFlow
            .holdLoadingEnded()
            .shareIn(this, started = SharingStarted.Lazily, replay = 1)

        val mediaSelectorSummaryStateProducer = MediaSelectorSummaryStateProducer(
            episodeSession.fetchSelectFlow.mapNotNull { it?.mediaSelector }
                .flatMapLatest { it.selectedMaybeExcludedMedia }
                .onStart { emit(null) },
            filteredSourceResults,
            getMediaSelectorSettings(),
            getMediaSourceInstances.getAsMediaSourceInfoWithId(),
            mediaSourceLoadingFlow = mediaSourceLoadingFlow,
        ).flow.stateIn(
            this,
            started = SharingStarted.Lazily,
            initialValue = MediaSelectorSummary.AutoSelecting(listOf(), estimate = 10.seconds),
        )

        val selectedMediaFlow =
            episodeSession.fetchSelectFlow.flatMapLatest { it?.mediaSelector?.selected ?: flowOfNull() }
        val autoSelectEndedFlow = combine(mediaSourceLoadingFlow, selectedMediaFlow) { loading, selected ->
            !loading && selected == null
        }.distinctUntilChanged()
        return me.him188.ani.utils.coroutines.flows.combine(
            selfInfoFlow,
            episodeSession.infoBundleFlow.distinctUntilChanged().onStart { emit(null) },
            episodeSession.infoLoadErrorStateFlow,
            episodeSession.fetchSelectFlow,
            combine(
                episodeDanmakuLoader.danmakuLoadingStateFlow,
                episodeDanmakuLoader.fetchResults,
                settingsRepository.danmakuEnabled.flow,
                ::DanmakuStatistics,
            ).distinctUntilChanged(),
            settingsRepository.danmakuEnabled.flow,
            settingsRepository.danmakuConfig.flow,
            episodeSession.fetchSelectFlow.map { fetchSelect ->
                if (fetchSelect != null) {
                    MediaSelectorState(
                        fetchSelect.mediaSelector,
                        filteredSourceResults,
                        mediaSourceInfoProvider,
                        getPreferredWebMediaSource(subjectId),
                        backgroundScope,
                        webSessionManager,
                        btFilterState,
                        listener = PlayFlowMediaSelectorListener(
                            playFlow,
                            currentEpisode = { currentPlayFlowEpisode },
                            onUserSelect = { _, _ -> forgetBrowseMemory() },
                        ),
                    )
                } else {
                    // TODO: 2025/1/22 We should not use createTestMediaSelectorState
                    @OptIn(TestOnly::class)
                    createTestMediaSelectorState(backgroundScope, btFilterState)
                }
            },
            mediaSourceResultsFlow.map { MediaSourceResultListPresentation(it) },
            mediaSelectorSummaryStateProducer,
            initialMediaSelectorModeFlow(mediaSourceResultsFlow),
            matchingDanmakuPresenter.flatMapLatest { presenter ->
                presenter?.uiState?.map { state ->
                    if (state.hasAppliedResults) null else presenter to state
                } ?: flowOfNull()
            },
            combine(selectedMediaFlow, player.mediaData) { selectedMedia, mediaData ->
                MediaShareData.from(selectedMedia, mediaData)
            },
            autoSelectEndedFlow,
        ) { authState, subjectEpisodeBundle, subjectLoadError, fetchSelect, danmakuStatistics, danmakuEnabled, danmakuConfig, mediaSelectorState, mediaSourceResultsPresentation, mediaSelectorSummary, initialMediaSelectorMode, matchingDanmaku, shareData, autoSelectEnded ->

            val (subject, episode) = if (subjectEpisodeBundle == null) {
                SubjectPresentation.Placeholder to EpisodePresentation.Placeholder
            } else { // modern JVM will optimize out the Pair creation
                Pair(
                    subjectEpisodeBundle.subjectInfo.toPresentation(),
                    subjectEpisodeBundle.episodeCollectionInfo.toPresentation(subjectEpisodeBundle.subjectCollectionInfo.recurrence),
                )
            }

            if (subjectLoadError != null) { // TODO: 2025/1/6 display load error in UI 
                logger.warn { "InfoBundle load error: $subjectLoadError" }
            }

            fun getLoadError(): EpisodePageLoadError? {
                // 注意, 这是有显示优先级的. 优先显示重大错误.
                subjectLoadError?.let {
                    return EpisodePageLoadError.SubjectError(subjectLoadError)
                }
                return null
            }

            EpisodePageState(
                selfInfo = authState,
                mediaSelectorState = mediaSelectorState,
                mediaSourceResultListPresentation = mediaSourceResultsPresentation,
                danmakuStatistics = danmakuStatistics,
                subjectPresentation = subject,
                episodePresentation = episode,
                danmakuEnabled = danmakuEnabled,
                danmakuConfig = danmakuConfig,
                isLoading = subjectEpisodeBundle == null,
                loadError = getLoadError(),
                playingEpisodeSummary = if (subjectEpisodeBundle == null) {
                    null
                } else {
                    PlayingEpisodeSummary(
                        episodeSort = subjectEpisodeBundle.episodeInfo.sort,
                        episodeName = subjectEpisodeBundle.episodeInfo.displayName,
                        subjectName = subjectEpisodeBundle.subjectInfo.displayName,
                        episodeOriginalName = subjectEpisodeBundle.episodeInfo.nameOrNameCn,
                        subjectOriginalName = subjectEpisodeBundle.subjectInfo.nameOrNameCn,
                        subjectTags = listOf(), // todo: tags, see figma
                        subjectCoverUrl = subjectEpisodeBundle.subjectInfo.imageLarge,
                        rating = subjectEpisodeBundle.subjectInfo.ratingInfo,
                        selfRatingInfo = subjectEpisodeBundle.subjectCollectionInfo.selfRatingInfo,
                    )
                },
                mediaSelectorSummary = mediaSelectorSummary,
                initialMediaSelectorMode = initialMediaSelectorMode,
                watchingEpisode = subjectEpisodeBundle?.episodeInfo?.toWatchingEpisode(),
                matchingDanmakuPresenter = matchingDanmaku?.first,
                matchingDanmakuUiState = matchingDanmaku?.second?.copy(
                    initialQuery = subjectEpisodeBundle?.subjectInfo?.nameCnOrName ?: "",
                ),
                // 查询会话按条目共用, 其请求里的当前剧集是首次打开的那一集; 编辑器展示并提交本集
                fetchRequest = fetchSelect?.mediaFetchSession?.latestRequest?.first()?.let { request ->
                    subjectEpisodeBundle?.episodeInfo?.let { request.withCurrentEpisode(it) } ?: request
                },
                shareData = shareData,
                autoSelectEnded = autoSelectEnded,
            )
        }
    }

    suspend fun switchEpisode(episodeId: Int) {
        // 页内切集不经过 AniNavigator, 需在此单独过导航守卫 (如一起看跟随中只能去 host 所在集);
        // 引导性的切集走 extension 的 context.switchEpisode, 不经过这里, 不受影响.
        if (!EpisodeNavigationGuardRegistry.checkOrNotifyDenied(subjectId, episodeId)) return
        // 在后台 dispatchers 中操作
        backgroundScope.launch {
            fetchPlayState.switchEpisode(episodeId)
        }.join()
    }

    @OptIn(UnsafeEpisodeSessionApi::class)
    suspend fun postDanmaku(danmaku: DanmakuContent): DanmakuInfo {
        return withContext(Dispatchers.Default) {
            danmakuRepository.post(fetchPlayState.getCurrentEpisodeId(), danmaku)
        }
    }

    /**
     * 发送弹幕时使用的样式 (颜色, 位置), 持久化在 [SettingsRepository.danmakuSettings].
     */
    val danmakuSendStyleFlow: Flow<DanmakuSendStyle> =
        settingsRepository.danmakuSettings.flow.map { it.toDanmakuSendStyle() }

    fun setDanmakuSendStyle(style: DanmakuSendStyle) {
        launchInBackground {
            settingsRepository.danmakuSettings.update {
                copy(sendColor = style.color, sendLocation = style.location)
            }
        }
    }

    fun setDanmakuEnabled(enabled: Boolean) {
        launchInBackground {
            setDanmakuEnabledUseCase(enabled)
        }
    }

    fun savePlayerVolume(volume: Float, mute: Boolean) {
        launchInBackground {
            tasker.invoke {
                delay(200)
                settingsRepository.videoScaffoldConfig
                    .update { copy(playerVolume = VideoScaffoldConfig.PlayerVolume(volume, mute)) }
            }
        }
    }

    fun refreshFetch() {
        launchInBackground {
            playFlow.recordUserAction(currentPlayFlowEpisode, PlayFlowUserAction.REFRESH_ALL)
            // 手动重新查询: 清除本条目的 web 源搜索缓存, 让所有数据源真正重新搜索
            selectorEpisodeCacheRepository.clearByRequestedSubject(subjectId)
            // Although it's flow, it should be ready.
            fetchPlayState.episodeSessionFlow.flatMapLatest { it.fetchSelectFlow }
                .mapNotNull { it?.mediaFetchSession }
                .firstOrNull()
                ?.restartAll()
        }
    }

    /**
     * UI handler for the "skip OP/ED" button.
     * Reports the action to server with throttling and then performs the seek.
     */
    @OptIn(UnsafeEpisodeSessionApi::class)
    fun onClickSkipOpEd(currentPositionMillis: Long) {
        val skipDuration = videoScaffoldConfig.opEdSkipDuration
        // Seek immediately for UX
        player.skip(skipDuration.inWholeMilliseconds)
        // Report in background
        launchInBackground {
            logger.info {
                "Reporting skip ${skipDuration.inWholeSeconds} at ${currentPositionMillis / 1000}s"
            }
            val episodeId = fetchPlayState.getCurrentEpisodeId()
            val selected = fetchPlayState.episodeSessionFlow.firstOrNull()
                ?.fetchSelectFlow
                ?.firstOrNull()
                ?.mediaSelector
                ?.selected
                ?.firstOrNull()
            // 本地文件不对应任何数据源, 其时间轴不应计入该剧集的跳过统计
            if (selected == null || LocalFileMedia.isLocalFile(selected)) return@launchInBackground
            val mediaSourceId = selected.mediaSourceId
            val timeSeconds = (currentPositionMillis / 1000).toInt()
            if (timeSeconds < 0 || timeSeconds > 200 * 60) {
                logger.warn {
                    "Refusing to report skip ${skipDuration.inWholeSeconds} at invalid time ${timeSeconds}s"
                }
                return@launchInBackground
            }
            autoSkipRepository.reportSkip(episodeId, mediaSourceId, timeSeconds, currentPositionMillis)
        }
    }

    fun restartSource(instanceId: String) {
        launchInBackground {
            val result = fetchPlayState.episodeSessionFlow.flatMapLatest { it.fetchSelectFlow }
                .mapNotNull { it?.mediaFetchSession }
                .firstOrNull()
                ?.mediaSourceResults
                ?.find { it.instanceId == instanceId }
                ?: return@launchInBackground
            playFlow.recordUserAction(currentPlayFlowEpisode, PlayFlowUserAction.REFRESH_SOURCE, result.mediaSourceId)
            // 手动刷新单个源: 只清除该源的搜索缓存, 让它真正重新搜索, 不影响其他源的缓存
            selectorEpisodeCacheRepository.clearByRequestedSubjectAndSource(subjectId, result.mediaSourceId)
            result.restart()
        }
    }

    /**
     * 在当前剧集播放用户指定的本地视频文件 [file] (拖入窗口, 或经选择器的「使用本地视频文件」选择), 不经过数据源选择.
     *
     * 只对当前剧集的本次播放有效: 不更新数据源偏好, 之后仍可在数据源选择器中换回其他资源;
     * 切换剧集或重新进入播放页后照常自动选择数据源. 若剧集信息加载完成前切换了剧集, 则放弃播放.
     *
     * @param trigger 用户从哪里指定的文件.
     */
    fun playLocalVideoFile(file: LocalVideoFile, trigger: SelectTrigger = SelectTrigger.PICKED_FILE) {
        launchInBackground {
            val session = fetchPlayState.episodeSessionFlow.value
            val mediaSelector = fetchPlayState.episodeSessionFlow
                .mapLatest { current ->
                    if (current !== session) return@mapLatest null
                    current.fetchSelectFlow.filterNotNull().first().mediaSelector
                }
                .first()
                ?: return@launchInBackground
            val media = when (file) {
                is LocalVideoFile.File -> LocalFileMedia.create(file.path)
                is LocalVideoFile.Document -> LocalFileMedia.createFromContentUri(file.uri, file.displayName)
            }
            logger.info { "Playing local video: ${media.originalUrl}" }
            mediaSelector.selectTemporarily(media, trigger)
        }
    }

    private var pausedForLocalFilePicker = false

    override fun onLocalFilePickerOpen() {
        // 只管本机的播放: 投屏时电视上的播放不受手机上的文件选择器影响
        pausedForLocalFilePicker = !playbackAutomationSuppressed.value && localPlayer.state.value.playWhenReady
        if (pausedForLocalFilePicker) localPlayer.pause()
    }

    override fun onLocalFilePickerCancelled() {
        if (pausedForLocalFilePicker) localPlayer.play()
        pausedForLocalFilePicker = false
    }

    override fun onLocalFilePicked(file: LocalVideoFile) {
        pausedForLocalFilePicker = false // 新资源打开后自动播放
        playLocalVideoFile(file)
    }

    /**
     * [ManualBrowseState] 的 onPlay: 取当前 session 的 selector;
     * memory != null → `select(media)` 后写记忆; 否则 `selectTemporarily(media)`.
     * 记忆写入失败只记日志: select 已经发生, 页面按成功关闭.
     */
    private suspend fun playBrowsedMedia(media: Media, memory: ManualBrowseMemory?) {
        val session = fetchPlayState.episodeSessionFlow.value
        val mediaSelector = fetchPlayState.episodeSessionFlow
            .mapLatest { current ->
                if (current !== session) return@mapLatest null
                current.fetchSelectFlow.filterNotNull().first().mediaSelector
            }
            .first()
            ?: return
        if (memory != null) {
            mediaSelector.select(media, SelectTrigger.MANUAL_BROWSE)
            try {
                manualBrowseMemoryRepository.set(subjectId, memory)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn(e) { "Failed to save manual browse memory for subject $subjectId" }
            }
        } else {
            mediaSelector.selectTemporarily(media, SelectTrigger.MANUAL_BROWSE)
        }
    }

    /**
     * 删除本条目的浏览记忆, 下一集回到自动匹配. 失败只记日志.
     */
    private suspend fun forgetBrowseMemory() {
        try {
            manualBrowseMemoryRepository.remove(subjectId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "Failed to remove manual browse memory for subject $subjectId" }
        }
    }

    fun onUIReady() {
        fetchPlayState.onUIReady()
    }

    @UiThread
    suspend fun collectDanmakuConfig() {
        pageState
            .filterNotNull()
            .collect { state ->
                danmakuConfigState.value = state.danmakuConfig
            }
    }

    init {
        launchInBackground {
            val defaultMode = settingsRepository.videoScaffoldConfig.flow
                .first()
                .videoEnhancementDefaultTier
            videoEnhancement?.setMode(defaultMode.toVideoEnhancementMode())
        }

        // 投屏时是否带上弹幕: 用户打开了 "在电视上显示弹幕", 并且没有关掉弹幕
        if (castState != null) {
            launchInBackground {
                combine(
                    settingsRepository.videoScaffoldConfig.flow.map { it.castDanmaku },
                    settingsRepository.danmakuEnabled.flow,
                ) { castDanmaku, danmakuEnabled -> castDanmaku && danmakuEnabled }
                    .distinctUntilChanged()
                    .collect { enabled -> fetchPlayState.setCastDanmaku(if (enabled) castDanmakuFlow else null) }
            }
        }

        // 跳过 OP 和 ED
        launchInBackground {
            settingsRepository.videoScaffoldConfig.flow
                .map { it.autoSkipOpEd }
                .distinctUntilChanged()
                .debounce(1000)
                .collectLatest { enabled ->
                    val prefetchController = fetchPlayState.playerSession.prefetchController
                    if (!enabled) {
                        prefetchController.setPrefetchRequest(null)
                        return@collectLatest
                    }

                    // 根据当前倍速调整采样间隔, 使其在媒体时间线上对应一秒.
                    val positionSamples = player.features[PlaybackSpeed]?.let { playbackSpeed ->
                        playbackSpeed.valueFlow
                            .onStart { emit(playbackSpeed.value) }
                            .distinctUntilChanged()
                            .flatMapLatest { speed ->
                                player.currentPositionMillis.sampleWithInitial(
                                    opEdAutoSkipSampleIntervalMillis(speed),
                                )
                            }
                    } ?: player.currentPositionMillis.sampleWithInitial(
                        OP_ED_AUTO_SKIP_BASE_SAMPLE_INTERVAL_MILLIS,
                    )
                    @OptIn(UnsafeEpisodeSessionApi::class)
                    combine(
                        positionSamples,
                        episodeIdFlow,
                        episodeCollectionsFlow,
                    ) { pos, id, collections ->
                        // 不止一集并且当前是第一集时不跳过
                        val skipAllowed = !(collections.size > 1 && collections.getOrNull(0)?.episodeId == id) &&
                                !playbackAutomationGate.suppressed.value && isAutoSkipOpEdAllowed
                        if (skipAllowed) {
                            playerSkipOpEdState.update(pos)
                            // 即将自动跳过时, 提前缓存跳转目标处的数据, 跳过后可立即续播
                            prefetchController.setPrefetchRequest(playerSkipOpEdState.prefetchRequest)
                        } else {
                            prefetchController.setPrefetchRequest(null)
                        }
                    }.collect()
                }
        }
    }

    override fun onCleared() {
        super.onCleared()
        videoEnhancement?.close()
        webSessionManager.cancelAutoSolves()
        backgroundScope.launch(NonCancellable + CoroutineName("EpisodeViewModel#onCleared")) {
            fetchPlayState.onClose()
        }
    }

    override fun getKoin(): Koin = koin

    fun setDanmakuSourceEnabled(serviceId: DanmakuServiceId, enabled: Boolean) {
        episodeDanmakuLoader.setEnabled(serviceId, enabled)
    }

    fun setDanmakuSourceShiftMillis(serviceId: DanmakuServiceId, shiftMillis: Long) {
        episodeDanmakuLoader.setShiftMillis(serviceId, shiftMillis)
    }

    /** 校准对话框打开期间的临时偏移，仅作用于当前播放会话。 */
    fun previewDanmakuSourceShiftMillis(serviceId: DanmakuServiceId, shiftMillis: Long?) {
        episodeDanmakuLoader.previewShiftMillis(serviceId, shiftMillis)
    }

    /** 控制播放器控件与侧边面板在拖动校准滑块时淡出。 */
    var danmakuShiftPreviewActive: Boolean by mutableStateOf(false)
        private set

    fun updateDanmakuShiftPreviewActive(active: Boolean) {
        if (danmakuShiftPreviewActive != active) {
            danmakuShiftPreviewActive = active
        }
    }

    fun startMatchingDanmakuForService(serviceId: DanmakuServiceId) {
        val providerId = pageState.value?.danmakuStatistics?.fetchResults
            ?.firstOrNull { it.serviceId == serviceId }?.providerId ?: return
        startMatchingDanmaku(providerId)
    }

    fun startMatchingDanmaku(id: DanmakuProviderId) {
        val provider = episodeDanmakuLoader.getInteractiveDanmakuFetcherOrNull(id)?.startInteractiveMatch() ?: return
        val session = fetchPlayState.episodeSessionFlow.value
        matchingDanmakuJob?.cancel()
        matchingDanmakuJob = backgroundScope.launch(Dispatchers.Main.immediate) {
            val presenter = MatchingDanmakuPresenter(provider, this) { results ->
                if (fetchPlayState.episodeSessionFlow.value === session) {
                    episodeDanmakuLoader.overrideResults(subjectId, session.episodeId, provider.providerId, results)
                }
            }
            matchingDanmakuPresenter.value = presenter
            try {
                fetchPlayState.episodeSessionFlow.first { it !== session }
            } finally {
                coroutineContext.cancelChildren()
                matchingDanmakuPresenter.compareAndSet(presenter, null)
            }
        }
    }

    fun cancelMatchingDanmaku() {
        matchingDanmakuJob?.cancel()
    }

    fun updateFetchRequest(request: MediaFetchRequest) {
        launchInBackground {
            playFlow.recordUserAction(currentPlayFlowEpisode, PlayFlowUserAction.EDIT_QUERY)
            // 编辑查询条件后会重启所有源的搜索, 同样清除本条目的 web 源搜索缓存
            selectorEpisodeCacheRepository.clearByRequestedSubject(subjectId)
            fetchPlayState.episodeSessionFlow
                .firstOrNull()
                ?.fetchSelectFlow
                ?.firstOrNull()
                ?.mediaFetchSession
                ?.setFetchRequest(request)
        }
    }

    @OptIn(UnsafeEpisodeSessionApi::class)
    fun retryLoad(error: EpisodePageLoadError) {
        launchInBackground {
            playFlow.recordUserAction(currentPlayFlowEpisode, PlayFlowUserAction.RETRY_INFO)
            when (error) {
                is EpisodePageLoadError.SeriesError -> {
                    fetchPlayState.restartLoad()
                }

                is EpisodePageLoadError.SubjectError -> {
                    fetchPlayState.restartLoad()
                }
            }
        }
    }

    private suspend fun MediampPlayer.applyCustomOptions() {
        val config = try {
            settingsRepository.playerKernelConfig.flow.map { it.mpvOptions }.first()
        } catch (e: Exception) {
            if (e !is CancellationException) logger.warn(e) { "Failed to get custom mpv options." }
            return
        }

        applyMpvOptions(parseMpvOptions(config))
    }
}

/**
 * 把请求里的当前剧集换成 [episode], 其余字段 (条目名等) 不变. 查询会话按条目共用时, 请求里的当前剧集是创建会话的那一集.
 * 请求的当前剧集已是 [episode] 时原样返回, 用户在编辑器里改过的集数保留.
 */
private fun MediaFetchRequest.withCurrentEpisode(episode: EpisodeInfo): MediaFetchRequest {
    if (episodeId == episode.episodeId.toString()) return this
    return copy(
        episodeId = episode.episodeId.toString(),
        episodeSort = episode.sort,
        episodeName = episode.displayName,
        episodeEp = episode.ep,
    )
}
