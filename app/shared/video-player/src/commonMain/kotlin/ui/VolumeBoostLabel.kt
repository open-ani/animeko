/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.ui

import androidx.compose.runtime.Composable
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.video_player_off
import me.him188.ani.app.ui.lang.video_player_volume_boost_unavailable
import me.him188.ani.app.videoplayer.media.BoostLevel
import org.jetbrains.compose.resources.stringResource

@Composable
fun BoostLevel.label(available: Boolean = true): String = when {
    this == BoostLevel.OFF -> stringResource(Lang.video_player_off)
    !available -> stringResource(Lang.video_player_volume_boost_unavailable)
    else -> "+$decibels dB"
}
