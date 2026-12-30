/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

@file:OptIn(TestOnly::class)

package me.him188.ani.app.ui.exploration.search

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridLayoutInfo
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.PaneAdaptedValue
import androidx.compose.material3.adaptive.layout.ThreePaneScaffoldValue
import androidx.compose.material3.adaptive.navigation.ThreePaneScaffoldNavigator
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.paging.LoadStates
import androidx.paging.PagingData
import androidx.paging.compose.collectAsLazyPagingItemsWithLifecycle
import androidx.paging.compose.itemContentType
import androidx.paging.compose.itemKey
import androidx.window.core.layout.WindowSizeClass
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import me.him188.ani.app.data.repository.RepositoryNetworkException
import me.him188.ani.app.domain.search.SearchSort
import me.him188.ani.app.ui.adaptive.AdaptiveSearchBar
import me.him188.ani.app.ui.adaptive.AniListDetailPaneScaffold
import me.him188.ani.app.ui.adaptive.AniTopAppBar
import me.him188.ani.app.ui.adaptive.PaneScope
import me.him188.ani.app.ui.foundation.LocalPlatform
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.foundation.interaction.onEnterKeyEvent
import me.him188.ani.app.ui.foundation.layout.AniWindowInsets
import me.him188.ani.app.ui.foundation.layout.currentWindowAdaptiveInfo1
import me.him188.ani.app.ui.foundation.layout.paneVerticalPadding
import me.him188.ani.app.ui.foundation.layout.plus
import me.him188.ani.app.ui.foundation.navigation.BackHandler
import me.him188.ani.app.ui.foundation.preview.PreviewSizeClasses
import me.him188.ani.app.ui.foundation.widgets.BackNavigationIconButton
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.exploration_search
import me.him188.ani.app.ui.lang.exploration_search_back_to_top
import me.him188.ani.app.ui.lang.exploration_search_placeholder
import me.him188.ani.app.ui.search.TestSearchState
import me.him188.ani.app.ui.search.collectItemsWithLifecycle
import me.him188.ani.utils.platform.annotations.TestOnly
import me.him188.ani.utils.platform.isDesktop
import org.jetbrains.compose.resources.stringResource

@Composable
fun SearchPage(
    state: SearchPageState,
    onIntent: (SearchPageIntent) -> Unit,
    suggestionsPager: (String) -> Flow<PagingData<String>>,
    detailContent: @Composable PaneScope.(subjectId: Int) -> Unit,
    modifier: Modifier = Modifier,
    navigator: ThreePaneScaffoldNavigator<*> = rememberListDetailPaneScaffoldNavigator(),
    gridState: LazyGridState = rememberLazyGridState(),
    contentWindowInsets: WindowInsets = AniWindowInsets.forPageContent(),
    navigationIcon: @Composable () -> Unit = {},
) {
    val searchText = stringResource(Lang.exploration_search)
    val backToTopText = stringResource(Lang.exploration_search_back_to_top)
    val coroutineScope = rememberCoroutineScope()
    val items = state.searchState.collectItemsWithLifecycle()
    val focusManager = LocalFocusManager.current
    var isSearchBarExpanded by rememberSaveable { mutableStateOf(false) }
    var layoutKind by rememberSaveable { mutableStateOf(SearchResultLayoutKind.COVER) }
    var editingQuery by rememberSaveable(state.query.keywords) { mutableStateOf(state.query.keywords) }

    LaunchedEffect(state.hasSelectedItem) {
        if (state.hasSelectedItem) {
            isSearchBarExpanded = false
            focusManager.clearFocus(force = true)
        }
    }

    BackHandler(navigator.canNavigateBack()) {
        coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            navigator.navigateBack()
        }
    }

    SearchPageListDetailScaffold(
        navigator = navigator,
        hasSelectedItem = state.hasSelectedItem,
        searchBar = {
            SearchPageSearchBar(
                state = state,
                onIntent = onIntent,
                suggestionsPager = suggestionsPager,
                editingQuery = editingQuery,
                onEditingQueryChange = { editingQuery = it },
                expanded = isSearchBarExpanded,
                onExpandedChange = { isSearchBarExpanded = it },
                modifier = Modifier.padding(bottom = 16.dp),
                windowInsets = contentWindowInsets.only(WindowInsetsSides.Horizontal),
            )
        },
        searchResultColumn = {
            BoxWithConstraints {
                SearchResultColumn(
                    items = items,
                    layoutKind = layoutKind,
                    summary = {
                        if (state.hasActiveSearch) {
                            SearchSummary(
                                layoutKind = layoutKind,
                                currentSort = state.query.sort,
                                onLayoutKindChange = {
                                    layoutKind = it
                                },
                                onSortChange = {
                                    onIntent(SearchPageIntent.ChangeSort(it))
                                },
                            )
                        }
                    },
                    selectedItemIndex = { state.selectedItemIndex },
                    onSelect = { index ->
                        val item = items[index] ?: return@SearchResultColumn
                        if (listDetailLayoutParameters.preferSinglePane) {
                            isSearchBarExpanded = false
                            onIntent(
                                SearchPageIntent.OpenSubjectDetails(
                                    index = index,
                                    item = item,
                                ),
                            )
                            return@SearchResultColumn
                        }

                        val didSwitchLayout =
                            navigator.currentDestination?.pane == ListDetailPaneScaffoldRole.List &&
                                    layoutKind != SearchResultLayoutKind.PREVIEW

                        if (didSwitchLayout) {
                            layoutKind = SearchResultLayoutKind.PREVIEW
                        }
                        isSearchBarExpanded = false

                        // 没有选中项时只显示列表栏 (见 SearchPageListDetailScaffold), 这次选择会打开详情栏.
                        // 打开详情栏或切换布局都会改变网格的列数.
                        val shouldScroll = !state.hasSelectedItem || didSwitchLayout
                        val itemKey = searchResultKey(index, item.subjectId)
                        // 网格里结果前面还有 headers 和 summary, 所以滚动要用结果在网格里的位置. 被点击的结果正显示在网格里.
                        val gridItemIndex = gridState.layoutInfo.visibleItemsInfo
                            .firstOrNull { it.key == itemKey }?.index
                            ?: index

                        onIntent(
                            SearchPageIntent.SelectResult(
                                index = index,
                                item = item,
                            ),
                        )

                        if (shouldScroll) {
                            // 进入分栏时列表窗格的宽度还在动画中, 网格会以不同的列数测量.
                            // 此时滚动会让 LazyGrid 预取时用到不一致的列数而越界 (#3779), 所以只请求位置, 在下一次测量时生效.
                            // requestScrollToItem 还会停止正在进行的滚动: 桌面端按下结果时它会获得焦点,
                            // Compose 随即用动画把它滚动到可见, 这个滚动若持续到列表窗格的动画中也会越界 (#3846).
                            // 请求的是当前的位置, 列表不动, 筛选栏和 summary 留在原处. 选中的结果看不全时, 等布局稳定后再定位.
                            gridState.requestScrollToItem(
                                gridState.firstVisibleItemIndex,
                                gridState.firstVisibleItemScrollOffset,
                            )
                            coroutineScope.launch {
                                gridState.scrollToSelectedResultWhenLayoutSettles(itemKey, gridItemIndex)
                            }
                        }
                        coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
                            navigator.navigateTo(ListDetailPaneScaffoldRole.Detail)
                        }
                    },
                    onPlay = {
                        onIntent(SearchPageIntent.Play(it))
                    },
                    headers = {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            SearchFilterChipsRow(
                                state = state.searchFilterState,
                                leadingContent = {
                                    YearFilterChip(
                                        years = state.seasons.map { it.year }.distinct(),
                                        selectedYear = state.query.year,
                                        onSelect = { year ->
                                            onIntent(SearchPageIntent.ChangeYear(year))
                                        },
                                    )
                                    SeasonFilterChip(
                                        selectedSeason = state.query.season,
                                        onSelect = { season ->
                                            onIntent(SearchPageIntent.ChangeSeason(season))
                                        },
                                        // 季度从属于年份: 未选年份时禁用.
                                        enabled = state.query.year != null,
                                    )
                                },
                                onClickItemText = { chip, value ->
                                    val updatedQuery = state.toggleTagSelection(
                                        tag = chip,
                                        value = value,
                                        unselectOthersOfSameKind = true,
                                    ).query
                                    onIntent(
                                        SearchPageIntent.UpdateQuery(
                                            updatedQuery,
                                        ),
                                    )
                                },
                                onCheckedChange = { chip, value ->
                                    val updatedQuery = state.toggleTagSelection(
                                        tag = chip,
                                        value = value,
                                        unselectOthersOfSameKind = false,
                                    ).query
                                    onIntent(
                                        SearchPageIntent.UpdateQuery(
                                            updatedQuery,
                                        ),
                                    )
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    },
                    highlightSelected = !isSinglePane,
                    state = gridState,
                    layoutParams = SearchResultColumnLayoutParams.layoutParameters(
                        kind = layoutKind,
                        windowAdaptiveInfo = WindowAdaptiveInfo(
                            WindowSizeClass(maxWidth.value, maxHeight.value),
                            currentWindowAdaptiveInfo1().windowPosture,
                        ),
                    ),
                    contentPadding = PaddingValues(
                        bottom = currentWindowAdaptiveInfo1().windowSizeClass.paneVerticalPadding,
                    ).plus(
                        WindowInsets.navigationBars.only(WindowInsetsSides.Bottom).asPaddingValues(),
                    ),
                )
            }
        },
        detailContent = {
            items.itemSnapshotList.getOrNull(state.selectedItemIndex)?.let {
                detailContent(it.subjectId)
            }
        },
        navigateToTopButton = {
            AnimatedVisibility(gridState.canScrollBackward) {
                SmallFloatingActionButton(
                    onClick = {
                        coroutineScope.launch {
                            gridState.animateScrollToItem(0)
                        }
                    },
                ) {
                    Icon(Icons.Rounded.KeyboardArrowUp, backToTopText)
                }
            }
        },
        modifier = modifier,
        navigationIcon = {
            if (
                navigator.currentDestination?.pane == ListDetailPaneScaffoldRole.Detail &&
                state.hasSelectedItem
            ) {
                BackNavigationIconButton(
                    onNavigateBack = {
                        onIntent(SearchPageIntent.ClearSelection)
                    },
                )
            } else {
                navigationIcon()
            }
        },
        contentWindowInsets = contentWindowInsets,
    )
}

/**
 * 选择结果后列表的布局稳定时, 若选中的结果 (key 为 [itemKey], 在网格里的位置为 [gridItemIndex]) 没有完整显示,
 * 用最少的滚动让它完整显示. 它可能本来就被截断, 也可能在网格变成一列后被挤到下面.
 *
 * 列表栏的宽度这时还在动画中, 所以只用 [LazyGridState.requestScrollToItem] (#3779).
 */
private suspend fun LazyGridState.scrollToSelectedResultWhenLayoutSettles(itemKey: Any, gridItemIndex: Int) {
    // layoutInfo 来自 lookahead, 选择后一两帧就是列表栏动画结束时的布局. 等它连续两帧不变.
    var layoutInfo: LazyGridLayoutInfo
    var selected: LazyGridItemInfo?
    var lastLayout: Any? = null
    var stableFrames = 0
    do {
        withFrameNanos { }
        layoutInfo = this.layoutInfo
        selected = layoutInfo.visibleItemsInfo.firstOrNull { it.key == itemKey }
        val layout = Triple(layoutInfo.viewportSize, selected?.offset, selected?.size)
        stableFrames = if (layout == lastLayout) stableFrames + 1 else 0
        lastLayout = layout
    } while (stableFrames < 2)

    when {
        selected == null -> requestScrollToItem(gridItemIndex)
        selected.offset.y < layoutInfo.viewportStartOffset -> requestScrollToItem(selected.index)
        selected.offset.y + selected.size.height > layoutInfo.viewportEndOffset -> requestScrollToItem(
            firstVisibleItemIndex,
            firstVisibleItemScrollOffset + selected.offset.y + selected.size.height - layoutInfo.viewportEndOffset,
        )
    }
}

@Composable
private fun SearchPageSearchBar(
    state: SearchPageState,
    onIntent: (SearchPageIntent) -> Unit,
    suggestionsPager: (String) -> Flow<PagingData<String>>,
    editingQuery: String,
    onEditingQueryChange: (String) -> Unit,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    inputFieldModifier: Modifier = Modifier,
    windowInsets: WindowInsets = AniWindowInsets.forSearchBar(),
    placeholder: @Composable (() -> Unit)? = { Text(stringResource(Lang.exploration_search_placeholder)) },
) {
    BackHandler(expanded) {
        onExpandedChange(false)
    }

    AdaptiveSearchBar(
        inputField = {
            SearchBarDefaults.InputField(
                query = editingQuery,
                onQueryChange = {
                    onEditingQueryChange(it.trim('\n'))
                },
                onSearch = {
                    onExpandedChange(false)
                    onIntent(
                        SearchPageIntent.UpdateQuery(
                            state.query.copy(keywords = editingQuery),
                            submit = true,
                        ),
                    )
                },
                expanded = expanded,
                onExpandedChange = onExpandedChange,
                modifier = inputFieldModifier
                    .fillMaxWidth()
                    .onFocusChanged { focusState ->
                        if (!focusState.isFocused && expanded) {
                            onExpandedChange(false)
                        }
                    }
                    .onEnterKeyEvent {
                        if (it.type == KeyEventType.KeyDown) {
                            onExpandedChange(false)
                            onIntent(
                                SearchPageIntent.UpdateQuery(
                                    state.query.copy(keywords = editingQuery),
                                    submit = true,
                                ),
                            )
                        }
                        true
                    },
                placeholder = placeholder,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = if (editingQuery.isNotEmpty() || expanded) {
                    {
                        IconButton(
                            onClick = {
                                onExpandedChange(false)
                                onEditingQueryChange("")
                                onIntent(
                                    SearchPageIntent.UpdateQuery(
                                        state.query.copy(keywords = ""),
                                    ),
                                )
                            },
                        ) {
                            Icon(Icons.Default.Close, contentDescription = null)
                        }
                    }
                } else {
                    null
                },
            )
        },
        expanded = expanded,
        onExpandedChange = onExpandedChange,
        modifier = modifier,
        windowInsets = windowInsets,
    ) {
        val previewType = if (editingQuery.isEmpty()) {
            SuggestionSearchPreviewType.HISTORY
        } else {
            SuggestionSearchPreviewType.SUGGESTIONS
        }
        val values = remember(previewType, editingQuery, suggestionsPager, state.searchHistoryPager) {
            when (previewType) {
                SuggestionSearchPreviewType.HISTORY -> state.searchHistoryPager
                SuggestionSearchPreviewType.SUGGESTIONS -> flow {
                    delay(800)
                    emitAll(suggestionsPager(editingQuery))
                }
            }
        }.collectAsLazyPagingItemsWithLifecycle()
        val lazyListState = rememberLazyListState()

        LaunchedEffect(previewType, values.itemCount) {
            if (previewType == SuggestionSearchPreviewType.SUGGESTIONS &&
                values.itemCount > 0 &&
                lazyListState.firstVisibleItemIndex > 0
            ) {
                lazyListState.scrollToItem(0)
            }
        }

        LazyColumn(
            state = lazyListState,
            modifier = Modifier.testTag("search-suggestions"),
        ) {
            items(
                count = values.itemCount,
                key = values.itemKey { "search-suggestion-$it" },
                contentType = values.itemContentType { 1 },
            ) { index ->
                val text = values[index] ?: return@items
                ListItem(
                    leadingContent = if (previewType == SuggestionSearchPreviewType.HISTORY) {
                        { Icon(Icons.Default.History, contentDescription = null) }
                    } else {
                        null
                    },
                    headlineContent = { Text(text) },
                    modifier = Modifier.clickable {
                        onEditingQueryChange(text)
                        onExpandedChange(false)
                        onIntent(
                            SearchPageIntent.UpdateQuery(
                                state.query.copy(keywords = text),
                                submit = true,
                            ),
                        )
                    },
                    colors = ListItemDefaults.colors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ),
                    trailingContent = if (previewType == SuggestionSearchPreviewType.HISTORY) {
                        {
                            IconButton(
                                onClick = {
                                    onIntent(SearchPageIntent.RemoveHistory(text))
                                },
                                enabled = state.removingHistory != text,
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "删除 $text")
                            }
                        }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

/**
 * @param searchBar contentPadding: 页面的左右 24.dp 边距
 */
@Composable
internal fun SearchPageListDetailScaffold(
    navigator: ThreePaneScaffoldNavigator<*>,
    hasSelectedItem: Boolean,
    searchBar: @Composable (PaneScope.() -> Unit),
    searchResultColumn: @Composable (PaneScope.(NestedScrollConnection?) -> Unit),
    detailContent: @Composable (PaneScope.() -> Unit),
    navigateToTopButton: @Composable PaneScope.() -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    contentWindowInsets: WindowInsets = AniWindowInsets.forPageContent(),
) {
    val coroutineScope = rememberCoroutineScope()
    val searchText = stringResource(Lang.exploration_search)

    val topAppBarScrollBehavior: TopAppBarScrollBehavior? = if (LocalPlatform.current.isDesktop()) {
        null
    } else {
        TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    }

    AniListDetailPaneScaffold(
        navigator = navigator,
        listPaneTopAppBar = {
            AniTopAppBar(
                title = { Text(searchText) },
                modifier = Modifier.fillMaxWidth(),
                navigationIcon = {
                    if (navigator.canNavigateBack()) {
                        BackNavigationIconButton(
                            onNavigateBack = {
                                coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
                                    navigator.navigateBack()
                                }
                            },
                        )
                    } else {
                        navigationIcon()
                    }
                },
                windowInsets = paneContentWindowInsets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                scrollBehavior = topAppBarScrollBehavior,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
        listPaneContent = {
            Scaffold(
                floatingActionButton = { navigateToTopButton() },
                containerColor = MaterialTheme.colorScheme.surface,
            ) { _ ->
                Column(
                    modifier = Modifier
                        .paneContentPadding()
                        .paneWindowInsetsPadding()
                        .run {
                            if (topAppBarScrollBehavior == null) {
                                this
                            } else {
                                nestedScroll(topAppBarScrollBehavior.nestedScrollConnection)
                            }
                        },
                ) {
                    searchBar()
                    searchResultColumn(topAppBarScrollBehavior?.nestedScrollConnection)
                }
            }
        },
        detailPane = detailContent,
        modifier = modifier.background(MaterialTheme.colorScheme.surface),
        useSharedTransition = false,
        scaffoldValue = if (!hasSelectedItem) {
            ThreePaneScaffoldValue(
                primary = PaneAdaptedValue.Hidden,
                secondary = PaneAdaptedValue.Expanded,
                tertiary = PaneAdaptedValue.Hidden,
            )
        } else {
            navigator.scaffoldValue
        },
        contentWindowInsets = contentWindowInsets,
    )
}

@Composable
@PreviewSizeClasses
@Preview
fun PreviewSearchPage() = ProvideCompositionLocalsForPreview {
    PreviewSearchPageImpl()
}

@OptIn(TestOnly::class)
@Composable
@PreviewSizeClasses
@PreviewLightDark
fun PreviewSearchPageEmptyResult() = ProvideCompositionLocalsForPreview {
    PreviewSearchPageImpl(
        createTestSearchPageState(
            searchState = TestSearchState(
                MutableStateFlow(MutableStateFlow(PagingData.from(emptyList()))),
            ),
        ),
    )
}

/**
 * @sample me.him188.ani.app.ui.search.PreviewLoadErrorCard
 */
@OptIn(TestOnly::class)
@Composable
@PreviewSizeClasses
@PreviewLightDark
fun PreviewSearchPageError() = ProvideCompositionLocalsForPreview {
    PreviewSearchPageImpl(
        createTestSearchPageState(
            searchState = TestSearchState(
                MutableStateFlow(
                    MutableStateFlow(
                        PagingData.from(
                            emptyList(),
                            sourceLoadStates = LoadStates(
                                LoadState.NotLoading(true),
                                LoadState.NotLoading(true),
                                LoadState.Error(RepositoryNetworkException()),
                            ),
                            mediatorLoadStates = LoadStates(
                                LoadState.NotLoading(true),
                                LoadState.NotLoading(true),
                                LoadState.Error(RepositoryNetworkException()),
                            ),
                        ),
                    ),
                ),
            ),
        ),
    )
}

@Composable
@PreviewLightDark
fun PreviewSearchPageResultColumn() = ProvideCompositionLocalsForPreview {
    Surface(color = MaterialTheme.colorScheme.surface) {
        val state = createTestFinishedSubjectSearchState()
        SearchResultColumn(
            items = state.collectItemsWithLifecycle(),
            layoutKind = SearchResultLayoutKind.PREVIEW,
            summary = {
                SearchSummary(
                    layoutKind = SearchResultLayoutKind.PREVIEW,
                    currentSort = SearchSort.MATCH,
                    onLayoutKindChange = {},
                    onSortChange = {},
                )
            },
            selectedItemIndex = { 1 },
            onSelect = {},
            onPlay = {},
            headers = {},
        )
    }
}

@Composable
@OptIn(TestOnly::class)
private fun PreviewSearchPageImpl(state: SearchPageState = createTestSearchPageState()) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        SearchPage(
            state = state,
            onIntent = {},
            suggestionsPager = { MutableStateFlow(PagingData.from(listOf("suggestion1"))) },
            detailContent = { Text("Hello, World!") },
        )
    }
}
