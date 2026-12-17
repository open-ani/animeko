/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import me.him188.ani.app.data.models.preference.SubtitleTextConversion
import me.him188.ani.app.videoplayer.subtitle.AssSubtitlePresentation
import me.him188.ani.app.videoplayer.subtitle.LocalNativeAssOverlay
import me.him188.ani.app.videoplayer.subtitle.LocalSelectedExternalSubtitle
import me.him188.ani.app.videoplayer.subtitle.LocalSubtitleAppearance
import me.him188.ani.app.videoplayer.subtitle.LocalSubtitleDelayMillis
import me.him188.ani.app.videoplayer.subtitle.LocalSubtitleTextConversion
import me.him188.ani.app.videoplayer.subtitle.MpvAssSource
import me.him188.ani.app.videoplayer.subtitle.SubtitleTextOverlay
import me.him188.ani.app.videoplayer.subtitle.editedAssTrackTitle
import me.him188.ani.app.videoplayer.subtitle.mpvAssCodecs
import me.him188.ani.app.videoplayer.subtitle.rememberEditedAss
import org.openani.mediamp.MediampPlayer
import org.openani.mediamp.features.subtitleTracks
import org.openani.mediamp.mpv.MPVHandle
import org.openani.mediamp.mpv.MpvMediampPlayer
import org.openani.mediamp.mpv.compose.MpvMediampPlayerSurface
import org.openani.mediamp.source.UriMediaData

@Composable
actual fun VideoPlayer(
    player: MediampPlayer,
    modifier: Modifier,
) {
    // 桌面端统一使用 mpv (mediamp-mpv) 后端.
    when (player) {
        is MpvMediampPlayer -> Box(modifier) {
            MpvMediampPlayerSurface(player, modifier = Modifier.fillMaxSize())
            MpvSubtitleOverlay(player)
        }
        else -> error("Unsupported desktop MediampPlayer: ${player::class.qualifiedName}")
    }
}

@Composable
private fun MpvSubtitleOverlay(player: MpvMediampPlayer) {
    val handle = remember(player) { player.impl as MPVHandle }
    val appearance = LocalSubtitleAppearance.current
    val scale = appearance.effectiveFontScale
    val subtitleDelay = LocalSubtitleDelayMillis.current
    val conversion = LocalSubtitleTextConversion.current
    val selected = player.subtitleTracks?.selected?.collectAsState()?.value
    val media by player.mediaData.collectAsState()
    val imported = LocalSelectedExternalSubtitle.current?.takeIf { it.media === media }
    val nativeOverlay = LocalNativeAssOverlay.current
    val presentation = AssSubtitlePresentation(appearance, conversion)
    val source = remember(handle, media, selected, presentation.needsEditedScript) {
        if (selected == null || !presentation.needsEditedScript ||
            handle.getPropertyString("current-tracks/sub/codec") !in mpvAssCodecs
        ) null else {
            handle.getPropertyString("current-tracks/sub/external-filename")?.takeIf { it.isNotBlank() }
                ?.let { MpvAssSource(it) }
                ?: handle.getPropertyLongOrNull("current-tracks/sub/ff-index")?.takeIf { it >= 0 }?.let { index ->
                    ((media as? UriMediaData)?.uri ?: handle.getPropertyString("path"))
                        ?.let { MpvAssSource(it, index.toInt()) }
                }
        }
    }
    val edited = rememberEditedAss(media, source, presentation, imported)
    val editedRenderer = remember(handle) { MpvEditedAssTrack(handle) }
    var text by remember(player) { mutableStateOf("") }
    DisposableEffect(handle) {
        val visibility = handle.getPropertyBoolean("sub-visibility")
        val fontScale = handle.getPropertyDouble("sub-scale")
        val offset = handle.getPropertyDouble("sub-delay")
        onDispose {
            nativeOverlay?.subtitle = null
            editedRenderer.update(null)
            runCatching {
                handle.setPropertyBoolean("sub-visibility", visibility)
                handle.setPropertyDouble("sub-scale", fontScale)
                handle.setPropertyDouble("sub-delay", offset)
            }
        }
    }
    LaunchedEffect(handle, scale) { handle.setPropertyDouble("sub-scale", scale.toDouble()) }
    LaunchedEffect(handle, subtitleDelay) {
        handle.setPropertyDouble("sub-delay", subtitleDelay / 1000.0)
        editedRenderer.delayMillis = subtitleDelay
        if (editedRenderer.rendering) handle.setPropertyDouble("secondary-sub-delay", subtitleDelay / 1000.0)
    }
    LaunchedEffect(handle, media, conversion, selected, imported, appearance.requiresTextOverlay, presentation.keepsScript, edited) {
        text = ""
        editedRenderer.update(edited)
        nativeOverlay?.subtitle = imported.takeIf { editedRenderer.rendering }
        val useTextOverlay = conversion != SubtitleTextConversion.ORIGINAL || appearance.requiresTextOverlay
        if (editedRenderer.rendering || (presentation.keepsScript && !useTextOverlay)) {
            return@LaunchedEffect
        }
        val reader = MpvSubtitleReader(handle, presentation.keepsScript)
        try {
            while (isActive) {
                text = reader.read(useTextOverlay, forcePlainAss = !presentation.keepsScript)
                delay(50)
            }
        } finally {
            text = ""
            reader.close()
        }
    }
    SubtitleTextOverlay(if (selected == null) "" else text)
}

internal class MpvEditedAssTrack(private val handle: MPVHandle) {
    private var trackId: Int? = null
    private var originalVisibility: Boolean? = null
    private var currentScript: String? = null
    var delayMillis = 0L
    val rendering get() = trackId != null

    fun update(script: String?) {
        if (script == currentScript) return
        val previous = trackId
        if (script == null) {
            if (previous != null) {
                removeIfPresent(previous)
                originalVisibility?.let { handle.setPropertyBoolean("sub-visibility", it) }
            }
            trackId = null
            originalVisibility = null
            currentScript = null
            return
        }
        if (!handle.command("sub-add", "memory://$script", "auto", editedAssTrackTitle)) return
        val next = editedTrackIds().lastOrNull { it != previous } ?: return
        handle.setPropertyString("secondary-sub-ass-override", "no")
        handle.setPropertyDouble("secondary-sub-delay", delayMillis / 1000.0)
        handle.setPropertyDouble("secondary-sub-pos", 100.0)
        handle.setPropertyInt("secondary-sid", next)
        handle.setPropertyBoolean("secondary-sub-visibility", true)
        if (previous == null) originalVisibility = handle.getPropertyBoolean("sub-visibility")
        handle.setPropertyBoolean("sub-visibility", false)
        trackId = next
        currentScript = script
        previous?.let(::removeIfPresent)
    }

    private fun removeIfPresent(id: Int) {
        if (id in editedTrackIds()) handle.command("sub-remove", id.toString())
    }

    private fun editedTrackIds(): List<Int> {
        return (0 until handle.getPropertyInt("track-list/count")).mapNotNull { index ->
            if (handle.getPropertyString("track-list/$index/type") == "sub" &&
                handle.getPropertyString("track-list/$index/title") == editedAssTrackTitle
            ) handle.getPropertyInt("track-list/$index/id") else null
        }
    }
}

/** 为应用字幕层读取文本。位图轨道及保留排版的 ASS/SSA 轨道由 mpv 渲染。 */
internal class MpvSubtitleReader(
    private val handle: MPVHandle,
    private val preserveAssLayout: Boolean = true,
) : AutoCloseable {
    private val originalVisibility = handle.getPropertyBoolean("sub-visibility")

    fun read(useTextOverlay: Boolean, forcePlainAss: Boolean = false): String {
        val count = handle.getPropertyInt("track-list/count")
        val selected = (0 until count).firstOrNull { index ->
            handle.getPropertyString("track-list/$index/type") == "sub" &&
                    handle.getPropertyBoolean("track-list/$index/selected")
        }
        val codec = selected?.let { handle.getPropertyString("track-list/$it/codec") }
        val active = (useTextOverlay || forcePlainAss && codec in assSubtitleCodecs) && codec != null && codec !in bitmapSubtitleCodecs &&
                (!preserveAssLayout || codec !in assSubtitleCodecs)
        handle.setPropertyBoolean("sub-visibility", if (active) false else originalVisibility)
        return if (active) handle.getPropertyString("sub-text").orEmpty() else ""
    }

    override fun close() {
        runCatching { handle.setPropertyBoolean("sub-visibility", originalVisibility) }
    }
}

private val bitmapSubtitleCodecs = setOf("dvd_subtitle", "hdmv_pgs_subtitle", "dvb_subtitle", "xsub")
private val assSubtitleCodecs = setOf("ass", "ssa")
