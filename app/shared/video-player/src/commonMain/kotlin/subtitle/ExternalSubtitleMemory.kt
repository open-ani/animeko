/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 */

package me.him188.ani.app.videoplayer.subtitle

import org.openani.mediamp.source.MediaData

data class ExternalSubtitleBinding(val media: MediaData, val key: String)

data class RememberedSubtitle(val name: String, val bytes: ByteArray, val offsetMillis: Long)

data class RememberedSubtitles(val files: List<RememberedSubtitle>, val selectedName: String?)

interface ExternalSubtitleMemory {
    suspend fun load(key: String): RememberedSubtitles?
    suspend fun save(key: String, subtitles: RememberedSubtitles)
}
