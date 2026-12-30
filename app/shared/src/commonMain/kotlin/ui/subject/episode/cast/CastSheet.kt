/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode.cast

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import me.him188.ani.app.domain.cast.CastDevice
import me.him188.ani.app.platform.LocalContext
import me.him188.ani.app.ui.foundation.layout.desktopTitleBarPadding
import me.him188.ani.app.ui.foundation.layout.limitUnboundedSizeToWindow
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.subject_episode_close
import me.him188.ani.app.ui.lang.video_player_cast
import me.him188.ani.app.ui.lang.video_player_cast_always_relay
import me.him188.ani.app.ui.lang.video_player_cast_always_relay_description
import me.him188.ani.app.ui.lang.video_player_cast_check_permission
import me.him188.ani.app.ui.lang.video_player_cast_connected
import me.him188.ani.app.ui.lang.video_player_cast_danmaku
import me.him188.ani.app.ui.lang.video_player_cast_danmaku_description
import me.him188.ani.app.ui.lang.video_player_cast_devices
import me.him188.ani.app.ui.lang.video_player_cast_limitations
import me.him188.ani.app.ui.lang.video_player_cast_limitations_subtitles
import me.him188.ani.app.ui.lang.video_player_cast_no_devices
import me.him188.ani.app.ui.lang.video_player_cast_open_settings
import me.him188.ani.app.ui.lang.video_player_cast_permission_required
import me.him188.ani.app.ui.lang.video_player_cast_searching
import me.him188.ani.app.ui.lang.video_player_cast_stop
import me.him188.ani.app.ui.lang.video_player_cast_volume
import me.him188.ani.app.ui.subject.episode.video.components.EpisodeVideoSideSheets
import me.him188.ani.app.ui.subject.episode.video.settings.SideSheetLayout
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

internal const val TAG_CAST_SHEET = "CastSheet"
internal const val TAG_CAST_DEVICE_ITEM = "CastDeviceItem"
internal const val TAG_CAST_STOP = "CastStop"
internal const val TAG_CAST_ALWAYS_RELAY = "CastAlwaysRelay"
internal const val TAG_CAST_DANMAKU = "CastDanmaku"
internal const val TAG_CAST_VOLUME = "CastVolume"
internal const val TAG_CAST_GRANT_PERMISSION = "CastGrantPermission"
internal const val TAG_CAST_CHECK_PERMISSION = "CastCheckPermission"

/** 搜索了这么久仍然没有设备, 才提示用户检查访问局域网的权限. */
internal val CAST_PERMISSION_HINT_DELAY = 5.seconds

/**
 * 选择投屏设备的界面: 全屏时是侧边栏, 否则是底部弹窗.
 *
 * 显示期间持续搜索设备. 选中设备后开始投屏并关闭本界面.
 */
@Suppress("UnusedReceiverParameter")
@Composable
fun EpisodeVideoSideSheets.CastSheet(
    state: EpisodeCastState,
    expanded: Boolean,
    onDismissRequest: () -> Unit,
) {
    val context = LocalContext.current
    // null: 正在请求权限. 不需要授权的系统上请求立即返回 true
    var permissionGranted by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(state) {
        permissionGranted = state.requestLocalNetworkPermission(context)
    }
    // 用户去系统设置里授权后回到应用
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (permissionGranted == false && state.hasLocalNetworkPermission(context)) {
            permissionGranted = true
        }
    }

    val castingDevice by state.device.collectAsStateWithLifecycle()
    // 有权限后才开始搜索: 没有权限时系统会拒绝搜索用的组播报文
    val devices by remember(state, permissionGranted) {
        if (permissionGranted == true) state.discoveredDevices else flowOf(emptyList())
    }.collectAsStateWithLifecycle(emptyList())
    val castPlayer by state.castPlayer.collectAsStateWithLifecycle()
    val volume by remember(castPlayer) { castPlayer?.volume ?: flowOf(null) }.collectAsStateWithLifecycle(null)
    val alwaysRelay by state.alwaysRelay.collectAsStateWithLifecycle(false)
    val danmaku by state.danmaku.collectAsStateWithLifecycle(false)
    val danmakuSupported by state.danmakuSupported.collectAsStateWithLifecycle(false)

    val content: @Composable () -> Unit = {
        CastSheetContent(
            castingDevice = castingDevice,
            devices = devices,
            volume = volume,
            alwaysRelay = alwaysRelay,
            danmaku = danmaku,
            danmakuSupported = danmakuSupported,
            permissionDenied = permissionGranted == false,
            permissionUnknown = state.mayLackLocalNetworkPermission,
            onClickDevice = {
                state.cast(it)
                onDismissRequest()
            },
            onStopCasting = {
                state.stopCasting()
                onDismissRequest()
            },
            onVolumeChange = { castPlayer?.setVolume(it) },
            onAlwaysRelayChange = state::setAlwaysRelay,
            onDanmakuChange = state::setDanmaku,
            onRequestPermission = { state.openPermissionSettings(context) },
            Modifier.testTag(TAG_CAST_SHEET),
        )
    }

    if (expanded) {
        SideSheetLayout(
            title = { Text(stringResource(Lang.video_player_cast)) },
            onDismissRequest = onDismissRequest,
            closeButton = {
                IconButton(onClick = onDismissRequest) {
                    Icon(Icons.Rounded.Close, contentDescription = stringResource(Lang.subject_episode_close))
                }
            },
        ) {
            content()
        }
    } else {
        ModalBottomSheet(
            onDismissRequest = onDismissRequest,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false),
            // iOS 的弹窗图层有时用无限高度测量 sheet; fillMaxHeight 不限制无限的高度, 里面的设备列表 (verticalScroll) 会因此闪退.
            modifier = Modifier
                .limitUnboundedSizeToWindow(fillUnboundedHeight = true)
                .desktopTitleBarPadding()
                .statusBarsPadding(),
        ) {
            Box(Modifier.fillMaxWidth().fillMaxHeight(0.6f)) {
                content()
            }
        }
    }
}

/**
 * @param castingDevice 正在投屏到的设备.
 * @param volume 正在投屏的设备的音量 (`0..100`), 不支持调节或尚未取得时为 `null`.
 * @param danmaku 设置项 "在电视上显示弹幕" 的值.
 * @param danmakuSupported 本机能否把弹幕画进视频. 不能时不显示这个设置项, 并说明电视上没有弹幕.
 * @param permissionDenied 用户拒绝了访问局域网的权限, 此时无法搜索设备.
 * @param permissionUnknown 系统不告诉应用用户是否允许了访问局域网. 搜不到设备时提示用户去系统设置里检查.
 * @param onRequestPermission 用户想要到系统设置里授权.
 */
@Composable
internal fun CastSheetContent(
    castingDevice: CastDevice?,
    devices: List<CastDevice>,
    volume: Int?,
    alwaysRelay: Boolean,
    danmaku: Boolean,
    danmakuSupported: Boolean,
    permissionDenied: Boolean,
    permissionUnknown: Boolean,
    onClickDevice: (CastDevice) -> Unit,
    onStopCasting: () -> Unit,
    onVolumeChange: (Int) -> Unit,
    onAlwaysRelayChange: (Boolean) -> Unit,
    onDanmakuChange: (Boolean) -> Unit,
    onRequestPermission: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 侧边栏与底部弹窗各有自己的背景色, 列表项不再另铺背景
    val listItemColors = ListItemDefaults.colors(containerColor = Color.Transparent)
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(Lang.video_player_cast_devices),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            if (!permissionDenied) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            }
        }

        // 正在投屏的设备始终列出, 即使这一轮没有搜到它
        val listedDevices = remember(devices, castingDevice) {
            if (castingDevice == null || devices.any { it.id == castingDevice.id }) {
                devices
            } else {
                listOf(castingDevice) + devices
            }
        }
        for (device in listedDevices) {
            val isCasting = device.id == castingDevice?.id
            ListItem(
                headlineContent = { Text(device.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier.testTag(TAG_CAST_DEVICE_ITEM).clickable { onClickDevice(device) },
                supportingContent = {
                    Text(
                        if (isCasting) stringResource(Lang.video_player_cast_connected) else device.model ?: device.host,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingContent = { Icon(Icons.Rounded.Tv, contentDescription = null) },
                trailingContent = if (isCasting) {
                    { Icon(Icons.Rounded.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary) }
                } else {
                    null
                },
                colors = listItemColors,
            )
        }

        when {
            permissionDenied -> {
                Column(
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        stringResource(Lang.video_player_cast_permission_required),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Button(onRequestPermission, Modifier.testTag(TAG_CAST_GRANT_PERMISSION)) {
                        Text(stringResource(Lang.video_player_cast_open_settings))
                    }
                }
            }

            listedDevices.isEmpty() -> {
                Column(
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        stringResource(Lang.video_player_cast_searching),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        stringResource(Lang.video_player_cast_no_devices),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    // 设备通常一两秒内就会应答. 过一会儿仍然一台都没有, 才值得怀疑是没有权限
                    var searchedForAWhile by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) {
                        delay(CAST_PERMISSION_HINT_DELAY)
                        searchedForAWhile = true
                    }
                    if (permissionUnknown && searchedForAWhile) {
                        Text(
                            stringResource(Lang.video_player_cast_check_permission),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(onRequestPermission, Modifier.testTag(TAG_CAST_CHECK_PERMISSION)) {
                            Text(stringResource(Lang.video_player_cast_open_settings))
                        }
                    }
                }
            }
        }

        if (castingDevice != null) {
            if (volume != null) {
                // 拖动时只更新滑块, 松手才发给设备: 每次调节都是一次网络请求
                var dragging by remember { mutableStateOf(false) }
                var draggingValue by remember { mutableFloatStateOf(0f) }
                val volumeText = stringResource(Lang.video_player_cast_volume)
                Row(
                    Modifier.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = volumeText)
                    Slider(
                        value = if (dragging) draggingValue else volume.toFloat(),
                        onValueChange = {
                            dragging = true
                            draggingValue = it
                        },
                        onValueChangeFinished = {
                            onVolumeChange(draggingValue.roundToInt())
                            dragging = false
                        },
                        valueRange = 0f..100f,
                        modifier = Modifier.weight(1f).testTag(TAG_CAST_VOLUME),
                    )
                }
            }
            OutlinedButton(
                onStopCasting,
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag(TAG_CAST_STOP),
            ) {
                Text(stringResource(Lang.video_player_cast_stop))
            }
        }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))

        if (danmakuSupported) {
            ListItem(
                headlineContent = { Text(stringResource(Lang.video_player_cast_danmaku)) },
                modifier = Modifier.clickable { onDanmakuChange(!danmaku) },
                supportingContent = { Text(stringResource(Lang.video_player_cast_danmaku_description)) },
                trailingContent = {
                    Switch(
                        checked = danmaku,
                        onCheckedChange = onDanmakuChange,
                        Modifier.testTag(TAG_CAST_DANMAKU),
                    )
                },
                colors = listItemColors,
            )
        }
        ListItem(
            headlineContent = { Text(stringResource(Lang.video_player_cast_always_relay)) },
            modifier = Modifier.clickable { onAlwaysRelayChange(!alwaysRelay) },
            supportingContent = { Text(stringResource(Lang.video_player_cast_always_relay_description)) },
            trailingContent = {
                Switch(
                    checked = alwaysRelay,
                    onCheckedChange = onAlwaysRelayChange,
                    Modifier.testTag(TAG_CAST_ALWAYS_RELAY),
                )
            },
            colors = listItemColors,
        )

        Text(
            stringResource(
                if (danmakuSupported) Lang.video_player_cast_limitations_subtitles else Lang.video_player_cast_limitations,
            ),
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
