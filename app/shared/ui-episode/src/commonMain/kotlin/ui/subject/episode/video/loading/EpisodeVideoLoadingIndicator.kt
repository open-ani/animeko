/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode.video.loading

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import me.him188.ani.app.domain.cast.isCastDeviceUnreachable
import me.him188.ani.app.domain.media.cache.engine.MediaCacheEngineKey
import me.him188.ani.app.domain.player.VideoLoadingState
import me.him188.ani.app.domain.player.downloadSpeedFlow
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.foundation.TextWithBorder
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.subject_episode_video_loading_auto_select_ended
import me.him188.ani.app.ui.lang.subject_episode_video_loading_auto_selecting
import me.him188.ani.app.ui.lang.subject_episode_video_loading_buffering
import me.him188.ani.app.ui.lang.subject_episode_video_loading_buffering_bt_no_speed_try_switch
import me.him188.ani.app.ui.lang.subject_episode_video_loading_buffering_bt_too_long
import me.him188.ani.app.ui.lang.subject_episode_video_loading_buffering_too_long
import me.him188.ani.app.ui.lang.subject_episode_video_loading_cause_cancelled
import me.him188.ani.app.ui.lang.subject_episode_video_loading_cause_cast_device_unreachable
import me.him188.ani.app.ui.lang.subject_episode_video_loading_cause_network_error
import me.him188.ani.app.ui.lang.subject_episode_video_loading_cause_no_matching_file
import me.him188.ani.app.ui.lang.subject_episode_video_loading_cause_open_timed_out
import me.him188.ani.app.ui.lang.subject_episode_video_loading_cause_resolution_timed_out
import me.him188.ani.app.ui.lang.subject_episode_video_loading_cause_unknown_error
import me.him188.ani.app.ui.lang.subject_episode_video_loading_cause_unsupported_media
import me.him188.ani.app.ui.lang.subject_episode_video_loading_cause_web_engine_unavailable
import me.him188.ani.app.ui.lang.subject_episode_video_loading_decoding_bt
import me.him188.ani.app.ui.lang.subject_episode_video_loading_decoding_cloud
import me.him188.ani.app.ui.lang.subject_episode_video_loading_decoding_data
import me.him188.ani.app.ui.lang.subject_episode_video_loading_decoding_data_slow
import me.him188.ani.app.ui.lang.subject_episode_video_loading_failed_prefix
import me.him188.ani.app.ui.lang.subject_episode_video_loading_only_bt_available
import me.him188.ani.app.ui.lang.subject_episode_video_loading_player_error
import me.him188.ani.app.ui.lang.subject_episode_video_loading_resolving_source
import me.him188.ani.app.videoplayer.ui.VideoLoadingIndicator
import me.him188.ani.datasources.api.topic.FileSize
import me.him188.ani.datasources.api.topic.FileSize.Companion.Unspecified
import me.him188.ani.datasources.api.topic.FileSize.Companion.bytes
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.openani.mediamp.MediaStatus
import org.openani.mediamp.MediampPlayer
import org.openani.mediamp.errorOrNull
import kotlin.time.Duration.Companion.seconds

@Composable // see preview
fun EpisodeVideoLoadingIndicator(
    playerState: MediampPlayer,
    videoLoadingState: VideoLoadingState,
    optimizeForFullscreen: Boolean,
    modifier: Modifier = Modifier,
    /** 全部数据源已查询完成且尚未选中任何资源. */
    autoSelectEnded: Boolean = false,
    /** 仍在查询在线数据源期间, 暂无可用在线资源但已有可用 BT 资源. */
    onlyBtAvailable: Boolean = false,
    /** 自动选源计时起点标识, 切集或重建查询会话时变化以重置 15 秒提示计时. */
    autoSelectTimerKey: Any = Unit,
) {
    val state by playerState.state.collectAsStateWithLifecycle()

    val speed by remember(playerState) {
        playerState.downloadSpeedFlow()
    }.collectAsStateWithLifecycle(FileSize.Unspecified)

    if (shouldShowVideoLoadingIndicator(videoLoadingState, state.isBuffering, state.mediaStatus is MediaStatus.Error)) {
        EpisodeVideoLoadingIndicator(
            videoLoadingState,
            speedProvider = { speed },
            optimizeForFullscreen = optimizeForFullscreen,
            playerError = state.mediaStatus is MediaStatus.Error,
            castDeviceUnreachable = state.errorOrNull?.isCastDeviceUnreachable == true,
            autoSelectEnded = autoSelectEnded,
            onlyBtAvailable = onlyBtAvailable,
            autoSelectTimerKey = autoSelectTimerKey,
            modifier = modifier,
        )
    }
}

fun shouldShowVideoLoadingIndicator(state: VideoLoadingState, buffering: Boolean, playerError: Boolean): Boolean =
    buffering || playerError || state !is VideoLoadingState.Succeed

internal val ONLY_BT_HINT_DELAY = 15.seconds

internal fun initialVideoLoadingMessage(
    autoSelectEnded: Boolean,
    showOnlyBtHint: Boolean = false,
): StringResource = when {
    autoSelectEnded -> Lang.subject_episode_video_loading_auto_select_ended
    showOnlyBtHint -> Lang.subject_episode_video_loading_only_bt_available
    else -> Lang.subject_episode_video_loading_auto_selecting
}

@Composable
fun EpisodeVideoLoadingIndicator(
    state: VideoLoadingState,
    speedProvider: () -> FileSize,
    optimizeForFullscreen: Boolean,
    playerError: Boolean = false,
    modifier: Modifier = Modifier,
    textStyle: TextStyle = MaterialTheme.typography.labelLarge,
    /** [playerError] 是投屏设备在播放中掉线造成的. */
    castDeviceUnreachable: Boolean = false,
    /** 全部数据源已查询完成且尚未选中任何资源. */
    autoSelectEnded: Boolean = false,
    /** 仍在查询在线数据源期间, 暂无可用在线资源但已有可用 BT 资源. */
    onlyBtAvailable: Boolean = false,
    /** 自动选源计时起点标识, 切集或重建查询会话时变化以重置 15 秒提示计时. */
    autoSelectTimerKey: Any = Unit,
) {
    val playerErrorText = stringResource(Lang.subject_episode_video_loading_player_error)
    val resolvingSourceText = stringResource(Lang.subject_episode_video_loading_resolving_source)
    val decodingDataText = stringResource(Lang.subject_episode_video_loading_decoding_data)
    val decodingDataSlowText = stringResource(Lang.subject_episode_video_loading_decoding_data_slow)
    val decodingBtText = stringResource(Lang.subject_episode_video_loading_decoding_bt)
    val decodingCloudText = stringResource(Lang.subject_episode_video_loading_decoding_cloud)
    val bufferingText = stringResource(Lang.subject_episode_video_loading_buffering)
    val bufferingBtTooLongText = stringResource(Lang.subject_episode_video_loading_buffering_bt_too_long)
    val bufferingNoSpeedTrySwitchText =
        stringResource(Lang.subject_episode_video_loading_buffering_bt_no_speed_try_switch)
    val bufferingTooLongText = stringResource(Lang.subject_episode_video_loading_buffering_too_long)
    val failedPrefix = stringResource(Lang.subject_episode_video_loading_failed_prefix)
    val causeLabels = VideoLoadingCauseLabels(
        resolutionTimedOut = stringResource(Lang.subject_episode_video_loading_cause_resolution_timed_out),
        openTimedOut = stringResource(Lang.subject_episode_video_loading_cause_open_timed_out),
        unknownError = stringResource(Lang.subject_episode_video_loading_cause_unknown_error),
        unsupportedMedia = stringResource(Lang.subject_episode_video_loading_cause_unsupported_media),
        noMatchingFile = stringResource(Lang.subject_episode_video_loading_cause_no_matching_file),
        webEngineUnavailable = stringResource(Lang.subject_episode_video_loading_cause_web_engine_unavailable),
        castDeviceUnreachable = stringResource(Lang.subject_episode_video_loading_cause_cast_device_unreachable),
        cancelled = stringResource(Lang.subject_episode_video_loading_cause_cancelled),
        networkError = stringResource(Lang.subject_episode_video_loading_cause_network_error),
    )
    VideoLoadingIndicator(
        showProgress = state is VideoLoadingState.Progressing,
        text = {
            if (playerError) {
                TextWithBorder(
                    if (castDeviceUnreachable) causeLabels.castDeviceUnreachable else playerErrorText,
                    color = MaterialTheme.colorScheme.error,
                )
                return@VideoLoadingIndicator
            }
            when (state) {
                VideoLoadingState.Initial -> {
                    var waitedForWeb by remember(autoSelectTimerKey, autoSelectEnded) { mutableStateOf(false) }
                    if (!autoSelectEnded) {
                        LaunchedEffect(autoSelectTimerKey, autoSelectEnded) {
                            delay(ONLY_BT_HINT_DELAY)
                            waitedForWeb = true
                        }
                    }
                    TextWithBorder(
                        stringResource(
                            initialVideoLoadingMessage(
                                autoSelectEnded = autoSelectEnded,
                                showOnlyBtHint = waitedForWeb && onlyBtAvailable,
                            ),
                        ),
                        textAlign = TextAlign.Center,
                    )
                }

                VideoLoadingState.ResolvingSource -> {
                    TextWithBorder(
                        resolvingSourceText,
                        textAlign = TextAlign.Center,
                    )
                }

                is VideoLoadingState.DecodingData -> {
                    val engineKey = state.engineKey
                    TextWithBorder(
                        when {
                            engineKey == null && state.slowOpen -> "$decodingDataText\n$decodingDataSlowText"
                            engineKey == null -> decodingDataText
                            engineKey.isCloud -> decodingCloudText
                            else -> decodingBtText
                        },
                        textAlign = TextAlign.Center,
                    )
                }

                is VideoLoadingState.Succeed -> {
                    var tooLong by rememberSaveable {
                        mutableStateOf(false)
                    }
                    val speed by remember { derivedStateOf(speedProvider) }
                    val speedIsZero by remember { derivedStateOf { speed == FileSize.Zero } }
                    if (speedIsZero) {
                        LaunchedEffect(true) {
                            delay(15.seconds)
                            tooLong = true
                        }
                    }
                    val text by remember {
                        derivedStateOf {
                            buildString {
                                append(bufferingText)
                                if (speed != FileSize.Unspecified) {
                                    appendLine()
                                    append(speed.toString())
                                    append("/s")
                                }

                                if (tooLong) {
                                    appendLine()
                                    // 云盘和 WEB 一样是按需取流, 没有找节点这一步要解释, 用通用文案.
                                    val engineKey = state.engineKey
                                    if (engineKey != null && !engineKey.isCloud) {
                                        append(bufferingBtTooLongText)
                                        appendLine()
                                        append(bufferingNoSpeedTrySwitchText)
                                    } else {
                                        append(bufferingTooLongText)
                                    }
                                }
                            }
                        }
                    }

                    TextWithBorder(text, textAlign = TextAlign.Center)
                }

                is VideoLoadingState.Failed -> {
                    TextWithBorder(
                        "$failedPrefix${renderCause(state, causeLabels)}",
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        },
        modifier,
        textStyle = textStyle,
    )
}

private data class VideoLoadingCauseLabels(
    val resolutionTimedOut: String,
    val openTimedOut: String,
    val unknownError: String,
    val unsupportedMedia: String,
    val noMatchingFile: String,
    val webEngineUnavailable: String,
    val castDeviceUnreachable: String,
    val cancelled: String,
    val networkError: String,
)

private fun renderCause(cause: VideoLoadingState.Failed, labels: VideoLoadingCauseLabels): String = when (cause) {
    is VideoLoadingState.ResolutionTimedOut -> labels.resolutionTimedOut
    is VideoLoadingState.OpenTimedOut -> labels.openTimedOut
    is VideoLoadingState.UnknownError -> labels.unknownError
    is VideoLoadingState.UnsupportedMedia -> labels.unsupportedMedia
    VideoLoadingState.NoMatchingFile -> labels.noMatchingFile
    VideoLoadingState.WebEngineUnavailable -> labels.webEngineUnavailable
    VideoLoadingState.CastDeviceUnreachable -> labels.castDeviceUnreachable
    VideoLoadingState.Cancelled -> labels.cancelled
    VideoLoadingState.NetworkError -> labels.networkError
}

@Preview(name = "Selecting Media")
@Composable
private fun PreviewEpisodeVideoLoadingIndicator() {
    ProvideCompositionLocalsForPreview {
        EpisodeVideoLoadingIndicator(
            VideoLoadingState.Initial,
            speedProvider = { 0.3.bytes },
            optimizeForFullscreen = false,
        )
    }
}

@Preview(name = "Selecting Media")
@Composable
private fun PreviewEpisodeVideoLoadingIndicatorFullscreen() {
    ProvideCompositionLocalsForPreview {
        EpisodeVideoLoadingIndicator(
            VideoLoadingState.Initial,
            speedProvider = { 0.3.bytes },
            optimizeForFullscreen = true,
        )
    }
}

@Preview(name = "ResolvingSource")
@Composable
private fun PreviewEpisodeVideoLoadingIndicator2() {
    ProvideCompositionLocalsForPreview {
        EpisodeVideoLoadingIndicator(
            VideoLoadingState.ResolvingSource,
            speedProvider = { 0.3.bytes },
            optimizeForFullscreen = false,
        )
    }
}

@Preview(name = "ResolvingSource")
@Composable
private fun PreviewEpisodeVideoLoadingIndicator5() {
    ProvideCompositionLocalsForPreview {
        EpisodeVideoLoadingIndicator(
            VideoLoadingState.DecodingData(MediaCacheEngineKey.Anitorrent),
            speedProvider = { 0.3.bytes },
            optimizeForFullscreen = false,
        )
    }
}

private fun successState() = VideoLoadingState.Succeed(MediaCacheEngineKey.Anitorrent)

@Preview(name = "Buffering")
@Composable
private fun PreviewEpisodeVideoLoadingIndicator3() {
    ProvideCompositionLocalsForPreview {
        EpisodeVideoLoadingIndicator(
            successState(),
            speedProvider = { 0.3.bytes },
            optimizeForFullscreen = false,
        )
    }
}

@Preview(name = "Failed")
@Composable
private fun PreviewEpisodeVideoLoadingIndicator7() {
    ProvideCompositionLocalsForPreview {
        EpisodeVideoLoadingIndicator(
            VideoLoadingState.ResolutionTimedOut,
            speedProvider = { Unspecified },
            optimizeForFullscreen = false,
        )
    }
}

@Preview(name = "Buffering - No Speed")
@Composable
private fun PreviewEpisodeVideoLoadingIndicator4() {
    ProvideCompositionLocalsForPreview {
        EpisodeVideoLoadingIndicator(
            successState(),
            speedProvider = { Unspecified },
            optimizeForFullscreen = false,
        )
    }
}
