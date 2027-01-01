/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.download.subject

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import me.him188.ani.app.data.models.preference.MediaSelectorSettings
import me.him188.ani.app.domain.media.download.DownloadEpisodeOption
import me.him188.ani.app.domain.media.fetch.MediaFetchSession
import me.him188.ani.app.domain.media.fetch.MediaSourceResultsFilterer
import me.him188.ani.app.domain.media.fetch.restart
import me.him188.ani.app.domain.media.selector.MediaSelector
import me.him188.ani.app.ui.foundation.layout.desktopTitleBar
import me.him188.ani.app.ui.foundation.layout.desktopTitleBarPadding
import me.him188.ani.app.ui.foundation.layout.limitUnboundedSizeToWindow
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.cache_management_episode_label
import me.him188.ani.app.ui.lang.cache_subject_cache
import me.him188.ani.app.ui.lang.cache_subject_cancel
import me.him188.ani.app.ui.lang.downloads_create_failed
import me.him188.ani.app.ui.lang.downloads_episode_picker_all
import me.him188.ani.app.ui.lang.downloads_episode_picker_back
import me.him188.ani.app.ui.lang.downloads_episode_picker_current
import me.him188.ani.app.ui.lang.downloads_episode_picker_downloaded
import me.him188.ani.app.ui.lang.downloads_episode_picker_from_current
import me.him188.ani.app.ui.lang.downloads_episode_picker_line
import me.him188.ani.app.ui.lang.downloads_episode_picker_only_current
import me.him188.ani.app.ui.lang.downloads_episode_picker_selected_count
import me.him188.ani.app.ui.lang.downloads_episode_picker_title
import me.him188.ani.app.ui.lang.downloads_episode_picker_unmatched
import me.him188.ani.app.ui.lang.media_selector_sources
import me.him188.ani.app.ui.mediafetch.MediaSelectorState
import me.him188.ani.app.ui.mediafetch.MediaSourceInfoProvider
import me.him188.ani.app.ui.mediafetch.MediaSourceResultListPresentation
import me.him188.ani.app.ui.mediafetch.MediaSourceResultListPresenter
import me.him188.ani.app.ui.mediafetch.rememberMediaSelectorState
import me.him188.ani.app.ui.mediaselect.MediaSelectorMode
import me.him188.ani.app.ui.mediaselect.WatchingEpisode
import me.him188.ani.app.ui.mediaselect.auto.AutoMatchPage
import me.him188.ani.app.ui.mediaselect.bt.BtResourcesPage
import me.him188.ani.app.ui.mediaselect.common.MediaSelectorModeChip
import me.him188.ani.app.ui.mediaselect.manual.ManualBrowsePage
import me.him188.ani.app.ui.mediaselect.manual.ManualBrowseState
import me.him188.ani.app.ui.mediaselect.toWatchingEpisode
import me.him188.ani.datasources.api.Media
import me.him188.ani.datasources.api.source.MediaFetchRequest
import me.him188.ani.datasources.api.source.MediaSourceKind
import org.jetbrains.compose.resources.stringResource

data class DownloadRequestDialogState(
    /**
     * 选源与选集共用的弹窗; 为 `null` 时不显示弹窗.
     */
    val selection: DownloadMediaPickerState? = null,
    /**
     * 非 `null` 时弹窗处于选集步骤.
     */
    val episodePicker: DownloadEpisodePickerState? = null,
    val failed: Boolean = false,
)

class DownloadMediaPickerState(
    val episodeId: Int,
    val fetchSession: MediaFetchSession,
    val selector: MediaSelector,
    /**
     * 本次选源会话的手动查找, 点选的一集作为本集的选择; 为 `null` 时没有手动查找.
     */
    val manualBrowse: ManualBrowseState? = null,
) {
    /**
     * 用户在模式 chip 上选的模式, `null` 表示还没选 (用初值). 放在会话状态上而不是选源页里:
     * 选集后返回与弹窗隐藏重开都会重建选源页, 用户切过的模式要在本次会话内保持.
     */
    var userMode: MediaSelectorMode? by mutableStateOf(null)
}

/**
 * 选集步骤: 用户已在 [DownloadMediaPickerState] 中选定 [chosen].
 */
class DownloadEpisodePickerState(
    val episodeId: Int,
    val chosen: Media,
    val options: List<DownloadEpisodeOption>,
)

internal object DownloadMediaPickerTestTags {
    const val ROOT = "download_media_picker"
}

internal object DownloadEpisodePickerTestTags {
    const val ROOT = "download_episode_picker"
    const val BACK = "download_episode_picker_back"
    const val ONLY_CURRENT = "download_episode_picker_only_current"
    const val FROM_CURRENT = "download_episode_picker_from_current"
    const val ALL = "download_episode_picker_all"
    const val SELECTED_COUNT = "download_episode_picker_selected_count"
    const val CONFIRM = "download_episode_picker_confirm"
    fun row(episodeId: Int) = "download_episode_picker_row_$episodeId"
}

@Composable
internal fun SubjectDownloadRequestDialogs(
    state: DownloadRequestDialogState,
    visible: Boolean,
    sourceInfoProvider: MediaSourceInfoProvider,
    settings: Flow<MediaSelectorSettings>,
    onHide: () -> Unit,
    onSelectMedia: (Int, Media) -> Unit,
    onConfirmEpisodes: (Set<Int>) -> Unit,
    onBackToMediaSelection: () -> Unit,
    onCancel: () -> Unit,
) {
    val selection = state.selection
    if (visible && selection != null) {
        key(selection) {
            DownloadRequestSheet(
                selection,
                state.episodePicker,
                sourceInfoProvider,
                settings,
                onDismiss = onHide,
                onSelect = { onSelectMedia(selection.episodeId, it) },
                onConfirmEpisodes = onConfirmEpisodes,
                onBack = onBackToMediaSelection,
            )
        }
    }
    if (state.failed) {
        AlertDialog(
            onDismissRequest = onCancel,
            text = { Text(stringResource(Lang.downloads_create_failed)) },
            confirmButton = {
                TextButton(onClick = onCancel) { Text(stringResource(Lang.cache_subject_cancel)) }
            },
        )
    }
}

/**
 * 同一个底部弹窗内在选源与选集两步之间切换.
 */
@Composable
private fun DownloadRequestSheet(
    selection: DownloadMediaPickerState,
    episodePicker: DownloadEpisodePickerState?,
    sourceInfoProvider: MediaSourceInfoProvider,
    settings: Flow<MediaSelectorSettings>,
    onDismiss: () -> Unit,
    onSelect: (Media) -> Unit,
    onConfirmEpisodes: (Set<Int>) -> Unit,
    onBack: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        // iOS 的弹窗图层有时用无限高度测量 sheet, 里面的滚动列表会因此闪退.
        modifier = Modifier
            .limitUnboundedSizeToWindow(fillUnboundedHeight = true)
            .desktopTitleBarPadding()
            .statusBarsPadding(),
        contentWindowInsets = { BottomSheetDefaults.windowInsets.add(WindowInsets.desktopTitleBar()) },
    ) {
        // AnimatedContent 在两步切换时销毁另一步的内容; 用 SaveableStateHolder 保住各步的 rememberSaveable 状态 (列表滚动位置等), 返回选源时回到原处.
        val stateHolder = rememberSaveableStateHolder()
        AnimatedContent(
            targetState = episodePicker,
            contentKey = { it != null },
            contentAlignment = Alignment.TopCenter,
        ) { picker ->
            stateHolder.SaveableStateProvider(picker != null) {
                if (picker == null) {
                    DownloadMediaPicker(selection, sourceInfoProvider, settings, onSelect)
                } else {
                    DownloadEpisodePicker(
                        picker,
                        onBack = onBack,
                        onConfirm = onConfirmEpisodes,
                        modifier = Modifier.padding(vertical = 12.dp)
                            .navigationBarsPadding().fillMaxHeight().fillMaxWidth(),
                    )
                }
            }
        }
    }
}

/**
 * 选源步骤: 从会话取状态, 交给 [DownloadMediaPickerContent] 绘制.
 */
@Composable
private fun DownloadMediaPicker(
    selection: DownloadMediaPickerState,
    sourceInfoProvider: MediaSourceInfoProvider,
    settings: Flow<MediaSelectorSettings>,
    onSelect: (Media) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val filteredResults = remember(selection, settings) {
        MediaSourceResultsFilterer(flowOf(selection.fetchSession.mediaSourceResults), settings, scope).filteredSourceResults
    }
    val presentation by remember(filteredResults) {
        MediaSourceResultListPresenter(
            filteredResults,
            includedMediaFlow = selection.selector.filteredCandidatesMedia,
        ).presentationFlow.map { MediaSourceResultListPresentation(it) }
    }.collectAsStateWithLifecycle(MediaSourceResultListPresentation.Empty)
    val selectorState = rememberMediaSelectorState(sourceInfoProvider, filteredResults) { selection.selector }
    // 同步口径 (含禁用源), 首帧不闪; BT 源全禁用时页面为空态.
    val hasBt = remember(selection) {
        selection.fetchSession.mediaSourceResults.any { it.kind == MediaSourceKind.BitTorrent }
    }
    // 搜索框提交的关键字经 setFetchRequest 写回会话; latestRequest 随之更新, request 只发首值.
    val fetchRequest by remember(selection) { selection.fetchSession.latestRequest }.collectAsStateWithLifecycle(null)
    val watching = fetchRequest?.toWatchingEpisode()

    DownloadMediaPickerContent(
        selectorState = selectorState,
        sourceResults = presentation,
        hasBt = hasBt,
        userMode = selection.userMode,
        onUserModeChange = { selection.userMode = it },
        watching = watching,
        fetchRequest = fetchRequest,
        onFetchRequestChange = selection.fetchSession::setFetchRequest,
        onRestartSource = { selection.fetchSession.restart(it) },
        onSelect = onSelect,
        manualBrowse = selection.manualBrowse,
    )
}

/**
 * 选源步骤的界面: 标题行「数据源」+ 模式 chip, 下方按模式放自动匹配页、手动查找页或 BT 资源页.
 * 初值总是 AUTO, 不随 BT 源有无或播放偏好变化: 下载走自动匹配最省事, 要挑种子的用户自己切到 BT 页.
 * 弹窗宽 640dp, BT 页因此总是紧凑列表, 手动查找总是堆叠两页.
 *
 * @param hasBt 会话内是否有 BT 源 (含禁用源). 为 false 时模式菜单没有 BT 项.
 * @param userMode 用户切过的模式, `null` 用初值. 由宿主持有 ([DownloadMediaPickerState.userMode]): 本页在选集与返回之间会重建, 自己记不住.
 * @param onUserModeChange 模式 chip 或自动匹配页的救援按钮改了模式.
 * @param watching 要下载的集; BT 页只用它画「第 N 话」chip, 不画「正在观看」卡片.
 * @param fetchRequest 当前生效的查询请求, 供 BT 页搜索框回显与提交; 会话未就绪时为 null.
 * @param onSelect 用户在自动匹配页或 BT 页点了资源; 宿主进入选集步骤, 不关闭弹窗.
 * @param manualBrowse 手动查找状态, 点选一集经它交给会话, 不经 [onSelect]. 为 null 时模式菜单没有手动查找, 自动匹配页也没有救援按钮.
 */
@Composable
internal fun DownloadMediaPickerContent(
    selectorState: MediaSelectorState,
    sourceResults: MediaSourceResultListPresentation,
    hasBt: Boolean,
    userMode: MediaSelectorMode?,
    onUserModeChange: (MediaSelectorMode) -> Unit,
    watching: WatchingEpisode?,
    fetchRequest: MediaFetchRequest?,
    onFetchRequestChange: (MediaFetchRequest) -> Unit,
    onRestartSource: (instanceId: String) -> Unit,
    onSelect: (Media) -> Unit,
    modifier: Modifier = Modifier,
    manualBrowse: ManualBrowseState? = null,
) {
    val mode = userMode?.takeIf { it != MediaSelectorMode.MANUAL || manualBrowse != null }
        ?: MediaSelectorMode.AUTO

    // 手动查找页自己处理水平边距, 并在第二页用自己的顶栏替换标题行, 所以标题行与另外两页各自加水平边距.
    val titleRow = @Composable {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(Lang.media_selector_sources),
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge,
            )
            MediaSelectorModeChip(
                mode,
                onModeChange = onUserModeChange,
                showBt = hasBt,
                showManual = manualBrowse != null,
            )
        }
    }
    Column(
        modifier.padding(vertical = 12.dp)
            .navigationBarsPadding().fillMaxHeight().fillMaxWidth()
            .testTag(DownloadMediaPickerTestTags.ROOT),
    ) {
        when {
            mode == MediaSelectorMode.BT -> {
                titleRow()
                BtResourcesPage(
                    state = selectorState,
                    sourceResults = sourceResults,
                    watching = watching,
                    fetchRequest = fetchRequest,
                    onFetchRequestChange = onFetchRequestChange,
                    onClickItem = onSelect,
                    onRestartSource = onRestartSource,
                    modifier = Modifier.fillMaxWidth().weight(1f).padding(start = 16.dp, top = 12.dp, end = 16.dp),
                    showWatchingCard = false,
                )
            }

            // 下载不写浏览记忆, 不显示「记住选择」; 要下载的集不一定是正在观看的集, 不画「正在观看」卡片.
            mode == MediaSelectorMode.MANUAL && manualBrowse != null -> ManualBrowsePage(
                manualBrowse,
                watching = null,
                onPlayed = {},
                topBar = {
                    Box(Modifier.padding(bottom = 12.dp)) { titleRow() }
                },
                modifier = Modifier.fillMaxWidth().weight(1f),
                showRememberSelection = false,
            )

            else -> {
                titleRow()
                AutoMatchPage(
                    selectorState,
                    onClickItem = onSelect,
                    onRestartSource = onRestartSource,
                    onRequestManualSearch = manualBrowse?.let { { onUserModeChange(MediaSelectorMode.MANUAL) } },
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 12.dp, end = 16.dp),
                )
            }
        }
    }
}

/**
 * 选集: 列出条目的全部剧集, 可下载的集可勾选; 默认勾选本话及之后.
 */
@Composable
internal fun DownloadEpisodePicker(
    state: DownloadEpisodePickerState,
    onBack: () -> Unit,
    onConfirm: (Set<Int>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val options = state.options
    val selectable = remember(options) {
        options.filter { it.availability == DownloadEpisodeOption.Availability.AVAILABLE }
    }
    val onlyCurrent = remember(options) { selectable.filter { it.isCurrent }.mapTo(hashSetOf()) { it.episodeId } }
    val fromCurrent = remember(options) {
        val currentIndex = options.indexOfFirst { it.isCurrent }
        selectable.filter { options.indexOf(it) >= currentIndex }.mapTo(hashSetOf()) { it.episodeId }
    }
    val all = remember(options) { selectable.mapTo(hashSetOf()) { it.episodeId } }
    var selected by remember(state) { mutableStateOf<Set<Int>>(fromCurrent) }

    Column(modifier.testTag(DownloadEpisodePickerTestTags.ROOT)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, Modifier.testTag(DownloadEpisodePickerTestTags.BACK)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(Lang.downloads_episode_picker_back))
            }
            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                Text(stringResource(Lang.downloads_episode_picker_title), style = MaterialTheme.typography.titleLarge)
                Text(
                    stringResource(
                        Lang.downloads_episode_picker_line,
                        state.chosen.properties.alliance.ifBlank { state.chosen.originalTitle },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // 窄屏 (尤其英文) 一行放不下三个快捷选择时换行; 纵向 -8dp 抵消 chip 的 48dp 触控高度, 行间视觉间距与横向一致.
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy((-8).dp),
        ) {
            FilterChip(
                selected = selected == onlyCurrent,
                onClick = { selected = onlyCurrent },
                label = { Text(stringResource(Lang.downloads_episode_picker_only_current)) },
                modifier = Modifier.testTag(DownloadEpisodePickerTestTags.ONLY_CURRENT),
            )
            FilterChip(
                selected = selected == fromCurrent,
                onClick = { selected = fromCurrent },
                label = { Text(stringResource(Lang.downloads_episode_picker_from_current)) },
                modifier = Modifier.testTag(DownloadEpisodePickerTestTags.FROM_CURRENT),
            )
            FilterChip(
                selected = selected == all,
                onClick = { selected = all },
                label = { Text(stringResource(Lang.downloads_episode_picker_all)) },
                modifier = Modifier.testTag(DownloadEpisodePickerTestTags.ALL),
            )
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(options, key = { it.episodeId }) { option ->
                EpisodeOptionRow(
                    option,
                    checked = option.episodeId in selected,
                    onToggle = {
                        selected = if (option.episodeId in selected) selected - option.episodeId else selected + option.episodeId
                    },
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(Lang.downloads_episode_picker_selected_count, selected.size),
                Modifier.weight(1f).testTag(DownloadEpisodePickerTestTags.SELECTED_COUNT),
                style = MaterialTheme.typography.bodyLarge,
            )
            Button(
                onClick = { onConfirm(selected) },
                enabled = selected.isNotEmpty(),
                modifier = Modifier.testTag(DownloadEpisodePickerTestTags.CONFIRM),
            ) {
                Text(stringResource(Lang.cache_subject_cache))
            }
        }
    }
}

@Composable
private fun EpisodeOptionRow(
    option: DownloadEpisodeOption,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    val enabled = option.availability == DownloadEpisodeOption.Availability.AVAILABLE
    val secondary = when (option.availability) {
        DownloadEpisodeOption.Availability.AVAILABLE -> option.resourceTitle.orEmpty()
        DownloadEpisodeOption.Availability.ALREADY_DOWNLOADED -> stringResource(Lang.downloads_episode_picker_downloaded)
        DownloadEpisodeOption.Availability.UNMATCHED -> stringResource(Lang.downloads_episode_picker_unmatched)
    }
    Row(
        Modifier.fillMaxWidth()
            .clickable(enabled = enabled, onClick = onToggle)
            .alpha(if (enabled) 1f else 0.38f)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag(DownloadEpisodePickerTestTags.row(option.episodeId)),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked && enabled, onCheckedChange = null, enabled = enabled)
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(Lang.cache_management_episode_label, option.sort, option.name),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (secondary.isNotEmpty()) {
                Text(
                    secondary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (option.isCurrent) {
            Box(Modifier.padding(start = 4.dp)) {
                Text(
                    stringResource(Lang.downloads_episode_picker_current),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}
