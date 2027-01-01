/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode.video.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.serialization.Serializable
import me.him188.ani.app.ui.foundation.layout.desktopTitleBarPadding
import me.him188.ani.app.ui.foundation.layout.limitUnboundedSizeToWindow
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.subject_episode_close
import me.him188.ani.app.ui.lang.subject_episode_danmaku_settings_title
import me.him188.ani.app.ui.settings.danmaku.DanmakuRegexFilterState
import me.him188.ani.app.ui.subject.episode.EpisodeVideoDefaults
import me.him188.ani.app.ui.subject.episode.video.settings.EpisodeVideoSettings
import me.him188.ani.app.ui.subject.episode.video.settings.EpisodeVideoSettingsViewModel
import me.him188.ani.app.ui.subject.episode.video.settings.SideSheetLayout
import me.him188.ani.app.ui.subject.episode.video.sidesheet.DanmakuRegexFilterSettings
import me.him188.ani.app.videoplayer.ui.PlayerControllerState
import me.him188.ani.app.videoplayer.ui.VideoSideSheetScope
import me.him188.ani.app.videoplayer.ui.VideoSideSheets
import me.him188.ani.app.videoplayer.ui.VideoSideSheetsController
import me.him188.ani.app.videoplayer.ui.hasPageAsState
import me.him188.ani.app.videoplayer.ui.rememberAlwaysOnRequester
import me.him188.ani.app.videoplayer.ui.rememberVideoSideSheetsController
import me.him188.ani.danmaku.api.DanmakuServiceId
import me.him188.ani.danmaku.ui.DanmakuConfig
import org.jetbrains.compose.resources.stringResource

/**
 * See extensions on [EpisodeVideoSideSheets] for sheet implementations.
 */
@Suppress("UnusedReceiverParameter")
@Composable
fun EpisodeVideoDefaults.SideSheets(
    sheetsController: VideoSideSheetsController<EpisodeVideoSideSheetPage> = rememberVideoSideSheetsController(),
    playerControllerState: PlayerControllerState,
    playerSettingsPage: @Composable VideoSideSheetScope.() -> Unit,
    editDanmakuRegexFilterPage: @Composable VideoSideSheetScope.() -> Unit,
    mediaSelectorPage: @Composable VideoSideSheetScope.() -> Unit,
    episodeSelectorPage: @Composable VideoSideSheetScope.() -> Unit,
    modifier: Modifier = Modifier,
    castPage: @Composable VideoSideSheetScope.() -> Unit = {},
) {
    VideoSideSheets(
        controller = sheetsController,
        modifier,
    ) { page ->
        when (page) {
            EpisodeVideoSideSheetPage.PLAYER_SETTINGS -> playerSettingsPage()
            EpisodeVideoSideSheetPage.EDIT_DANMAKU_REGEX_FILTER -> editDanmakuRegexFilterPage()
            EpisodeVideoSideSheetPage.MEDIA_SELECTOR -> mediaSelectorPage()
            EpisodeVideoSideSheetPage.EPISODE_SELECTOR -> episodeSelectorPage()
            EpisodeVideoSideSheetPage.CAST -> castPage()
        }
    }

    val alwaysOnRequester = rememberAlwaysOnRequester(playerControllerState, "sideSheets")
    val isPage by sheetsController.hasPageAsState()
    if (isPage) {
        DisposableEffect(true) {
            alwaysOnRequester.request()
            onDispose {
                alwaysOnRequester.cancelRequest()
            }
        }
    }
}


@Serializable
enum class EpisodeVideoSideSheetPage {
    PLAYER_SETTINGS,
    EDIT_DANMAKU_REGEX_FILTER,
    MEDIA_SELECTOR,
    EPISODE_SELECTOR,

    /** 选择投屏设备. */
    CAST,
}

@Serializable
enum class DanmakuSettingsPage {
    MAIN,
    REGEX_FILTER
}

object EpisodeVideoSideSheets {

    @Composable
    fun DanmakuSettingsNavigatorSheet(
        expanded: Boolean,
        state: DanmakuRegexFilterState,
        onDismissRequest: () -> Unit,
        onNavigateToFilterSettings: () -> Unit,
        sources: @Composable () -> Unit = {},
        /** 本次实际拉取到的弹幕来源, 见 [EpisodeVideoSettings]. */
        danmakuServiceIds: List<DanmakuServiceId> = emptyList(),
        previewingShift: Boolean = false,
    ) {
        val danmakuSettingsText = stringResource(Lang.subject_episode_danmaku_settings_title)
        val closeText = stringResource(Lang.subject_episode_close)

        // 全屏：直接展示主设置 SideSheet
        if (expanded) {
            val viewModel = remember { EpisodeVideoSettingsViewModel() }
            SideSheetLayout(
                title = { Text(danmakuSettingsText) },
                onDismissRequest = onDismissRequest,
                modifier = Modifier,
                closeButton = {
                    IconButton(onClick = onDismissRequest) {
                        Icon(Icons.Rounded.Close, contentDescription = closeText)
                    }
                },
            ) {
                EpisodeVideoSettings(
                    viewModel,
                    onNavigateToFilterSettings,
                    sources = sources,
                    danmakuServiceIds = danmakuServiceIds,
                )
            }
            return
        }

        // 竖屏：主设置 & 正则过滤二级导航
        var currentPage by rememberSaveable { mutableStateOf(DanmakuSettingsPage.MAIN) }
        val sheetAlpha by animateFloatAsState(
            targetValue = if (previewingShift) 0f else 1f,
            animationSpec = tween(150),
            label = "danmakuSettingsSheetAlpha",
        )
        ModalBottomSheet(
            onDismissRequest = onDismissRequest,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false),
            // iOS 的弹窗图层有时用无限高度测量 sheet; fillMaxHeight 不限制无限的高度, 里面的设置页 (verticalScroll) 会因此闪退.
            modifier = Modifier
                .limitUnboundedSizeToWindow(fillUnboundedHeight = true)
                .desktopTitleBarPadding()
                .statusBarsPadding()
                .graphicsLayer { alpha = sheetAlpha },
            scrimColor = BottomSheetDefaults.ScrimColor.copy(
                alpha = BottomSheetDefaults.ScrimColor.alpha * sheetAlpha,
            ),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.6f),
            ) {
                when (currentPage) {
                    DanmakuSettingsPage.MAIN -> {
                        val viewModel = remember { EpisodeVideoSettingsViewModel() }
                        EpisodeVideoSettings(
                            viewModel,
                            onNavigateToFilterSettings = { currentPage = DanmakuSettingsPage.REGEX_FILTER },
                            sources = sources,
                            danmakuServiceIds = danmakuServiceIds,
                        )
                    }

                    DanmakuSettingsPage.REGEX_FILTER -> {
                        DanmakuRegexFilterSettings(
                            state = state,
                            onDismissRequest = { currentPage = DanmakuSettingsPage.MAIN },
                            expanded = false,
                        )
                    }
                }
            }
        }
    }
}


// todo: shit
@Suppress("UnusedReceiverParameter")
@Composable
fun EpisodeVideoSideSheets.DanmakuSettingsSheet(
    danmakuConfig: DanmakuConfig,
    setDanmakuConfig: ((DanmakuConfig) -> DanmakuConfig) -> Unit,
    enableRegexFilter: Boolean,
    onNavigateToFilterSettings: () -> Unit,
    switchDanmakuRegexFilterCompletely: () -> Unit,

    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sources: @Composable () -> Unit = {},
) {
    val danmakuSettingsText = stringResource(Lang.subject_episode_danmaku_settings_title)
    val closeText = stringResource(Lang.subject_episode_close)

    SideSheetLayout(
        title = { Text(text = danmakuSettingsText) },
        onDismissRequest = onDismissRequest,
        modifier,
        closeButton = {
            IconButton(onClick = onDismissRequest) {
                Icon(Icons.Rounded.Close, contentDescription = closeText)
            }
        },
    ) {
        EpisodeVideoSettings(
            danmakuConfig,
            setDanmakuConfig,
            enableRegexFilter,
            onNavigateToFilterSettings,
            switchDanmakuRegexFilterCompletely,
            sources = sources,
        )
    }
}
