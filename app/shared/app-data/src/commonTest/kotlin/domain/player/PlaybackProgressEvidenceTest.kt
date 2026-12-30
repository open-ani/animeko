/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.player

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaybackProgressEvidenceTest {
    @Test
    fun `success requires five seconds of real playback progress`() {
        val evidence = PlaybackProgressEvidence()
        assertFalse(evidence.update(0, 0, true))
        assertFalse(evidence.update(4_999, 4_999, true))
        assertTrue(evidence.update(5_000, 5_000, true))
    }

    @Test
    fun `pause buffering and stalled position do not count as played time`() {
        val evidence = PlaybackProgressEvidence()
        evidence.update(0, 0, true)
        assertFalse(evidence.update(2_000, 2_000, true))
        evidence.update(2_001, 2_000, false)
        evidence.update(20_000, 2_000, false)
        evidence.update(20_001, 2_000, true)
        assertFalse(evidence.update(40_000, 2_000, true))
        assertFalse(evidence.update(42_999, 4_999, true))
        assertTrue(evidence.update(43_000, 5_000, true))
    }

    @Test
    fun `buffering state resets anchor and does not count toward five seconds`() {
        val evidence = PlaybackProgressEvidence()
        assertFalse(evidence.update(0, 0, playing = true, buffering = false))
        assertFalse(evidence.update(3_000, 3_000, playing = true, buffering = false))
        assertFalse(evidence.update(4_000, 4_000, playing = true, buffering = true))
        assertFalse(evidence.update(6_000, 6_000, playing = true, buffering = false))
        assertFalse(evidence.update(7_999, 7_999, playing = true, buffering = false))
        assertTrue(evidence.update(8_000, 8_000, playing = true, buffering = false))
    }

    @Test
    fun `seeking does not turn a position jump into playback success`() {
        val evidence = PlaybackProgressEvidence()
        evidence.update(0, 0, true)
        assertFalse(evidence.update(1_000, 100_000, true))
        evidence.onSeek()
        evidence.update(1_001, 100_000, true)
        assertFalse(evidence.update(6_000, 104_999, true))
        assertTrue(evidence.update(6_001, 105_000, true))
    }

    @Test
    fun `initial resume position does not count as progress`() {
        val evidence = PlaybackProgressEvidence()
        assertFalse(evidence.update(0, 180_000, playing = true))
        assertFalse(evidence.update(4_999, 184_999, playing = true))
        assertTrue(evidence.update(5_000, 185_000, playing = true))
    }

    @Test
    fun `double playback speed requires five seconds of wall clock playback`() {
        val evidence = PlaybackProgressEvidence()
        assertFalse(evidence.update(0, 0, playing = true, rate = 2f))
        assertFalse(evidence.update(2_500, 5_000, playing = true, rate = 2f))
        assertFalse(evidence.update(4_999, 9_998, playing = true, rate = 2f))
        assertTrue(evidence.update(5_000, 10_000, playing = true, rate = 2f))
    }

    @Test
    fun `rate change resets sampling anchor instead of crediting mixed interval`() {
        val evidence = PlaybackProgressEvidence()
        assertFalse(evidence.update(0, 0, playing = true, rate = 1f))
        assertFalse(evidence.update(3_000, 3_000, playing = true, rate = 1f))
        // Changing speed re-anchors without adding the interval between rates.
        assertFalse(evidence.update(5_000, 7_000, playing = true, rate = 2f))
        assertFalse(evidence.update(6_999, 10_998, playing = true, rate = 2f))
        assertTrue(evidence.update(7_000, 11_000, playing = true, rate = 2f))
    }

    @Test
    fun `non positive or non finite rate resets anchor`() {
        val evidence = PlaybackProgressEvidence()
        assertFalse(evidence.update(0, 0, playing = true, rate = 1f))
        assertFalse(evidence.update(2_000, 2_000, playing = true, rate = 1f))
        assertFalse(evidence.update(3_000, 3_000, playing = true, rate = 0f))
        assertFalse(evidence.update(4_000, 4_000, playing = true, rate = Float.NaN))
        assertFalse(evidence.update(5_000, 5_000, playing = true, rate = Float.POSITIVE_INFINITY))
        assertFalse(evidence.update(6_000, 6_000, playing = true, rate = -1f))
        assertFalse(evidence.update(7_000, 7_000, playing = true, rate = 1f))
        assertFalse(evidence.update(9_999, 9_999, playing = true, rate = 1f))
        assertTrue(evidence.update(10_000, 10_000, playing = true, rate = 1f))
    }

    @Test
    fun `sub second zero advance emissions keep anchor for the next progress sample`() {
        val evidence = PlaybackProgressEvidence()
        assertFalse(evidence.update(0, 0, playing = true))
        // Intermediate player.state updates before the next position tick keep previousTime.
        assertFalse(evidence.update(400, 0, playing = true))
        assertFalse(evidence.update(800, 0, playing = true))
        assertFalse(evidence.update(1_000, 1_000, playing = true))
        assertFalse(evidence.update(3_500, 3_500, playing = true))
        assertFalse(evidence.update(4_999, 4_999, playing = true))
        assertTrue(evidence.update(5_000, 5_000, playing = true))
    }

    @Test
    fun `multi second stall gap resets anchor once elapsed exceeds sampling limit`() {
        val evidence = PlaybackProgressEvidence()
        assertFalse(evidence.update(0, 0, playing = true))
        assertFalse(evidence.update(2_000, 2_000, playing = true))
        assertFalse(evidence.update(8_000, 2_000, playing = true))
        assertFalse(evidence.update(10_999, 4_999, playing = true))
        assertTrue(evidence.update(11_000, 5_000, playing = true))
    }

    @Test
    fun `position jump slightly beyond rate plus tolerance is rejected`() {
        val evidence = PlaybackProgressEvidence()
        assertFalse(evidence.update(0, 0, playing = true, rate = 1f))
        assertFalse(evidence.update(1_000, 1_251, playing = true, rate = 1f))
        assertFalse(evidence.update(5_999, 6_250, playing = true, rate = 1f))
        assertTrue(evidence.update(6_000, 6_251, playing = true, rate = 1f))
    }
}
