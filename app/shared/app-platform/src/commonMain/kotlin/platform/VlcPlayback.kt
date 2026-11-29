/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.platform

/** Marks an original media file from a source that opts into native file playback. */
const val IOS_ORIGINAL_FILE_PLAYBACK_OPTION = "animeko:ios-original-file"

/** Native VLC controls. All calls and snapshots belong to the main dispatcher. */
interface VlcPlayback {
    /** Opens the full timeline; [startPositionMillis] is zero and resume positions use [seekTo]. */
    fun open(uri: String, headers: Map<String, String>, startPositionMillis: Long, playWhenReady: Boolean)
    fun snapshot(): VlcPlaybackSnapshot
    fun play()
    fun pause()
    fun stop()
    fun close()
    fun seekTo(positionMillis: Long, completion: () -> Unit)
    fun setRate(rate: Float)
    fun setVolume(volume: Float, muted: Boolean)
    /** fit=0, stretch=1, crop=2. */
    fun setAspectRatio(mode: Int)
    fun selectAudioTrack(id: Int)
    fun selectSubtitleTrack(id: Int)
    fun setSubtitleDelay(delayMillis: Long)
    fun addSubtitle(uri: String): Boolean
}

data class VlcTrack(val id: Int, val name: String)

/** status: idle=0, opening=1, ready=2, ended=3, error=4. Unknown duration is zero. */
data class VlcPlaybackSnapshot(
    val status: Int,
    val playWhenReady: Boolean,
    val buffering: Boolean,
    val positionMillis: Long,
    val durationMillis: Long,
    val rate: Float,
    val videoWidth: Int,
    val videoHeight: Int,
    val readBytes: Long,
    val decodedVideoFrames: Long,
    val decodedAudioFrames: Long,
    val droppedVideoFrames: Long,
    val droppedAudioBuffers: Long,
    val audioTracks: List<VlcTrack>,
    val subtitleTracks: List<VlcTrack>,
    val selectedAudioTrack: Int,
    val selectedSubtitleTrack: Int,
    /** Direct native playback fact, independent of the last cached state event. */
    val nativePlaying: Boolean = false,
)
