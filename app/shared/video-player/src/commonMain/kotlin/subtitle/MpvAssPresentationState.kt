/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 * https://github.com/open-ani/animeko/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.subtitle

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal const val editedAssTrackTitle = "Animeko ASS presentation"

internal class NativeAssOverlay {
    var subtitle by mutableStateOf<ExternalSubtitle?>(null)
}

internal val LocalNativeAssOverlay = compositionLocalOf<NativeAssOverlay?> { null }
val LocalSelectedExternalSubtitle = compositionLocalOf<ExternalSubtitle?> { null }

@Composable
fun ExternalSubtitlePresentation(content: @Composable () -> Unit) {
    val state = remember { NativeAssOverlay() }
    CompositionLocalProvider(LocalNativeAssOverlay provides state, content = content)
}

@Composable
internal fun rememberEditedAss(
    media: Any?,
    source: MpvAssSource?,
    presentation: AssSubtitlePresentation,
    imported: ExternalSubtitle? = null,
): String? {
    val importedAss = imported?.takeIf {
        presentation.keepsScript && it.name.substringAfterLast('.').lowercase() in mpvAssCodecs
    }
    val importedScript by produceState<Pair<ExternalSubtitle, String>?>(null, importedAss) {
        if (importedAss != null) value = withContext(Dispatchers.Default) {
            runCatching { decodeAss(importedAss.bytes) }.getOrNull()?.let { importedAss to it }
        }
    }
    val requestedSource = source.takeIf { presentation.needsEditedScript }
    val original by produceState<LoadedAss?>(null, media, requestedSource) {
        if (requestedSource != null && (value?.source != requestedSource || value?.media !== media)) {
            value = requestedSource.read()?.let { LoadedAss(media, requestedSource, it) }
        }
    }
    val raw = if (importedAss != null) importedScript?.takeIf { it.first === importedAss }?.second
    else original?.takeIf { it.media === media && it.source == requestedSource }?.script
    val shouldEdit = presentation.needsEditedScript && (requestedSource != null || importedAss != null)
    val styled by produceState<EditedAss?>(null, media, raw, presentation) {
        if (raw != null && shouldEdit) {
            delay(100)
            value = withContext(Dispatchers.Default) { EditedAss(raw, presentation.apply(raw)) }
        }
    }
    // Keep the current style visible while a new setting is being applied to the same track.
    return if (shouldEdit) styled?.takeIf { it.source == raw }?.script
    else raw.takeIf { importedAss != null }
}

private data class LoadedAss(val media: Any?, val source: MpvAssSource, val script: String)
private data class EditedAss(val source: String, val script: String)
