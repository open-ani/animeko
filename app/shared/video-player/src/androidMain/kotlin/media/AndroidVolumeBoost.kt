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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal interface GainEffect {
    fun watchControl(onChange: (Boolean) -> Unit)
    fun applyGain(millibels: Int)
    fun release()
}

private class SessionGain(sessionId: Int) : GainEffect {
    private val effect = LoudnessEnhancer(sessionId)

    override fun watchControl(onChange: (Boolean) -> Unit) {
        effect.setControlStatusListener { _, granted -> onChange(granted) }
    }

    override fun applyGain(millibels: Int) {
        check(effect.hasControl())
        effect.setTargetGain(millibels)
        check(effect.setEnabled(true) == AudioEffect.SUCCESS)
    }

    override fun release() {
        try {
            effect.setControlStatusListener(null)
        } finally {
            effect.release()
        }
    }
}

/** Owned by the local player and called on its application thread. */
internal class AndroidVolumeBoost(
    private val createEffect: (Int) -> GainEffect = ::SessionGain,
) : VolumeBoost {
    private val state = MutableStateFlow(VolumeBoostState())
    override val boostState = state.asStateFlow()
    private var sessionId = 0
    private var pcmOutput = false
    private var effect: GainEffect? = null

    fun onAudioSessionIdChanged(audioSessionId: Int) {
        if (sessionId == audioSessionId) return
        releaseEffect()
        sessionId = audioSessionId
        setBoostLevel(state.value.level)
    }

    fun onOutputChanged(supportsEffects: Boolean) {
        releaseEffect()
        pcmOutput = supportsEffects
        setBoostLevel(state.value.level)
    }

    override fun setBoostLevel(level: BoostLevel) {
        // Session zero is the global mix. Direct and offloaded tracks bypass session effects.
        if (sessionId <= 0 || !pcmOutput || level == BoostLevel.OFF) {
            releaseEffect()
            state.value = VolumeBoostState(level, available = sessionId > 0 && pcmOutput)
            return
        }
        try {
            val active = effect ?: createEffect(sessionId).also { created ->
                effect = created
                created.watchControl { granted ->
                    // A callback queued before a session change can outlive its effect.
                    if (!granted && effect === created) {
                        releaseEffect()
                        state.value = state.value.copy(available = false)
                    }
                }
            }
            active.applyGain(level.decibels * 100)
            state.value = VolumeBoostState(level, available = effect === active)
        } catch (_: RuntimeException) {
            releaseEffect()
            state.value = VolumeBoostState(level, available = false)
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
        pcmOutput = false
        setBoostLevel(BoostLevel.OFF)
    }
}
