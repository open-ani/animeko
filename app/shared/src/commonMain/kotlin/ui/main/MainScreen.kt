/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.main

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch
import me.him188.ani.app.domain.foundation.VersionExpiryService
import me.him188.ani.app.navigation.LocalNavigator
import me.him188.ani.app.navigation.MainScreenPage
import me.him188.ani.app.navigation.SettingsTab
import me.him188.ani.app.navigation.getIcon
import me.him188.ani.app.navigation.getText
import me.him188.ani.app.platform.DuoSystemBarLayout
import me.him188.ani.app.platform.LocalContext
import me.him188.ani.app.ui.adaptive.navigation.AniNavigationSuite
import me.him188.ani.app.ui.adaptive.navigation.AniNavigationSuiteDefaults
import me.him188.ani.app.ui.adaptive.navigation.AniNavigationSuiteLayout
import me.him188.ani.app.ui.adaptive.navigation.currentDuoNativeBarGeometry
import me.him188.ani.app.ui.bangumi.merge.BangumiConflictNotifier
import me.him188.ani.app.ui.exploration.ExplorationPageViewModel
import me.him188.ani.app.ui.download.DownloadManagementScreen
import me.him188.ani.app.ui.download.DownloadManagementViewModel
import me.him188.ani.app.ui.download.createDownloadManagementViewModel
import me.him188.ani.app.ui.exploration.ExplorationScreen
import me.him188.ani.app.ui.foundation.LocalPlatform
import me.him188.ani.app.ui.foundation.animation.LocalAniMotionScheme
import me.him188.ani.app.ui.foundation.ifThen
import me.him188.ani.app.ui.foundation.layout.AniWindowInsets
import me.him188.ani.app.ui.foundation.layout.LocalPlatformWindow
import me.him188.ani.app.ui.foundation.layout.currentWindowAdaptiveInfo1
import me.him188.ani.app.ui.foundation.layout.desktopCaptionButton
import me.him188.ani.app.ui.foundation.layout.desktopTitleBar
import me.him188.ani.app.ui.foundation.layout.desktopTitleBarPadding
import me.him188.ani.app.ui.foundation.layout.isHeightAtLeastMedium
import me.him188.ani.app.ui.foundation.layout.isTopRight
import me.him188.ani.app.ui.foundation.layout.setRequestFullScreen
import me.him188.ani.app.ui.foundation.rememberAsyncHandler
import me.him188.ani.app.ui.foundation.session.LocalSelfAvatarUnreadDot
import me.him188.ani.app.ui.foundation.setClipEntryText
import me.him188.ani.app.ui.foundation.theme.AniThemeDefaults
import me.him188.ani.app.ui.foundation.theme.LocalAppChromeHazeState
import me.him188.ani.app.ui.foundation.theme.LocalAppChromeOverlayInsets
import me.him188.ani.app.ui.foundation.widgets.LocalToaster
import me.him188.ani.app.ui.foundation.widgets.showLoadError
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.exploration_search
import me.him188.ani.app.ui.lang.subject_episode_more_options
import me.him188.ani.app.ui.lang.settings
import me.him188.ani.app.ui.lang.settings_update_version_expired_copied_to_clipboard
import me.him188.ani.app.ui.lang.settings_update_version_expired_export_settings
import me.him188.ani.app.ui.lang.settings_update_version_expired_import_settings_hint
import me.him188.ani.app.ui.lang.settings_update_version_expired_message
import me.him188.ani.app.ui.lang.settings_update_version_expired_message_with_latest
import me.him188.ani.app.ui.lang.settings_update_version_expired_title
import me.him188.ani.app.ui.settings.SettingsViewModel
import me.him188.ani.app.ui.settings.account.ProfilePopup
import me.him188.ani.app.ui.settings.account.ProfileViewModel
import me.him188.ani.app.ui.subject.collection.CollectionPage
import me.him188.ani.app.ui.subject.collection.UserCollectionsViewModel
import me.him188.ani.app.ui.update.AppUpdateViewModel
import me.him188.ani.app.ui.update.UpdateNotifier
import me.him188.ani.app.ui.user.SelfInfoUiState
import me.him188.ani.utils.platform.isAndroid
import me.him188.ani.utils.platform.isIos
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import org.koin.mp.KoinPlatform


/** Keep the right dock when at least one usable content column remains. */
internal fun shouldUseIosEndDock(width: Dp, height: Dp): Boolean =
    width >= 360.dp && height >= 320.dp

@Composable
internal fun defaultMainNavigationLayoutType(): NavigationSuiteType {
    if (LocalPlatform.current.isIos() &&
        (currentDuoNativeBarGeometry() != null || DuoSystemBarLayout.innerViewport.collectAsState().value)) {
        val size = LocalWindowInfo.current.containerSize
        val insets = WindowInsets.safeDrawing
        val direction = LocalLayoutDirection.current
        return with(LocalDensity.current) {
            val usableWidth = (size.width - insets.getLeft(this, direction) - insets.getRight(this, direction)).coerceAtLeast(0)
            val usableHeight = (size.height - insets.getTop(this) - insets.getBottom(this)).coerceAtLeast(0)
            if (shouldUseIosEndDock(usableWidth.toDp(), usableHeight.toDp()))
                NavigationSuiteType.NavigationRail
            else NavigationSuiteType.NavigationBar
        }
    }
    return AniNavigationSuiteDefaults.calculateLayoutType(currentWindowAdaptiveInfo1())
}

@Composable
fun MainScreen(
    page: MainScreenPage,
    selfInfo: SelfInfoUiState,
    modifier: Modifier = Modifier,
    onNavigateToPage: (MainScreenPage) -> Unit,
    onNavigateToSettings: (tab: SettingsTab?) -> Unit,
    onNavigateToSearch: () -> Unit,
    showNotificationDot: Boolean,
    navigationLayoutType: NavigationSuiteType = defaultMainNavigationLayoutType(),
) {
    if (LocalPlatform.current.isAndroid()) {
        val context = LocalContext.current
        val window = LocalPlatformWindow.current
        LaunchedEffect(true) {
            context.setRequestFullScreen(window, false)
        }
    }

    MainScreenContent(
        page,
        selfInfo,
        onNavigateToPage,
        onNavigateToSettings,
        onNavigateToSearch,
        showNotificationDot,
        modifier,
        navigationLayoutType,
    )
}

@Composable
private fun MainScreenContent(
    page: MainScreenPage,
    selfInfo: SelfInfoUiState,
    onNavigateToPage: (MainScreenPage) -> Unit,
    onNavigateToSettings: (tab: SettingsTab?) -> Unit,
    onNavigateToSearch: () -> Unit,
    showNotificationDot: Boolean,
    modifier: Modifier = Modifier,
    navigationLayoutType: NavigationSuiteType = defaultMainNavigationLayoutType(),
) {
    val explorationPageViewModel = viewModel { ExplorationPageViewModel() }
    val userCollectionsViewModel = viewModel<UserCollectionsViewModel> { UserCollectionsViewModel() }
    val downloadManagementViewModel = viewModel { createDownloadManagementViewModel() }

    var showAccountSettingsPopup: Boolean by remember { mutableStateOf(false) }
    val profileViewModel = viewModel { ProfileViewModel() }

    val navigatorState = rememberUpdatedState(LocalNavigator.current)
    val navigator by navigatorState

    // 未读红点显示在各 tab 页面顶栏的头像上和头像菜单的“通知”上, 两处用同一个值.
    // 与 SelfAvatar 一致: 顶栏显示“登录”按钮时 (包括 token 过期且因网络错误未能刷新) 两处都不显示红点.
    val notificationDotVisible = showNotificationDot && selfInfo.isSessionValid == true && selfInfo.selfInfo != null

    // 毛玻璃 app chrome 仅在主页面启用: 各 tab 页面通过 appChromeHazeSource 标记模糊来源,
    // 其他页面不提供 HazeState, 保持不透明的 chrome.
    CompositionLocalProvider(
        LocalAppChromeHazeState provides rememberHazeState(),
        LocalSelfAvatarUnreadDot provides notificationDotVisible,
    ) {
        MainScreenNavigationLayout(
            page = page,
            selfInfo = selfInfo,
            onNavigateToPage = onNavigateToPage,
            onNavigateToSettings = onNavigateToSettings,
            onNavigateToSearch = onNavigateToSearch,
            onLogin = { showAccountSettingsPopup = true },
            explorationPageViewModel = explorationPageViewModel,
            userCollectionsViewModel = userCollectionsViewModel,
            downloadManagementViewModel = downloadManagementViewModel,
            modifier = modifier,
            navigationLayoutType = navigationLayoutType,
        )
    }

    if (showAccountSettingsPopup) {
        ProfilePopup(
            vm = profileViewModel,
            onDismissRequest = { showAccountSettingsPopup = false },
            onNavigateToSettings = {
                showAccountSettingsPopup = false
                onNavigateToSettings(null)
            },
            onNavigateToAccountSettings = {
                showAccountSettingsPopup = false
                onNavigateToSettings(SettingsTab.PROFILE)
            },
            showNotificationDot = notificationDotVisible,
            onNavigateToNotifications = {
                showAccountSettingsPopup = false
                navigator.navigateNotifications()
            },
            onNavigateToPlaybackHistory = {
                showAccountSettingsPopup = false
                navigator.navigatePlaybackHistory()
            },
            onNavigateToLogin = {
                showAccountSettingsPopup = false
                navigator.navigateEmailLoginStart()
            },
        )
    }
}

@Composable
private fun MainScreenNavigationLayout(
    page: MainScreenPage,
    selfInfo: SelfInfoUiState,
    onNavigateToPage: (MainScreenPage) -> Unit,
    onNavigateToSettings: (tab: SettingsTab?) -> Unit,
    onNavigateToSearch: () -> Unit,
    onLogin: () -> Unit,
    explorationPageViewModel: ExplorationPageViewModel,
    userCollectionsViewModel: UserCollectionsViewModel,
    downloadManagementViewModel: DownloadManagementViewModel,
    modifier: Modifier = Modifier,
    navigationLayoutType: NavigationSuiteType = defaultMainNavigationLayoutType(),
) {
    val scope = rememberCoroutineScope()
    val navigatorState = rememberUpdatedState(LocalNavigator.current)
    val navigator by navigatorState

    val nativeBar = if (LocalPlatform.current.isIos()) currentDuoNativeBarGeometry() else null
    val iosEndDock = LocalPlatform.current.isIos() &&
        (nativeBar != null || DuoSystemBarLayout.innerViewport.collectAsState().value)
    val iosIconDock = iosEndDock && navigationLayoutType == NavigationSuiteType.NavigationRail
    var showDockOverflow by remember { mutableStateOf(false) }
    AniNavigationSuiteLayout(
        navigationSuite = {
            AniNavigationSuite(
                layoutType = navigationLayoutType,
                navigationRailAtEnd = iosEndDock,
                iconOnlyRail = iosIconDock,
                colors = NavigationSuiteDefaults.colors(
                    navigationDrawerContainerColor = AniThemeDefaults.navigationContainerColor,
                    navigationBarContainerColor = AniThemeDefaults.navigationContainerColor,
                    navigationRailContainerColor = AniThemeDefaults.navigationContainerColor,
                ),
                navigationRailHeader = {
                    if (iosIconDock) {
                        if (nativeBar == null || nativeBar.height >= 280) {
                            IconButton(onNavigateToSearch, Modifier.size(48.dp)) {
                                Icon(Icons.Rounded.Search, stringResource(Lang.exploration_search), Modifier.size(22.dp))
                            }
                        }
                    } else FloatingActionButton(
                        onNavigateToSearch,
                        Modifier
                            .desktopTitleBarPadding()
                            .ifThen(!iosEndDock && currentWindowAdaptiveInfo1().windowSizeClass.isHeightAtLeastMedium) {
                                padding(vertical = 48.dp)
                            },
                        elevation = FloatingActionButtonDefaults.elevation(0.dp, 0.dp, 0.dp, 0.dp),
                    ) {
                        Icon(Icons.Rounded.Search, stringResource(Lang.exploration_search))
                    }
                },
                navigationRailFooter = {
                    if (iosIconDock && (nativeBar == null || nativeBar.height >= 280)) {
                        IconButton({ onNavigateToSettings(null) }, Modifier.size(48.dp)) {
                            Icon(Icons.Rounded.Settings, stringResource(Lang.settings), Modifier.size(22.dp))
                        }
                    } else if (iosIconDock && nativeBar != null) {
                        Box {
                            IconButton(onClick = { showDockOverflow = true }, Modifier.size(48.dp).testTag("DuoDockOverflow")) {
                                Icon(Icons.Rounded.MoreHoriz, stringResource(Lang.subject_episode_more_options), Modifier.size(22.dp))
                            }
                            DropdownMenu(expanded = showDockOverflow, onDismissRequest = { showDockOverflow = false }) {
                                if (nativeBar.height < 280) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(Lang.exploration_search)) },
                                        leadingIcon = { Icon(Icons.Rounded.Search, null) },
                                        onClick = { showDockOverflow = false; onNavigateToSearch() },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(stringResource(Lang.settings)) },
                                    leadingIcon = { Icon(Icons.Rounded.Settings, null) },
                                    onClick = { showDockOverflow = false; onNavigateToSettings(null) },
                                )
                            }
                        }
                    } else NavigationRailItem(
                        modifier = Modifier.padding(bottom = itemSpacing)
                            .ifThen(!iosEndDock && currentWindowAdaptiveInfo1().windowSizeClass.isHeightAtLeastMedium) {
                                padding(vertical = 16.dp)
                            },
                        selected = false,
                        onClick = { onNavigateToSettings(null) },
                        icon = { Icon(Icons.Rounded.Settings, null) },
                        enabled = true,
                        label = { Text(stringResource(Lang.settings)) },
                        alwaysShowLabel = true,
                        colors = itemColors,
                    )
                },
                navigationRailItemSpacing = if (iosEndDock) 2.dp else 8.dp,
            ) {
                for (entry in MainScreenPage.visibleEntries) {
                    item(
                        page == entry,
                        onClick = { onNavigateToPage(entry) },
                        onDoubleClick = {
                            scope.launch {
                                when (entry) {
                                    MainScreenPage.Exploration ->
                                        explorationPageViewModel.explorationPageState.pageScrollState.animateScrollToItem(
                                            0,
                                        )

                                    MainScreenPage.Collection ->
                                        userCollectionsViewModel.state.scrollToTop()

                                    MainScreenPage.CacheManagement -> {
                                        // downloadManagementViewModel.lazyGridState.animateScrollToItem(0)
                                    }
                                }
                            }
                        },
                        icon = {
                            if (iosIconDock) {
                                Icon(
                                    if (entry == MainScreenPage.Exploration) Icons.Rounded.Explore else entry.getIcon(),
                                    entry.getText(),
                                    Modifier.size(22.dp),
                                )
                            } else Icon(entry.getIcon(), null)
                        },
                        label = if (iosIconDock) null else { { Text(text = entry.getText()) } },
                    )
                }
            }
        },
        modifier,
        layoutType = navigationLayoutType,
        navigationRailAtEnd = iosEndDock,
    ) {
        val coroutineScope = rememberCoroutineScope()
        // Windows caption button 在右侧, 没有足够空间放置按钮, 需要保留 title bar insets
        val isRightCaptionButton = WindowInsets.desktopCaptionButton.isTopRight()
        val toaster = LocalToaster.current

        TabContent(
            layoutType = navigationLayoutType,
            navigationRailAtEnd = iosEndDock && nativeBar?.onLeft != true,
            selfInfo = selfInfo,
            modifier = Modifier.ifThen(navigationLayoutType != NavigationSuiteType.NavigationBar && !isRightCaptionButton) {
                // macos 标题栏只会在 NavigationRail 的区域内, TabContent 区域无需这些 padding.
                consumeWindowInsets(WindowInsets.desktopTitleBar())
            },
        ) {
            val aniMotionScheme = LocalAniMotionScheme.current
            // 毛玻璃导航栏覆盖在内容上方时, 页面内容需要额外的 bottom insets 才不会被遮挡.
            val pageWindowInsets = AniWindowInsets.forPageContent()
                .add(LocalAppChromeOverlayInsets.current)
            AnimatedContent(
                page,
                Modifier.fillMaxSize(),
                transitionSpec = {
                    aniMotionScheme.topLevelTransition
                },
            ) { page ->
                when (page) {
                    MainScreenPage.Exploration -> {
                        ExplorationScreen(
                            explorationPageViewModel.explorationPageState,
                            selfInfo,
                            onSearch = onNavigateToSearch,
                            onClickSettings = { navigator.navigateSettings() },
                            showToolbarShortcuts = !iosIconDock,
                            onClickLogin = onLogin,
                            modifier = Modifier.fillMaxSize(),
                            windowInsets = pageWindowInsets,
                        )
                    }

                    MainScreenPage.Collection -> {
                        CollectionPage(
                            state = userCollectionsViewModel.state,
                            selfInfo = selfInfo,
                            fullSyncState = userCollectionsViewModel.fullSyncState.collectAsStateWithLifecycle().value,
                            onClickSearch = onNavigateToSearch,
                            onClickLogin = onLogin,
                            onClickSettings = { navigator.navigateSettings() },
                            showToolbarShortcuts = !iosIconDock,
                            onCollectionUpdate = { subjectId, episode ->
                                coroutineScope.launch {
                                    userCollectionsViewModel.toggleEpisodeCollection(
                                        subjectId,
                                        episode.episodeId,
                                        episode.collectionType,
                                    )?.let { toaster.showLoadError(it) }
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                            windowInsets = pageWindowInsets,
                            enableAnimation = userCollectionsViewModel.myCollectionsSettings.enableListAnimation1,
                        )
                    }

                    MainScreenPage.CacheManagement -> {
                        DownloadManagementScreen(
                            downloadManagementViewModel,
                            selfInfo = selfInfo,
                            onPlay = { navigator.navigateEpisodeDetails(it.subjectId, it.episodeId) },
                            onNavigateCacheDetail = { navigator.navigateCacheDetails(it) },
                            onClickLogin = onLogin,
                            modifier = Modifier.fillMaxSize(),
                            navigationIcon = { },
                            windowInsets = pageWindowInsets,
                        )
                    }
                }
            }
        }
    }
}


@Composable
private fun TabContent(
    layoutType: NavigationSuiteType,
    navigationRailAtEnd: Boolean,
    selfInfo: SelfInfoUiState,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val shape = when (layoutType) {
        NavigationSuiteType.NavigationBar,
        NavigationSuiteType.None -> RectangleShape

        NavigationSuiteType.NavigationRail,
        NavigationSuiteType.NavigationDrawer -> if (navigationRailAtEnd) {
            MaterialTheme.shapes.extraLarge.copy(topStart = CornerSize(0.dp), bottomStart = CornerSize(0.dp))
        } else {
            MaterialTheme.shapes.extraLarge.copy(topEnd = CornerSize(0.dp), bottomEnd = CornerSize(0.dp))
        }

        else -> RectangleShape
    }
    Surface(
        modifier.clip(shape),
        shape = shape,
        color = AniThemeDefaults.pageContentBackgroundColor,
    ) {
        Box(Modifier.fillMaxWidth()) {
            content()

            // 毛玻璃导航栏覆盖在内容上时, 通知需要避开导航栏.
            // 注意不能用 windowInsetsPadding: 祖先已 consume 了系统导航栏 insets,
            // windowInsetsPadding 会减去已消耗的部分, 导致通知被导航栏遮挡一截.
            BottomNotifierStack(
                Modifier.matchParentSize()
                    .padding(LocalAppChromeOverlayInsets.current.asPaddingValues()),
                top = { UpdateNotifierWithVersionExpiryCheck() },
                bottom = {
                    // 版本过期锁定页展示时不检查 Bangumi 收藏冲突, 也不在其上叠加可跳转的提示.
                    val versionExpiryService = remember { KoinPlatform.getKoin().get<VersionExpiryService>() }
                    val versionExpired by versionExpiryService.state.collectAsStateWithLifecycle(null)
                    if (versionExpired == null) {
                        val navigator = LocalNavigator.current
                        BangumiConflictNotifier(
                            selfInfo = selfInfo,
                            onNavigateToMerge = { navigator.navigateBangumiMerge() },
                        )
                    }
                },
            )
        }
    }
}

/**
 * 主界面底部的通知堆叠: [top] (更新提示 / 版本过期锁定页) 在上, [bottom] (Bangumi 收藏冲突提示) 在下, 竖向排列.
 * 两者各自持有 SnackbarHostState 且都是 Indefinite (手机上更新提示也是 snackbar), 若都锚在同一个 BottomCenter 会互相遮挡.
 *
 * 版本过期锁定页 (fillMaxSize) 也在 [top] 里, 用 weight 让它能占满剩余高度; 平时更新提示只占自身高度.
 */
@Composable
internal fun BottomNotifierStack(
    modifier: Modifier = Modifier,
    top: @Composable BoxScope.() -> Unit,
    bottom: @Composable BoxScope.() -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.Bottom) {
        Box(Modifier.fillMaxWidth().weight(1f, fill = false), content = top)
        Box(Modifier.fillMaxWidth(), content = bottom)
    }
}

@Composable
private fun BoxScope.UpdateNotifierWithVersionExpiryCheck() {
    // Force check when version expired
    val updateVm = viewModel { AppUpdateViewModel() }
    val versionExpiryService = remember { KoinPlatform.getKoin().get<VersionExpiryService>() }
    val expired by versionExpiryService.state.collectAsStateWithLifecycle(null)
    LaunchedEffect(expired) {
        if (expired != null) {
            updateVm.startCheckLatestVersion(null)
        }
    }
    if (expired != null) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(Lang.settings_update_version_expired_title),
                    Modifier.padding(all = 24.dp),
                    style = MaterialTheme.typography.headlineSmall,
                )

                val latestVersion = expired?.latestVersion
                Text(
                    buildAnnotatedString {
                        append(
                            if (latestVersion != null) {
                                stringResource(
                                    Lang.settings_update_version_expired_message_with_latest,
                                    latestVersion,
                                )
                            } else {
                                stringResource(Lang.settings_update_version_expired_message)
                            },
                        )
                        pushLink(
                            LinkAnnotation.Url(
                                "https://myani.org",
                                styles = TextLinkStyles(style = SpanStyle(color = MaterialTheme.colorScheme.primary)),
                            ),
                        )
                        append("https://myani.org")
                    },
                    Modifier.padding(horizontal = 24.dp),
                    style = MaterialTheme.typography.titleMedium,
                )

                val settingsVm = viewModel<SettingsViewModel> { SettingsViewModel() }
                val asyncHandler = rememberAsyncHandler()
                val toaster = LocalToaster.current
                val clipboard = LocalClipboard.current

                Row(
                    Modifier.padding(horizontal = 24.dp).padding(top = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(Lang.settings_update_version_expired_import_settings_hint),
                        style = MaterialTheme.typography.titleMedium,
                    )

                    OutlinedButton(
                        {
                            asyncHandler.launch {
                                val data = settingsVm.cacheDirectoryGroupState.onGetBackupData()
                                clipboard.setClipEntryText(data)
                                toaster.toast(getString(Lang.settings_update_version_expired_copied_to_clipboard))
                            }
                        },
                    ) {
                        Text(stringResource(Lang.settings_update_version_expired_export_settings))
                    }
                }
            }
        }
    }
    UpdateNotifier(viewModel = updateVm)
}
