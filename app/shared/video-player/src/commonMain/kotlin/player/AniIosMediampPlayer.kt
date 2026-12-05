/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

@file:OptIn(
    InternalMediampApi::class,
    InternalForInheritanceMediampApi::class,
    ExperimentalMediampApi::class,
    ExperimentalCoroutinesApi::class,
    ExperimentalForInheritanceCoroutinesApi::class,
    InternalCoroutinesApi::class,
)

package me.him188.ani.app.videoplayer.player

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.him188.ani.app.platform.IOS_ORIGINAL_FILE_PLAYBACK_OPTION
import org.openani.mediamp.ExperimentalMediampApi
import org.openani.mediamp.InternalForInheritanceMediampApi
import org.openani.mediamp.InternalMediampApi
import org.openani.mediamp.MediampPlayer
import org.openani.mediamp.PlaybackEvent
import org.openani.mediamp.features.AspectRatioMode
import org.openani.mediamp.features.AudioLevelController
import org.openani.mediamp.features.Buffering
import org.openani.mediamp.features.MediaMetadata
import org.openani.mediamp.features.NetworkStats
import org.openani.mediamp.features.PlaybackSpeed
import org.openani.mediamp.features.VideoAspectRatio
import org.openani.mediamp.features.buildPlayerFeatures
import org.openani.mediamp.metadata.AudioTrack
import org.openani.mediamp.metadata.SubtitleTrack
import org.openani.mediamp.metadata.TrackGroup
import org.openani.mediamp.source.MediaData

/** Keeps web playback on AVKit and routes explicitly marked original files to mpv. */
class AniIosMediampPlayer(
    val avkit: MediampPlayer,
    private val createMpv: () -> MediampPlayer,
    parentCoroutineContext: CoroutineContext,
) : MediampPlayer by avkit {
    val currentPlayer = MutableStateFlow(avkit)
    private val scope = CoroutineScope(parentCoroutineContext + SupervisorJob(parentCoroutineContext[Job]) + avkit.mainDispatcher)
    private var mpv: MediampPlayer? = null
    private var closed = false
    override val impl get() = currentPlayer.value.impl
    override val state = switchingState { it.state }
    override val mediaData = switchingState { it.mediaData }
    override val mediaProperties = switchingState { it.mediaProperties }
    override val currentPositionMillis = switchingState { it.currentPositionMillis }
    override val playbackProgress = currentPlayer.flatMapLatest { it.playbackProgress }
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override val playbackState = switchingState { it.playbackState }
    override val events = MutableSharedFlow<PlaybackEvent>(extraBufferCapacity = 64)
    private val rate = MutableStateFlow(1f)
    private val volume = MutableStateFlow(1f)
    private val muted = MutableStateFlow(false)
    private val aspect = MutableStateFlow(AspectRatioMode.FIT)

    init { forwardEvents(avkit) }

    override val features = buildPlayerFeatures {
        add(PlaybackSpeed, object : PlaybackSpeed {
            override val valueFlow = rate
            override val value get() = rate.value
            override fun set(speed: Float) {
                rate.value = speed.coerceAtLeast(0.1f)
                currentPlayer.value.features[PlaybackSpeed]?.set(rate.value)
            }
        })
        add(AudioLevelController, object : AudioLevelController {
            override val volume = this@AniIosMediampPlayer.volume
            override val maxVolume = 1f
            override val isMute = muted
            override fun setMute(mute: Boolean) {
                muted.value = mute
                currentPlayer.value.features[AudioLevelController]?.setMute(mute)
            }
            override fun setVolume(volume: Float) {
                this.volume.value = volume.coerceIn(0f, 1f)
                currentPlayer.value.features[AudioLevelController]?.setVolume(this.volume.value)
            }
            override fun volumeUp(value: Float) = setVolume(volume.value + value)
            override fun volumeDown(value: Float) = setVolume(volume.value - value)
        })
        add(VideoAspectRatio, object : VideoAspectRatio {
            override val mode = aspect
            override fun setMode(mode: AspectRatioMode) {
                aspect.value = mode
                currentPlayer.value.features[VideoAspectRatio]?.setMode(mode)
            }
        })
        add(Buffering, object : Buffering {
            @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
            override val isBuffering = state.map { it.isBuffering }
            override val bufferedPercentage = currentPlayer.flatMapLatest { it.features[Buffering]?.bufferedPercentage ?: flowOf(0) }
            override val bufferedPositionMillis = currentPlayer.flatMapLatest {
                it.features[Buffering]?.bufferedPositionMillis ?: flowOf(Buffering.UNKNOWN_POSITION)
            }
        })
        add(NetworkStats, object : NetworkStats {
            override val downloadSpeedBytesPerSecond = currentPlayer.flatMapLatest {
                it.features[NetworkStats]?.downloadSpeedBytesPerSecond ?: flowOf(NetworkStats.UNKNOWN_SPEED)
            }
        })
        add(MediaMetadata, object : MediaMetadata {
            override val audioTracks = switchingTracks<AudioTrack> { it.features[MediaMetadata]?.audioTracks }
            override val subtitleTracks = switchingTracks<SubtitleTrack> { it.features[MediaMetadata]?.subtitleTracks }
            override val chapters = currentPlayer.flatMapLatest { it.features[MediaMetadata]?.chapters ?: flowOf(emptyList()) }
        })
    }

    override suspend fun setMediaData(data: MediaData, playWhenReady: Boolean, startPositionMillis: Long) {
        withContext(mainDispatcher) {
            if (closed) {
                data.close()
                return@withContext
            }
            val next = if (IOS_ORIGINAL_FILE_PLAYBACK_OPTION in data.options) {
                mpv ?: createMpv().also { mpv = it; forwardEvents(it) }
            } else avkit
            if (currentPlayer.value !== next) {
                currentPlayer.value.stopPlayback()
                currentPlayer.value = next
                next.features[PlaybackSpeed]?.set(rate.value)
                next.features[AudioLevelController]?.let {
                    it.setVolume(volume.value)
                    it.setMute(muted.value)
                }
                next.features[VideoAspectRatio]?.setMode(aspect.value)
            }
            next.setMediaData(data, playWhenReady, startPositionMillis)
        }
    }

    override fun play() = currentPlayer.value.play()
    override fun pause() = currentPlayer.value.pause()
    override fun seekTo(positionMillis: Long) = currentPlayer.value.seekTo(positionMillis)
    override fun skip(deltaMillis: Long) = currentPlayer.value.skip(deltaMillis)
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun resume() = currentPlayer.value.resume()
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun getCurrentPlaybackState() = currentPlayer.value.getCurrentPlaybackState()
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun getCurrentPositionMillis() = currentPlayer.value.getCurrentPositionMillis()
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun getCurrentMediaProperties() = currentPlayer.value.getCurrentMediaProperties()
    override fun stopPlayback() = currentPlayer.value.stopPlayback()
    override fun close() {
        scope.launch {
            if (closed) return@launch
            closed = true
            avkit.close()
            mpv?.close()
            scope.cancel()
        }
    }

    private fun forwardEvents(player: MediampPlayer) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            player.events.collect { if (currentPlayer.value === player) events.emit(it) }
        }
    }

    private fun <T> switchingState(select: (MediampPlayer) -> StateFlow<T>): StateFlow<T> = object : StateFlow<T> {
        override val value get() = select(currentPlayer.value).value
        override val replayCache get() = listOf(value)
        override suspend fun collect(collector: FlowCollector<T>): Nothing {
            currentPlayer.flatMapLatest { select(it) }.distinctUntilChanged().collect(collector)
            awaitCancellation()
        }
    }

    private fun <T> switchingTracks(tracksFor: (MediampPlayer) -> TrackGroup<T>?): TrackGroup<T> = object : TrackGroup<T> {
        private val emptySelection = MutableStateFlow<T?>(null)
        override val selected = switchingState { tracksFor(it)?.selected ?: emptySelection }
        override val candidates: Flow<List<T>> = currentPlayer.flatMapLatest { tracksFor(it)?.candidates ?: flowOf(emptyList()) }
        override fun select(track: T?): Boolean = tracksFor(currentPlayer.value)?.select(track) ?: false
    }
}
