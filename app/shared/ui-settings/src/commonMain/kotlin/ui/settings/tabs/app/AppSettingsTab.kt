/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.settings.tabs.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowOutward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import me.him188.ani.app.data.models.danmaku.DanmakuFilterConfig
import me.him188.ani.app.data.models.danmaku.DanmakuQualityFilter
import me.him188.ani.app.data.models.preference.BackgroundBehavior
import me.him188.ani.app.data.models.preference.DesktopCloseBehavior
import me.him188.ani.app.data.models.preference.EpisodeListProgressTheme
import me.him188.ani.app.data.models.preference.FullscreenSwitchMode
import me.him188.ani.app.data.models.preference.HlsAdFilteringMode
import me.him188.ani.app.data.models.preference.NsfwMode
import me.him188.ani.app.data.models.preference.PlayerKernelConfig
import me.him188.ani.app.data.models.preference.ThemeSettings
import me.him188.ani.app.data.models.preference.UISettings
import me.him188.ani.app.data.models.preference.UpdateSettings
import me.him188.ani.app.data.models.preference.VideoEnhancementTier
import me.him188.ani.app.data.models.preference.VideoScaffoldConfig
import me.him188.ani.app.data.models.preference.WatchTogetherSettings
import me.him188.ani.app.data.network.protocol.ReleaseClass
import me.him188.ani.app.navigation.MainScreenPage
import me.him188.ani.app.navigation.getIcon
import me.him188.ani.app.navigation.getText
import me.him188.ani.app.platform.currentAniBuildConfig
import me.him188.ani.app.ui.foundation.LocalPlatform
import me.him188.ani.app.ui.foundation.SteppedSlider
import me.him188.ani.app.ui.foundation.animation.AniAnimatedVisibility
import me.him188.ani.app.ui.foundation.animation.LocalAniMotionScheme
import me.him188.ani.app.ui.foundation.quantizeSliderValue
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.danmakuQualityDescription
import me.him188.ani.app.ui.lang.danmakuQualityText
import me.him188.ani.app.ui.lang.danmaku_quality
import me.him188.ani.app.ui.lang.settings_app_close_behavior
import me.him188.ani.app.ui.lang.settings_app_close_behavior_exit
import me.him188.ani.app.ui.lang.settings_app_close_behavior_minimize_to_tray
import me.him188.ani.app.ui.lang.settings_app_episode_playback
import me.him188.ani.app.ui.lang.settings_app_initial_page
import me.him188.ani.app.ui.lang.settings_app_initial_page_description
import me.him188.ani.app.ui.lang.settings_app_episode_images
import me.him188.ani.app.ui.lang.settings_app_episode_images_description
import me.him188.ani.app.ui.lang.settings_app_light_up_mode
import me.him188.ani.app.ui.lang.settings_app_light_up_mode_description
import me.him188.ani.app.ui.lang.settings_app_list_animation
import me.him188.ani.app.ui.lang.settings_app_list_animation_description
import me.him188.ani.app.ui.lang.settings_app_my_collections
import me.him188.ani.app.ui.lang.settings_app_not_show_done_and_dropped_subjects
import me.him188.ani.app.ui.lang.settings_app_nsfw_blur
import me.him188.ani.app.ui.lang.settings_app_nsfw_content
import me.him188.ani.app.ui.lang.settings_app_nsfw_display
import me.him188.ani.app.ui.lang.settings_app_nsfw_hide
import me.him188.ani.app.ui.lang.settings_app_search
import me.him188.ani.app.ui.lang.settings_app_subject_title
import me.him188.ani.app.ui.lang.settings_app_use_original_title
import me.him188.ani.app.ui.lang.settings_app_use_original_title_description
import me.him188.ani.app.ui.lang.settings_player
import me.him188.ani.app.ui.lang.settings_player_audio_time_stretch
import me.him188.ani.app.ui.lang.settings_player_audio_time_stretch_description
import me.him188.ani.app.ui.lang.settings_player_auto_fullscreen_on_landscape
import me.him188.ani.app.ui.lang.settings_player_auto_mark_done
import me.him188.ani.app.ui.lang.settings_player_auto_play_next
import me.him188.ani.app.ui.lang.settings_player_auto_skip_op_ed
import me.him188.ani.app.ui.lang.settings_player_auto_skip_op_ed_description
import me.him188.ani.app.ui.lang.settings_player_background_behavior
import me.him188.ani.app.ui.lang.settings_player_background_behavior_auto_pip
import me.him188.ani.app.ui.lang.settings_player_background_behavior_background_playback
import me.him188.ani.app.ui.lang.settings_player_background_behavior_description
import me.him188.ani.app.ui.lang.settings_player_background_behavior_pause
import me.him188.ani.app.ui.lang.settings_player_auto_switch_media_on_error
import me.him188.ani.app.utils.formatSpeedValue
import me.him188.ani.app.ui.lang.settings_player_default_playback_speed
import me.him188.ani.app.ui.lang.settings_player_default_playback_speed_description
import me.him188.ani.app.ui.lang.settings_player_double_tap_to_seek
import me.him188.ani.app.ui.lang.settings_player_double_tap_to_seek_description
import me.him188.ani.app.ui.lang.settings_player_hls_ad_filter
import me.him188.ani.app.ui.lang.settings_player_hls_ad_filter_all
import me.him188.ani.app.ui.lang.settings_player_hls_ad_filter_all_description
import me.him188.ani.app.ui.lang.settings_player_hls_ad_filter_off
import me.him188.ani.app.ui.lang.settings_player_hls_ad_filter_off_description
import me.him188.ani.app.ui.lang.settings_player_hls_ad_filter_smart
import me.him188.ani.app.ui.lang.settings_player_hls_ad_filter_smart_description
import me.him188.ani.app.ui.lang.settings_player_enable_regex_filter
import me.him188.ani.app.ui.lang.settings_player_foldable_hover_mode
import me.him188.ani.app.ui.lang.settings_player_foldable_hover_mode_description
import me.him188.ani.app.ui.lang.settings_player_frame_preview
import me.him188.ani.app.ui.lang.settings_player_frame_preview_description
import me.him188.ani.app.ui.lang.settings_player_fullscreen_always_show
import me.him188.ani.app.ui.lang.settings_player_fullscreen_auto_hide
import me.him188.ani.app.ui.lang.settings_player_fullscreen_button
import me.him188.ani.app.ui.lang.settings_player_fullscreen_button_description
import me.him188.ani.app.ui.lang.settings_player_fullscreen_only_in_controller
import me.him188.ani.app.ui.lang.settings_player_hide_selector_on_select
import me.him188.ani.app.ui.lang.settings_player_long_press_fast_forward_speed
import me.him188.ani.app.ui.lang.settings_player_long_press_fast_forward_speed_description
import me.him188.ani.app.ui.lang.settings_player_op_ed_skip_duration
import me.him188.ani.app.ui.lang.settings_player_op_ed_skip_duration_seconds
import me.him188.ani.app.ui.lang.settings_player_pause_on_edit_danmaku
import me.him188.ani.app.ui.lang.settings_player_playback_speed_range
import me.him188.ani.app.ui.lang.settings_player_playback_speed_range_description
import me.him188.ani.app.ui.lang.settings_player_remember_playback_speed
import me.him188.ani.app.ui.lang.settings_player_remember_playback_speed_description
import me.him188.ani.app.ui.lang.settings_player_video_enhancement_default
import me.him188.ani.app.ui.lang.settings_player_video_enhancement_default_description
import me.him188.ani.app.ui.lang.video_player_balanced
import me.him188.ani.app.ui.lang.video_player_off
import me.him188.ani.app.ui.lang.video_player_performance
import me.him188.ani.app.ui.lang.video_player_quality
import me.him188.ani.app.ui.lang.settings_update_auto_check
import me.him188.ani.app.ui.lang.settings_update_auto_check_description
import me.him188.ani.app.ui.lang.settings_update_auto_download
import me.him188.ani.app.ui.lang.settings_update_auto_download_description
import me.him188.ani.app.ui.lang.settings_update_check
import me.him188.ani.app.ui.lang.settings_update_check_failed
import me.him188.ani.app.ui.lang.settings_update_checking
import me.him188.ani.app.ui.lang.settings_update_current_version
import me.him188.ani.app.ui.lang.settings_update_in_app_download
import me.him188.ani.app.ui.lang.settings_update_in_app_download_disabled
import me.him188.ani.app.ui.lang.settings_update_in_app_download_enabled
import me.him188.ani.app.ui.lang.settings_update_new_version
import me.him188.ani.app.ui.lang.settings_update_software
import me.him188.ani.app.ui.lang.settings_update_type
import me.him188.ani.app.ui.lang.settings_update_type_alpha
import me.him188.ani.app.ui.lang.settings_update_type_alpha_short
import me.him188.ani.app.ui.lang.settings_update_type_beta
import me.him188.ani.app.ui.lang.settings_update_type_beta_short
import me.him188.ani.app.ui.lang.settings_update_type_stable
import me.him188.ani.app.ui.lang.settings_update_type_stable_short
import me.him188.ani.app.ui.lang.settings_update_up_to_date
import me.him188.ani.app.ui.lang.settings_update_view_changelog
import me.him188.ani.app.ui.lang.settings_watch_together_description
import me.him188.ani.app.ui.lang.settings_watch_together_social
import me.him188.ani.app.ui.lang.watch_together_title
import me.him188.ani.app.ui.settings.SettingsTab
import me.him188.ani.app.ui.settings.danmaku.DanmakuRegexFilterGroup
import me.him188.ani.app.ui.settings.danmaku.DanmakuRegexFilterState
import me.him188.ani.app.ui.settings.danmaku.createTestDanmakuRegexFilterState
import me.him188.ani.app.ui.settings.framework.SettingsState
import me.him188.ani.app.ui.settings.framework.components.DropdownItem
import me.him188.ani.app.ui.settings.framework.components.RangeSliderItem
import me.him188.ani.app.ui.settings.framework.components.RowButtonItem
import me.him188.ani.app.ui.settings.framework.components.SettingsScope
import me.him188.ani.app.ui.settings.framework.components.SliderItem
import me.him188.ani.app.ui.settings.framework.components.SwitchItem
import me.him188.ani.app.ui.settings.framework.components.TextButtonItem
import me.him188.ani.app.ui.settings.framework.components.TextItem
import me.him188.ani.app.ui.settings.framework.createTestSettingsState
import me.him188.ani.app.ui.settings.framework.rememberTestSettingsState
import me.him188.ani.app.ui.settings.rendering.ReleaseClassIcon
import me.him188.ani.app.ui.settings.rendering.guessReleaseClass
import me.him188.ani.app.ui.settings.tabs.theme.ThemeGroup
import me.him188.ani.app.ui.update.AppUpdateState
import me.him188.ani.app.ui.update.AppUpdateViewModel
import me.him188.ani.app.ui.update.NewVersion
import me.him188.ani.app.ui.update.UpdateNotifier
import me.him188.ani.utils.platform.Platform
import me.him188.ani.utils.platform.annotations.TestOnly
import me.him188.ani.utils.platform.isAndroid
import me.him188.ani.utils.platform.isDesktop
import me.him188.ani.utils.platform.isIos
import me.him188.ani.utils.platform.isMobile
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.seconds

sealed class CheckVersionResult {
    data class HasNewVersion(
        val newVersion: NewVersion,
    ) : CheckVersionResult()

    data object UpToDate : CheckVersionResult()
    data class Failed(
        val throwable: Throwable,
    ) : CheckVersionResult()
}

@Composable
fun AppSettingsTab(
    softwareUpdateGroupState: SoftwareUpdateGroupState,
    uiSettings: SettingsState<UISettings>,
    themeSettings: SettingsState<ThemeSettings>,
    videoScaffoldConfig: SettingsState<VideoScaffoldConfig>,
    playerKernelConfig: SettingsState<PlayerKernelConfig>,
    watchTogetherSettings: SettingsState<WatchTogetherSettings>,
    danmakuFilterConfig: State<DanmakuFilterConfig?>,
    onUpdateDanmakuFilter: (DanmakuFilterConfig.() -> DanmakuFilterConfig) -> Unit,
    danmakuRegexFilterState: DanmakuRegexFilterState,
    showDebug: Boolean,
    modifier: Modifier = Modifier
) {
    SettingsTab(modifier) {
        SoftwareUpdateGroup(softwareUpdateGroupState)
        AppearanceGroup(uiSettings)
        ThemeGroup(themeSettings)
        PlayerGroup(
            videoScaffoldConfig,
            playerKernelConfig,
            danmakuFilterConfig,
            onUpdateDanmakuFilter,
            danmakuRegexFilterState,
            showDebug,
        )
        WatchTogetherGroup(watchTogetherSettings)
        AppSettingsTabPlatform()
    }
}

@Composable
fun SettingsScope.WatchTogetherGroup(state: SettingsState<WatchTogetherSettings>) {
    val config by state
    Group(title = { Text(stringResource(Lang.settings_watch_together_social)) }, useThinHeader = true) {
        SwitchItem(
            checked = config.enabled,
            onCheckedChange = { state.update(config.copy(enabled = it)) },
            title = { Text(stringResource(Lang.watch_together_title)) },
            description = { Text(stringResource(Lang.settings_watch_together_description)) },
        )
    }
}

@Composable
fun SettingsScope.AppearanceGroup(
    state: SettingsState<UISettings>,
) {
    val uiSettings by state

    LanguageSettingsPlatform(state)

    DropdownItem(
        selected = { uiSettings.mainSceneInitialPage },
        values = { MainScreenPage.visibleEntries },
        itemText = { Text(it.getText()) },
        onSelect = {
            state.update(uiSettings.copy(mainSceneInitialPage = it))
        },
        itemIcon = { Icon(it.getIcon(), null) },
        title = { Text(stringResource(Lang.settings_app_initial_page)) },
        description = { Text(stringResource(Lang.settings_app_initial_page_description)) },
    )
    if (LocalPlatform.current.isDesktop()) {
        DropdownItem(
            selected = { uiSettings.desktopCloseBehavior },
            values = { listOf(DesktopCloseBehavior.EXIT, DesktopCloseBehavior.MINIMIZE) },
            itemText = {
                Text(it.renderText())
            },
            exposedItemText = {
                Text(it.renderText())
            },
            onSelect = {
                state.update(uiSettings.copy(desktopCloseBehavior = it))
            },
            title = { Text(stringResource(Lang.settings_app_close_behavior)) },
        )
    }

    Group(title = { Text(stringResource(Lang.settings_app_search)) }, useThinHeader = true) {
        SwitchItem(
            checked = uiSettings.searchSettings.ignoreDoneAndDroppedSubjects,
            onCheckedChange = {
                state.update(
                    uiSettings.copy(
                        searchSettings = uiSettings.searchSettings.copy(
                            ignoreDoneAndDroppedSubjects = !uiSettings.searchSettings.ignoreDoneAndDroppedSubjects,
                        ),
                    ),
                )
            },
            title = { Text(stringResource(Lang.settings_app_not_show_done_and_dropped_subjects)) },
        )
        DropdownItem(
            selected = { uiSettings.searchSettings.nsfwMode },
            values = { NsfwMode.entries },
            itemText = {
                when (it) {
                    NsfwMode.HIDE -> Text(stringResource(Lang.settings_app_nsfw_hide))
                    NsfwMode.BLUR -> Text(stringResource(Lang.settings_app_nsfw_blur))
                    NsfwMode.DISPLAY -> Text(stringResource(Lang.settings_app_nsfw_display))
                }
            },
            onSelect = {
                state.update(
                    uiSettings.copy(
                        searchSettings = uiSettings.searchSettings.copy(nsfwMode = it),
                    ),
                )
            },
            title = { Text(stringResource(Lang.settings_app_nsfw_content)) },
        )
    }

    Group(title = { Text(stringResource(Lang.settings_app_my_collections)) }, useThinHeader = true) {
        SwitchItem(
            checked = uiSettings.myCollections.enableListAnimation1,
            onCheckedChange = {
                state.update(
                    uiSettings.copy(
                        myCollections = uiSettings.myCollections.copy(
                            enableListAnimation1 = !uiSettings.myCollections.enableListAnimation1,
                        ),
                    ),
                )
            },
            title = { Text(stringResource(Lang.settings_app_list_animation)) },
            description = { Text(stringResource(Lang.settings_app_list_animation_description)) },
        )
    }

    Group(title = { Text(stringResource(Lang.settings_app_episode_playback)) }, useThinHeader = true) {
        val episode by remember { derivedStateOf { uiSettings.episodeProgress } }
        SwitchItem(
            checked = episode.theme == EpisodeListProgressTheme.LIGHT_UP,
            onCheckedChange = {
                state.update(
                    uiSettings.copy(
                        episodeProgress = episode.copy(
                            theme = if (it) EpisodeListProgressTheme.LIGHT_UP else EpisodeListProgressTheme.ACTION,
                        ),
                    ),
                )
            },
            title = { Text(stringResource(Lang.settings_app_light_up_mode)) },
            description = { Text(stringResource(Lang.settings_app_light_up_mode_description)) },
        )
        SwitchItem(
            checked = episode.showEpisodeImages,
            onCheckedChange = {
                state.update(uiSettings.copy(episodeProgress = episode.copy(showEpisodeImages = it)))
            },
            title = { Text(stringResource(Lang.settings_app_episode_images)) },
            description = { Text(stringResource(Lang.settings_app_episode_images_description)) },
        )
    }

    Group(title = { Text(stringResource(Lang.settings_app_subject_title)) }, useThinHeader = true) {
        SwitchItem(
            checked = uiSettings.subjectAppearance.useOriginalTitle,
            onCheckedChange = {
                state.update(
                    uiSettings.copy(
                        subjectAppearance = uiSettings.subjectAppearance.copy(useOriginalTitle = it),
                    ),
                )
            },
            title = { Text(stringResource(Lang.settings_app_use_original_title)) },
            description = { Text(stringResource(Lang.settings_app_use_original_title_description)) },
        )
    }
}

@Stable
class SoftwareUpdateGroupState(
    val updateSettings: SettingsState<UpdateSettings>,
    val currentVersion: String = currentAniBuildConfig.versionName,
    val releaseClass: ReleaseClass = guessReleaseClass(currentVersion),
)

@Composable
fun SettingsScope.SoftwareUpdateGroup(
    state: SoftwareUpdateGroupState,
    modifier: Modifier = Modifier,
) {
    val autoUpdate: AppUpdateViewModel = viewModel { AppUpdateViewModel() }
    Group(title = { Text(stringResource(Lang.settings_update_software)) }, modifier = modifier) {
        TextItem(
            description = { Text(stringResource(Lang.settings_update_current_version)) },
            icon = { ReleaseClassIcon(state.releaseClass) },
            title = { Text(state.currentVersion) },
        )
        HorizontalDividerItem()
        val uriHandler = LocalUriHandler.current
        RowButtonItem(
            onClick = {
                uriHandler.openUri(
                    "https://github.com/open-ani/ani/releases/tag/v${currentAniBuildConfig.versionName}",
                )
            },
            icon = { Icon(Icons.Rounded.ArrowOutward, null) },
        ) { Text(stringResource(Lang.settings_update_view_changelog)) }
        HorizontalDividerItem()
        val updateSettings by state.updateSettings
        SwitchItem(
            updateSettings.autoCheckUpdate,
            onCheckedChange = {
                state.updateSettings.update(updateSettings.copy(autoCheckUpdate = !updateSettings.autoCheckUpdate))
            },
            title = { Text(stringResource(Lang.settings_update_auto_check)) },
            description = { Text(stringResource(Lang.settings_update_auto_check_description)) },
        )
        HorizontalDividerItem()
        DropdownItem(
            selected = { updateSettings.releaseClass },
            values = { ReleaseClass.enabledEntries },
            itemText = {
                when (it) {
                    ReleaseClass.ALPHA -> Text(stringResource(Lang.settings_update_type_alpha))
                    ReleaseClass.BETA -> Text(stringResource(Lang.settings_update_type_beta))
                    ReleaseClass.RC, // RC 实际上不会有
                    ReleaseClass.STABLE -> Text(stringResource(Lang.settings_update_type_stable))
                }
            },
            exposedItemText = {
                when (it) {
                    ReleaseClass.ALPHA -> Text(stringResource(Lang.settings_update_type_alpha_short))
                    ReleaseClass.BETA -> Text(stringResource(Lang.settings_update_type_beta_short))
                    ReleaseClass.RC, // RC 实际上不会有
                    ReleaseClass.STABLE -> Text(stringResource(Lang.settings_update_type_stable_short))
                }
            },
            onSelect = {
                state.updateSettings.update(updateSettings.copy(releaseClass = it))
            },
            itemIcon = {
                ReleaseClassIcon(it)
            },
            title = { Text(stringResource(Lang.settings_update_type)) },
        )
        if (!LocalPlatform.current.isIos()) {
            HorizontalDividerItem()
            SwitchItem(
                updateSettings.inAppDownload,
                { state.updateSettings.update(updateSettings.copy(inAppDownload = it)) },
                title = { Text(stringResource(Lang.settings_update_in_app_download)) },
                description = {
                    if (updateSettings.inAppDownload) {
                        Text(stringResource(Lang.settings_update_in_app_download_enabled))
                    } else {
                        Text(stringResource(Lang.settings_update_in_app_download_disabled))
                    }
                },
                enabled = updateSettings.autoCheckUpdate,
            )
            AniAnimatedVisibility(updateSettings.inAppDownload) {
                Column {
                    HorizontalDividerItem()
                    SwitchItem(
                        updateSettings.autoDownloadUpdate,
                        { state.updateSettings.update(updateSettings.copy(autoDownloadUpdate = it)) },
                        title = { Text(stringResource(Lang.settings_update_auto_download)) },
                        description = { Text(stringResource(Lang.settings_update_auto_download_description)) },
                        enabled = updateSettings.autoCheckUpdate,
                    )
                }
            }
        }
        HorizontalDividerItem()

        val updatePresentation by autoUpdate.presentationFlow.collectAsStateWithLifecycle()
        TextButtonItem(
            onClick = {
                if (updatePresentation.isCheckingUpdate) {
                    return@TextButtonItem
                }
                autoUpdate.startCheckLatestVersion(uriHandler)
            },
            title = {
                when {
                    updatePresentation.isCheckingUpdate -> {
                        Text(stringResource(Lang.settings_update_checking))
                    }

                    updatePresentation.checkUpdateError != null -> {
                        Text(stringResource(Lang.settings_update_check_failed))
                    }

                    updatePresentation.state is AppUpdateState.HasNewVersion -> {
                        val newVersion = updatePresentation.newVersion
                        if (newVersion != null) {
                            Text(stringResource(Lang.settings_update_new_version, newVersion.name))
                        } else {
                            Text(stringResource(Lang.settings_update_up_to_date))
                        }
                    }

                    else -> {
                        Text(stringResource(Lang.settings_update_check))
                    }
                }
            },
        )
        Box(Modifier.fillMaxWidth()) {
            UpdateNotifier(autoUpdate)
        }
    }
}

@Composable
fun SettingsScope.PlayerGroup(
    videoScaffoldConfig: SettingsState<VideoScaffoldConfig>,
    playerKernelConfig: SettingsState<PlayerKernelConfig>,
    danmakuFilterConfig: State<DanmakuFilterConfig?>,
    onUpdateDanmakuFilter: (DanmakuFilterConfig.() -> DanmakuFilterConfig) -> Unit,
    danmakuRegexFilterState: DanmakuRegexFilterState,
    showDebug: Boolean
) {
    Group(title = { Text(stringResource(Lang.settings_player)) }) {
        val config by videoScaffoldConfig
        DropdownItem(
            selected = { config.fullscreenSwitchMode },
            values = { FullscreenSwitchMode.entries },
            itemText = {
                Text(
                    when (it) {
                        FullscreenSwitchMode.ALWAYS_SHOW_FLOATING -> stringResource(Lang.settings_player_fullscreen_always_show)
                        FullscreenSwitchMode.AUTO_HIDE_FLOATING -> stringResource(Lang.settings_player_fullscreen_auto_hide)
                        FullscreenSwitchMode.ONLY_IN_CONTROLLER -> stringResource(Lang.settings_player_fullscreen_only_in_controller)
                    },
                )
            },
            onSelect = {
                videoScaffoldConfig.update(config.copy(fullscreenSwitchMode = it))
            },
            title = { Text(stringResource(Lang.settings_player_fullscreen_button)) },
            description = { Text(stringResource(Lang.settings_player_fullscreen_button_description)) },
        )
        HorizontalDividerItem()
        val enhancementTiers = videoEnhancementDefaultTierOptions(LocalPlatform.current)
        DropdownItem(
            // 没有均衡档的平台播放时用最高质量 (例如恢复了桌面端的设置备份), 这里也显示最高质量.
            selected = {
                config.videoEnhancementDefaultTier.takeIf { it in enhancementTiers }
                    ?: VideoEnhancementTier.QUALITY
            },
            values = { enhancementTiers },
            itemText = {
                Text(
                    when (it) {
                        VideoEnhancementTier.OFF -> stringResource(Lang.video_player_off)
                        VideoEnhancementTier.PERFORMANCE -> stringResource(Lang.video_player_performance)
                        VideoEnhancementTier.BALANCED -> stringResource(Lang.video_player_balanced)
                        VideoEnhancementTier.QUALITY -> stringResource(Lang.video_player_quality)
                    },
                )
            },
            onSelect = {
                videoScaffoldConfig.update(config.withVideoEnhancementDefaultTier(it))
            },
            title = { Text(stringResource(Lang.settings_player_video_enhancement_default)) },
            description = {
                Text(stringResource(Lang.settings_player_video_enhancement_default_description))
            },
        )
        danmakuFilterConfig.value?.let { filter ->
            HorizontalDividerItem()
            BoxWithConstraints {
                DropdownItem(
                    selected = { danmakuFilterConfig.value?.qualityFilter ?: filter.qualityFilter },
                    values = { DanmakuQualityFilter.entries },
                    itemText = { Text(danmakuQualityText(it)) },
                    onSelect = { quality -> onUpdateDanmakuFilter { copy(qualityFilter = quality) } },
                    title = { Text(stringResource(Lang.danmaku_quality)) },
                    description = { Text(danmakuQualityDescription(filter.qualityFilter)) },
                    // 窄屏大字号下让档位独占一行，避免英文标题在单词中间换行。
                    selectionBelow = maxWidth < 260.dp * LocalDensity.current.fontScale,
                )
            }
            HorizontalDividerItem()
            SwitchItem(
                filter.enableRegexFilter,
                onCheckedChange = { enabled -> onUpdateDanmakuFilter { copy(enableRegexFilter = enabled) } },
                title = { Text(stringResource(Lang.settings_player_enable_regex_filter)) },
            )
        }
        HorizontalDividerItem()
        DanmakuRegexFilterGroup(
            state = danmakuRegexFilterState,
        )
        HorizontalDividerItem()
        SwitchItem(
            checked = config.pauseVideoOnEditDanmaku,
            onCheckedChange = {
                videoScaffoldConfig.update(config.copy(pauseVideoOnEditDanmaku = it))
            },
            title = { Text(stringResource(Lang.settings_player_pause_on_edit_danmaku)) },
        )
        HorizontalDividerItem()
        SwitchItem(
            checked = config.autoMarkDone,
            onCheckedChange = {
                videoScaffoldConfig.update(config.copy(autoMarkDone = it))
            },
            title = { Text(stringResource(Lang.settings_player_auto_mark_done)) },
        )
        HorizontalDividerItem()
        SwitchItem(
            checked = config.hideSelectorOnSelect,
            onCheckedChange = {
                videoScaffoldConfig.update(config.copy(hideSelectorOnSelect = it))
            },
            title = { Text(stringResource(Lang.settings_player_hide_selector_on_select)) },
        )
        if (LocalPlatform.current.isMobile()) {
            HorizontalDividerItem()
            SwitchItem(
                checked = config.autoFullscreenOnLandscapeMode,
                onCheckedChange = {
                    videoScaffoldConfig.update(config.copy(autoFullscreenOnLandscapeMode = it))
                },
                title = { Text(stringResource(Lang.settings_player_auto_fullscreen_on_landscape)) },
            )
            HorizontalDividerItem()
            SwitchItem(
                checked = config.doubleTapToSeek,
                onCheckedChange = {
                    videoScaffoldConfig.update(config.copy(doubleTapToSeek = it))
                },
                title = { Text(stringResource(Lang.settings_player_double_tap_to_seek)) },
                description = { Text(stringResource(Lang.settings_player_double_tap_to_seek_description)) },
            )
        }
        if (LocalPlatform.current.isAndroid()) {
            HorizontalDividerItem()
            SwitchItem(
                checked = config.enableFoldableHoverMode,
                onCheckedChange = {
                    videoScaffoldConfig.update(config.copy(enableFoldableHoverMode = it))
                },
                title = { Text(stringResource(Lang.settings_player_foldable_hover_mode)) },
                description = { Text(stringResource(Lang.settings_player_foldable_hover_mode_description)) },
            )
        }
        HorizontalDividerItem()
        SwitchItem(
            checked = config.autoPlayNext,
            onCheckedChange = {
                videoScaffoldConfig.update(config.copy(autoPlayNext = it))
            },
            title = { Text(stringResource(Lang.settings_player_auto_play_next)) },
        )
        if (LocalPlatform.current.isMobile()) {
            HorizontalDividerItem()
            DropdownItem(
                selected = { config.backgroundBehavior },
                // BACKGROUND_PLAYBACK 为二期后台播放预留, 暂不提供
                values = {
                    listOf(
                        BackgroundBehavior.AUTO_PICTURE_IN_PICTURE,
                        BackgroundBehavior.PAUSE,
                    )
                },
                itemText = {
                    Text(
                        when (it) {
                            BackgroundBehavior.AUTO_PICTURE_IN_PICTURE ->
                                stringResource(Lang.settings_player_background_behavior_auto_pip)

                            BackgroundBehavior.PAUSE ->
                                stringResource(Lang.settings_player_background_behavior_pause)

                            BackgroundBehavior.BACKGROUND_PLAYBACK ->
                                stringResource(Lang.settings_player_background_behavior_background_playback)
                        },
                    )
                },
                onSelect = {
                    videoScaffoldConfig.update(config.copy(backgroundBehavior = it))
                },
                title = { Text(stringResource(Lang.settings_player_background_behavior)) },
                description = { Text(stringResource(Lang.settings_player_background_behavior_description)) },
            )
        }
        HorizontalDividerItem()
        SwitchItem(
            checked = config.autoSkipOpEd,
            onCheckedChange = {
                videoScaffoldConfig.update(config.copy(autoSkipOpEd = it))
            },
            title = { Text(stringResource(Lang.settings_player_auto_skip_op_ed)) },
            description = { Text(stringResource(Lang.settings_player_auto_skip_op_ed_description)) },
        )
        HorizontalDividerItem()
        DropdownItem(
            selected = { config.opEdSkipDuration },
            values = { listOf(80.seconds, 85.seconds, 90.seconds) },
            itemText = {
                Text(stringResource(Lang.settings_player_op_ed_skip_duration_seconds, it.inWholeSeconds))
            },
            onSelect = {
                videoScaffoldConfig.update(config.copy(opEdSkipDuration = it))
            },
            title = { Text(stringResource(Lang.settings_player_op_ed_skip_duration)) },
        )
        HorizontalDividerItem()
        SwitchItem(
            checked = config.autoSwitchMediaOnPlayerError,
            onCheckedChange = {
                videoScaffoldConfig.update(config.copy(autoSwitchMediaOnPlayerError = it))
            },
            title = { Text(stringResource(Lang.settings_player_auto_switch_media_on_error)) },
        )
        if (LocalPlatform.current.isAndroid()) {
            HorizontalDividerItem()
            SwitchItem(
                checked = config.enableHighQualityAudioTimeStretch,
                onCheckedChange = {
                    videoScaffoldConfig.update(config.copy(enableHighQualityAudioTimeStretch = it))
                },
                title = { Text(stringResource(Lang.settings_player_audio_time_stretch)) },
                description = { Text(stringResource(Lang.settings_player_audio_time_stretch_description)) },
            )
        }
        HorizontalDividerItem()
        DropdownItem(
            selected = { config.effectiveHlsAdFilteringMode },
            values = { HlsAdFilteringMode.entries },
            itemText = { Text(it.renderText()) },
            onSelect = {
                videoScaffoldConfig.update(config.copy(hlsAdFilteringMode = it))
            },
            title = { Text(stringResource(Lang.settings_player_hls_ad_filter)) },
            description = { Text(config.effectiveHlsAdFilteringMode.renderDescription()) },
        )
        HorizontalDividerItem()
        SwitchItem(
            checked = config.enableFramePreview,
            onCheckedChange = {
                videoScaffoldConfig.update(config.copy(enableFramePreview = it))
            },
            title = { Text(stringResource(Lang.settings_player_frame_preview)) },
            description = { Text(stringResource(Lang.settings_player_frame_preview_description)) },
        )
        HorizontalDividerItem()
        PlaybackSpeedItems(config, videoScaffoldConfig)
        PlayerGroupPlatform(videoScaffoldConfig, playerKernelConfig)
    }
}

/**
 * 倍速范围 + 记住倍速 + 默认倍速 + 长按播放速度.
 *
 * 各条 Slider 共享范围拖动状态: 拖动范围 RangeSlider 期间, 下方各条 Slider 的范围和 clamp 后的值
 * 实时跟随, 被 clamp 时通过动画过渡, 避免松手后数值「突变」.
 */
@Composable
private fun SettingsScope.PlaybackSpeedItems(
    config: VideoScaffoldConfig,
    videoScaffoldConfig: SettingsState<VideoScaffoldConfig>,
) {
    val persistedRange = config.minPlaybackSpeed..config.maxPlaybackSpeed

    // 范围拖动期间的瞬态值, 提交后清空; 拖动期间下方长按倍速 Slider 实时使用该范围
    var rangeDragOverride by remember { mutableStateOf<ClosedFloatingPointRange<Float>?>(null) }
    var rangeDragging by remember { mutableStateOf(false) }
    val effectiveRange = rangeDragOverride ?: persistedRange
    LaunchedEffect(persistedRange, rangeDragOverride, rangeDragging) {
        if (!rangeDragging && rangeDragOverride == persistedRange) {
            rangeDragOverride = null
        }
    }

    RangeSliderItem(
        value = effectiveRange,
        onValueChange = {
            rangeDragging = true
            rangeDragOverride = VideoScaffoldConfig.normalizePlaybackSpeedRange(it, effectiveRange)
        },
        onValueChangeFinished = {
            val finalRange = rangeDragOverride ?: return@RangeSliderItem
            // 缩小范围时把相关值一并 clamp 进新区间；保留最终范围直到配置写回，避免短暂回跳
            val committedConfig = config.withPlaybackSpeedRange(finalRange)
            rangeDragging = false
            rangeDragOverride = committedConfig.minPlaybackSpeed..committedConfig.maxPlaybackSpeed
            videoScaffoldConfig.update(committedConfig)
        },
        valueRange = VideoScaffoldConfig.MIN_SUPPORTED_PLAYBACK_SPEED..VideoScaffoldConfig.MAX_SUPPORTED_PLAYBACK_SPEED,
        steps = 14,
        valueIndicator = { Text(it.formatSpeedValue()) },
        valueLabel = {
            Text("${effectiveRange.start.formatSpeedValue()}x–${effectiveRange.endInclusive.formatSpeedValue()}x")
        },
        title = { Text(stringResource(Lang.settings_player_playback_speed_range)) },
        description = { Text(stringResource(Lang.settings_player_playback_speed_range_description)) },
    )

    // 范围变化以动画过渡, 避免 thumb 映射位置瞬移
    val animatedRangeStart by animateFloatAsState(effectiveRange.start, label = "playbackSpeedRangeStart")
    val animatedRangeEnd by animateFloatAsState(effectiveRange.endInclusive, label = "playbackSpeedRangeEnd")
    val displayRange =
        if (animatedRangeStart < animatedRangeEnd) animatedRangeStart..animatedRangeEnd else effectiveRange

    HorizontalDividerItem()

    SwitchItem(
        checked = config.rememberPlaybackSpeed,
        onCheckedChange = {
            videoScaffoldConfig.update(config.copy(rememberPlaybackSpeed = it))
        },
        title = { Text(stringResource(Lang.settings_player_remember_playback_speed)) },
        description = { Text(stringResource(Lang.settings_player_remember_playback_speed_description)) },
    )

    // 此处没有 ColumnScope 接收者, 不显式指定就会落到 fadeIn/fadeOut 的重载上, 高度瞬间撑开、下方条目跳位.
    val motionScheme = LocalAniMotionScheme.current.animatedVisibility
    AniAnimatedVisibility(
        visible = !config.rememberPlaybackSpeed,
        enter = motionScheme.columnEnter,
        exit = motionScheme.columnExit,
    ) {
        Column {
            HorizontalDividerItem()
            SpeedSliderItem(
                value = config.playbackSpeed,
                displayRange = displayRange,
                commitRange = effectiveRange,
                onCommit = { videoScaffoldConfig.update(config.copy(playbackSpeed = it)) },
                title = { Text(stringResource(Lang.settings_player_default_playback_speed)) },
                description = { Text(stringResource(Lang.settings_player_default_playback_speed_description)) },
            )
        }
    }

    HorizontalDividerItem()

    SpeedSliderItem(
        value = config.fastForwardSpeed,
        displayRange = displayRange,
        commitRange = effectiveRange,
        onCommit = { videoScaffoldConfig.update(config.copy(fastForwardSpeed = it)) },
        title = { Text(stringResource(Lang.settings_player_long_press_fast_forward_speed)) },
        description = { Text(stringResource(Lang.settings_player_long_press_fast_forward_speed_description)) },
    )
}

/**
 * 一条倍速 Slider. 拖动期间使用瞬态值实时预览, 松手后量化到 [commitRange] 再提交.
 *
 * @param displayRange 渲染用范围, 可能正处于动画过渡中
 * @param commitRange 提交用范围, 即用户配置的真实范围
 */
@Composable
private fun SettingsScope.SpeedSliderItem(
    value: Float,
    displayRange: ClosedFloatingPointRange<Float>,
    commitRange: ClosedFloatingPointRange<Float>,
    onCommit: (Float) -> Unit,
    title: @Composable RowScope.() -> Unit,
    description: @Composable (() -> Unit)? = null,
) {
    var dragOverride by remember { mutableStateOf<Float?>(null) }
    var dragging by remember { mutableStateOf(false) }
    val displayValue = (dragOverride ?: value).coerceIn(displayRange)
    LaunchedEffect(value, dragOverride, dragging) {
        if (!dragging && dragOverride == value) {
            dragOverride = null
        }
    }
    SliderItem(
        title = title,
        description = description,
        valueLabel = {
            Text("${quantizeSliderValue(displayValue, displayRange).formatSpeedValue()}x")
        },
    ) {
        SteppedSlider(
            value = displayValue,
            onValueChange = {
                dragging = true
                dragOverride = quantizeSliderValue(it, displayRange)
            },
            onValueChangeFinished = { displayedValue ->
                val finalValue = dragOverride ?: displayedValue
                val committedValue = quantizeSliderValue(finalValue, commitRange)
                dragging = false
                dragOverride = committedValue
                onCommit(committedValue)
            },
            valueRange = displayRange,
            valueIndicator = { Text(it.formatSpeedValue(), maxLines = 1, softWrap = false) },
        )
    }
}

@Composable
internal expect fun SettingsScope.LanguageSettingsPlatform(
    state: SettingsState<UISettings>,
)

@Composable
internal expect fun SettingsScope.AppSettingsTabPlatform()

/**
 * 设置中可选的默认画质增强档位, 按菜单顺序排列. 只有桌面端提供 [VideoEnhancementTier.BALANCED].
 */
internal fun videoEnhancementDefaultTierOptions(platform: Platform): List<VideoEnhancementTier> =
    listOfNotNull(
        VideoEnhancementTier.PERFORMANCE,
        VideoEnhancementTier.BALANCED.takeIf { platform.isDesktop() },
        VideoEnhancementTier.QUALITY,
        VideoEnhancementTier.OFF,
    )

@Composable
private fun DesktopCloseBehavior.renderText(): String {
    return when (this) {
        DesktopCloseBehavior.EXIT -> stringResource(Lang.settings_app_close_behavior_exit)
        DesktopCloseBehavior.MINIMIZE -> stringResource(Lang.settings_app_close_behavior_minimize_to_tray)
    }
}

@Composable
private fun HlsAdFilteringMode.renderText(): String {
    return when (this) {
        HlsAdFilteringMode.ALL -> stringResource(Lang.settings_player_hls_ad_filter_all)
        HlsAdFilteringMode.SMART -> stringResource(Lang.settings_player_hls_ad_filter_smart)
        HlsAdFilteringMode.OFF -> stringResource(Lang.settings_player_hls_ad_filter_off)
    }
}

@Composable
private fun HlsAdFilteringMode.renderDescription(): String {
    return when (this) {
        HlsAdFilteringMode.ALL -> stringResource(Lang.settings_player_hls_ad_filter_all_description)
        HlsAdFilteringMode.SMART -> stringResource(Lang.settings_player_hls_ad_filter_smart_description)
        HlsAdFilteringMode.OFF -> stringResource(Lang.settings_player_hls_ad_filter_off_description)
    }
}

@Composable
internal expect fun SettingsScope.PlayerGroupPlatform(
    videoScaffoldConfig: SettingsState<VideoScaffoldConfig>,
    playerKernelConfig: SettingsState<PlayerKernelConfig>,
)

@OptIn(TestOnly::class)
@Preview
@Composable
private fun PreviewAppSettingsTab() {
    val danmakuFilter = remember { mutableStateOf(DanmakuFilterConfig.Default) }
    AppSettingsTab(
        softwareUpdateGroupState = rememberTestSoftwareUpdateGroupState(),
        uiSettings = rememberTestSettingsState(UISettings.Default),
        themeSettings = rememberTestSettingsState(ThemeSettings.Default),
        videoScaffoldConfig = rememberTestSettingsState(VideoScaffoldConfig.Default),
        playerKernelConfig = rememberTestSettingsState(PlayerKernelConfig.Default),
        watchTogetherSettings = rememberTestSettingsState(WatchTogetherSettings.Default),
        danmakuFilterConfig = danmakuFilter,
        onUpdateDanmakuFilter = { danmakuFilter.value = it(danmakuFilter.value) },
        danmakuRegexFilterState = createTestDanmakuRegexFilterState(),
        showDebug = true,
    )
}

@TestOnly
@Composable
internal fun rememberTestSoftwareUpdateGroupState(): SoftwareUpdateGroupState {
    val scope = rememberCoroutineScope()
    return remember {
        SoftwareUpdateGroupState(
            updateSettings = createTestSettingsState(UpdateSettings(autoCheckUpdate = true), scope),
        )
    }
}
