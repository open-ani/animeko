/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.download

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Deselect
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.PaneAdaptedValue
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.him188.ani.app.domain.media.cache.engine.MediaStats
import me.him188.ani.app.ui.adaptive.AniListDetailPaneScaffold
import me.him188.ani.app.ui.adaptive.AniTopAppBar
import me.him188.ani.app.ui.adaptive.AniTopAppBarDefaults
import me.him188.ani.app.ui.adaptive.PaneScope
import me.him188.ani.app.ui.download.components.DownloadFilterAndSortBar
import me.him188.ani.app.ui.download.components.DownloadItem
import me.him188.ani.app.ui.download.components.DownloadOverallStats
import me.him188.ani.app.ui.download.components.DownloadRow
import me.him188.ani.app.ui.download.components.DownloadSelectionFloatingToolbar
import me.him188.ani.app.ui.download.components.DownloadSelectionState
import me.him188.ani.app.ui.download.components.SubjectDownloadGroup
import me.him188.ani.app.ui.download.components.SubjectDownloadGroupCard
import me.him188.ani.app.ui.download.components.TestCacheGroupSates
import me.him188.ani.app.ui.download.components.createTestMediaStats
import me.him188.ani.app.ui.download.components.rememberDownloadFilterAndSortState
import me.him188.ani.app.ui.download.components.rememberDownloadSelectionState
import me.him188.ani.app.ui.download.subject.SubjectDownloadsDetailPane
import me.him188.ani.app.ui.download.subject.SubjectDownloadsHeader
import me.him188.ani.app.ui.download.subject.SubjectDownloadsSummaryRow
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.foundation.animation.AniAnimatedVisibility
import me.him188.ani.app.ui.foundation.layout.AniWindowInsets
import me.him188.ani.app.ui.foundation.layout.currentWindowAdaptiveInfo1
import me.him188.ani.app.ui.foundation.layout.paneHorizontalPadding
import me.him188.ani.app.ui.foundation.layout.plus
import me.him188.ani.app.ui.foundation.navigation.BackHandler
import me.him188.ani.app.ui.foundation.rememberAsyncHandler
import me.him188.ani.app.ui.foundation.rememberCurrentTopAppBarContainerColor
import me.him188.ani.app.ui.foundation.session.SelfAvatar
import me.him188.ani.app.ui.foundation.theme.AniThemeDefaults
import me.him188.ani.app.ui.foundation.theme.appChromeHazeSource
import me.him188.ani.app.ui.foundation.widgets.BackNavigationIconButton
import me.him188.ani.app.ui.foundation.widgets.LocalToaster
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.cache_episode_move_to_front
import me.him188.ani.app.ui.lang.cache_episode_pause_download
import me.him188.ani.app.ui.lang.cache_episode_resume_download
import me.him188.ani.app.ui.lang.cache_management_delete_cache_confirmation
import me.him188.ani.app.ui.lang.cache_management_delete_cache_title
import me.him188.ani.app.ui.lang.cache_management_enter_selection_mode
import me.him188.ani.app.ui.lang.cache_management_exit_selection
import me.him188.ani.app.ui.lang.cache_management_invalid_cache_info
import me.him188.ani.app.ui.lang.cache_management_more_info
import me.him188.ani.app.ui.lang.cache_management_play
import me.him188.ani.app.ui.lang.cache_management_select_all
import me.him188.ani.app.ui.lang.cache_management_select_item_for_details
import me.him188.ani.app.ui.lang.cache_management_selected_count
import me.him188.ani.app.ui.lang.cache_management_selection_downloading_count
import me.him188.ani.app.ui.lang.cache_management_selection_summary
import me.him188.ani.app.ui.lang.cache_management_streaming_not_supported
import me.him188.ani.app.ui.lang.cache_subject_cancel
import me.him188.ani.app.ui.lang.cache_subject_delete
import me.him188.ani.app.ui.lang.downloads_operation_failed
import me.him188.ani.app.ui.lang.main_screen_page_cache_management
import me.him188.ani.app.ui.user.SelfInfoUiState
import me.him188.ani.datasources.api.topic.FileSize.Companion.bytes
import me.him188.ani.utils.platform.annotations.TestOnly
import org.jetbrains.compose.resources.stringResource

/**
 * 全局缓存管理页面状态
 */
@Immutable
data class DownloadManagementUiState(
    val overallStats: MediaStats,
    val groups: List<SubjectDownloadGroup>,
    val isLoading: Boolean = false,
) {
    internal val entries = groups.flatMap { it.entries }

    companion object {
        val Placeholder = DownloadManagementUiState(
            MediaStats.Unspecified,
            emptyList(),
            isLoading = true,
        )
    }
}

/**
 * 全局缓存管理页面.
 *
 * 手机布局: 按条目分组的卡片列表, 点击卡片由 list-detail scaffold 全屏展示详情栏 (顶栏变为返回 + 条目名).
 * 宽屏布局 (≥840dp): 左栏为分组卡片, 右栏为选中条目的完整缓存内容 (含未缓存剧集).
 * 宽屏显示详情后缩小窗口会自然退化为手机的详情栏形态, 返回键可回到列表.
 *
 * 设计稿: [Figma](https://www.figma.com/design/LET1n9mmDa6npDTIlUuJjU/Animeko?node-id=1655-6587)
 */
@Composable
fun DownloadManagementScreen(
    vm: DownloadManagementViewModel,
    selfInfo: SelfInfoUiState?,
    onPlay: (DownloadItem) -> Unit,
    onClickLogin: () -> Unit,
    onNavigateCacheDetail: (cacheId: String) -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    windowInsets: WindowInsets = AniWindowInsets.forPageContent(),
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val failedOperations by vm.operationFailures.collectAsStateWithLifecycle()
    if (failedOperations > 0) {
        AlertDialog(
            onDismissRequest = vm::dismissOperationFailures,
            text = { Text(stringResource(Lang.downloads_operation_failed, failedOperations)) },
            confirmButton = { TextButton(onClick = vm::dismissOperationFailures) { Text(stringResource(Lang.cache_subject_cancel)) } },
        )
    }
    DownloadManagementScreen(
        state,
        selfInfo,
        onPlay,
        onResume = { vm.resumeDownload(it) },
        onPause = { vm.pauseDownload(it) },
        onDelete = { vm.deleteDownload(it) },
        onViewDetail = { onNavigateCacheDetail(it.id) },
        onClickLogin = onClickLogin,
        modifier = modifier,
        navigationIcon = navigationIcon,
        windowInsets = windowInsets,
        detailPaneContent = { group, selectionState ->
            // 详情栏展示的条目由 ViewModel 持有, 切换条目时上一条目的状态与选源会话随之关闭.
            LaunchedEffect(group?.subjectId) { vm.selectSubject(group?.subjectId, group?.subjectName) }
            val presenter by vm.subjectPresenter.collectAsStateWithLifecycle()
            if (group == null) {
                EmptyDetailPanePlaceholder(Modifier.fillMaxSize())
            } else {
                SubjectDownloadsDetailPane(
                    // 切换条目后实例要到下一帧才就绪, 期间显示加载态而不是旧条目或空占位.
                    presenter = presenter?.takeIf { it.subjectId == group.subjectId },
                    loadingTitle = group.subjectName,
                    selectionState = selectionState,
                    onPlay = onPlay,
                    onViewDetail = { onNavigateCacheDetail(it.id) },
                    modifier = Modifier.fillMaxSize(),
                    singlePane = isSinglePane,
                )
            }
        },
    )
}

@Composable
fun DownloadManagementScreen(
    state: DownloadManagementUiState,
    selfInfo: SelfInfoUiState?,
    onPlay: (DownloadItem) -> Unit,
    onResume: (DownloadItem) -> Unit,
    onPause: (DownloadItem) -> Unit,
    onViewDetail: (DownloadItem) -> Unit,
    onDelete: (DownloadItem) -> Unit,
    onClickLogin: () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    windowInsets: WindowInsets = AniWindowInsets.forPageContent(),
    detailPaneContent: (@Composable PaneScope.(group: SubjectDownloadGroup?, selectionState: DownloadSelectionState) -> Unit)? = null,
) {
    val appBarColors = AniThemeDefaults.topAppBarColors()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    val listState = rememberLazyListState()
    val cacheFilterState = rememberDownloadFilterAndSortState()
    val selectionState = rememberDownloadSelectionState()

    val navigator = rememberListDetailPaneScaffoldNavigator<String>()

    // 设计稿: 筛选先过滤剧集再重组分组.
    val filteredGroups = cacheFilterState.applyFilterAndSortGrouped(state.groups)
    val selectionEntries = remember(filteredGroups) { filteredGroups.flatMap { it.entries } }

    // region selection
    var pendingDeleteEntries by remember { mutableStateOf<List<DownloadItem>?>(null) }

    // 当前选中的 entries
    val selectedEntries = remember(selectionEntries, selectionState.selectedIds) {
        selectionEntries.filter { it.id in selectionState.selectedIds }
    }
    // 当前选中的 entries 数量
    val selectionCount = selectionState.selectedIds.size

    // 当缓存列表或筛选条件变化并且在编辑模式时, 需要确保 selectedIds 只能是当前可见的 entries,
    // 否则顶栏计数会包含被筛选隐藏 (无法反选) 的项, 而批量操作又不会作用于它们.
    // 列表尚未加载时 (为空) 跳过, 避免清空刚恢复的选择状态.
    LaunchedEffect(selectionEntries, selectionState.inSelection, state.isLoading) {
        if (selectionState.inSelection && !state.isLoading) {
            val validIds = selectionEntries.mapTo(hashSetOf()) { it.id }
            val remaining = selectionState.selectedIds.filter { id -> id in validIds }.toSet()
            if (remaining.isEmpty() && selectionState.selectedIds.isNotEmpty()) selectionState.clear()
            else selectionState.overrideSelected(remaining)
        }
    }

    // 单栏布局且正在显示详情栏 (手机点击卡片进入, 或宽屏显示详情后缩小窗口).
    // 此时顶栏切换为 "返回 + 条目名", 详情内容使用手机样式.
    val isSinglePaneDetailVisible = navigator.scaffoldValue.let { value ->
        value[ListDetailPaneScaffoldRole.List] != PaneAdaptedValue.Expanded &&
                value[ListDetailPaneScaffoldRole.Detail] == PaneAdaptedValue.Expanded
    }

    // 当前正在浏览的 cache group
    var currentViewingGroupKey by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(state.groups, state.isLoading) {
        if (state.isLoading) return@LaunchedEffect
        if (state.groups.isEmpty()) {
            currentViewingGroupKey = null
        } else if (state.groups.none { it.key == currentViewingGroupKey }) {
            currentViewingGroupKey = state.groups.first().key
        }
    }
    val currentViewingGroup = remember(state.groups, currentViewingGroupKey) {
        state.groups.firstOrNull { it.key == currentViewingGroupKey }
    }

    // 全选的作用范围: 单栏详情下仅为当前条目的缓存, 否则为全部可见缓存.
    val selectAllScopeEntries = if (isSinglePaneDetailVisible) {
        currentViewingGroup?.entries.orEmpty()
    } else {
        selectionEntries
    }
    // 是否已经全选
    val allSelected = remember(selectAllScopeEntries, selectionState.selectedIds) {
        selectAllScopeEntries.isNotEmpty() &&
                selectAllScopeEntries.all { it.id in selectionState.selectedIds }
    }

    // 确认删除的对话框
    pendingDeleteEntries?.let { entries ->
        DeleteActionDialog(
            onDismiss = { pendingDeleteEntries = null },
            confirmEnabled = state.groups.flatMap { it.entries }.none { current ->
                current.isBusy && entries.any { it.id == current.id }
            },
            onConfirm = {
                entries.forEach(onDelete)
                pendingDeleteEntries = null
            },
        )
    }
    // endregion

    val tasker = rememberAsyncHandler()

    Scaffold(
        modifier = modifier,
        topBar = {
            DownloadManagementTopBar(
                selectionMode = selectionState.inSelection,
                selectionCount = selectionCount,
                allSelected = allSelected,
                hasEntries = selectAllScopeEntries.isNotEmpty(),
                onEnterSelection = { selectionState.enterSelectionWith(emptySet()) },
                onExitSelection = { selectionState.clear() },
                onToggleSelectAll = {
                    val scopeIds = selectAllScopeEntries.map { it.id }
                    selectionState.enterSelectionWith(
                        if (allSelected) {
                            selectionState.selectedIds - scopeIds.toSet()
                        } else {
                            selectionState.selectedIds + scopeIds
                        },
                    )
                },
                selfInfo = selfInfo,
                onClickLogin = onClickLogin,
                navigationIcon = navigationIcon,
                appBarColors = appBarColors,
                windowInsets = AniWindowInsets.forTopAppBarWithoutDesktopTitle(),
                scrollBehavior = scrollBehavior,
                detailPaneTitle = if (isSinglePaneDetailVisible) currentViewingGroup?.subjectName else null,
                onNavigateBackFromDetail = { tasker.launch { navigator.navigateBack() } },
            )
        },
        bottomBar = {
            AniAnimatedVisibility(selectionState.inSelection) {
                DownloadSelectionFloatingToolbar(
                    resumeEnabled = selectedEntries.none { it.isBusy } && selectedEntries.any { !it.isFinished && it.isPaused },
                    pauseEnabled = selectedEntries.none { it.isBusy } && selectedEntries.any { !it.isFinished && !it.isPaused && !it.isFailed },
                    deleteEnabled = selectedEntries.isNotEmpty() && selectedEntries.none { it.isBusy },
                    onResumeSelected = {
                        selectedEntries.forEach(onResume)
                    },
                    onPauseSelected = {
                        selectedEntries.forEach(onPause)
                    },
                    onDeleteSelected = { pendingDeleteEntries = selectedEntries.toList() },
                    windowInsets = windowInsets.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
                )
            }
        },
        containerColor = AniThemeDefaults.pageContentBackgroundColor,
        contentWindowInsets = windowInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
    ) { paddingValues ->
        val layoutDirection = LocalLayoutDirection.current
        // bottom padding 作为列表的 contentPadding, 让内容可以滚动到毛玻璃导航栏下方.
        val listBottomPadding = PaddingValues(bottom = paddingValues.calculateBottomPadding())
        val windowSizeClass = currentWindowAdaptiveInfo1().windowSizeClass
        val paneExtraPadding = windowSizeClass.paneHorizontalPadding
        AniListDetailPaneScaffold(
            // 毛玻璃 app chrome 的模糊来源.
            modifier = Modifier
                .appChromeHazeSource(backgroundColor = AniThemeDefaults.pageContentBackgroundColor)
                .padding(
                    start = paddingValues.calculateStartPadding(layoutDirection),
                    top = paddingValues.calculateTopPadding(),
                    end = paddingValues.calculateEndPadding(layoutDirection),
                )
                // 设计稿: 超大屏时整体限宽.
                .fillMaxWidth()
                .wrapContentWidth()
                .widthIn(max = 1200.dp),
            navigator = navigator,
            listPaneTopAppBar = null,
            listPaneContent = {
                DownloadGroupCardsList(
                    state = state,
                    filteredGroups = filteredGroups,
                    selectionEntries = selectionEntries,
                    selectedEntries = selectedEntries,
                    selectionState = selectionState,
                    cacheFilterState = cacheFilterState,
                    appBarColors = appBarColors,
                    scrollBehavior = scrollBehavior,
                    listState = listState,
                    listBottomPadding = listBottomPadding,
                    paneExtraPadding = paneExtraPadding,
                    highlightSelectedGroupKey = if (isSinglePane) null else currentViewingGroupKey,
                    onClickGroup = { group ->
                        // 单栏 (手机) 下 scaffold 会以前进导航方式全屏展示详情栏, 并支持返回.
                        currentViewingGroupKey = group.key
                        tasker.launch {
                            navigator.navigateTo(ListDetailPaneScaffoldRole.Detail)
                        }
                    },
                    onToggleGroupSelection = { group ->
                        selectionState.toggleSelection(*group.entries.map { it.id }.toTypedArray())
                    },
                    onEnterGroupSelection = { group ->
                        selectionState.enterSelectionWith(selectionState.selectedIds + group.entries.map { it.id })
                    },
                )
            },
            detailPane = {
                Column(
                    Modifier
                        .paneContentPadding(extraStart = (-16).dp, extraEnd = (-16).dp)
                        .paneWindowInsetsPadding()
                        .padding(listBottomPadding)
                        // 单栏时详情栏全屏展示, 滚动需要驱动共享的顶栏.
                        .then(
                            if (isSinglePane) Modifier.nestedScroll(scrollBehavior.nestedScrollConnection) else Modifier,
                        )
                        .fillMaxSize(),
                ) {
                    if (detailPaneContent != null) {
                        detailPaneContent(currentViewingGroup, selectionState)
                    } else {
                        DefaultDownloadGroupDetailPane(
                            group = currentViewingGroup,
                            selectionState = selectionState,
                            onPlay = onPlay,
                            onResume = onResume,
                            onPause = onPause,
                            onDelete = onDelete,
                            onViewDetail = onViewDetail,
                            modifier = Modifier.fillMaxSize(),
                            singlePane = isSinglePane,
                        )
                    }
                }
            },
            // 底部间距由 listBottomPadding 应用, 此处仅应用水平间距.
            contentWindowInsets = windowInsets.only(WindowInsetsSides.Horizontal),
            useSharedTransition = false,
            listPanePreferredWidth = preferredListPaneWidth(),
            // 默认的 min 为 412.dp (≥1200dp 时), 会顶掉 400.dp 的 preferred 宽度.
            minListPaneWidth = preferredListPaneWidth(),
        )

        // 选择模式下导航返回应该退出选择模式.
        // 注意: 必须在 AniListDetailPaneScaffold 之后注册, 才能优先于 scaffold 的返回 (详情->列表) 处理.
        BackHandler(selectionState.inSelection) { selectionState.clear() }
    }
}

/**
 * 设计稿: 超大屏 (1600dp+) 时左栏固定 400dp.
 */
@Composable
private fun preferredListPaneWidth(): Dp {
    val windowSizeClass = currentWindowAdaptiveInfo1().windowSizeClass
    return when {
        windowSizeClass.isWidthAtLeastBreakpoint(1600) -> 400.dp
        windowSizeClass.isWidthAtLeastBreakpoint(1200) -> 412.dp // Large, M3 spec
        windowSizeClass.isWidthAtLeastBreakpoint(840) -> 360.dp // Expanded, M3 spec
        else -> (((windowSizeClass.minWidthDp - 24 * 3).toFloat() / 2).dp).coerceAtLeast(360.dp) // M3 spec
    }
}

/**
 * 列表栏: 总体统计 + 筛选栏 + 按条目分组的卡片.
 */
@Composable
private fun PaneScope.DownloadGroupCardsList(
    state: DownloadManagementUiState,
    filteredGroups: List<SubjectDownloadGroup>,
    selectionEntries: List<DownloadItem>,
    selectedEntries: List<DownloadItem>,
    selectionState: DownloadSelectionState,
    cacheFilterState: me.him188.ani.app.ui.download.components.DownloadFilterAndSortState,
    appBarColors: TopAppBarColors,
    scrollBehavior: TopAppBarScrollBehavior,
    listState: LazyListState,
    listBottomPadding: PaddingValues,
    paneExtraPadding: Dp,
    highlightSelectedGroupKey: String?,
    onClickGroup: (SubjectDownloadGroup) -> Unit,
    onToggleGroupSelection: (SubjectDownloadGroup) -> Unit,
    onEnterGroupSelection: (SubjectDownloadGroup) -> Unit,
    modifier: Modifier = Modifier,
) {
    val topAppBarContainerColor by rememberCurrentTopAppBarContainerColor(appBarColors, scrollBehavior)
    LazyColumn(
        modifier = modifier
            .paneWindowInsetsPadding()
            .nestedScroll(scrollBehavior.nestedScrollConnection)
            .fillMaxWidth(),
        state = listState,
        contentPadding = listBottomPadding + PaddingValues(bottom = paneExtraPadding),
    ) {
        item("overall_stats") {
            Surface(
                color = appBarColors.containerColor,
                contentColor = contentColorFor(appBarColors.containerColor),
            ) {
                if (selectionState.inSelection) {
                    DownloadSelectionSummary(
                        selectedEntries,
                        Modifier
                            .paneContentPadding()
                            .fillMaxWidth(),
                    )
                } else {
                    DownloadOverallStats(
                        { state.overallStats },
                        Modifier
                            .paneContentPadding()
                            .fillMaxWidth(),
                    )
                }
            }
        }
        stickyHeader("filter_row") {
            DownloadFilterAndSortBar(
                state = cacheFilterState,
                modifier = Modifier.paneContentPadding().fillMaxWidth().padding(vertical = 8.dp),
                containerColor = topAppBarContainerColor,
                mediaCacheEngineOptions = remember(state.entries) {
                    state.entries.mapNotNull { it.engineKey }.distinct()
                },
            )
        }
        items(filteredGroups, key = { it.key }) { group ->
            SubjectDownloadGroupCard(
                group = group,
                selected = group.key == highlightSelectedGroupKey,
                selectionMode = selectionState.inSelection,
                allEntriesSelected = group.entries.all { it.id in selectionState.selectedIds },
                onToggleGroupSelection = { onToggleGroupSelection(group) },
                onLongClick = { onEnterGroupSelection(group) },
                onClick = {
                    if (selectionState.inSelection) {
                        onToggleGroupSelection(group)
                    } else {
                        onClickGroup(group)
                    }
                },
                // 设计稿: 手机上卡片通栏 (内部自带 16dp padding); 宽屏列表栏卡片距 pane 边 8dp.
                modifier = if (isSinglePane) {
                    Modifier.fillMaxWidth()
                } else {
                    Modifier.padding(horizontal = 8.dp).fillMaxWidth()
                },
                showChevron = isSinglePane,
                shape = if (isSinglePane) RectangleShape else MaterialTheme.shapes.large,
            )
        }
    }
}

/**
 * 无状态版本的详情栏内容, 供测试与预览使用: 仅展示已缓存的剧集, 不包含追加缓存.
 */
@Composable
private fun DefaultDownloadGroupDetailPane(
    group: SubjectDownloadGroup?,
    selectionState: DownloadSelectionState,
    onPlay: (DownloadItem) -> Unit,
    onResume: (DownloadItem) -> Unit,
    onPause: (DownloadItem) -> Unit,
    onDelete: (DownloadItem) -> Unit,
    onViewDetail: (DownloadItem) -> Unit,
    modifier: Modifier = Modifier,
    // 单栏 (手机) 时: 头部为汇总行 (条目名显示在顶栏), 行通栏无圆角无间距.
    singlePane: Boolean = false,
) {
    if (group == null) {
        EmptyDetailPanePlaceholder(modifier)
        return
    }
    val onPauseAll = {
        group.entries.forEach(onPause)
    }
    val onResumeAll = {
        group.entries.forEach(onResume)
    }
    val rowShape = if (singlePane) RectangleShape else MaterialTheme.shapes.medium
    LazyColumn(
        modifier,
        // 设计稿: 宽屏详情栏头部距卡片顶部 16dp, 行间距 8dp; 手机上行连续排列.
        contentPadding = if (singlePane) PaddingValues(0.dp) else PaddingValues(top = 16.dp),
        verticalArrangement = if (singlePane) Arrangement.Top else Arrangement.spacedBy(8.dp),
    ) {
        item("detail_header") {
            if (singlePane) {
                SubjectDownloadsSummaryRow(
                    downloads = group.entries,
                    totalEpisodeCount = group.totalEpisodeCount,
                    inSelection = selectionState.inSelection,
                    selectedEntries = group.entries.filter { it.id in selectionState.selectedIds },
                    onPauseAll = onPauseAll,
                    onResumeAll = onResumeAll,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                SubjectDownloadsHeader(
                    title = group.subjectName,
                    downloads = group.entries,
                    totalEpisodeCount = group.totalEpisodeCount,
                    onPauseAll = onPauseAll,
                    onResumeAll = onResumeAll,
                )
            }
        }
        items(group.entries, key = { it.id }) { entry ->
            DownloadRow(
                episode = entry,
                mediaSourceInfoProvider = null,
                selectionMode = selectionState.inSelection,
                selected = entry.id in selectionState.selectedIds,
                onToggleSelected = { selectionState.toggleSelection(entry.id) },
                onEnterSelection = {
                    selectionState.enterSelectionWith(selectionState.selectedIds + entry.id)
                },
                onPlay = { onPlay(entry) },
                onResume = { onResume(entry) },
                onPause = { onPause(entry) },
                onDelete = { onDelete(entry) },
                onViewDetail = { onViewDetail(entry) },
                shape = rowShape,
            )
        }
    }
}

@Composable
private fun EmptyDetailPanePlaceholder(modifier: Modifier = Modifier) {
    Box(
        modifier.padding(vertical = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(Lang.cache_management_select_item_for_details))
    }
}

@Composable
private fun DownloadManagementTopBar(
    selectionMode: Boolean,
    selectionCount: Int,
    allSelected: Boolean,
    hasEntries: Boolean,
    onEnterSelection: () -> Unit,
    onExitSelection: () -> Unit,
    onToggleSelectAll: () -> Unit,
    selfInfo: SelfInfoUiState?,
    onClickLogin: () -> Unit,
    navigationIcon: @Composable () -> Unit,
    appBarColors: TopAppBarColors,
    windowInsets: WindowInsets,
    scrollBehavior: TopAppBarScrollBehavior?,
    // 单栏布局显示详情栏时, 顶栏变为 "返回 + 条目名" (与条目缓存页一致); 多选模式优先.
    detailPaneTitle: String? = null,
    onNavigateBackFromDetail: () -> Unit = {},
) {
    if (!selectionMode && detailPaneTitle != null) {
        AniTopAppBar(
            title = { AniTopAppBarDefaults.Title(detailPaneTitle) },
            navigationIcon = { BackNavigationIconButton(onNavigateBackFromDetail) },
            avatar = { },
            colors = appBarColors,
            windowInsets = windowInsets,
            scrollBehavior = scrollBehavior,
        )
        return
    }
    if (selectionMode) {
        val selectedCountText = stringResource(Lang.cache_management_selected_count, selectionCount)
        val exitSelectionText = stringResource(Lang.cache_management_exit_selection)
        val selectAllText = stringResource(Lang.cache_management_select_all)
        AniTopAppBar(
            title = { AniTopAppBarDefaults.Title(selectedCountText) },
            navigationIcon = {
                IconButton(onClick = onExitSelection) { Icon(Icons.Rounded.Close, exitSelectionText) }
            },
            actions = {
                IconButton(
                    onClick = onToggleSelectAll,
                    enabled = hasEntries,
                ) {
                    Icon(
                        if (allSelected) Icons.Default.Deselect else Icons.Default.SelectAll,
                        selectAllText,
                    )
                }
            },
            avatar = { },
            colors = appBarColors,
            windowInsets = windowInsets,
            scrollBehavior = scrollBehavior,
        )
    } else {
        AniTopAppBar(
            title = { AniTopAppBarDefaults.Title(stringResource(Lang.main_screen_page_cache_management)) },
            navigationIcon = navigationIcon,
            actions = {
                val enterSelectionModeText = stringResource(Lang.cache_management_enter_selection_mode)
                IconButton(
                    onClick = onEnterSelection,
                    enabled = hasEntries,
                ) {
                    Icon(Icons.Default.Checklist, enterSelectionModeText)
                }
            },
            avatar = selfInfo?.let {
                { recommendedSize ->
                    SelfAvatar(
                        state = it,
                        onClick = onClickLogin,
                        size = recommendedSize,
                    )
                }
            } ?: { },
            colors = appBarColors,
            windowInsets = windowInsets,
            scrollBehavior = scrollBehavior,
        )
    }
}

/**
 * 多选模式下代替总体统计的选择摘要: "已选 n 项 · 共 x GB · 含 n 个下载中".
 */
@Composable
private fun DownloadSelectionSummary(
    selectedEntries: List<DownloadItem>,
    modifier: Modifier = Modifier,
) {
    val totalSize = remember(selectedEntries) {
        selectedEntries.fold(0L) { acc, entry -> acc + entry.totalSize.inBytes }.bytes
    }
    val downloadingCount = remember(selectedEntries) {
        selectedEntries.count { !it.isFinished && !it.isPaused && !it.isFailed }
    }
    val summaryText = stringResource(Lang.cache_management_selection_summary, selectedEntries.size, "$totalSize")
    val downloadingText = stringResource(Lang.cache_management_selection_downloading_count, downloadingCount)
    Text(
        if (downloadingCount > 0) "$summaryText · $downloadingText" else summaryText,
        modifier.padding(vertical = 12.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

object DownloadManagementTestTags {
    const val DELETE_CONFIRM_BUTTON = "cache_management_delete_confirm_button"
}

@Composable
internal fun DeleteActionDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    confirmEnabled: Boolean = true,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
        title = { Text(stringResource(Lang.cache_management_delete_cache_title)) },
        text = { Text(stringResource(Lang.cache_management_delete_cache_confirmation)) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = confirmEnabled,
                modifier = Modifier.testTag(DownloadManagementTestTags.DELETE_CONFIRM_BUTTON),
            ) { Text(stringResource(Lang.cache_subject_delete), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = {
            TextButton(onDismiss) { Text(stringResource(Lang.cache_subject_cancel)) }
        },
    )
}

@Composable
internal fun DownloadActionDropdown(
    show: Boolean,
    onDismiss: () -> Unit,
    episode: DownloadItem,
    onPlay: () -> Unit,
    onResume: () -> Unit,
    onPause: () -> Unit,
    onDelete: () -> Unit,
    onViewDetail: (() -> Unit)? = null,
    onMoveToFront: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset.Zero,
) {
    val toaster = LocalToaster.current
    val resumeDownloadText = stringResource(Lang.cache_episode_resume_download)
    val pauseDownloadText = stringResource(Lang.cache_episode_pause_download)
    val playText = stringResource(Lang.cache_management_play)
    val invalidCacheInfoText = stringResource(Lang.cache_management_invalid_cache_info)
    val streamingNotSupportedText = stringResource(Lang.cache_management_streaming_not_supported)
    val moreInfoText = stringResource(Lang.cache_management_more_info)
    val moveToFrontText = stringResource(Lang.cache_episode_move_to_front)
    DropdownMenu(
        expanded = show,
        onDismissRequest = onDismiss,
        modifier = modifier,
        offset = offset,
    ) {
        if (!episode.isFinished) {
            if (episode.isPaused) {
                DropdownMenuItem(
                    text = { Text(resumeDownloadText) },
                    enabled = !episode.isBusy,
                    leadingIcon = { Icon(Icons.Rounded.Restore, null) },
                    onClick = {
                        onResume()
                        onDismiss()
                    },
                )
            } else if (!episode.isFailed) {
                DropdownMenuItem(
                    text = { Text(pauseDownloadText) },
                    enabled = !episode.isBusy,
                    leadingIcon = { Icon(Icons.Rounded.Pause, null) },
                    onClick = {
                        onPause()
                        onDismiss()
                    },
                )
            }
        }
        if (onMoveToFront != null && !episode.isFinished && !episode.isFailed) {
            DropdownMenuItem(
                text = { Text(moveToFrontText) },
                leadingIcon = { Icon(Icons.Rounded.VerticalAlignTop, null) },
                onClick = {
                    onMoveToFront()
                    onDismiss()
                },
            )
        }
        if (!episode.isFailed) {
            DropdownMenuItem(
                text = { Text(playText) },
                leadingIcon = { Icon(Icons.Rounded.PlayArrow, null) },
                onClick = {
                    when (episode.playability) {
                        DownloadItem.Playability.PLAYABLE -> {
                            onPlay()
                            onDismiss()
                        }

                        DownloadItem.Playability.INVALID_SUBJECT_EPISODE_ID -> {
                            toaster.toast(invalidCacheInfoText)
                        }

                        DownloadItem.Playability.STREAMING_NOT_SUPPORTED -> {
                            toaster.toast(streamingNotSupportedText)
                        }
                    }
                },
            )
        }
        onViewDetail?.let {
            DropdownMenuItem(
                text = { Text(moreInfoText) },
                leadingIcon = { Icon(Icons.Rounded.Info, null) },
                onClick = {
                    it()
                    onDismiss()
                },
            )
        }

        DropdownMenuItem(
            text = { Text(stringResource(Lang.cache_subject_delete), color = MaterialTheme.colorScheme.error) },
            enabled = !episode.isBusy,
            leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
            onClick = {
                onDelete()
                onDismiss()
            },
        )
    }
}

@OptIn(TestOnly::class)
@Preview
@Composable
private fun PreviewDownloadManagementScreen() {
    ProvideCompositionLocalsForPreview {
        DownloadManagementScreen(
            state = remember {
                DownloadManagementUiState(
                    createTestMediaStats(),
                    TestCacheGroupSates,
                )
            },
            selfInfo = null,
            onPlay = { },
            onResume = {},
            onPause = {},
            onDelete = {},
            onClickLogin = { },
            onViewDetail = { },
            navigationIcon = { BackNavigationIconButton({ }) },
        )
    }
}
