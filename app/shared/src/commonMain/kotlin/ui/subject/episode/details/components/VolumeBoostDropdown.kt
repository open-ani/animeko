/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode.details.components

import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.video_player_volume_boost
import me.him188.ani.app.videoplayer.media.BoostLevel
import me.him188.ani.app.videoplayer.media.VolumeBoost
import me.him188.ani.app.videoplayer.ui.label
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun VolumeBoostDropdown(
    volumeBoost: VolumeBoost,
    showDropdown: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    DropdownMenu(
        expanded = showDropdown,
        onDismissRequest = onDismissRequest,
        modifier = modifier.heightIn(max = 320.dp),
    ) {
        val state by volumeBoost.boostState.collectAsState()
        PlayerOptionMenuTitle(stringResource(Lang.video_player_volume_boost))
        for (level in BoostLevel.entries) {
            PlayerOptionMenuItem(
                text = level.label(),
                selected = level == state.level,
                onClick = {
                    volumeBoost.setBoostLevel(level)
                    onDismissRequest()
                },
            )
        }
    }
}
