/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AndroidVolumeBoostTest {
    private val events = mutableListOf<String>()
    private val boost = AndroidVolumeBoost { id ->
        events += "create $id"
        object : GainEffect {
            override fun applyGain(millibels: Int) {
                events += "gain $millibels"
            }

            override fun release() {
                events += "release"
            }
        }
    }

    @Test
    fun `off by default and never attaches to the global mix`() {
        boost.onAudioSessionIdChanged(9)
        assertEquals(BoostLevel.OFF, boost.boostLevel.value)
        boost.onAudioSessionIdChanged(0)
        boost.setBoostLevel(BoostLevel.LOW)
        assertTrue(events.isEmpty())
        boost.onAudioSessionIdChanged(10)
        assertEquals(listOf("create 10", "gain 300"), events)
    }

    @Test
    fun `reuses the effect until turned off`() {
        boost.onAudioSessionIdChanged(5)
        boost.setBoostLevel(BoostLevel.LOW)
        boost.onAudioSessionIdChanged(5)
        boost.setBoostLevel(BoostLevel.HIGH)
        boost.setBoostLevel(BoostLevel.OFF)
        boost.close()
        assertEquals(listOf("create 5", "gain 300", "gain 600", "release"), events)
    }

    @Test
    fun `session replacement restores gain and close releases once`() {
        boost.setBoostLevel(BoostLevel.HIGH)
        boost.onAudioSessionIdChanged(1)
        boost.onAudioSessionIdChanged(2)
        boost.close()
        boost.close()
        assertEquals(listOf("create 1", "gain 600", "release", "create 2", "gain 600", "release"), events)
        assertEquals(BoostLevel.OFF, boost.boostLevel.value)
    }

    @Test
    fun `unsupported device falls back without breaking playback`() {
        val controller = AndroidVolumeBoost { throw UnsupportedOperationException() }
        controller.onAudioSessionIdChanged(1)
        controller.setBoostLevel(BoostLevel.LOW)
        assertEquals(BoostLevel.UNAVAILABLE, controller.boostLevel.value)
        controller.onAudioSessionIdChanged(2)
        assertEquals(BoostLevel.OFF, controller.boostLevel.value)
    }

    @Test
    fun `failed enable releases the effect even if audio service fails`() {
        val controller = AndroidVolumeBoost {
            object : GainEffect {
                override fun applyGain(millibels: Int) = error("rejected")
                override fun release() {
                    events += "release"
                    error("service unavailable")
                }
            }
        }
        controller.onAudioSessionIdChanged(1)
        controller.setBoostLevel(BoostLevel.HIGH)
        assertEquals(BoostLevel.UNAVAILABLE, controller.boostLevel.value)
        controller.close()
        assertEquals(listOf("release"), events)
    }
}
