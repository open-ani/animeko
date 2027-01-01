/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import me.him188.ani.app.videoplayer.localBackend
import org.openani.mediamp.MediampPlayer
import org.openani.mediamp.mpv.MpvMediampPlayer
import org.openani.mediamp.mpv.compose.MpvMediampPlayerSurface

@Composable
actual fun VideoPlayer(
    player: MediampPlayer,
    modifier: Modifier,
) {
    // 桌面端统一使用 mpv (mediamp-mpv) 后端.
    when (val backend = player.localBackend()) {
        is MpvMediampPlayer -> MpvMediampPlayerSurface(backend, modifier = modifier)
        else -> error("Unsupported desktop MediampPlayer: ${backend::class.qualifiedName}")
    }
}

@Composable
actual fun rememberNativeVideoAspectRatio(player: MediampPlayer): Float? = null

@Composable
actual fun rememberNativePlaybackBuffering(player: MediampPlayer): Boolean? = null
