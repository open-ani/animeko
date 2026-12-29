/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.media

import android.media.audiofx.AudioEffect
import android.media.audiofx.LoudnessEnhancer
import androidx.media3.common.Player
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal interface GainEffect {
    fun applyGain(millibels: Int)
    fun release()
}

private class SessionGain(sessionId: Int) : GainEffect {
    private val effect = LoudnessEnhancer(sessionId)

    override fun applyGain(millibels: Int) {
        effect.setTargetGain(millibels)
        check(effect.setEnabled(true) == AudioEffect.SUCCESS)
    }

    override fun release() = effect.release()
}

/** Owned by the local player and called on its application thread. */
internal class AndroidVolumeBoost(
    private val createEffect: (Int) -> GainEffect = ::SessionGain,
) : VolumeBoost, Player.Listener {
    private val level = MutableStateFlow(BoostLevel.OFF)
    override val boostLevel = level.asStateFlow()
    private var sessionId = 0
    private var effect: GainEffect? = null

    override fun onAudioSessionIdChanged(audioSessionId: Int) {
        if (sessionId == audioSessionId) return
        releaseEffect()
        sessionId = audioSessionId
        setBoostLevel(if (level.value == BoostLevel.UNAVAILABLE) BoostLevel.OFF else level.value)
    }

    override fun setBoostLevel(level: BoostLevel) {
        if (level == BoostLevel.UNAVAILABLE) return
        this.level.value = level
        if (level == BoostLevel.OFF) {
            releaseEffect()
            return
        }
        // Session zero is the global output mix. Wait for a private playback session.
        if (sessionId <= 0) return
        try {
            val active = effect ?: createEffect(sessionId).also { effect = it }
            active.applyGain(level.decibels * 100)
        } catch (_: RuntimeException) {
            // Some devices reject effects for the current audio route.
            releaseEffect()
            this.level.value = BoostLevel.UNAVAILABLE
        }
    }

    private fun releaseEffect() {
        val previous = effect ?: return
        effect = null
        try {
            previous.release()
        } catch (_: RuntimeException) {
            // Audio service failure must not prevent the player from closing.
        }
    }

    fun close() {
        sessionId = 0
        setBoostLevel(BoostLevel.OFF)
    }
}
