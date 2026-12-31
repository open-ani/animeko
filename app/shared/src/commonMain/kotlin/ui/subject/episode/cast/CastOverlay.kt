/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode.cast

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.video_player_cast_casting_to
import me.him188.ani.app.ui.lang.video_player_cast_danmaku_hint
import me.him188.ani.app.ui.lang.video_player_cast_relay_hint
import me.him188.ani.app.ui.lang.video_player_cast_stop
import me.him188.ani.app.ui.lang.video_player_cast_switch_device
import org.jetbrains.compose.resources.stringResource

internal const val TAG_CAST_STATUS = "CastStatus"
internal const val TAG_CAST_STATUS_SWITCH_DEVICE = "CastStatusSwitchDevice"
internal const val TAG_CAST_STATUS_STOP = "CastStatusStop"

/**
 * 投屏期间盖在视频画面上的底色. 本机播放器此时没有加载媒体, 否则会露出上一帧画面或空白的视频表面.
 */
@Composable
internal fun CastBackdrop(modifier: Modifier = Modifier) {
    Box(modifier.background(Color.Black))
}

/**
 * 投屏期间显示在播放器中央的状态: 投屏到哪台设备, 以及换设备与退出投屏的入口.
 * 加载进度与错误仍由播放器原有的加载提示显示.
 *
 * @param isRelaying 视频由本机转发, 此时提示用户保持应用运行.
 * @param hasDanmaku 弹幕由本机画进了视频, 同样需要保持应用运行.
 */
@Composable
internal fun CastStatus(
    deviceName: String,
    isRelaying: Boolean,
    hasDanmaku: Boolean,
    onClickSwitchDevice: () -> Unit,
    onClickStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.testTag(TAG_CAST_STATUS).padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Rounded.CastConnected,
                contentDescription = null,
                Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                stringResource(Lang.video_player_cast_casting_to, deviceName),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (isRelaying || hasDanmaku) {
            Text(
                stringResource(
                    if (hasDanmaku) Lang.video_player_cast_danmaku_hint else Lang.video_player_cast_relay_hint,
                ),
                Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClickSwitchDevice, Modifier.testTag(TAG_CAST_STATUS_SWITCH_DEVICE)) {
                Text(stringResource(Lang.video_player_cast_switch_device))
            }
            TextButton(onClickStop, Modifier.testTag(TAG_CAST_STATUS_STOP)) {
                Text(stringResource(Lang.video_player_cast_stop))
            }
        }
    }
}
