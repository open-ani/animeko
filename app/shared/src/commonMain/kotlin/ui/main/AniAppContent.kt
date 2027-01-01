/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.main

import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.paging.compose.collectAsLazyPagingItemsWithLifecycle
import me.him188.ani.app.data.models.subject.SubjectInfo
import me.him188.ani.app.domain.mediasource.jsonapi.JsonApiMediaSource
import me.him188.ani.app.domain.mediasource.rss.RssMediaSource
import me.him188.ani.app.domain.notification.NotificationBadgeManager
import me.him188.ani.app.domain.mediasource.web.SelectorMediaSource
import me.him188.ani.app.domain.search.SubjectSearchQuery
import me.him188.ani.app.domain.session.auth.OAuthPlatform
import me.him188.ani.app.navigation.AniNavigator
import me.him188.ani.app.navigation.CommentThreadTarget
import me.him188.ani.app.navigation.LocalNavigator
import me.him188.ani.app.navigation.MainScreenPage
import me.him188.ani.app.navigation.NavRoutes
import me.him188.ani.app.navigation.OverrideNavigation
import me.him188.ani.app.navigation.SubjectDetailPlaceholder
import me.him188.ani.app.navigation.rememberAniBackStack
import me.him188.ani.app.platform.LocalContext
import me.him188.ani.app.platform.navigation.LocalBrowserNavigator
import me.him188.ani.app.shared.loadOpenSourceLibrariesJsons
import me.him188.ani.app.ui.bangumi.merge.BangumiMergeScreen
import me.him188.ani.app.ui.bangumi.merge.BangumiMergeViewModel
import me.him188.ani.app.ui.comment.thread.CommentThreadScreen
import me.him188.ani.app.ui.comment.thread.CommentThreadViewModel
import me.him188.ani.app.ui.download.DownloadManagementScreen
import me.him188.ani.app.ui.download.createDownloadManagementViewModel
import me.him188.ani.app.ui.download.createSubjectDownloadsViewModel
import me.him188.ani.app.ui.download.details.MediaCacheDetailsPageViewModel
import me.him188.ani.app.ui.download.details.MediaCacheDetailsScreen
import me.him188.ani.app.ui.download.details.MediaDetails
import me.him188.ani.app.ui.download.details.MediaDetailsLazyGrid
import me.him188.ani.app.ui.download.subject.SubjectDownloadsScreen
import me.him188.ani.app.ui.exploration.schedule.ScheduleScreen
import me.him188.ani.app.ui.exploration.schedule.ScheduleViewModel
import me.him188.ani.app.ui.exploration.trends.TrendingRankingScreen
import me.him188.ani.app.ui.exploration.trends.TrendingRankingViewModel
import me.him188.ani.app.ui.foundation.animation.NavigationMotionScheme
import me.him188.ani.app.ui.foundation.animation.ProvideAniMotionCompositionLocals
import me.him188.ani.app.ui.foundation.layout.desktopTitleBar
import me.him188.ani.app.ui.foundation.widgets.BackNavigationIconButton
import me.him188.ani.app.ui.foundation.widgets.LocalToaster
import me.him188.ani.app.ui.foundation.widgets.TopAppBarActionButton
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.main_network_check_failed
import me.him188.ani.app.ui.login.EmailLoginStartScreen
import me.him188.ani.app.ui.login.EmailLoginVerifyScreen
import me.him188.ani.app.ui.login.EmailLoginViewModel
import me.him188.ani.app.ui.notification.AnnouncementDetailScreen
import me.him188.ani.app.ui.notification.AnnouncementDetailViewModel
import me.him188.ani.app.ui.notification.AnnouncementsScreen
import me.him188.ani.app.ui.notification.AnnouncementsViewModel
import me.him188.ani.app.ui.notification.NotificationCenterScreen
import me.him188.ani.app.ui.notification.NotificationCenterViewModel
import me.him188.ani.app.ui.notification.NotificationDetailScreen
import me.him188.ani.app.ui.notification.NotificationDetailViewModel
import me.him188.ani.app.ui.notification.NotificationForegroundObserver
import me.him188.ani.app.ui.notification.rememberNotificationActions
import me.him188.ani.app.ui.oauth.OAuthAuthorizeScreen
import me.him188.ani.app.ui.oauth.OAuthAuthorizeViewModel
import me.him188.ani.app.ui.playback.PlaybackHistoryScreen
import me.him188.ani.app.ui.playback.PlaybackHistorySyncStatusScreen
import me.him188.ani.app.ui.playback.PlaybackHistoryViewModel
import me.him188.ani.app.ui.profile.auth.AniContactList
import me.him188.ani.app.ui.qrlogin.QrLoginConfirmScreen
import me.him188.ani.app.ui.qrlogin.QrLoginConfirmViewModel
import me.him188.ani.app.ui.qrlogin.QrLoginScanScreen
import me.him188.ani.app.ui.qrlogin.isQrCodeScannerSupported
import me.him188.ani.app.ui.search.SearchScreen
import me.him188.ani.app.ui.settings.SettingsScreen
import me.him188.ani.app.ui.settings.SettingsViewModel
import me.him188.ani.app.ui.settings.mediasource.rss.EditRssMediaSourceScreen
import me.him188.ani.app.ui.settings.mediasource.rss.EditRssMediaSourceViewModel
import me.him188.ani.app.ui.settings.mediasource.jsonapi.EditJsonApiMediaSourceScreen
import me.him188.ani.app.ui.settings.mediasource.jsonapi.EditJsonApiMediaSourceViewModel
import me.him188.ani.app.ui.settings.mediasource.selector.EditSelectorMediaSourceScreen
import me.him188.ani.app.ui.settings.mediasource.selector.EditSelectorMediaSourceViewModel
import me.him188.ani.app.ui.settings.notification.NotificationSettingsScreen
import me.him188.ani.app.ui.settings.notification.NotificationSettingsViewModel
import me.him188.ani.app.ui.settings.tabs.media.torrent.peer.PeerFilterSettingsScreen
import me.him188.ani.app.ui.settings.tabs.media.torrent.peer.PeerFilterSettingsViewModel
import me.him188.ani.app.ui.subject.details.SubjectDetailsScreen
import me.him188.ani.app.ui.subject.details.SubjectDetailsViewModel
import me.him188.ani.app.ui.subject.episode.EpisodeScreen
import me.him188.ani.app.ui.subject.episode.analytics.PlayFlowDebugFloatingWindow
import me.him188.ani.app.ui.subject.episode.EpisodeViewModel
import me.him188.ani.app.ui.subject.episode.PlayerRuntimeGate
import me.him188.ani.app.ui.subject.person.CharacterDetailsScreen
import me.him188.ani.app.ui.subject.person.CharacterDetailsViewModel
import me.him188.ani.app.ui.subject.person.PersonDetailsScreen
import me.him188.ani.app.ui.subject.person.PersonDetailsViewModel
import me.him188.ani.app.ui.subject.relations.SubjectRelationGraphScreen
import me.him188.ani.app.ui.subject.relations.SubjectRelationGraphViewModel
import me.him188.ani.app.ui.user.SelfInfoStateProducer
import me.him188.ani.app.ui.watchtogether.LocalWatchTogetherPlayerController
import me.him188.ani.app.ui.watchtogether.WatchTogetherOverlayHost
import me.him188.ani.app.ui.watchtogether.WatchTogetherPlayerController
import me.him188.ani.app.ui.watchtogether.WatchTogetherViewModel
import me.him188.ani.datasources.api.source.FactoryId
import me.him188.ani.utils.analytics.Analytics
import me.him188.ani.utils.analytics.AnalyticsEvent.Companion.SubjectEnter
import me.him188.ani.utils.analytics.recordEvent
import org.jetbrains.compose.resources.stringResource
import org.koin.mp.KoinPlatform

/**
 * UI 入口点. 包含所有子页面, 以及组合这些子页面的方式 (navigation).
 */
@Composable
fun AniAppContent(aniNavigator: AniNavigator) {
    val aniAppViewModel = viewModel<AniAppViewModel>()
    val appState = aniAppViewModel.appState.collectAsStateWithLifecycle(null).value ?: return
    val watchTogetherViewModel = viewModel { WatchTogetherViewModel() }
    val watchTogetherPlayerController = remember(watchTogetherViewModel) {
        WatchTogetherPlayerController(watchTogetherViewModel::onPlayerEntryClick)
    }

    // 只有在 APP 首次启动的时候使用 initialNavRoute, 之后 back stack 自己维护并跨进程恢复
    val backStack = rememberAniBackStack(appState.initialNavRoute)
    aniNavigator.setBackStack(backStack)
    // 调试用的播放流程悬浮窗, 从设置的调试页打开, 盖在所有页面之上
    var playFlowDebugWindowVisible by rememberSaveable { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        CompositionLocalProvider(
            LocalNavigator provides aniNavigator,
            LocalBrowserNavigator providesDefault aniAppViewModel.browserNavigator,
            LocalWatchTogetherPlayerController provides watchTogetherPlayerController,
        ) {
            ProvideAniMotionCompositionLocals {
                AniAppContentImpl(
                    aniNavigator,
                    backStack,
                    appState.mainSceneInitialPage,
                    Modifier.fillMaxSize(),
                    onOpenPlayFlowDebugWindow = { playFlowDebugWindowVisible = true },
                )
                BangumiSessionExpiredPromptHost(
                    viewModel = aniAppViewModel,
                    enabled = appState.initialNavRoute is NavRoutes.Main,
                    onLogin = {
                        aniNavigator.navigateBangumiAuthorize()
                    },
                )
                WatchTogetherOverlayHost(
                    viewModel = watchTogetherViewModel,
                    aniNavigator = aniNavigator,
                )
                PikPakNotEnoughSpaceDialogHost(aniAppViewModel.pikPakNotEnoughSpace)
                val notificationBadgeManager = remember { KoinPlatform.getKoin().get<NotificationBadgeManager>() }
                NotificationForegroundObserver(notificationBadgeManager)
                if (playFlowDebugWindowVisible) {
                    PlayFlowDebugFloatingWindow(onClose = { playFlowDebugWindowVisible = false })
                }
            }
        }
    }
}

@Composable
private fun AniAppContentImpl(
    aniNavigator: AniNavigator,
    backStack: List<NavRoutes>,
    mainSceneInitialPage: MainScreenPage,
    modifier: Modifier = Modifier,
    onOpenPlayFlowDebugWindow: () -> Unit,
) {
    // 必须传给所有 Scaffold 和 TopAppBar. 注意, 如果你不传, 你的 UI 很可能会在 macOS 不工作.
    val windowInsetsWithoutTitleBar = ScaffoldDefaults.contentWindowInsets
    val windowInsets = ScaffoldDefaults.contentWindowInsets
        .add(WindowInsets.desktopTitleBar()) // Compose 目前不支持这个所以我们要自己加上
    val navMotionScheme by rememberUpdatedState(NavigationMotionScheme.current)
    val emailLoginViewModel = viewModel<EmailLoginViewModel> { EmailLoginViewModel() }

    NavDisplay(
        backStack = backStack,
        modifier = modifier,
        onBack = { aniNavigator.popBackStack() },
        entryDecorators = listOf(
            // 让每个页面各自持有 rememberSaveable 状态和 ViewModel, 出栈时一并销毁
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator(),
        ),
        transitionSpec = {
            navMotionScheme.enterTransition togetherWith navMotionScheme.exitTransition
        },
        popTransitionSpec = {
            navMotionScheme.popEnterTransition togetherWith navMotionScheme.popExitTransition
        },
        predictivePopTransitionSpec = {
            navMotionScheme.popEnterTransition togetherWith navMotionScheme.popExitTransition
        },
        entryProvider = entryProvider {
            entry<NavRoutes.EmailLoginStart> {
                EmailLoginStartScreen(
                    onOtpSent = {
                        aniNavigator.navigateEmailLoginVerify()
                    },
                    onThirdPartyLoginClick = {
                        aniNavigator.navigateOAuthAuthorize(it.id)
                    },
                    onNavigateSettings = {
                        aniNavigator.navigateSettings()
                    },
                    onNavigateBack = {
                        aniNavigator.popBackStack(NavRoutes.EmailLoginStart, true)
                    },
                    vm = emailLoginViewModel,
                )
            }
            entry<NavRoutes.EmailLoginVerify> {
                EmailLoginVerifyScreen(
                    onSuccess = {
                        aniNavigator.popBackOrNavigateToMain(mainSceneInitialPage)
                    },
                    onThirdPartyLoginClick = {
                        aniNavigator.navigateOAuthAuthorize(it.id)
                    },
                    onNavigateSettings = {
                        aniNavigator.navigateSettings()
                    },
                    onNavigateBack = {
                        aniNavigator.popBackStack(NavRoutes.EmailLoginVerify, true)
                    },
                    vm = emailLoginViewModel,
                )
            }
            entry<NavRoutes.OAuthAuthorize> { route ->
                // 未知平台 (例如旧版本保存的导航状态) 回退到 Bangumi
                val platform = OAuthPlatform.fromId(route.provider) ?: OAuthPlatform.BANGUMI
                val vm = viewModel<OAuthAuthorizeViewModel>(key = platform.id) { OAuthAuthorizeViewModel(platform) }
                OAuthAuthorizeScreen(
                    vm,
                    onNavigateBack = {
                        aniNavigator.popBackStack(route, true)
                    },
                    onNavigateSettings = {
                        aniNavigator.navigateSettings()
                    },
                    contactActions = {
                        AniContactList()
                    },
                    onAuthorizeSuccess = {
                        aniNavigator.popBackStack(route, true)
                        aniNavigator.popBackStack(NavRoutes.EmailLoginVerify, true)
                        aniNavigator.popBackStack(NavRoutes.EmailLoginStart, true)
                    },
                )
            }
            entry<NavRoutes.QrLoginScan> { route ->
                QrLoginScanScreen(
                    onScanned = { requestId ->
                        // 确认页取代扫码页: 从确认页返回时不再回到相机
                        aniNavigator.popBackStack(route, true)
                        aniNavigator.navigateQrLoginConfirm(requestId)
                    },
                    onNavigateBack = { aniNavigator.popBackStack(route, true) },
                )
            }
            entry<NavRoutes.QrLoginConfirm> { route ->
                val vm = viewModel<QrLoginConfirmViewModel>(key = route.requestId) {
                    QrLoginConfirmViewModel.create(route.requestId)
                }
                QrLoginConfirmScreen(
                    vm,
                    onNavigateBack = { aniNavigator.popBackStack(route, true) },
                    onNavigateLogin = {
                        aniNavigator.popBackStack(route, true)
                        aniNavigator.navigateLogin()
                    },
                )
            }
            entry<NavRoutes.Main> { route ->
                val navigationLayoutType = defaultMainNavigationLayoutType()

                val vm = viewModel { MainScreenSharedViewModel() }
                var currentPage by rememberSaveable { mutableStateOf(route.initialPage) }

                val toaster = LocalToaster.current
                val networkCheckFailedMessage = stringResource(Lang.main_network_check_failed)
                LaunchedEffect(vm) {
                    vm.networkCheckFailed.collect {
                        toaster.toast(networkCheckFailedMessage)
                    }
                }

                OverrideNavigation(
                    {
                        object : AniNavigator by it {
                            override fun navigateMain(page: MainScreenPage, popUpTargetInclusive: NavRoutes?) {
                                currentPage = page
                            }
                        }
                    },
                ) {
                    val selfInfo by vm.selfInfo.collectAsState() // not -WithLifecycle
                    val showNotificationDot by vm.showNotificationDot.collectAsStateWithLifecycle()
                    MainScreen(
                        page = currentPage,
                        selfInfo = selfInfo,
                        onNavigateToPage = { currentPage = it },
                        onNavigateToSettings = { aniNavigator.navigateSettings(it) },
                        onNavigateToSearch = { aniNavigator.navigateSubjectSearch() },
                        showNotificationDot = showNotificationDot,
                        navigationLayoutType = navigationLayoutType,
                    )
                }
            }
            entry<NavRoutes.SubjectSearch> { route ->
                val navigator = LocalNavigator.current
                val vm = viewModel(key = route.toString()) { SearchViewModel(route.toQuery()) }

                SearchScreen(
                    vm,
                    onNavigateBack = {
                        aniNavigator.popBackStack()
                    },
                    onNavigateToSubjectDetails = { subjectId, placeholder ->
                        navigator.navigateSubjectDetails(subjectId, placeholder)
                    },
                    onNavigateToEpisodeDetails = { subjectId, episodeId ->
                        navigator.navigateEpisodeDetails(subjectId, episodeId)
                    },
                    windowInsets = windowInsets,
                )
            }
            entry<NavRoutes.SubjectDetail> { route ->
                val vm = viewModel<SubjectDetailsViewModel>(key = route.subjectId.toString()) {
                    val placeholder = route.placeholder?.run {
                        SubjectInfo.createPlaceholder(id, name, coverUrl, nameCN)
                    }
                    SubjectDetailsViewModel(route.subjectId, placeholder)
                }
                SubjectDetailsScreen(
                    vm,
                    onPlay = { aniNavigator.navigateEpisodeDetails(route.subjectId, it) },
                    onLoadErrorRetry = { vm.reload() },
                    onClickTag = {
                        aniNavigator.navigateSubjectSearch(NavRoutes.SubjectSearch(tags = listOf(it.name)))
                    },
                    modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
                    windowInsets = windowInsets,
                    navigationIcon = {
                        Row {
                            BackNavigationIconButton(
                                {
                                    aniNavigator.popBackStack(route, inclusive = true)
                                },
                            )
                            TopAppBarActionButton(
                                {
                                    aniNavigator.popBackOrNavigateToMain(mainSceneInitialPage)
                                },
                            ) {
                                Icon(
                                    Icons.Rounded.Home,
                                    contentDescription = null,
                                )
                            }
                        }
                    },
                )
            }
            entry<NavRoutes.EpisodeDetail> { route ->
                // 播放器组件 (桌面端的 mpv) 加载失败时显示原因, 不创建 EpisodeViewModel 和播放器
                PlayerRuntimeGate(
                    Modifier.fillMaxSize(),
                    navigationIcon = {
                        BackNavigationIconButton(
                            {
                                aniNavigator.popBackStack(route, inclusive = true)
                            },
                        )
                    },
                ) {
                    val context = LocalContext.current
                    val vm = viewModel<EpisodeViewModel>(
                        key = route.toString(),
                    ) {
                        EpisodeViewModel(
                            subjectId = route.subjectId,
                            initialEpisodeId = route.episodeId,
                            initialIsFullscreen = false,
                            context,
                        )
                    }
                    EpisodeScreen(vm, Modifier.fillMaxSize(), windowInsets)
                }
            }
            entry<NavRoutes.Settings> { route ->
                SettingsScreen(
                    viewModel {
                        SettingsViewModel()
                    },
                    onNavigateToEmailLogin = { aniNavigator.navigateEmailLoginStart() },
                    onNavigateToOAuth = { aniNavigator.navigateOAuthAuthorize(it.id) },
                    loadOpenSourceLibrariesJsons = ::loadOpenSourceLibrariesJsons,
                    Modifier.fillMaxSize(),
                    route.tab,
                    onNavigateToQrLogin = if (isQrCodeScannerSupported) {
                        { aniNavigator.navigateQrLoginScan() }
                    } else null,
                    onOpenPlayFlowDebugWindow = onOpenPlayFlowDebugWindow,
                    navigationIcon = {
                        BackNavigationIconButton(
                            {
                                aniNavigator.popBackStack(route, inclusive = true)
                            },
                        )
                    },
                )
            }
            entry<NavRoutes.PlaybackHistory> { route ->
                PlaybackHistoryScreen(
                    vm = viewModel { PlaybackHistoryViewModel() },
                    onNavigateBack = { aniNavigator.popBackStack(route, inclusive = true) },
                    onOpenHistory = { history ->
                        val subjectId = history.subjectId
                        if (subjectId != null) {
                            aniNavigator.navigateEpisodeDetails(subjectId, history.episodeId)
                        }
                    },
                    onOpenSyncStatus = {
                        aniNavigator.navigatePlaybackHistorySyncStatus()
                    },
                    modifier = Modifier.fillMaxSize(),
                    navigationIcon = {
                        BackNavigationIconButton(
                            {
                                aniNavigator.popBackStack(route, inclusive = true)
                            },
                        )
                    },
                    windowInsets = windowInsetsWithoutTitleBar,
                )
            }
            entry<NavRoutes.PlaybackHistorySyncStatus> { route ->
                PlaybackHistorySyncStatusScreen(
                    vm = viewModel { PlaybackHistoryViewModel() },
                    onNavigateBack = { aniNavigator.popBackStack(route, inclusive = true) },
                    modifier = Modifier.fillMaxSize(),
                    navigationIcon = {
                        BackNavigationIconButton(
                            {
                                aniNavigator.popBackStack(route, inclusive = true)
                            },
                        )
                    },
                    windowInsets = windowInsetsWithoutTitleBar,
                )
            }
            entry<NavRoutes.BangumiMerge> { route ->
                BangumiMergeScreen(
                    vm = viewModel { BangumiMergeViewModel() },
                    onNavigateBack = { aniNavigator.popBackStack(route, inclusive = true) },
                    modifier = Modifier.fillMaxSize(),
                    navigationIcon = {
                        BackNavigationIconButton(
                            {
                                aniNavigator.popBackStack(route, inclusive = true)
                            },
                        )
                    },
                    windowInsets = windowInsetsWithoutTitleBar,
                )
            }
            entry<NavRoutes.Notifications> { route ->
                NotificationCenterScreen(
                    vm = viewModel { NotificationCenterViewModel() },
                    onNavigateToDetail = { aniNavigator.navigateNotificationDetail(it) },
                    onNavigateToAnnouncements = { aniNavigator.navigateAnnouncements() },
                    onNavigateToSettings = { aniNavigator.navigateNotificationSettings() },
                    onLogin = { aniNavigator.navigateEmailLoginStart() },
                    actions = rememberNotificationActions(aniNavigator),
                    modifier = Modifier.fillMaxSize(),
                    navigationIcon = {
                        BackNavigationIconButton({ aniNavigator.popBackStack(route, inclusive = true) })
                    },
                    windowInsets = windowInsets,
                )
            }
            entry<NavRoutes.NotificationDetail> { route ->
                NotificationDetailScreen(
                    vm = viewModel(key = route.toString()) { NotificationDetailViewModel(route.notificationId) },
                    actions = rememberNotificationActions(aniNavigator),
                    modifier = Modifier.fillMaxSize(),
                    navigationIcon = {
                        BackNavigationIconButton({ aniNavigator.popBackStack(route, inclusive = true) })
                    },
                    windowInsets = windowInsetsWithoutTitleBar,
                )
            }
            entry<NavRoutes.Announcements> { route ->
                AnnouncementsScreen(
                    vm = viewModel { AnnouncementsViewModel() },
                    onNavigateToDetail = { aniNavigator.navigateAnnouncementDetail(it) },
                    onLogin = { aniNavigator.navigateEmailLoginStart() },
                    modifier = Modifier.fillMaxSize(),
                    navigationIcon = {
                        BackNavigationIconButton({ aniNavigator.popBackStack(route, inclusive = true) })
                    },
                    windowInsets = windowInsets,
                )
            }
            entry<NavRoutes.AnnouncementDetail> { route ->
                AnnouncementDetailScreen(
                    vm = viewModel(key = route.toString()) { AnnouncementDetailViewModel(route.announcementId) },
                    modifier = Modifier.fillMaxSize(),
                    navigationIcon = {
                        BackNavigationIconButton({ aniNavigator.popBackStack(route, inclusive = true) })
                    },
                    windowInsets = windowInsetsWithoutTitleBar,
                )
            }
            entry<NavRoutes.NotificationSettings> { route ->
                val vm = viewModel { NotificationSettingsViewModel() }
                NotificationSettingsScreen(
                    vm.notificationSettings,
                    modifier = Modifier.fillMaxSize(),
                    navigationIcon = {
                        BackNavigationIconButton({ aniNavigator.popBackStack(route, inclusive = true) })
                    },
                    windowInsets = windowInsetsWithoutTitleBar,
                )
            }
            entry<NavRoutes.CommentThread> { route ->
                CommentThreadScreen(
                    vm = viewModel(key = route.toString()) { CommentThreadViewModel(route) },
                    onOpenTarget = {
                        when (val target = route.target) {
                            is CommentThreadTarget.Episode ->
                                aniNavigator.navigateEpisodeDetails(target.subjectId, target.episodeId)

                            is CommentThreadTarget.Person -> aniNavigator.navigatePersonDetails(target.personId)
                            is CommentThreadTarget.Character -> aniNavigator.navigateCharacterDetails(target.characterId)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    navigationIcon = {
                        BackNavigationIconButton({ aniNavigator.popBackStack(route, inclusive = true) })
                    },
                    windowInsets = windowInsetsWithoutTitleBar,
                )
            }
            entry<NavRoutes.Caches> { route ->
                val selfInfo by remember { SelfInfoStateProducer() }.flow.collectAsState(null)
                DownloadManagementScreen(
                    vm = viewModel { createDownloadManagementViewModel() },
                    selfInfo = selfInfo,
                    onPlay = {
                        aniNavigator.navigateEpisodeDetails(it.subjectId, it.episodeId)
                    },
                    onClickLogin = { },
                    onNavigateCacheDetail = { aniNavigator.navigateCacheDetails(it) },
                    modifier = Modifier.fillMaxSize(),
                    navigationIcon = {
                        BackNavigationIconButton(
                            {
                                aniNavigator.popBackStack(route, inclusive = true)
                            },
                        )
                    },
                )
            }
            entry<NavRoutes.CacheDetail> { route ->
                MediaCacheDetailsScreen(
                    viewModel(key = route.toString()) { MediaCacheDetailsPageViewModel(route.cacheId) },
                    navigationIcon = {
                        BackNavigationIconButton(
                            {
                                aniNavigator.popBackStack(route, inclusive = true)
                            },
                        )
                    },
                    Modifier.fillMaxSize(),
                    windowInsets = windowInsets,
                )
            }
            entry<NavRoutes.SubjectRelationGraph> { route ->
                val vm = viewModel<SubjectRelationGraphViewModel>(key = "subject-relation-graph-${route.subjectId}") {
                    SubjectRelationGraphViewModel(route.subjectId)
                }
                SubjectRelationGraphScreen(
                    vm,
                    onClickSubject = {
                        aniNavigator.navigateSubjectDetails(
                            it.subjectId,
                            SubjectDetailPlaceholder(it.subjectId, it.name, it.nameCn, it.image),
                        )
                    },
                    Modifier.fillMaxSize(),
                    windowInsets = windowInsets,
                    navigationIcon = {
                        BackNavigationIconButton({ aniNavigator.popBackStack(route, inclusive = true) })
                    },
                )
            }
            entry<NavRoutes.PersonDetail> { route ->
                val vm = viewModel<PersonDetailsViewModel>(key = "person-${route.personId}") {
                    PersonDetailsViewModel(route.personId)
                }
                PersonDetailsScreen(
                    vm,
                    Modifier.fillMaxSize(),
                    windowInsets = windowInsets,
                    navigationIcon = {
                        BackNavigationIconButton({ aniNavigator.popBackStack(route, inclusive = true) })
                    },
                )
            }
            entry<NavRoutes.CharacterDetail> { route ->
                val vm = viewModel<CharacterDetailsViewModel>(key = "character-${route.characterId}") {
                    CharacterDetailsViewModel(route.characterId)
                }
                CharacterDetailsScreen(
                    vm,
                    Modifier.fillMaxSize(),
                    windowInsets = windowInsets,
                    navigationIcon = {
                        BackNavigationIconButton({ aniNavigator.popBackStack(route, inclusive = true) })
                    },
                )
            }
            entry<NavRoutes.SubjectCaches> { route ->
                SubjectDownloadsScreen(
                    vm = viewModel(key = route.toString()) { createSubjectDownloadsViewModel(route.subjectId) },
                    onPlay = { aniNavigator.navigateEpisodeDetails(it.subjectId, it.episodeId) },
                    onNavigateDownloadDetail = { aniNavigator.navigateCacheDetails(it) },
                    modifier = Modifier.fillMaxSize(),
                    windowInsets = windowInsets,
                    navigationIcon = {
                        BackNavigationIconButton(
                            {
                                aniNavigator.popBackStack(route, inclusive = true)
                            },
                        )
                    },
                )
            }
            entry<NavRoutes.EditMediaSource> { route ->
                val factoryId = FactoryId(route.factoryId)
                val mediaSourceInstanceId = route.mediaSourceInstanceId
                when (factoryId) {
                    RssMediaSource.FactoryId -> EditRssMediaSourceScreen(
                        viewModel<EditRssMediaSourceViewModel>(key = mediaSourceInstanceId) {
                            EditRssMediaSourceViewModel(mediaSourceInstanceId)
                        },
                        mediaDetailsColumn = { media ->
                            MediaDetailsLazyGrid(
                                MediaDetails.from(media, null, null),
                                Modifier.fillMaxSize(),
                                showSourceInfo = false,
                            )
                        },
                        Modifier,
                        windowInsets,
                        navigationIcon = {
                            BackNavigationIconButton(
                                {
                                    aniNavigator.popBackStack(route, inclusive = true)
                                },
                            )
                        },
                    )

                    SelectorMediaSource.FactoryId -> {
                        val context = LocalContext.current
                        EditSelectorMediaSourceScreen(
                            viewModel<EditSelectorMediaSourceViewModel>(key = mediaSourceInstanceId) {
                                EditSelectorMediaSourceViewModel(mediaSourceInstanceId, context)
                            },
                            Modifier,
                            windowInsets = windowInsets,
                            navigationIcon = {
                                BackNavigationIconButton(
                                    {
                                        aniNavigator.popBackStack(route, inclusive = true)
                                    },
                                )
                            },
                        )
                    }

                    JsonApiMediaSource.FactoryId -> {
                        EditJsonApiMediaSourceScreen(
                            viewModel<EditJsonApiMediaSourceViewModel>(key = mediaSourceInstanceId) {
                                EditJsonApiMediaSourceViewModel(mediaSourceInstanceId)
                            },
                            Modifier,
                            windowInsets = windowInsets,
                            navigationIcon = {
                                BackNavigationIconButton(
                                    {
                                        aniNavigator.popBackStack(route, inclusive = true)
                                    },
                                )
                            },
                        )
                    }

                    else -> error("Unknown factoryId: $factoryId")
                }
            }
            entry<NavRoutes.TorrentPeerSettings> { route ->
                val viewModel = viewModel { PeerFilterSettingsViewModel() }
                PeerFilterSettingsScreen(
                    viewModel.state,
                    navigationIcon = {
                        BackNavigationIconButton(
                            {
                                aniNavigator.popBackStack(route, inclusive = true)
                            },
                        )
                    },
                )
            }
            entry<NavRoutes.Schedule> { route ->
                val vm = viewModel { ScheduleViewModel() }
                val presentation by vm.presentationFlow.collectAsStateWithLifecycle()
                ScheduleScreen(
                    presentation,
                    onRetry = { vm.refresh() },
                    onClickItem = {
                        aniNavigator.navigateSubjectDetails(
                            it.subjectId,
                            placeholder = SubjectDetailPlaceholder(
                                id = it.subjectId,
                                name = it.subjectOriginalTitle,
                                nameCN = it.subjectTitle,
                                coverUrl = it.imageUrl,
                            ),
                        )
                    },
                    Modifier.fillMaxSize(),
                    windowInsets = windowInsets,
                    navigationIcon = {
                        BackNavigationIconButton(
                            {
                                aniNavigator.popBackStack(route, inclusive = true)
                            },
                        )
                    },
                    state = vm.pageState,
                )
            }
            entry<NavRoutes.TrendingRanking> { route ->
                val vm = viewModel { TrendingRankingViewModel() }
                TrendingRankingScreen(
                    vm.items.collectAsLazyPagingItemsWithLifecycle(),
                    onClickItem = {
                        Analytics.recordEvent(SubjectEnter) {
                            put("source", "trending_ranking")
                            put("subject_id", it.subject.subjectId)
                        }
                        aniNavigator.navigateSubjectDetails(
                            it.subject.subjectId,
                            placeholder = SubjectDetailPlaceholder(
                                id = it.subject.subjectId,
                                name = it.subject.originalTitle,
                                nameCN = it.subject.title,
                                coverUrl = it.subject.imageUrl,
                            ),
                        )
                    },
                    Modifier.fillMaxSize(),
                    windowInsets = windowInsets,
                    navigationIcon = {
                        BackNavigationIconButton(
                            {
                                aniNavigator.popBackStack(route, inclusive = true)
                            },
                        )
                    },
                )
            }
        },
    )
}

private fun NavRoutes.SubjectSearch.toQuery(): SubjectSearchQuery {
    return SubjectSearchQuery(
        keywords = keyword ?: "",
        tags = tags,
    )
}
