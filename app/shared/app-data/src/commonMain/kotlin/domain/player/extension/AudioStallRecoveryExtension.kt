/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.player.extension

import kotlinx.atomicfu.atomic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import me.him188.ani.app.domain.episode.EpisodeSession
import me.him188.ani.app.videoplayer.AudioStallRecoveryControl
import me.him188.ani.app.videoplayer.RoutedMediampPlayer
import me.him188.ani.utils.coroutines.IO_
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.warn
import org.openani.mediamp.MediaStatus
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.seconds

/**
 * 桌面端音频输出无响应时的自动恢复扩展: 仅在本地播放期间按轮询计数检测停滞,
 * 满 [stallPolls] 次后先重载音频输出, 累计推进不足 [recoveryConfirmPolls] 次再次停滞则静音续播并展示提示.
 */
class AudioStallRecoveryExtension(
    private val context: PlayerExtensionContext,
    private val control: AudioStallRecoveryControl,
    private val showMutedHint: MutableStateFlow<Boolean>,
    private val ioDispatcher: CoroutineContext = Dispatchers.IO_,
    private val awaitNextPoll: suspend () -> Unit = { delay(1.seconds) },
    private val stallPolls: Int = 5,
    private val recoveryConfirmPolls: Int = 10,
) : PlayerExtension("AudioStallRecoveryExtension") {

    private val mutedTrack = atomic<String?>(null)

    override fun onStart(episodeSession: EpisodeSession, backgroundTaskScope: ExtensionBackgroundTaskScope) {
        backgroundTaskScope.launch("AudioStallRecovery") {
            val player = context.player
            val castingFlow = (player as? RoutedMediampPlayer)?.remote?.map { it != null } ?: flowOf(false)
            var lastMedia = player.mediaData.value
            var reloaded = false
            var healthyPolls = 0
            var sawPausedWhileMuted = false

            combine(player.state, castingFlow, player.mediaData, ::Triple).distinctUntilChanged().collectLatest { (state, casting, media) ->
                if (media !== lastMedia || state.mediaStatus == MediaStatus.Opening) {
                    lastMedia = media
                    restoreAudio("media changed")
                    reloaded = false; healthyPolls = 0; sawPausedWhileMuted = false
                }
                if (casting) return@collectLatest
                if (!state.isPlaying) {
                    if (mutedTrack.value != null && !state.playWhenReady) sawPausedWhileMuted = true
                    return@collectLatest
                }
                if (mutedTrack.value != null && sawPausedWhileMuted) {
                    sawPausedWhileMuted = false
                    if (restoreAudio("resumed after pause")) { reloaded = true; healthyPolls = 0 }
                }

                var lastPos: Long? = null
                var stalled = 0
                while (true) {
                    if (mutedTrack.value != null) {
                        if (!withContext(ioDispatcher) { control.isAudioDisabled() }) {
                            restoreAudio("audio track changed manually")
                            lastPos = null; stalled = 0
                        } else {
                            awaitNextPoll()
                        }
                        continue
                    }
                    if (!withContext(ioDispatcher) { control.isAudioPlaybackActive() }) {
                        lastPos = null; stalled = 0; awaitNextPoll(); continue
                    }
                    val pos = player.currentPositionMillis.value
                    when {
                        lastPos == null -> lastPos = pos
                        pos != lastPos -> {
                            lastPos = pos; stalled = 0
                            if (reloaded && ++healthyPolls >= recoveryConfirmPolls) {
                                logger.info { "Audio output recovered after ao-reload at ${pos}ms" }
                                reloaded = false; healthyPolls = 0
                            }
                        }
                        ++stalled >= stallPolls -> {
                            stalled = 0
                            if (!reloaded) {
                                logger.warn { "Playback stalled at ${pos}ms for $stallPolls polls; reloading audio output" }
                                reloaded = true; healthyPolls = 0
                                if (!withContext(ioDispatcher) { control.reloadAudioOutput() }) {
                                    muteForStall(pos); reloaded = false; lastPos = null
                                }
                            } else {
                                muteForStall(pos); reloaded = false; healthyPolls = 0; lastPos = null
                            }
                        }
                    }
                    awaitNextPoll()
                }
            }
        }
    }

    override suspend fun onBeforeLoadMedia(episodeSession: EpisodeSession) { restoreAudio("loading new media") }

    private suspend fun muteForStall(pos: Long) = withContext(ioDispatcher + NonCancellable) {
        val savedTrack = control.disableAudio()
        if (savedTrack == null) {
            logger.warn { "Failed to disable audio after ao-reload stall at ${pos}ms" }
            return@withContext
        }
        mutedTrack.value = savedTrack
        showMutedHint.value = true
        logger.warn { "Playback still stalled after ao-reload at ${pos}ms; disabled audio (saved aid=$savedTrack)" }
    }

    private suspend fun restoreAudio(reason: String): Boolean = withContext(ioDispatcher + NonCancellable) {
        val savedTrack = mutedTrack.getAndSet(null) ?: return@withContext false
        showMutedHint.value = false
        if (!control.isAudioDisabled()) {
            logger.info { "Audio track already changed manually before $reason; keeping user choice" }
            return@withContext false
        }
        control.restoreAudio(savedTrack).also {
            logger.info { "Restored audio (aid=$savedTrack, ok=$it) because $reason" }
        }
    }

    private companion object {
        val logger = logger<AudioStallRecoveryExtension>()
    }
}
