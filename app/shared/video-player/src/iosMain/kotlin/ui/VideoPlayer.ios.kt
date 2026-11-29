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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import me.him188.ani.app.platform.SwiftBridge
import me.him188.ani.app.platform.ISwiftVlcPlayer
import me.him188.ani.app.videoplayer.player.AniAVKitMediampPlayer
import me.him188.ani.app.videoplayer.player.AniVlcMediampPlayer
import me.him188.ani.app.videoplayer.player.AniIosMediampPlayer
import me.him188.ani.app.videoplayer.subtitle.LocalSubtitleAppearance
import me.him188.ani.app.videoplayer.subtitle.LocalSubtitleSafeArea
import org.openani.mediamp.MediampPlayer
import org.openani.mediamp.features.AspectRatioMode
import org.openani.mediamp.features.VideoAspectRatio
import platform.AVFoundation.AVPlayerLayer
import platform.UIKit.NSLayoutConstraint

/**
 * Displays a video player itself. There is no control bar or any other UI elements.
 *
 * The size of the video player is undefined by default. It may take the entire screen or vise versa.
 * Please apply a size [Modifier] to control the size of the video player.
 */
@OptIn(BetaInteropApi::class, ExperimentalForeignApi::class)
@Composable
actual fun VideoPlayer(
    player: MediampPlayer,
    modifier: Modifier
) {
    if (player is AniIosMediampPlayer) {
        val active by player.currentPlayer.collectAsState()
        VideoPlayer(active, modifier)
        return
    }
    if (player is AniVlcMediampPlayer) {
        val native = player.impl as ISwiftVlcPlayer
        val subtitleDelay = LocalSubtitleDelayMillis.current
        val selectedSubtitle by player.subtitleTracks!!.selected.collectAsState()
        LaunchedEffect(native, subtitleDelay, selectedSubtitle) { native.setSubtitleDelay(subtitleDelay) }
        UIKitView(factory = { native.view }, modifier = modifier)
        return
    }
    check(player is AniAVKitMediampPlayer) { "MediampPlayer in iOS must be AniAVKitMediampPlayer, but got $player" }

    val avPlayer = player.impl
    val subtitleText by player.subtitleText.collectAsState()
    val subtitleAppearance = LocalSubtitleAppearance.current
    val subtitleSafeArea = LocalSubtitleSafeArea.current
    val subtitleOverlay = remember(player) { IosSubtitleOverlay() }
    val nativeSubtitleStyle = remember(player) { IosNativeSubtitleStyle(avPlayer) }
    val enhancementMode by IosVideoLayerRegistry.enhancementMode(player).collectAsState()
    val aspectRatioMode by produceState(AspectRatioMode.FIT, player) {
        val feature = player.features[VideoAspectRatio.Key] ?: return@produceState
        feature.mode.collect { value = it }
    }

    key(player) {
        UIKitView(
            factory = {
                val view = SwiftBridge.createEnhancedPlayerView(avPlayer) {
                    IosVideoLayerRegistry.enhancementFailures(player).tryEmit(Unit)
                }
                view.addSubview(subtitleOverlay)
                NSLayoutConstraint.activateConstraints(
                    listOf(
                        subtitleOverlay.leadingAnchor.constraintEqualToAnchor(view.leadingAnchor, 0.0),
                        subtitleOverlay.trailingAnchor.constraintEqualToAnchor(view.trailingAnchor, 0.0),
                        subtitleOverlay.topAnchor.constraintEqualToAnchor(view.topAnchor),
                        subtitleOverlay.bottomAnchor.constraintEqualToAnchor(view.bottomAnchor, 0.0),
                    ),
                )
                IosVideoLayerRegistry.register(player, view.layer as AVPlayerLayer)
                view
            },
            modifier = modifier,
            update = { view ->
                subtitleOverlay.update(subtitleText, subtitleAppearance, subtitleSafeArea)
                nativeSubtitleStyle.update(subtitleAppearance, subtitleSafeArea, view.bounds.useContents { size.height })
                SwiftBridge.updateEnhancedPlayerView(
                    view,
                    enhancementMode.ordinal,
                    when (aspectRatioMode) {
                        AspectRatioMode.FIT -> 0
                        AspectRatioMode.STRETCH -> 1
                        AspectRatioMode.CROP -> 2
                    },
                )
                view.bringSubviewToFront(subtitleOverlay)
            },
            onRelease = { view ->
                IosVideoLayerRegistry.unregister(player)
                SwiftBridge.releaseEnhancedPlayerView(view)
            },
        )
    }
}
