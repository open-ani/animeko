/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeContent
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import me.him188.ani.app.data.models.preference.DarkMode
import me.him188.ani.app.data.models.preference.VideoScaffoldConfig
import me.him188.ani.app.domain.comment.CommentContext
import me.him188.ani.app.domain.media.fetch.isFinal
import me.him188.ani.app.domain.media.player.data.suppliedFramePreview
import me.him188.ani.app.domain.media.selector.SelectTrigger
import me.him188.ani.app.navigation.CommentThreadTarget
import me.him188.ani.app.navigation.LocalNavigator
import me.him188.ani.app.pip.LocalPictureInPictureController
import me.him188.ani.app.pip.NoOpPictureInPictureController
import me.him188.ani.app.pip.PictureInPictureController
import me.him188.ani.app.pip.rememberPictureInPictureController
import me.him188.ani.app.pip.shouldAutoEnterPictureInPicture
import me.him188.ani.app.platform.LocalContext
import me.him188.ani.app.platform.features.StreamType
import me.him188.ani.app.platform.features.getComponentAccessors
import me.him188.ani.app.tools.rememberUiMonoTasker
import me.him188.ani.app.ui.comment.CommentDeleteHost
import me.him188.ani.app.ui.comment.CommentDeleteState
import me.him188.ani.app.ui.comment.CommentEditorState
import me.him188.ani.app.ui.comment.CommentReportHost
import me.him188.ani.app.ui.comment.CommentReportState
import me.him188.ani.app.ui.comment.CommentState
import me.him188.ani.app.ui.comment.UIComment
import me.him188.ani.app.ui.comment.thread.CommentThreadHost
import me.him188.ani.app.ui.comment.thread.CommentThreadHostContent
import me.him188.ani.app.ui.comment.thread.CommentThreadPane
import me.him188.ani.app.ui.danmaku.DanmakuEditorState
import me.him188.ani.app.ui.danmaku.DanmakuStylePanel
import me.him188.ani.app.ui.danmaku.DummyDanmakuEditor
import me.him188.ani.app.ui.danmaku.PlayerDanmakuEditor
import me.him188.ani.app.ui.danmaku.PlayerDanmakuHost
import me.him188.ani.app.ui.danmaku.danmakuSendErrorMessage
import me.him188.ani.app.ui.episode.danmaku.MatchingDanmakuDialog
import me.him188.ani.app.ui.external.placeholder.placeholder
import me.him188.ani.app.ui.foundation.ImageViewer
import me.him188.ani.app.ui.foundation.ImageViewerBackHandler
import me.him188.ani.app.ui.foundation.LocalImageViewerHandler
import me.him188.ani.app.ui.foundation.LocalIsPreviewing
import me.him188.ani.app.ui.foundation.LocalPlatform
import me.him188.ani.app.ui.foundation.LocalSubjectAppearanceSettings
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.foundation.WindowDropHandlerEffect
import me.him188.ani.app.ui.foundation.animation.AniAnimatedVisibility
import me.him188.ani.app.ui.foundation.effects.DarkStatusBarAppearance
import me.him188.ani.app.ui.foundation.effects.OnLifecycleEvent
import me.him188.ani.app.ui.foundation.effects.OverrideCaptionButtonAppearance
import me.him188.ani.app.ui.foundation.effects.ScreenOnEffect
import me.him188.ani.app.ui.foundation.effects.ScreenRotationEffect
import me.him188.ani.app.ui.foundation.ifThen
import me.him188.ani.app.ui.foundation.input.touchHorizontalScrollOnly
import me.him188.ani.app.ui.foundation.layout.LocalPlatformWindow
import me.him188.ani.app.ui.foundation.layout.currentWindowAdaptiveInfo1
import me.him188.ani.app.ui.foundation.layout.desktopTitleBar
import me.him188.ani.app.ui.foundation.layout.desktopTitleBarPadding
import me.him188.ani.app.ui.foundation.layout.isHeightAtLeastMedium
import me.him188.ani.app.ui.foundation.layout.isHeightCompact
import me.him188.ani.app.ui.foundation.layout.isWidthAtLeastExpanded
import me.him188.ani.app.ui.foundation.layout.isWidthAtLeastMedium
import me.him188.ani.app.ui.foundation.layout.isWidthCompact
import me.him188.ani.app.ui.foundation.layout.limitUnboundedSizeToWindow
import me.him188.ani.app.ui.foundation.layout.setRequestFullScreen
import me.him188.ani.app.ui.foundation.layout.setSystemBarVisible
import me.him188.ani.app.ui.foundation.navigation.BackHandler
import me.him188.ani.app.ui.foundation.pagerTabIndicatorOffset
import me.him188.ani.app.ui.foundation.rememberImageViewerHandler
import me.him188.ani.app.ui.foundation.theme.AniTheme
import me.him188.ani.app.ui.foundation.theme.LocalThemeSettings
import me.him188.ani.app.ui.foundation.theme.isSystemInDarkThemeDetected
import me.him188.ani.app.ui.foundation.theme.weaken
import me.him188.ani.app.ui.foundation.widgets.LocalToaster
import me.him188.ani.app.ui.foundation.widgets.showLoadError
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.danmaku_send_hidden_by_quality
import me.him188.ani.app.ui.lang.episode_comments
import me.him188.ani.app.ui.lang.episode_comments_with_count
import me.him188.ani.app.ui.lang.episode_send_danmaku
import me.him188.ani.app.ui.lang.foundation_richtext_external_app_link_warning_prefix
import me.him188.ani.app.ui.lang.foundation_richtext_open_failed_prefix
import me.him188.ani.app.ui.lang.subject_details_tab_details
import me.him188.ani.app.ui.lang.video_player_audio_stalled_muted_hint
import me.him188.ani.app.ui.mediafetch.MediaSourceResultListPresentation
import me.him188.ani.app.ui.mediaselect.MediaSelectorMode
import me.him188.ani.app.ui.mediaselect.common.MediaSelectorDialog
import me.him188.ani.app.ui.mediaselect.common.MediaSelectorDialogContent
import me.him188.ani.app.ui.mediaselect.common.MediaSelectorDialogLayout
import me.him188.ani.app.ui.mediaselect.needsContainer
import me.him188.ani.app.ui.mediaselect.summary.MediaSelectorSummary
import me.him188.ani.app.ui.richtext.RichTextDefaults
import me.him188.ani.app.ui.subject.episode.cast.CastSheet
import me.him188.ani.app.ui.subject.episode.cast.EpisodeCastState
import me.him188.ani.app.ui.subject.episode.comments.EpisodeCommentColumn
import me.him188.ani.app.ui.subject.episode.comments.EpisodeEditCommentSheet
import me.him188.ani.app.ui.subject.episode.details.EpisodeDetails
import me.him188.ani.app.ui.subject.episode.notif.VideoNotifEffect
import me.him188.ani.app.ui.subject.episode.video.components.EpisodeVideoSideSheetPage
import me.him188.ani.app.ui.subject.episode.video.components.EpisodeVideoSideSheets
import me.him188.ani.app.ui.subject.episode.video.components.FloatingFullscreenSwitchButton
import me.him188.ani.app.ui.subject.episode.video.components.SideSheets
import me.him188.ani.app.ui.subject.episode.video.settings.DanmakuSourceSettings
import me.him188.ani.app.ui.subject.episode.video.sidesheet.DanmakuRegexFilterSettings
import me.him188.ani.app.ui.subject.episode.video.sidesheet.EpisodeSelectorSheet
import me.him188.ani.app.ui.subject.episode.video.sidesheet.MediaSelectorSheet
import me.him188.ani.app.ui.subject.episode.video.topbar.EpisodePlayerTitle
import me.him188.ani.app.ui.watchtogether.LocalWatchTogetherPlayerController
import me.him188.ani.app.videoplayer.screenshot.playerScreenshotFileName
import me.him188.ani.app.videoplayer.ui.LocalVideoScaffoldSheetWindowInsets
import me.him188.ani.app.videoplayer.ui.PlaybackSpeedControllerState
import me.him188.ani.app.videoplayer.ui.PlayerControllerState
import me.him188.ani.app.videoplayer.ui.PlayerFullscreenState
import me.him188.ani.app.videoplayer.ui.PlayerKeyboardScope
import me.him188.ani.app.videoplayer.ui.VideoAspectRatioControllerState
import me.him188.ani.app.videoplayer.ui.VideoSideSheetsController
import me.him188.ani.app.videoplayer.ui.gesture.LevelController
import me.him188.ani.app.videoplayer.ui.gesture.NoOpLevelController
import me.him188.ani.app.videoplayer.ui.gesture.asLevelController
import me.him188.ani.app.videoplayer.ui.progress.PlayerControllerDefaults
import me.him188.ani.app.videoplayer.ui.progress.PlayerControllerDefaults.rememberRandomDanmakuPlaceholder
import me.him188.ani.app.videoplayer.ui.progress.rememberMediaProgressFramePreviewState
import me.him188.ani.app.videoplayer.ui.progress.rememberMediaProgressSliderState
import me.him188.ani.app.videoplayer.ui.rememberAlwaysOnRequester
import me.him188.ani.app.videoplayer.ui.rememberPlayerFullscreenState
import me.him188.ani.app.videoplayer.ui.screenshot.PlayerScreenshotOverlay
import me.him188.ani.app.videoplayer.ui.screenshot.rememberPlayerScreenshotController
import me.him188.ani.danmaku.api.DanmakuContent
import me.him188.ani.danmaku.ui.DanmakuHostState
import me.him188.ani.danmaku.ui.DanmakuPresentation
import me.him188.ani.datasources.api.source.MediaFetchRequest
import me.him188.ani.utils.platform.isAndroid
import me.him188.ani.utils.platform.isDesktop
import me.him188.ani.utils.platform.isIos
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import org.openani.mediamp.features.AudioLevelController
import org.openani.mediamp.features.PlaybackSpeed
import org.openani.mediamp.features.VideoAspectRatio
import org.openani.mediamp.features.toggleMute
import org.openani.mediamp.source.MediaData

/**
 * 番剧详情 (播放) 页面
 */
@Composable
fun EpisodeScreen(
    viewModel: EpisodeViewModel,
    modifier: Modifier = Modifier,
    windowInsets: WindowInsets = ScaffoldDefaults.contentWindowInsets,
) {
    val themeSettings = LocalThemeSettings.current
    AniTheme(
        darkModeOverride = if (themeSettings.alwaysDarkInEpisodePage) DarkMode.DARK else null,
    ) {
        // 页面内非输入状态的快捷键作用于视频, 焦点被清空 (例如关闭评论编辑框) 时交回播放器
        PlayerKeyboardScope(viewModel.playerControllerState, modifier.fillMaxSize()) {
            Scaffold(
                contentWindowInsets = WindowInsets(0.dp),
            ) {
                EpisodeScreenContent(
                    viewModel,
                    Modifier,
                    windowInsets = windowInsets,
                )
            }
        }
    }
}

@Composable
private fun EpisodeScreenContent(
    vm: EpisodeViewModel,
    modifier: Modifier = Modifier,
    windowInsets: WindowInsets = ScaffoldDefaults.contentWindowInsets,
) {
    // 处理当用户点击返回键时, 如果是全屏, 则退出全屏
    // 按返回退出全屏
    val context by rememberUpdatedState(LocalContext.current)
    val window = LocalPlatformWindow.current
    val scope = rememberCoroutineScope()

    // 若窗口置顶是通过播放器内按钮开启的, 退出播放页时自动取消置顶
    DisposableEffect(window, vm) {
        onDispose {
            if (vm.desktopAlwaysOnTopSetByPlayer) {
                vm.desktopAlwaysOnTopSetByPlayer = false
                window.setAlwaysOnTop(false)
            }
        }
    }

    val fullscreenState = rememberEpisodeFullscreenState(vm)
    BackHandler(enabled = fullscreenState.isFullscreen) { fullscreenState.request(false) }

    // image viewer
    val imageViewer = rememberImageViewerHandler()
    ImageViewerBackHandler(imageViewer)

    val playerState by vm.player.state.collectAsStateWithLifecycle()
    val playbackAutomationSuppressed by vm.playbackAutomationSuppressed.collectAsStateWithLifecycle()
    if (playerState.playWhenReady && isScreenNeededForPlayback(vm.castState)) {
        ScreenOnEffect()
    }

    var showEditCommentSheet by rememberSaveable { mutableStateOf(false) }
    var didSetPaused by rememberSaveable { mutableStateOf(false) }

    val pauseOnPlaying: () -> Unit = {
        if (playbackAutomationSuppressed) {
            didSetPaused = false
        } else if (vm.player.state.value.playWhenReady) {
            didSetPaused = true
            vm.player.pause()
        } else {
            didSetPaused = false
        }
    }
    val tryUnpause: () -> Unit = {
        if (didSetPaused && !playbackAutomationSuppressed) {
            didSetPaused = false
            vm.player.play()
        }
    }

    val pictureInPictureController = rememberPictureInPictureController(vm.player)

    AutoPauseEffect(
        vm,
        enabled = !playbackAutomationSuppressed,
        pictureInPictureController = pictureInPictureController,
    )
    DisplayModeEffect(vm.videoScaffoldConfig)

    VideoNotifEffect(vm)

    // 将本地视频文件拖入窗口, 即在当前剧集播放该文件
    WindowDropHandlerEffect(rememberEpisodeVideoDropHandler { vm.playLocalVideoFile(LocalVideoFile.File(it), SelectTrigger.DROPPED_FILE) })

    DarkStatusBarAppearance()

    if (vm.videoScaffoldConfig.autoFullscreenOnLandscapeMode) {
        ScreenRotationEffect {
            vm.isFullscreen = it
        }
    }

    // 桌面端窗口可能被系统或用户直接切换全屏 (macOS 绿灯、Win 快捷键), 这是外部状态同步而不是用户意图,
    // 因此只回写状态, 不走 fullscreenState.request (那会再请求一次窗口全屏).
    // 必须在 effect 里写而不是在组合期写: 组合期写 snapshot state 会和 request 的写入互相覆盖.
    if (LocalPlatform.current.isDesktop()) {
        LaunchedEffect(window, vm) {
            snapshotFlow { window.isUndecoratedFullscreen }.collect { vm.isFullscreen = it }
        }
    }

    LaunchedEffect(vm.isFullscreen) {
        // Update system bar visibility whenever fullscreen state changes
        context.setSystemBarVisible(window, !vm.isFullscreen)
    }

    // 只有在首次进入的时候需要设置
    LaunchedEffect(Unit) {
        val audioController = vm.player.features[AudioLevelController]
        if (audioController != null) {
            val persistedPlayerVolume = vm.playerVolumeFlow.first()
            audioController.setVolume(persistedPlayerVolume.level)
            audioController.setMute(persistedPlayerVolume.mute)
        }
    }

    BoxWithConstraints(modifier) {
        val windowSizeClass = currentWindowAdaptiveInfo1().windowSizeClass

        val showExpandedUI = when {
            windowSizeClass.isWidthCompact && windowSizeClass.isHeightCompact -> false
            windowSizeClass.isWidthCompact && windowSizeClass.isHeightAtLeastMedium -> false
            windowSizeClass.isWidthAtLeastMedium && windowSizeClass.isHeightCompact -> true // #1279
            windowSizeClass.isWidthAtLeastExpanded -> true // #932
            else -> false
        }

        // only show dark caption button on compact ui and full screen mode(windows only).
        if (vm.isFullscreen || !showExpandedUI) {
            OverrideCaptionButtonAppearance(isDark = true)
        }

        val pageState = vm.pageState.collectAsStateWithLifecycle()

        when (val page = pageState.value) {
            null -> {
                // TODO: EpisodePage loading
            }

            else -> {
                LaunchedEffect(Unit) {
                    vm.collectDanmakuConfig()
                }

                val danmakuToaster = LocalToaster.current
                val danmakuEditorState = remember(scope, danmakuToaster) {
                    DanmakuEditorState(
                        onPost = { vm.postDanmaku(it) },
                        onPostSuccess = { danmaku ->
                            vm.playerControllerState.toggleFullVisible(false)
                            if (vm.danmakuQualityFilterFlow.first().accepts(danmaku.quality)) {
                                scope.launch {
                                    vm.danmakuHostState.send(DanmakuPresentation(danmaku, isSelf = true))
                                }
                            } else {
                                danmakuToaster.toast(getString(Lang.danmaku_send_hidden_by_quality))
                            }
                        },
                        onStyleChange = { vm.setDanmakuSendStyle(it) },
                        onPostFailure = { danmakuToaster.toast(danmakuSendErrorMessage(it)) },
                    )
                }
                LaunchedEffect(danmakuEditorState) {
                    // 只读取一次初始值. 之后用户的修改由 onStyleChange 持久化, 不再回流, 避免连续点选时闪动.
                    danmakuEditorState.style = vm.danmakuSendStyleFlow.first()
                }

                WatchTogetherPopupVisibilityEffect(
                    playerControllerState = vm.playerControllerState,
                    isFullscreen = vm.isFullscreen,
                    isExpandedLayout = showExpandedUI,
                    sidebarVisible = vm.sidebarVisible,
                    pictureInPictureController = pictureInPictureController,
                )

                page.matchingDanmakuUiState?.let { uiState ->
                    MatchingDanmakuDialog(
                        onDismissRequest = { vm.cancelMatchingDanmaku() },
                        initialQuery = uiState.initialQuery,
                        uiState,
                        onSubmitQuery = {
                            page.matchingDanmakuPresenter?.submitQuery(it)
                        },
                        onSelectSubject = {
                            page.matchingDanmakuPresenter?.selectSubject(it)
                        },
                        onSelectEpisode = {
                            page.matchingDanmakuPresenter?.selectEpisode(it)
                        },
                    )
                }

                CompositionLocalProvider(
                    LocalImageViewerHandler provides imageViewer,
                    LocalPictureInPictureController provides pictureInPictureController,
                ) {
                    EpisodeScreenBody(
                        vm,
                        page,
                        vm.danmakuHostState,
                        danmakuEditorState,
                        showExpandedUI = showExpandedUI,
                        pauseOnPlaying = pauseOnPlaying,
                        tryUnpause = tryUnpause,
                        setShowEditCommentSheet = { showEditCommentSheet = it },
                        modifier = Modifier.fillMaxSize(),
                        windowInsets = windowInsets,
                    )
                }
            }
        }
        ImageViewer(imageViewer) { imageViewer.clear() }
    }

    // 页面级唯一 Host: 评论列表所在 tab 切走时也能收到举报结果提示
    CommentReportHost(vm.commentReportState)
    CommentDeleteHost(vm.commentDeleteState)

    if (showEditCommentSheet) {
        EpisodeEditCommentSheet(
            state = vm.commentEditorState,
            onDismiss = {
                showEditCommentSheet = false
                vm.commentEditorState.cancelSend()
                tryUnpause()
            },
            onSendComplete = {
                val threadOpen = vm.commentThreadHost.current != null
                vm.refreshComments()
                // 新评论在列表顶部; 从 thread 里发的回复由 thread 自己滚到末尾
                if (!threadOpen) {
                    scope.launch {
                        vm.commentLazyGirdState.scrollToItem(0)
                    }
                }
            },
        )
    }

    vm.mediaResolver.ComposeContent()
}

/**
 * 一起看气泡的显隐: 全屏/宽屏收侧边栏时跟随控制条, 其余场景常显.
 *
 * 小窗期间也隐藏: 系统小窗展示整个应用窗口, 而一起看浮层挂在应用根节点上, 不随播放器页最小化,
 * 不隐藏就会浮在小窗的视频上面.
 *
 * @param pictureInPictureController 播放页自己的画中画控制器
 */
@Composable
internal fun WatchTogetherPopupVisibilityEffect(
    playerControllerState: PlayerControllerState,
    isFullscreen: Boolean,
    isExpandedLayout: Boolean,
    sidebarVisible: Boolean,
    pictureInPictureController: PictureInPictureController = NoOpPictureInPictureController,
) {
    val watchTogetherController = LocalWatchTogetherPlayerController.current
    val isInPictureInPicture by pictureInPictureController.isInPictureInPicture.collectAsStateWithLifecycle()

    val playerControllerRequester = remember { Any() }
    val followControllerVisibility = isFullscreen || (isExpandedLayout && !sidebarVisible)

    LaunchedEffect(followControllerVisibility, playerControllerState) {
        snapshotFlow { followControllerVisibility && !playerControllerState.visibility.topBar }
            .collect { watchTogetherController.setRequestHidden(playerControllerRequester, it) }
    }

    LaunchedEffect(isInPictureInPicture) {
        watchTogetherController.setRequestHidden("pictureInPicture", isInPictureInPicture)
    }

    DisposableEffect(watchTogetherController) {
        onDispose {
            watchTogetherController.setRequestHidden(playerControllerRequester, false)
            if (!isInPictureInPicture) watchTogetherController.setRequestHidden("pictureInPicture", false)
        }
    }
}

/**
 * 播放页主体: 播放器, 以及窄屏时下方的详情或宽屏时右侧的侧边栏.
 *
 * 播放器只在这里组合一次, 旋转、进出全屏、切换宽窄布局都不会重建它, 见 [EpisodeScreenLayout].
 */
@Composable
private fun EpisodeScreenBody(
    vm: EpisodeViewModel,
    page: EpisodePageState,
    danmakuHostState: DanmakuHostState,
    danmakuEditorState: DanmakuEditorState,
    showExpandedUI: Boolean,
    pauseOnPlaying: () -> Unit,
    tryUnpause: () -> Unit,
    setShowEditCommentSheet: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    windowInsets: WindowInsets = ScaffoldDefaults.contentWindowInsets,
) {
    val compactWindowInsets = windowInsets
        .union(WindowInsets.desktopTitleBar)
        .run {
            // iOS 上的 top window insets 没有被正确消耗, 手动排除 top insets
            if (LocalPlatform.current.isIos()) {
                only(WindowInsetsSides.Horizontal)
            } else {
                only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
            }
        }
    val videoWindowInsets = when {
        showExpandedUI && vm.isFullscreen -> fullscreenVideoWindowInsets(windowInsets)
        // 非全屏右边还有东西
        // Consider #1923 平板横屏模式下播放器底栏和导航栏重合
        showExpandedUI -> windowInsets.only(WindowInsetsSides.Left + WindowInsetsSides.Vertical)
        vm.isFullscreen -> fullscreenVideoWindowInsets(compactWindowInsets)
        else -> compactWindowInsets
    }
    val mode = episodeScreenLayoutMode(
        isFullscreen = vm.isFullscreen,
        showExpandedUI = showExpandedUI,
        sidebarVisible = vm.sidebarVisible,
        isDesktop = LocalPlatform.current.isDesktop(),
    )

    EpisodeScreenLayout(
        mode,
        video = {
            EpisodeVideo(
                vm,
                page,
                danmakuHostState,
                danmakuEditorState,
                vm.playerControllerState,
                expanded = showExpandedUI || vm.isFullscreen,
                windowInsets = videoWindowInsets,
            )
        },
        secondary = {
            if (showExpandedUI) {
                EpisodeScreenSidebar(
                    vm,
                    page,
                    page.fetchRequest,
                    { vm.updateFetchRequest(it) },
                    pauseOnPlaying = pauseOnPlaying,
                    setShowEditCommentSheet = setShowEditCommentSheet,
                    windowInsets = windowInsets,
                )
            } else {
                EpisodeScreenPhoneDetails(
                    vm,
                    page,
                    danmakuEditorState,
                    pauseOnPlaying = pauseOnPlaying,
                    tryUnpause = tryUnpause,
                    setShowEditCommentSheet = setShowEditCommentSheet,
                    windowInsets = windowInsets,
                )
            }
        },
        modifier = modifier.then(
            if (mode == EpisodeScreenLayoutMode.COMPACT) {
                Modifier.windowInsetsPadding(compactWindowInsets.only(WindowInsetsSides.Horizontal))
            } else {
                Modifier
            },
        ),
    )
}

/**
 * 宽屏布局的侧边栏: 详情与评论两个页.
 */
@Composable
private fun EpisodeScreenSidebar(
    vm: EpisodeViewModel,
    page: EpisodePageState,
    fetchRequest: MediaFetchRequest?,
    onFetchRequestChange: (MediaFetchRequest) -> Unit,
    pauseOnPlaying: () -> Unit,
    setShowEditCommentSheet: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    windowInsets: WindowInsets = ScaffoldDefaults.contentWindowInsets,
) {
    val pagerState = rememberPagerState(initialPage = 0) { 2 }
    val scope = rememberCoroutineScope()

    Column(
        modifier
            .windowInsetsPadding(windowInsets.only(WindowInsetsSides.Right))
            .background(MaterialTheme.colorScheme.background), // scrollable background
    ) {
        val themeSettings = LocalThemeSettings.current
        val isEpPageDarkTheme = when {
            themeSettings.alwaysDarkInEpisodePage -> true
            themeSettings.darkMode == DarkMode.AUTO -> isSystemInDarkThemeDetected()
            else -> themeSettings.darkMode == DarkMode.DARK
        }
        // 如果当前不是 dark theme 并且 是安卓平台 并且 没有设置播放页始终使用暗色主题，则加一个渐变色避免看不清状态栏
        // ios 宽屏模式下会自动隐藏状态栏, 无需处理
        val needShadeBackground = !isEpPageDarkTheme && LocalPlatform.current.isAndroid()
        // 填充 insets 背景颜色
        Spacer(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .ifThen(needShadeBackground) {
                    background(
                        Brush.verticalGradient(
                            listOf(
                                MaterialTheme.colorScheme.scrim,
                                Color.Transparent,
                            ),
                        ),
                    )
                }
                .windowInsetsPadding(
                    // Consider #1767
                    WindowInsets.safeContent // Note: this does not include desktop title bar.
                        .only(WindowInsetsSides.Top),
                ),
        )

        // ExternalContent("", Modifier.fillMaxWidth().height(128.dp))

        TabRow(
            pagerState, scope, { vm.episodeCommentState.count }, Modifier.fillMaxWidth(),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.weaken())

        HorizontalPager(
            state = pagerState,
            Modifier.fillMaxSize().touchHorizontalScrollOnly(),
        ) { index ->
            when (index) {
                0 -> Box(Modifier.fillMaxSize()) {
                    val navigator = LocalNavigator.current
                    val pageState by vm.pageState.collectAsStateWithLifecycle()
                    val toaster = LocalToaster.current
                    pageState?.let { page ->
                        EpisodeDetails(
                            page.mediaSelectorSummary,
                            vm.episodeDetailsState,
                            mediaSelectorMode = vm.mediaSelectorMode ?: page.initialMediaSelectorMode,
                            onMediaSelectorModeChange = { vm.mediaSelectorMode = it },
                            manualBrowseState = vm.manualBrowseState,
                            watchingEpisode = page.watchingEpisode,
                            fetchRequest = fetchRequest,
                            onFetchRequestChange = onFetchRequestChange,
                            vm.episodeCarouselState,
                            vm.editableSubjectCollectionTypeState,
                            page.danmakuStatistics,
                            vm.videoStatisticsFlow,
                            page.mediaSelectorState,
                            { page.mediaSourceResultListPresentation },
                            page.selfInfo,
                            modifier = Modifier.fillMaxSize(),
                            onSwitchEpisode = { episodeId ->
                                if (!vm.episodeSelectorState.selectEpisodeId(episodeId)) {
                                    navigator.navigateEpisodeDetails(vm.subjectId, episodeId)
                                }
                            },
                            onRestartSource = { vm.restartSource(it) },
                            onSetDanmakuSourceEnabled = { providerId, enabled ->
                                vm.setDanmakuSourceEnabled(providerId, enabled)
                            },
                            onAdjustDanmakuSourceShift = { serviceId, shiftMillis ->
                                vm.setDanmakuSourceShiftMillis(serviceId, shiftMillis)
                            },
                            onSetDanmakuTextConversion = vm::setDanmakuTextConversionOverride,
                            onSetDanmakuTextConversionGlobal = vm::setDanmakuTextConversionGlobal,
                            onResetDanmakuTextConversionOverrides = vm::resetDanmakuTextConversionOverrides,
                            onPreviewDanmakuSourceShift = vm::previewDanmakuSourceShiftMillis,
                            onDanmakuShiftPreviewActiveChange = vm::updateDanmakuShiftPreviewActive,
                            onClickLogin = { navigator.navigateBangumiAuthorize() },
                            onClickTag = { navigator.navigateSubjectSearch(it.name) },
                            onManualMatchDanmaku = vm::startMatchingDanmakuForService,
                            onEpisodeCollectionUpdate = { request ->
                                scope.launch {
                                    vm.setEpisodeCollectionType.invokeSafe(request)?.let {
                                        toaster.showLoadError(it)
                                    }
                                }
                            },
                            loadError = page.loadError,
                            onRetryLoad = {
                                page.loadError?.let { vm.retryLoad(it) }
                            },
                            danmakuListState = vm.danmakuListState.collectAsStateWithLifecycle().value,
                            onSetDanmakuQuality = vm::setDanmakuQualityFilter,
                            localFilePickerHost = vm,
                            onBeforeOpenMediaSelector = {
                                if (vm.mediaSelectorMode == null && !page.isLoading) {
                                    vm.mediaSelectorMode = page.initialMediaSelectorMode
                                }
                            },
                        )
                    }
                }

                1 -> {
                    EpisodeCommentColumn(
                        commentState = vm.episodeCommentState,
                        commentReportState = vm.commentReportState,
                        commentDeleteState = vm.commentDeleteState,
                        commentEditorState = vm.commentEditorState,
                        threadHost = vm.commentThreadHost,
                        onOpenThread = { scope.launch { vm.openCommentThread(it) } },
                        subjectId = vm.subjectId,
                        episodeId = page.episodePresentation.episodeId,
                        setShowEditCommentSheet = setShowEditCommentSheet,
                        pauseOnPlaying = pauseOnPlaying,
                        backHandlerEnabled = !vm.isFullscreen,
                        gridState = vm.commentLazyGirdState,
                    )
                }
            }
        }
    }
}

@Composable
private fun TabRow(
    pagerState: PagerState,
    scope: CoroutineScope,
    commentCount: () -> Int?,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surface,
) {
    val detailsText = stringResource(Lang.subject_details_tab_details)
    ScrollableTabRow(
        selectedTabIndex = pagerState.currentPage,
        modifier,
        indicator = @Composable { tabPositions ->
            TabRowDefaults.PrimaryIndicator(
                Modifier.pagerTabIndicatorOffset(pagerState, tabPositions),
            )
        },
        containerColor = containerColor,
        contentColor = MaterialTheme.colorScheme.contentColorFor(containerColor),
        edgePadding = 0.dp,
        divider = {},
    ) {
        Tab(
            selected = pagerState.currentPage == 0,
            onClick = { scope.launch { pagerState.animateScrollToPage(0) } },
            modifier = Modifier.height(44.dp),
            text = { Text(detailsText, softWrap = false) },
            selectedContentColor = MaterialTheme.colorScheme.primary,
            unselectedContentColor = MaterialTheme.colorScheme.onSurface,
        )
        Tab(
            selected = pagerState.currentPage == 1,
            onClick = { scope.launch { pagerState.animateScrollToPage(1) } },
            modifier = Modifier.height(44.dp),
            text = {
                val count = commentCount()
                val text = if (count == null) {
                    stringResource(Lang.episode_comments)
                } else {
                    stringResource(Lang.episode_comments_with_count, count)
                }
                Text(text, softWrap = false)
            },
            selectedContentColor = MaterialTheme.colorScheme.primary,
            unselectedContentColor = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/**
 * 窄屏布局中播放器下方的内容: 详情与评论两个页, 以及发送弹幕的底部弹窗.
 */
@Composable
private fun EpisodeScreenPhoneDetails(
    vm: EpisodeViewModel,
    page: EpisodePageState,
    danmakuEditorState: DanmakuEditorState,
    pauseOnPlaying: () -> Unit,
    tryUnpause: () -> Unit,
    setShowEditCommentSheet: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    windowInsets: WindowInsets = ScaffoldDefaults.contentWindowInsets,
) {
    var showDanmakuEditor by rememberSaveable { mutableStateOf(false) }
    val toaster = LocalToaster.current

    EpisodeScreenContentPhoneScaffold(
        commentCount = { vm.episodeCommentState.count },
        headlineContent = {
            // ExternalContent("", Modifier.fillMaxWidth().height(64.dp))
        },
        tabRowContent = {
            DummyDanmakuEditor(
                onClick = {
                    showDanmakuEditor = true
                    pauseOnPlaying()
                },
            )
        },
        episodeDetails = {
            val navigator = LocalNavigator.current
            val pageState by vm.pageState.collectAsStateWithLifecycle()
            val scope = rememberCoroutineScope()

            pageState?.let { page ->
                EpisodeDetails(
                    page.mediaSelectorSummary,
                    vm.episodeDetailsState,
                    mediaSelectorMode = vm.mediaSelectorMode ?: page.initialMediaSelectorMode,
                    onMediaSelectorModeChange = { vm.mediaSelectorMode = it },
                    manualBrowseState = vm.manualBrowseState,
                    watchingEpisode = page.watchingEpisode,
                    fetchRequest = page.fetchRequest,
                    onFetchRequestChange = { vm.updateFetchRequest(it) },
                    vm.episodeCarouselState,
                    vm.editableSubjectCollectionTypeState,
                    page.danmakuStatistics,
                    vm.videoStatisticsFlow,
                    page.mediaSelectorState,
                    { page.mediaSourceResultListPresentation },
                    page.selfInfo,
                    onSwitchEpisode = { episodeId ->
                        if (!vm.episodeSelectorState.selectEpisodeId(episodeId)) {
                            navigator.navigateEpisodeDetails(vm.subjectId, episodeId)
                        }
                    },
                    onRestartSource = { vm.restartSource(it) },
                    onSetDanmakuSourceEnabled = { providerId, enabled ->
                        vm.setDanmakuSourceEnabled(providerId, enabled)
                    },
                    onAdjustDanmakuSourceShift = { serviceId, shiftMillis ->
                        vm.setDanmakuSourceShiftMillis(serviceId, shiftMillis)
                    },
                    onSetDanmakuTextConversion = vm::setDanmakuTextConversionOverride,
                    onSetDanmakuTextConversionGlobal = vm::setDanmakuTextConversionGlobal,
                    onResetDanmakuTextConversionOverrides = vm::resetDanmakuTextConversionOverrides,
                    onPreviewDanmakuSourceShift = vm::previewDanmakuSourceShiftMillis,
                    onDanmakuShiftPreviewActiveChange = vm::updateDanmakuShiftPreviewActive,
                    onClickLogin = { navigator.navigateBangumiAuthorize() },
                    onClickTag = { navigator.navigateSubjectSearch(it.name) },
                    onManualMatchDanmaku = vm::startMatchingDanmakuForService,
                    onEpisodeCollectionUpdate = { request ->
                        scope.launch {
                            vm.setEpisodeCollectionType.invokeSafe(request)?.let {
                                toaster.showLoadError(it)
                            }
                        }
                    },
                    loadError = page.loadError,
                    onRetryLoad = {
                        page.loadError?.let { vm.retryLoad(it) }
                    },
                    modifier = Modifier.fillMaxSize(),
                    danmakuListState = vm.danmakuListState.collectAsStateWithLifecycle().value,
                    onSetDanmakuQuality = vm::setDanmakuQualityFilter,
                    localFilePickerHost = vm,
                    onBeforeOpenMediaSelector = {
                        if (vm.mediaSelectorMode == null && !page.isLoading) {
                            vm.mediaSelectorMode = page.initialMediaSelectorMode
                        }
                    },
                )
            }
        },
        commentColumn = {
            val scope = rememberCoroutineScope()
            EpisodeCommentColumn(
                commentState = vm.episodeCommentState,
                commentReportState = vm.commentReportState,
                commentDeleteState = vm.commentDeleteState,
                commentEditorState = vm.commentEditorState,
                threadHost = vm.commentThreadHost,
                onOpenThread = { scope.launch { vm.openCommentThread(it) } },
                subjectId = vm.subjectId,
                episodeId = page.episodePresentation.episodeId,
                setShowEditCommentSheet = setShowEditCommentSheet,
                pauseOnPlaying = pauseOnPlaying,
                backHandlerEnabled = !vm.isFullscreen,
                gridState = vm.commentLazyGirdState,
            )
        },
        modifier = modifier,
    )

    if (showDanmakuEditor) {
        DetachedDanmakuEditorSheet(
            danmakuEditorState,
            currentPositionMillis = { vm.player.currentPositionMillis.value },
            onDismiss = {
                showDanmakuEditor = false
                tryUnpause()
            },
            windowInsets = windowInsets,
        )
    }
}

@Composable
internal fun DetachedDanmakuEditorSheet(
    danmakuEditorState: DanmakuEditorState,
    currentPositionMillis: () -> Long,
    onDismiss: () -> Unit,
    windowInsets: WindowInsets = ScaffoldDefaults.contentWindowInsets,
) {
    val focusRequester = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        // iOS 的弹窗图层有时用无限高度测量 sheet, 里面的编辑器 (verticalScroll) 会因此闪退.
        modifier = Modifier
            .limitUnboundedSizeToWindow(fillUnboundedHeight = true)
            .desktopTitleBarPadding()
            .statusBarsPadding(),
        contentWindowInsets = { BottomSheetDefaults.windowInsets.union(windowInsets) },
    ) {
        DetachedDanmakuEditorLayout(
            danmakuEditorState,
            onSend = { text ->
                val content = DanmakuContent(
                    currentPositionMillis(),
                    text = text,
                    color = danmakuEditorState.style.color,
                    location = danmakuEditorState.style.location,
                )
                scope.launch {
                    if (danmakuEditorState.post(content) && danmakuEditorState.text.isEmpty()) onDismiss()
                }
            },
            focusRequester = focusRequester,
            onDismiss = onDismiss,
            modifier = Modifier.imePadding(),
        )
        LaunchedEffect(focusRequester) {
            focusRequester.requestFocus()
        }
    }
}

@Composable
private fun DetachedDanmakuEditorLayout(
    danmakuEditorState: DanmakuEditorState,
    onSend: (text: String) -> Unit,
    focusRequester: FocusRequester,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 展开自定义颜色后内容会超出半高的 bottom sheet, 允许滚动 (sheet 会先展开到全高, 再滚动内容)
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(all = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(Lang.episode_send_danmaku), style = MaterialTheme.typography.titleMedium)
        val isSending = danmakuEditorState.isSending.collectAsStateWithLifecycle()
        PlayerDanmakuEditor(
            text = danmakuEditorState.text,
            onTextChange = { danmakuEditorState.text = it },
            isSending = { isSending.value },
            placeholderText = rememberRandomDanmakuPlaceholder(),
            onSend = onSend,
            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
            onEscape = onDismiss,
            colors = OutlinedTextFieldDefaults.colors(),
        )
        DanmakuStylePanel(
            style = danmakuEditorState.style,
            onStyleChange = { danmakuEditorState.updateStyle(it) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * 窄屏布局中播放器下方的页框: 标签栏与详情、评论两个页.
 */
@Composable
fun EpisodeScreenContentPhoneScaffold(
    commentCount: () -> Int?,
    episodeDetails: @Composable () -> Unit,
    commentColumn: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    headlineContent: @Composable () -> Unit = {},
    tabRowContent: @Composable () -> Unit = {},
) {
    val pagerState = rememberPagerState(initialPage = 0) { 2 }
    val scope = rememberCoroutineScope()

    Column(modifier.fillMaxSize()) {
        headlineContent()
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Row {
                TabRow(
                    pagerState, scope, commentCount, Modifier.weight(1f),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                )
                Box(
                    modifier = Modifier.weight(0.618f) // width
                        .height(44.dp)
                        .padding(vertical = 4.dp, horizontal = 16.dp),
                ) {
                    Row(Modifier.align(Alignment.CenterEnd)) {
                        tabRowContent()
                    }
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.weaken())

        HorizontalPager(state = pagerState, Modifier.fillMaxSize()) { index ->
            Box(Modifier.fillMaxSize()) {
                when (index) {
                    0 -> {
                        episodeDetails()
                    }

                    1 -> {
                        commentColumn()
                    }
                }
            }
        }
    }
}

/**
 * 全屏播放时传给播放器控件的 window insets.
 *
 * iOS 横屏下 [WindowInsets.systemBars] 在左右两侧对称地报告 safe area, 这个值同时为刘海和屏幕圆角预留,
 * 只避开刘海一侧会让对侧的按钮压进圆角而难以点中, 所以水平方向照系统的值用.
 * 顶部和 home indicator 的高度不需要, 带上会让控件离上下边缘过远.
 *
 * 其他平台保持 [default] 不变.
 */
@Composable
private fun fullscreenVideoWindowInsets(default: WindowInsets): WindowInsets {
    return if (LocalPlatform.current.isIos()) {
        WindowInsets.systemBars.only(WindowInsetsSides.Horizontal)
    } else {
        default
    }
}

/**
 * 播放页全屏的唯一实现: 进入/退出全屏的平台副作用 (窗口、屏幕方向、系统栏) 只在这里做一次.
 *
 * 返回的对象本身不持有状态 (状态在 [EpisodeViewModel.isFullscreen] 上), 因此可以在需要的地方各建一个,
 * 不必把它层层传参穿过布局组件.
 */
@Composable
private fun rememberEpisodeFullscreenState(vm: EpisodeViewModel): PlayerFullscreenState {
    val context by rememberUpdatedState(LocalContext.current)
    val window = LocalPlatformWindow.current
    val hasFoldingFeature = currentWindowAdaptiveInfo1().windowPosture.hingeList.isNotEmpty()
    val keepFoldableOrientation = vm.videoScaffoldConfig.enableFoldableHoverMode && hasFoldingFeature
    val scope = rememberCoroutineScope()
    return rememberPlayerFullscreenState(
        isFullscreen = { vm.isFullscreen },
        onRequest = { fullscreen ->
            scope.launch {
                // 进入是「先改状态再改窗口」, 退出是「先改窗口再改状态」, 与规范化之前的行为保持一致
                if (fullscreen) {
                    vm.isFullscreen = true
                    context.setRequestFullScreen(window, true, lockLandscape = !keepFoldableOrientation)
                } else {
                    context.setRequestFullScreen(window, false)
                    vm.isFullscreen = false
                }
            }
        },
    )
}

/**
 * 在线源仍在查询、尚未选中资源时, 是否已找到可用 BT 资源且暂无可用在线资源.
 */
internal fun hasOnlyBtCandidatesWhileSearching(
    sources: MediaSourceResultListPresentation,
    hasSelected: Boolean,
): Boolean =
    !hasSelected &&
        sources.btSources.any { it.totalCount > 0 } &&
        sources.webSources.none { it.totalCount > 0 } &&
        sources.webSources.any { !it.state.isFinal }

@Composable
private fun EpisodeVideo(
    vm: EpisodeViewModel,
    page: EpisodePageState,
    danmakuHostState: DanmakuHostState,
    danmakuEditorState: DanmakuEditorState,
    playerControllerState: PlayerControllerState,
    expanded: Boolean,
    modifier: Modifier = Modifier,
    maintainAspectRatio: Boolean = !expanded,
    windowInsets: WindowInsets = ScaffoldDefaults.contentWindowInsets,
) {
    val context by rememberUpdatedState(LocalContext.current)
    val navigator = LocalNavigator.current

    // 回到前台、进出全屏后都先隐藏控制器
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        playerControllerState.toggleFullVisible(false)
    }
    LaunchedEffect(vm.isFullscreen) {
        playerControllerState.toggleFullVisible(false)
    }

    val danmakuTextPlaceholder = rememberRandomDanmakuPlaceholder()
    val window = LocalPlatformWindow.current

    SideEffect {
        vm.onUIReady()
    }

    val progressSliderState = rememberMediaProgressSliderState(
        vm.player,
        vm.progressChaptersFlow,
        onPreview = {
            // not yet supported
        },
        onPreviewFinished = {
            vm.player.seekTo(it)
        },
    )
    val framePreview = if (vm.videoScaffoldConfig.enableFramePreview) {
        rememberMediaProgressFramePreviewState(vm.player, mediaFramePreview = MediaData::suppliedFramePreview)
    } else {
        null
    }
    val scope = rememberCoroutineScope()

    // 必须在 UI 里, 跟随 context 变化. 否则 #958
    val platformComponents by remember {
        derivedStateOf {
            context.getComponentAccessors()
        }
    }
    val fullscreenState = rememberEpisodeFullscreenState(vm)

    val screenshot = rememberPlayerScreenshotController(vm.player)
    fun takeScreenshot() = screenshot.take(
        playerScreenshotFileName(
            subjectId = vm.subjectId,
            episodeSort = page.episodePresentation.ep,
            positionMillis = vm.player.currentPositionMillis.value,
        ),
    )

    val pictureInPictureController = LocalPictureInPictureController.current
    val isInPictureInPicture by pictureInPictureController.isInPictureInPicture.collectAsStateWithLifecycle()
    PictureInPicturePolicyEffect(vm, pictureInPictureController)

    EpisodeVideoImpl(
        vm.player,
        castState = vm.castState,
        canCastMedia = vm.canCastMedia.collectAsStateWithLifecycle(true).value,
        expanded = expanded,
        hasNextEpisode = vm.episodeSelectorState.hasNextEpisode,
        onClickNextEpisode = { vm.episodeSelectorState.selectNext() },
        playerControllerState = playerControllerState,
        opEdSkipDuration = vm.videoScaffoldConfig.opEdSkipDuration,
        onClickSkipOpEd = { vm.onClickSkipOpEd(it) },
        title = {
            val episode = page.episodePresentation
            val subject = page.subjectPresentation
            val useOriginalTitle = LocalSubjectAppearanceSettings.current.useOriginalTitle
            EpisodePlayerTitle(
                episode.ep,
                if (useOriginalTitle) episode.originalTitle else episode.title,
                if (useOriginalTitle) subject.originalTitle else subject.title,
                Modifier.placeholder(episode.isPlaceholder || subject.isPlaceholder),
            )
        },
        danmakuHost = {
            if (!isInPictureInPicture) {
                PlayerDanmakuHost(vm.player, danmakuHostState, vm.uiDanmakuEventFlow)
            }
        },
        danmakuEnabled = page.danmakuEnabled,
        controlsAlpha = if (vm.danmakuShiftPreviewActive) 0f else 1f,
        onToggleDanmaku = { vm.setDanmakuEnabled(!page.danmakuEnabled) },
        videoLoadingStateFlow = vm.videoStatisticsFlow.map { it.videoLoadingState },
        autoSelectEnded = page.autoSelectEnded,
        onlyBtAvailable = hasOnlyBtCandidatesWhileSearching(
            page.mediaSourceResultListPresentation,
            hasSelected = page.mediaSelectorSummary is MediaSelectorSummary.Selected,
        ),
        autoSelectTimerKey = page.mediaSelectorState,
        fullscreenState = fullscreenState,
        alwaysOnTop = window.isAlwaysOnTop,
        onToggleAlwaysOnTop = {
            val newValue = !window.isAlwaysOnTop
            window.setAlwaysOnTop(newValue)
            vm.desktopAlwaysOnTopSetByPlayer = newValue
        },
        danmakuEditor = {
            PlayerDanmakuEditor(
                danmakuEditorState,
                danmakuTextPlaceholder = danmakuTextPlaceholder,
                playerState = vm.player,
                videoScaffoldConfig = vm.videoScaffoldConfig,
                playerControllerState = playerControllerState,
            )
        },
        onClickScreenshot = if (screenshot.isSupported) ::takeScreenshot else null,
        screenshotOverlay = { bottomControllerHeight ->
            PlayerScreenshotOverlay(
                screenshot.panelState,
                onShare = screenshot::share,
                onCopy = screenshot::copy,
                onOpen = screenshot::open,
                Modifier.matchParentSize(),
                bottomOffset = bottomControllerHeight,
                windowInsets = windowInsets,
            )
        },
        detachedProgressSlider = {
            PlayerControllerDefaults.MediaProgressSlider(
                progressSliderState,
                cacheProgressInfoFlow = vm.cacheProgressInfoFlow,
                enabled = false,
                framePreview = framePreview,
                showFramePreviewInPopup = expanded,
            )
        },
        sidebarVisible = vm.sidebarVisible,
        onToggleSidebar = {
            vm.sidebarVisible = it
        },
        progressSliderState = progressSliderState,
        cacheProgressInfoFlow = vm.cacheProgressInfoFlow,
        framePreview = framePreview,
        audioController = remember {
            derivedStateOf {
                platformComponents.audioManager?.asLevelController(StreamType.MUSIC)
                    ?: vm.player.features[AudioLevelController]
                        ?.let { MediampAudioLevelController(it, vm::savePlayerVolume) }
                    ?: NoOpLevelController
            }
        }.value,
        brightnessController = remember {
            derivedStateOf {
                platformComponents.brightnessManager?.asLevelController() ?: NoOpLevelController
            }
        }.value,
        playbackSpeedControllerState = run {
            val playbackSpeed = vm.player.features[PlaybackSpeed]
            remember(playbackSpeed) {
                playbackSpeed?.let {
                    PlaybackSpeedControllerState(
                        playbackSpeed = it,
                        rangeProvider = { vm.playbackSpeedRange },
                        onCommitSpeed = { speed -> vm.setPlaybackSpeed(speed) },
                        scope = scope,
                    )
                }
            }
        },
        videoAspectRatioControllerState = remember {
            vm.player.features[VideoAspectRatio]?.let { VideoAspectRatioControllerState(it, scope = scope) }
        },
        videoEnhancement = vm.videoEnhancement,
        leftBottomTips = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val showAudioStallMutedHint by vm.showAudioStallMutedHint.collectAsStateWithLifecycle()
                AniAnimatedVisibility(visible = showAudioStallMutedHint) {
                    AniTheme(darkModeOverride = DarkMode.DARK) {
                        Surface(
                            onClick = { vm.showAudioStallMutedHint.value = false },
                            shape = RoundedCornerShape(16.dp),
                        ) {
                            Text(
                                stringResource(Lang.video_player_audio_stalled_muted_hint),
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
                AniAnimatedVisibility(visible = vm.playerSkipOpEdState.showSkipTips) {
                    PlayerControllerDefaults.LeftBottomTips(onClick = vm.playerSkipOpEdState::cancelSkipOpEd)
                }
            }
        },
        fullscreenSwitchButton = {
            EpisodeVideoDefaults.FloatingFullscreenSwitchButton(
                vm.videoScaffoldConfig.fullscreenSwitchMode,
                fullscreenState,
            )
        },
        sideSheets = { sheetsController ->
            // rhsSheet 槽就是侧边栏可用的区域. 够高时三种模式都在侧边栏; 手机横屏装不下手动查找与 BT 的列表, 改开容器 (见 needsContainer).
            BoxWithConstraints(
                Modifier.fillMaxSize().graphicsLayer { alpha = if (vm.danmakuShiftPreviewActive) 0f else 1f },
            ) {
                val sheetHeight = maxHeight
                EpisodeVideoDefaults.SideSheets(
                    sheetsController,
                    playerControllerState,
                    playerSettingsPage = {
                        // 转换设置的按来源列表与实际拉取到的来源一致, 因此和来源设置读同一份状态
                        val sourceState by vm.danmakuListState.collectAsStateWithLifecycle()
                        EpisodeVideoSideSheets.DanmakuSettingsNavigatorSheet(
                            expanded = expanded,
                            state = vm.danmakuRegexFilterState,
                            danmakuServiceIds = sourceState.sourceItems.map { it.serviceId },
                            previewingShift = vm.danmakuShiftPreviewActive,
                            sources = {
                                DanmakuSourceSettings(
                                    sourceItems = sourceState.sourceItems,
                                    isLoading = sourceState.isLoading,
                                    onSetEnabled = vm::setDanmakuSourceEnabled,
                                    onManualMatch = vm::startMatchingDanmakuForService,
                                    onAdjustShift = vm::setDanmakuSourceShiftMillis,
                                    globalTextConversion = sourceState.globalTextConversion,
                                    textConversionOverrides = sourceState.textConversionOverrides,
                                    onSetTextConversionGlobal = vm::setDanmakuTextConversionGlobal,
                                    onSetTextConversion = vm::setDanmakuTextConversionOverride,
                                    onResetTextConversionOverrides = vm::resetDanmakuTextConversionOverrides,
                                    onPreviewDanmakuSourceShift = vm::previewDanmakuSourceShiftMillis,
                                    onDanmakuShiftPreviewActiveChange = vm::updateDanmakuShiftPreviewActive,
                                )
                            },
                            onDismissRequest = { goBack() },
                            onNavigateToFilterSettings = {
                                sheetsController.navigateTo(EpisodeVideoSideSheetPage.EDIT_DANMAKU_REGEX_FILTER)
                            },
                        )
                    },
                    editDanmakuRegexFilterPage = {
                        DanmakuRegexFilterSettings(
                            state = vm.danmakuRegexFilterState,
                            onDismissRequest = { goBack() },
                            expanded = expanded,
                        )
                    },
                    mediaSelectorPage = {
                        val pageState by vm.pageState.collectAsStateWithLifecycle()
                        pageState?.let { page ->
                            // 打开侧边栏的按钮在 EpisodeVideoTopBarActions 内拿不到 VM, 锁存放在首帧.
                            LaunchedEffect(Unit) {
                                if (vm.mediaSelectorMode == null && !page.isLoading) {
                                    vm.mediaSelectorMode = page.initialMediaSelectorMode
                                }
                            }
                            val mode = vm.mediaSelectorMode ?: page.initialMediaSelectorMode
                            // 侧边栏太矮时, 手动查找 / BT 资源 (下拉切换、救援按钮或 preferKind = BT 直接落 BT 页) 关掉侧边栏, 改开容器.
                            // 加载中 (page.mediaSelectorState 是含假资源的占位 state) 不弹容器, 停留在侧边栏; 加载完成后 key 变化再弹.
                            LaunchedEffect(mode, page.isLoading, sheetHeight) {
                                if (mode.needsContainer(sheetHeight) && !page.isLoading) {
                                    closeSideSheet()
                                    vm.fullscreenSelectorVisible = true
                                }
                            }
                            val pickLocalFile = rememberLocalVideoFilePicker(vm, onPicked = { goBack() })
                            EpisodeVideoSideSheets.MediaSelectorSheet(
                                page.mediaSelectorState,
                                page.mediaSourceResultListPresentation,
                                mode = mode,
                                onModeChange = { vm.mediaSelectorMode = it },
                                onDismissRequest = { goBack() },
                                onRestartSource = { vm.restartSource(it) },
                                onRequestLocalFile = pickLocalFile,
                                watching = page.watchingEpisode,
                                fetchRequest = page.fetchRequest,
                                onFetchRequestChange = { vm.updateFetchRequest(it) },
                                manualBrowseState = vm.manualBrowseState,
                            )
                        }
                    },
                    episodeSelectorPage = {
                        EpisodeVideoSideSheets.EpisodeSelectorSheet(
                            vm.episodeSelectorState,
                            onDismissRequest = { goBack() },
                        )
                    },
                    castPage = {
                        vm.castState?.let { castState ->
                            EpisodeVideoSideSheets.CastSheet(
                                castState,
                                expanded = expanded,
                                onDismissRequest = { goBack() },
                            )
                        }
                    },
                )
                FullscreenMediaSelectorContainer(vm, page, sheetsController, playerControllerState, sheetHeight)
            }
        },
        shareData = page.shareData,
        onClickCache = { navigator.navigateSubjectCaches(vm.subjectId) },
        modifier = modifier
            .fillMaxWidth().background(Color.Black)
            // 播放器节点在进出全屏时保持不变, 状态栏 padding 必须始终挂载, 只切换 insets 的值.
            // iOS 上 statusBarsPadding() 被插入已挂载的节点时找不到自己的 padding 节点, padding 会一直是 0.
            .windowInsetsPadding(if (expanded) WindowInsets(0.dp) else WindowInsets.statusBars)
            .then(if (expanded) Modifier.fillMaxSize() else Modifier),
        maintainAspectRatio = maintainAspectRatio,
        contentWindowInsets = windowInsets,
        enableFoldableHoverMode = vm.videoScaffoldConfig.enableFoldableHoverMode,
        fastForwardSpeed = vm.videoScaffoldConfig.fastForwardSpeed,
        pictureInPictureController = pictureInPictureController,
        isInPictureInPicture = isInPictureInPicture,
    )
}

/**
 * 侧边栏太矮时播放器的手动查找 / BT 资源容器, 与侧边栏并列放在 [VideoScaffold][me.him188.ani.app.videoplayer.ui.VideoScaffold] 的 rhsSheet 槽里.
 * 可见性与模式都在 VM 上 ([EpisodeViewModel.fullscreenSelectorVisible] / [EpisodeViewModel.mediaSelectorMode]),
 * 侧边栏页面被 closeSideSheet 销毁后仍然保留.
 *
 * 全屏时 rhsSheet 槽就是整屏, 直接铺 [MediaSelectorDialogLayout] 并自己接返回键: Android 的 Dialog 是独立 window, 会把已隐藏的系统栏拉回来.
 * 非全屏 (宽屏布局: 手机横屏、平板) 视频区不是整窗, 用窗口级 [MediaSelectorDialog].
 *
 * 全屏容器可见期间像侧边栏 ([EpisodeVideoDefaults.SideSheets]) 一样向 [playerControllerState] 请求 alwaysOn:
 * 容器不是 NavDisplay 页面, `anySideSheetVisible` 为 false,
 * 而 scrim 又拦下了指针事件, 控制器会照常自动隐藏并把桌面端光标一起藏掉; 保持控制器可见即保持光标可见.
 *
 * `page.isLoading` 期间容器关闭且不显示: 此时 `page.mediaSelectorState` 是含假资源的占位 state, 与详情页 `mediaSelectorAvailable` 的守卫对称.
 *
 * X / 返回键 / 点 scrim 回到侧边栏并把模式置回 AUTO (否则侧边栏的 LaunchedEffect(mode) 会立刻再弹容器); 在容器里切到侧边栏装得下的模式也回侧边栏;
 * 选中播放后全关, 模式保持.
 *
 * @param sheetHeight 侧边栏可用高度, 见 [needsContainer].
 */
@Composable
private fun FullscreenMediaSelectorContainer(
    vm: EpisodeViewModel,
    page: EpisodePageState,
    sheetsController: VideoSideSheetsController<EpisodeVideoSideSheetPage>,
    playerControllerState: PlayerControllerState,
    sheetHeight: Dp,
) {
    LaunchedEffect(page.isLoading) {
        if (page.isLoading) vm.fullscreenSelectorVisible = false
    }
    if (!vm.fullscreenSelectorVisible || page.isLoading) return
    val mode = vm.mediaSelectorMode ?: page.initialMediaSelectorMode
    val backToSheet = { sheetMode: MediaSelectorMode ->
        vm.fullscreenSelectorVisible = false
        vm.mediaSelectorMode = sheetMode
        sheetsController.navigateTo(EpisodeVideoSideSheetPage.MEDIA_SELECTOR)
    }
    val closeAll = { vm.fullscreenSelectorVisible = false }
    val pickLocalFile = rememberLocalVideoFilePicker(vm, onPicked = closeAll)
    val content: @Composable (compact: Boolean) -> Unit = { compact ->
        MediaSelectorDialogContent(
            mode, compact,
            onModeChange = { newMode ->
                if (newMode.needsContainer(sheetHeight)) vm.mediaSelectorMode = newMode else backToSheet(newMode)
            },
            onClose = { backToSheet(MediaSelectorMode.AUTO) },
            onPlayed = closeAll,
            mediaSelectorState = page.mediaSelectorState,
            sourceResults = page.mediaSourceResultListPresentation,
            watching = page.watchingEpisode,
            fetchRequest = page.fetchRequest,
            onFetchRequestChange = { vm.updateFetchRequest(it) },
            onRestartSource = { vm.restartSource(it) },
            manualBrowseState = vm.manualBrowseState,
            onRequestLocalFile = pickLocalFile,
        )
    }
    // 容器打开期间侧边栏变得够高 (窗口变大): 回到侧边栏.
    if (!mode.needsContainer(sheetHeight)) {
        SideEffect { backToSheet(mode) }
        return
    }
    if (vm.isFullscreen) {
        val alwaysOnRequester = rememberAlwaysOnRequester(playerControllerState, "fullscreenMediaSelector")
        DisposableEffect(alwaysOnRequester) {
            alwaysOnRequester.request()
            onDispose { alwaysOnRequester.cancelRequest() }
        }
        BackHandler { backToSheet(MediaSelectorMode.AUTO) }
        MediaSelectorDialogLayout(
            onDismissRequest = { backToSheet(MediaSelectorMode.AUTO) },
            windowInsets = LocalVideoScaffoldSheetWindowInsets.current,
            content = content,
        )
    } else {
        MediaSelectorDialog(onDismissRequest = { backToSheet(MediaSelectorMode.AUTO) }, content = content)
    }
}

@Composable
private fun EpisodeCommentColumn(
    commentState: CommentState,
    commentReportState: CommentReportState,
    commentDeleteState: CommentDeleteState,
    commentEditorState: CommentEditorState,
    threadHost: CommentThreadHost,
    onOpenThread: (UIComment) -> Unit,
    subjectId: Int,
    episodeId: Int,
    setShowEditCommentSheet: (Boolean) -> Unit,
    pauseOnPlaying: () -> Unit,
    modifier: Modifier = Modifier,
    backHandlerEnabled: Boolean = true,
    gridState: LazyGridState = rememberLazyGridState(),
) {
    val toaster = LocalToaster.current
    val browserNavigator = LocalUriHandler.current
    val externalAppLinkWarningPrefix = stringResource(Lang.foundation_richtext_external_app_link_warning_prefix)
    val openLinkFailedPrefix = stringResource(Lang.foundation_richtext_open_failed_prefix)
    val onClickUrl: (String) -> Unit = {
        RichTextDefaults.checkSanityAndOpen(
            it,
            browserNavigator,
            toaster,
            externalAppLinkWarningPrefix,
            openLinkFailedPrefix,
        )
    }

    // 自动连播 / 页内切集后评论列表随之重建, 还开着的 thread 会和下面的列表不是一集, 所以一并关掉
    LaunchedEffect(threadHost, episodeId) {
        val target = threadHost.current?.key?.target as? CommentThreadTarget.Episode ?: return@LaunchedEffect
        if (target.episodeId != episodeId) {
            threadHost.close()
        }
    }

    CommentThreadHostContent(
        host = threadHost,
        modifier = modifier.fillMaxSize(),
        backHandlerEnabled = backHandlerEnabled,
        list = {
            EpisodeCommentColumn(
                state = commentState,
                reportState = commentReportState,
                deleteState = commentDeleteState,
                episodeId = episodeId,
                onClickReply = {
                    setShowEditCommentSheet(true)
                    commentEditorState.startEdit(CommentContext.EpisodeReply(subjectId, episodeId.toLong(), it))
                    pauseOnPlaying()
                },
                onExpandReplies = onOpenThread,
                onNewCommentClick = {
                    commentEditorState.startEdit(
                        CommentContext.Episode(subjectId, episodeId.toLong()),
                    )
                    setShowEditCommentSheet(true)
                },
                onClickUrl = onClickUrl,
                modifier = Modifier.fillMaxSize(),
                gridState = gridState,
            )
        },
        thread = { thread ->
            val imageViewer = LocalImageViewerHandler.current
            CommentThreadPane(
                state = thread,
                onClickUrl = onClickUrl,
                onClickImage = { imageViewer.viewImage(it) },
                onReply = { target ->
                    commentEditorState.startEdit(
                        CommentContext.EpisodeReply(
                            subjectId,
                            target.episodeId ?: episodeId.toLong(),
                            target.sourceCommentId,
                        ),
                        replyToName = target.author?.nickname,
                    )
                    setShowEditCommentSheet(true)
                    pauseOnPlaying()
                },
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)),
                onBack = { threadHost.close() },
                reportState = commentReportState,
                deleteState = commentDeleteState,
                onOpenOriginal = { browserNavigator.openUri("https://bgm.tv/ep/$episodeId") },
            )
        },
    )
}


/**
 * 播放期间是否需要保持亮屏.
 *
 * 在本机播放时需要. 投屏时画面在电视上, 让手机照常熄屏; 但视频由本机转发时仍保持亮屏,
 * 因为熄屏后系统会限制应用的网络, 电视就取不到视频了.
 */
@Composable
private fun isScreenNeededForPlayback(castState: EpisodeCastState?): Boolean {
    if (castState == null) return true
    val castingDevice by castState.device.collectAsStateWithLifecycle()
    val isRelaying by castState.isRelaying.collectAsStateWithLifecycle(false)
    return castingDevice == null || isRelaying
}

/**
 * 切后台自动暂停
 */
@Composable
private fun AutoPauseEffect(
    viewModel: EpisodeViewModel,
    enabled: Boolean,
    pictureInPictureController: PictureInPictureController,
) {
    var pausedVideo by rememberSaveable { mutableStateOf(true) } // live after configuration change
    if (LocalIsPreviewing.current || !enabled) return

    val backgroundBehavior = viewModel.videoScaffoldConfig.backgroundBehavior
    val autoPauseTasker = rememberUiMonoTasker()
    OnLifecycleEvent {
        if (it == Lifecycle.Event.ON_STOP) {
            if (pictureInPictureController.isInPictureInPicture.value) {
                // 小窗模式下 Activity 仍然可见, 不暂停.
                // 系统正常情况下进入小窗只派发 ON_PAUSE 而不派发 ON_STOP, 此处显式防御 OEM 差异与未来改动.
                return@OnLifecycleEvent
            }
            // 只管本机的播放: 投屏时电视上的播放不随应用切到后台而暂停
            val state = viewModel.localPlayer.state.value
            if (shouldAutoEnterPictureInPicture(backgroundBehavior, state.playWhenReady)) {
                // iOS 上 ON_STOP 与小窗启动存在竞态 (ON_STOP 可能先于小窗 delegate 回调),
                // 而 iOS 仅在播放中自动进入小窗 —— 这里的暂停会把小窗扼杀在启动前.
                // 策略允许自动进入时信任系统: 进入小窗或后台续播都不应暂停.
                pausedVideo = false
                return@OnLifecycleEvent
            }
            if (state.playWhenReady) {
                pausedVideo = true
                autoPauseTasker.launch {
                    // #160, 切换全屏时视频会暂停半秒
                    // > 这其实是之前写切后台自动暂停导致的，检测了 lifecycle 事件，切全屏和切后台是一样的事件。延迟一下就可以了
                    viewModel.localPlayer.pause() // 正在播放时, 切到后台自动暂停
                }
            } else {
                // 如果不是正在播放, 则不操作暂停, 当下次切回前台时, 也不要恢复播放
                pausedVideo = false
            }
        } else if (it == Lifecycle.Event.ON_START && pausedVideo) {
            autoPauseTasker.launch {
                viewModel.localPlayer.play() // 切回前台自动恢复, 当且仅当之前是自动暂停的
            }
            pausedVideo = false
        }
    }
}

/**
 * 画中画策略: 由设置、播放状态与视频宽高比决定是否允许"上滑回桌面自动进入小窗",
 * 并在视频 UI 退出组合时撤销策略 (宽高比传 null 表示不设置比例).
 *
 * 宽高比变化 (如 HLS 码率切换) 必须刷新, 否则小窗比例不对. 暂停状态不自动进入,
 * 由 [shouldAutoEnterPictureInPicture] 决定.
 */
@Composable
private fun PictureInPicturePolicyEffect(
    vm: EpisodeViewModel,
    pictureInPictureController: PictureInPictureController,
) {
    if (!pictureInPictureController.isSupported) return

    val backgroundBehavior = vm.videoScaffoldConfig.backgroundBehavior
    // 小窗显示的是本机的视频画面, 投屏时本机没有在播放, 不自动进入
    val playerState by vm.localPlayer.state.collectAsStateWithLifecycle()
    val mediaProperties by vm.localPlayer.mediaProperties.collectAsStateWithLifecycle(null)

    LaunchedEffect(
        pictureInPictureController,
        backgroundBehavior,
        playerState.playWhenReady,
        mediaProperties?.videoWidth,
        mediaProperties?.videoHeight,
    ) {
        pictureInPictureController.updatePolicy(
            autoEnterEnabled = shouldAutoEnterPictureInPicture(
                backgroundBehavior,
                playWhenReady = playerState.playWhenReady,
            ),
            aspectWidth = mediaProperties?.videoWidth,
            aspectHeight = mediaProperties?.videoHeight,
        )
    }

    DisposableEffect(pictureInPictureController) {
        onDispose {
            pictureInPictureController.updatePolicy(
                autoEnterEnabled = false,
                aspectWidth = null,
                aspectHeight = null,
            )
        }
    }
}

@Composable
internal expect fun DisplayModeEffect(config: VideoScaffoldConfig)

/**
 * Delegation of [AudioLevelController], which allows observing volume state changes.
 */
class MediampAudioLevelController(
    private val controller: AudioLevelController,
    private val onVolumeStateChanged: (level: Float, mute: Boolean) -> Unit,
) : LevelController {
    override val level: Float get() = controller.volume.value

    val levelFlow = controller.volume
    val muteFlow = controller.isMute

    override val range: ClosedRange<Float> = 0f..controller.maxVolume

    override fun setLevel(level: Float) {
        val newLevel = level.coerceIn(range)
        controller.setVolume(newLevel)
        onVolumeStateChanged(newLevel, controller.isMute.value)
    }

    fun toggleMute() {
        val targetIsMute = !muteFlow.value
        controller.toggleMute()
        onVolumeStateChanged(level, targetIsMute)
    }
}

@Composable
@Preview(widthDp = 1080 / 3, heightDp = 2400 / 3, showBackground = true)
@Preview(device = "spec:width=1280dp,height=800dp,dpi=240", showBackground = true)
internal fun PreviewEpisodePage() {
    ProvideCompositionLocalsForPreview {
        val context = LocalContext.current
        EpisodeScreen(
            remember {
                EpisodeViewModel(
                    424663,
                    1277147,
                    context = context,
                )
            },
        )
    }
}

@Composable
@PreviewLightDark
fun PreviewEpisodeSceneContentPhoneScaffoldTabs() {
    ProvideCompositionLocalsForPreview {
        EpisodeScreenContentPhoneScaffold(
            commentCount = { 100 },
            episodeDetails = { },
            commentColumn = { },
            tabRowContent = {
                DummyDanmakuEditor({ })
            },
        )
    }
}
