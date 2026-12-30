/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.player

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import me.him188.ani.app.domain.cast.isCastDeviceUnreachable
import me.him188.ani.app.domain.episode.MediaLoadListener
import me.him188.ani.app.domain.episode.MediaLoadPhase
import me.him188.ani.app.domain.media.selector.PlaybackSourceMemory
import org.openani.mediamp.MediaStatus
import org.openani.mediamp.MediampPlayer
import org.openani.mediamp.PlaybackErrorCode
import org.openani.mediamp.PlaybackEvent
import org.openani.mediamp.PlaybackException
import org.openani.mediamp.features.PlaybackSpeed
import kotlin.math.roundToLong
import kotlin.time.Duration
import kotlin.time.TimeSource

/** 只在本次加载 Ready 后观察播放进度与错误。选择或剧集改变时，调用方取消观察并结束对应尝试。 */
internal class PlaybackSourceObserver(
    private val memory: PlaybackSourceMemory,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {
    fun loadListener(
        delegate: MediaLoadListener,
        attempt: PlaybackSourceMemory.Attempt,
        ready: CompletableDeferred<Boolean>,
    ): MediaLoadListener = object : MediaLoadListener by delegate {
        override fun onReady(elapsed: Duration) {
            delegate.onReady(elapsed)
            ready.complete(true)
        }

        override fun onFailed(phase: MediaLoadPhase, state: VideoLoadingState.Failed, elapsed: Duration) {
            onLoadFailed(attempt, state)
            delegate.onFailed(phase, state, elapsed)
            ready.complete(false)
        }

        override fun onCancelled(phase: MediaLoadPhase, elapsed: Duration) {
            delegate.onCancelled(phase, elapsed)
            ready.complete(false)
        }
    }

    fun onLoadFailed(attempt: PlaybackSourceMemory.Attempt, state: VideoLoadingState.Failed) {
        when (state) {
            VideoLoadingState.NoMatchingFile,
            VideoLoadingState.ResolutionTimedOut,
            VideoLoadingState.NetworkError ->
                memory.recordFailure(attempt, PlaybackSourceMemory.FailureReason.RESOLUTION)

            is VideoLoadingState.OpenTimedOut ->
                memory.recordFailure(attempt, PlaybackSourceMemory.FailureReason.PLAYBACK)

            is VideoLoadingState.UnknownError -> if (isRoutePlaybackError(state.cause)) {
                memory.recordFailure(attempt, PlaybackSourceMemory.FailureReason.PLAYBACK)
            }

            // 取消、断网、投屏设备不可达、网页引擎不可用与不支持的播放器配置不计入线路失败。
            else -> Unit
        }
    }

    suspend fun observe(player: MediampPlayer, attempt: PlaybackSourceMemory.Attempt) {
        if (attempt.route == null) return
        val start = timeSource.markNow()
        val speedFlow = player.features[PlaybackSpeed]?.valueFlow ?: flowOf(1f)
        val evidence = PlaybackProgressEvidence()
        var confirmed = false
        try {
            merge(
                combine(player.state, player.currentPositionMillis, speedFlow) { state, position, speed ->
                    Sample(
                        playing = state.isPlaying,
                        buffering = state.isBuffering,
                        position = position,
                        rate = speed,
                        error = (state.mediaStatus as? MediaStatus.Error)?.error,
                    )
                },
                player.events.filterIsInstance<PlaybackEvent.SeekCompleted>().map { Seek },
            ).first { input ->
                when (input) {
                    Seek -> evidence.onSeek()
                    is Sample -> {
                        if (input.error != null) {
                            if (isRoutePlaybackError(input.error)) {
                                memory.recordFailure(attempt, PlaybackSourceMemory.FailureReason.PLAYBACK)
                            }
                            return@first true
                        }
                        if (!confirmed && evidence.update(
                                timeMillis = start.elapsedNow().inWholeMilliseconds,
                                positionMillis = input.position,
                                playing = input.playing,
                                buffering = input.buffering,
                                rate = input.rate,
                            )
                        ) {
                            memory.recordSuccess(attempt)
                            confirmed = true
                        }
                    }
                }
                false
            }
        } finally {
            memory.finishAttempt(attempt)
        }
    }

    private fun isRoutePlaybackError(cause: Throwable): Boolean =
        cause is PlaybackException &&
            !cause.isCastDeviceUnreachable &&
            cause.code != PlaybackErrorCode.DECODING &&
            cause.code != PlaybackErrorCode.UNSUPPORTED_FORMAT &&
            cause.code != PlaybackErrorCode.INTERNAL

    private sealed interface Input
    private data class Sample(
        val playing: Boolean,
        val buffering: Boolean,
        val position: Long,
        val rate: Float,
        val error: PlaybackException?,
    ) : Input

    private data object Seek : Input
}

/**
 * 累计同时有单调时间经过与播放进度前进的有效播放区间。
 * 暂停、缓冲、起播续播跳转、拖动跳跃、长时间卡顿及异常倍速不计入五秒门槛。
 */
internal class PlaybackProgressEvidence {
    private var previousTime: Long? = null
    private var previousPosition: Long? = null
    private var previousRate: Float = 1f
    private var playedMillis = 0L

    fun onSeek() {
        previousTime = null
        previousPosition = null
    }

    fun update(
        timeMillis: Long,
        positionMillis: Long,
        playing: Boolean,
        buffering: Boolean = false,
        rate: Float = 1f,
    ): Boolean {
        if (playedMillis >= REQUIRED_PLAYED_MILLIS) return true
        if (!playing || buffering || !rate.isFinite() || rate <= 0f || positionMillis < 0L) {
            onSeek()
            return false
        }
        val prevTime = previousTime
        val prevPos = previousPosition
        if (prevTime == null || prevPos == null) {
            previousTime = timeMillis
            previousPosition = positionMillis
            previousRate = rate
            return false
        }

        val elapsed = timeMillis - prevTime
        val advanced = positionMillis - prevPos
        if (rate != previousRate) {
            previousTime = timeMillis
            previousPosition = positionMillis
            previousRate = rate
            return false
        }
        if (advanced == 0L) {
            // 仅在持续无推进超过采样上限时重置锚点，避免 player.state 中间更新压短下次进度间隔。
            if (elapsed > MAX_SAMPLE_GAP_MILLIS) {
                previousTime = timeMillis
            }
            return false
        }

        previousTime = timeMillis
        previousPosition = positionMillis
        if (elapsed !in 1..MAX_SAMPLE_GAP_MILLIS || advanced < 0L) return false
        val maxExpectedAdvance = (elapsed * rate).roundToLong() + POSITION_JITTER_TOLERANCE_MILLIS
        if (advanced > maxExpectedAdvance) return false
        playedMillis += minOf(elapsed, (advanced / rate).roundToLong())
        return playedMillis >= REQUIRED_PLAYED_MILLIS
    }

    private companion object {
        const val REQUIRED_PLAYED_MILLIS = 5_000L
        const val MAX_SAMPLE_GAP_MILLIS = 5_500L
        const val POSITION_JITTER_TOLERANCE_MILLIS = 250L
    }
}
