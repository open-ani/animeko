/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

@file:OptIn(InternalMediampApi::class, InternalForInheritanceMediampApi::class, ExperimentalMediampApi::class)

package me.him188.ani.app.videoplayer.player

import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import me.him188.ani.app.platform.VlcPlayback
import me.him188.ani.app.platform.VlcPlaybackSnapshot
import me.him188.ani.app.platform.VlcTrack
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger
import org.openani.mediamp.AbstractMediampPlayer
import org.openani.mediamp.ExperimentalMediampApi
import org.openani.mediamp.InternalForInheritanceMediampApi
import org.openani.mediamp.InternalMediampApi
import org.openani.mediamp.MediaStatus
import org.openani.mediamp.OpenResult
import org.openani.mediamp.PlaybackErrorCode
import org.openani.mediamp.PlaybackException
import org.openani.mediamp.PlaybackSessionHandle
import org.openani.mediamp.TransportSnapshot
import org.openani.mediamp.features.AspectRatioMode
import org.openani.mediamp.features.AudioLevelController
import org.openani.mediamp.features.Buffering
import org.openani.mediamp.features.MediaMetadata
import org.openani.mediamp.features.NetworkStats
import org.openani.mediamp.features.PlaybackSpeed
import org.openani.mediamp.features.VideoAspectRatio
import org.openani.mediamp.features.buildPlayerFeatures
import org.openani.mediamp.metadata.AudioTrack
import org.openani.mediamp.metadata.MediaProperties
import org.openani.mediamp.metadata.SubtitleTrack
import org.openani.mediamp.metadata.TrackGroup
import org.openani.mediamp.metadata.TrackLabel
import org.openani.mediamp.source.MediaData
import org.openani.mediamp.source.UriMediaData

/** Adapts native VLC facts to Mediamp's session state machine. */
class AniVlcMediampPlayer(
    override val impl: VlcPlayback,
    parentCoroutineContext: CoroutineContext,
) : AbstractMediampPlayer(parentCoroutineContext) {
    private companion object {
        private val logger = logger<AniVlcMediampPlayer>()
    }

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob(parentCoroutineContext[Job]))
    private var session: PlaybackSessionHandle? = null
    private var polling: Job? = null
    private var appliedRate: Float? = null
    private var previousObservedRate: Float? = null
    private val clock = TimeSource.Monotonic.markNow()
    private var previousReadBytes = -1L
    private var previousReadTime = 0L
    private val downloadSpeed = MutableStateFlow(NetworkStats.UNKNOWN_SPEED)
    private val volume = MutableStateFlow(1f)
    private val muted = MutableStateFlow(false)
    private val aspectRatio = MutableStateFlow(AspectRatioMode.FIT)
    private val audio = VlcTracks(
        { track -> AudioTrack(track.id.toString(), track.id.toString(), track.name, listOf(TrackLabel(null, track.name))) },
        { it.id.toInt() },
        impl::selectAudioTrack,
    )
    private val subtitles = VlcTracks(
        { track -> SubtitleTrack(track.id.toString(), track.id.toString(), null, listOf(TrackLabel(null, track.name))) },
        { it.id.toInt() },
        impl::selectSubtitleTrack,
    )
    val nativeSnapshot = MutableStateFlow<VlcPlaybackSnapshot?>(null)
    private val playbackSpeed = machinePlaybackSpeed()

    override val features = buildPlayerFeatures {
        add(PlaybackSpeed, object : PlaybackSpeed by playbackSpeed {
            override fun set(speed: Float) {
                playbackSpeed.set(speed)
                val current = state.value
                if (current.mediaStatus == MediaStatus.Ready && current.playWhenReady && current.isBuffering) {
                    setRateImpl(playbackSpeed.value)
                }
            }
        })
        add(NetworkStats, object : NetworkStats {
            override val downloadSpeedBytesPerSecond = downloadSpeed
        })
        add(Buffering, object : Buffering {
            @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
            override val isBuffering = state.map { it.isBuffering }
            override val bufferedPercentage = MutableStateFlow(0)
            override val bufferedPositionMillis = MutableStateFlow(Buffering.UNKNOWN_POSITION)
        })
        add(AudioLevelController, object : AudioLevelController {
            override val volume = this@AniVlcMediampPlayer.volume
            override val maxVolume = 1f
            override val isMute = muted
            override fun setMute(mute: Boolean) {
                muted.value = mute
                impl.setVolume(volume.value, mute)
            }
            override fun setVolume(volume: Float) {
                this.volume.value = volume.coerceIn(0f, maxVolume)
                impl.setVolume(this.volume.value, muted.value)
            }
            override fun volumeUp(value: Float) = setVolume(volume.value + value)
            override fun volumeDown(value: Float) = setVolume(volume.value - value)
        })
        add(VideoAspectRatio, object : VideoAspectRatio {
            override val mode = aspectRatio
            override fun setMode(mode: AspectRatioMode) {
                aspectRatio.value = mode
                impl.setAspectRatio(mode.ordinal)
            }
        })
        add(MediaMetadata, object : MediaMetadata {
            override val audioTracks = audio
            override val subtitleTracks = subtitles
            override val chapters = null
        })
    }

    override suspend fun openImpl(
        data: MediaData,
        session: PlaybackSessionHandle,
        playWhenReady: Boolean,
        startPositionMillis: Long,
    ): OpenResult {
        val uri = data as? UriMediaData
            ?: throw PlaybackException(PlaybackErrorCode.IO, "VLC requires a URI media source")
        polling?.cancel()
        this.session = session
        previousObservedRate = null
        previousReadBytes = -1
        downloadSpeed.value = NetworkStats.UNKNOWN_SPEED
        try {
            // Resume seeks share the complete media timeline with audio, video and subtitles.
            val resumeSeek = startPositionMillis > 0
            impl.open(uri.uri, uri.headers, 0, playWhenReady && !resumeSeek)
            var ready = try {
                withTimeout(60_000) {
                    while (true) {
                        val snapshot = readNativeSnapshot()
                        nativeSnapshot.value = snapshot
                        if (snapshot.status == 4) throw playbackFailure()
                        if (snapshot.status == 2 || snapshot.status == 3) return@withTimeout snapshot
                        delay(50)
                    }
                    @Suppress("UNREACHABLE_CODE")
                    error("Unreachable")
                }
            } catch (timeout: TimeoutCancellationException) {
                throw PlaybackException(PlaybackErrorCode.IO, "VLC did not become ready within 60 seconds", timeout)
            }
            if (startPositionMillis > 0 && abs(ready.positionMillis - startPositionMillis) > 2_000) {
                try {
                    withTimeout(6_000) {
                        suspendCancellableCoroutine<Unit> { continuation ->
                            impl.seekTo(startPositionMillis) {
                                if (continuation.isActive) continuation.resume(Unit)
                            }
                        }
                    }
                } catch (timeout: TimeoutCancellationException) {
                    throw PlaybackException(PlaybackErrorCode.IO, "VLC did not complete the initial seek", timeout)
                }
                ready = readNativeSnapshot()
                if (ready.status == 4) throw playbackFailure()
                if (abs(ready.positionMillis - startPositionMillis) > 2_000) {
                    throw PlaybackException(PlaybackErrorCode.IO, "VLC did not reach the initial seek position")
                }
            }
            appliedRate = ready.rate
            if (resumeSeek && playWhenReady) {
                setRateImpl(playbackSpeed.value)
                impl.play()
                ready = readNativeSnapshot()
            }
            uri.extraFiles.subtitles.forEach { impl.addSubtitle(it.uri) }
            updateMetadata(ready)
            val pollJob = scope.launch {
                while (session.isValid) {
                    val snapshot = readNativeSnapshot()
                    nativeSnapshot.value = snapshot
                    updateMetadata(snapshot)
                    when (snapshot.status) {
                        3 -> session.notifyEnded()
                        4 -> {
                            session.notifyError(playbackFailure())
                            break
                        }
                        2 -> {
                            session.reportTransport(snapshot.transport())
                            session.notifyPosition(snapshot.positionMillis.coerceAtLeast(0))
                        }
                    }
                    session.notifyProperties(snapshot.properties())
                    if (uri.uri.startsWith("http")) updateDownloadSpeed(snapshot.readBytes)
                    delay(200)
                }
            }
            polling = pollJob
            return OpenResult(
                sessionResources = AutoCloseable { pollJob.cancel() },
                initialSnapshot = ready.transport(),
                initialProperties = ready.properties(),
                atEnd = ready.status == 3,
            )
        } catch (failure: Throwable) {
            if (this.session === session) {
                this.session = null
                impl.stop()
            }
            throw failure
        }
    }

    override fun playImpl() {
        impl.play()
        setRateImpl(playbackSpeed.value)
        session?.reportTransport(readNativeSnapshot().transport())
    }

    override fun pauseImpl() {
        impl.pause()
        session?.reportTransport(readNativeSnapshot().transport())
    }

    override fun seekImpl(positionMillis: Long, seekGeneration: Int) {
        val owner = session ?: return
        impl.seekTo(positionMillis) {
            val snapshot = readNativeSnapshot()
            owner.notifySeekCompleted(seekGeneration, snapshot.positionMillis, snapshot.transport())
        }
    }

    override fun setRateImpl(rate: Float) {
        if (appliedRate == rate) return
        logger.info { "VLC rate requested=$rate buffering=${state.value.isBuffering}" }
        impl.setRate(rate)
        appliedRate = rate
    }

    override fun stopImpl() {
        session = null
        polling?.cancel()
        polling = null
        appliedRate = null
        impl.stop()
        nativeSnapshot.value = null
        audio.update(emptyList(), -1)
        subtitles.update(emptyList(), -1)
        downloadSpeed.value = NetworkStats.UNKNOWN_SPEED
    }

    override fun closeImpl() {
        impl.close()
        scope.cancel()
    }

    private fun updateMetadata(snapshot: VlcPlaybackSnapshot) {
        nativeSnapshot.value = snapshot
        if (previousObservedRate != snapshot.rate) {
            previousObservedRate = snapshot.rate
            logger.info {
                "VLC rate observed=${snapshot.rate} position=${snapshot.positionMillis} " +
                        "buffering=${snapshot.buffering} audioFrames=${snapshot.decodedAudioFrames} " +
                        "videoFrames=${snapshot.decodedVideoFrames}"
            }
        }
        audio.update(snapshot.audioTracks, snapshot.selectedAudioTrack)
        subtitles.update(snapshot.subtitleTracks, snapshot.selectedSubtitleTrack)
    }

    private fun updateDownloadSpeed(bytes: Long) {
        val now = clock.elapsedNow().inWholeMilliseconds
        if (previousReadBytes < 0 || bytes < previousReadBytes) {
            previousReadBytes = bytes
            previousReadTime = now
            downloadSpeed.value = NetworkStats.UNKNOWN_SPEED
        } else if (now - previousReadTime >= 1_000) {
            downloadSpeed.value = (bytes - previousReadBytes) * 1_000 / (now - previousReadTime)
            previousReadBytes = bytes
            previousReadTime = now
        }
    }

    private fun playbackFailure() = PlaybackException(PlaybackErrorCode.IO, "VLC could not play the original media")

    /** Direct native playback establishes readiness when opening or terminal events lag. */
    private fun readNativeSnapshot(): VlcPlaybackSnapshot {
        val snapshot = impl.snapshot()
        return if (snapshot.nativePlaying && (snapshot.status == 1 || snapshot.status == 3)) {
            snapshot.copy(status = 2, buffering = snapshot.status != 1 && snapshot.buffering)
        } else snapshot
    }
}

private fun VlcPlaybackSnapshot.transport() = TransportSnapshot(playWhenReady, buffering)
private fun VlcPlaybackSnapshot.properties() = MediaProperties(
    durationMillis = durationMillis.takeIf { it > 0 },
    videoWidth = videoWidth.takeIf { it > 0 },
    videoHeight = videoHeight.takeIf { it > 0 },
)

@OptIn(InternalForInheritanceMediampApi::class)
private class VlcTracks<T>(
    private val convert: (VlcTrack) -> T,
    private val id: (T) -> Int,
    private val selectNative: (Int) -> Unit,
) : TrackGroup<T> {
    override val candidates = MutableStateFlow<List<T>>(emptyList())
    override val selected = MutableStateFlow<T?>(null)

    fun update(tracks: List<VlcTrack>, selectedId: Int) {
        candidates.value = tracks.filter { it.id >= 0 }.map(convert)
        selected.value = candidates.value.firstOrNull { id(it) == selectedId }
    }

    override fun select(track: T?): Boolean {
        if (track != null && track !in candidates.value) return false
        selectNative(track?.let(id) ?: -1)
        selected.value = track
        return true
    }
}
