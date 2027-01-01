/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.videoenhancement

import me.him188.ani.app.data.models.preference.VideoEnhancementTier
import kotlin.test.Test
import kotlin.test.assertEquals

class VideoEnhancementModeTest {
    private val withoutBalanced = listOf(
        VideoEnhancementMode.OFF,
        VideoEnhancementMode.PERFORMANCE,
        VideoEnhancementMode.QUALITY,
    )

    @Test
    fun `supported modes select themselves`() {
        for (mode in VideoEnhancementMode.entries) {
            assertEquals(mode, mode.fallbackWithin(VideoEnhancementMode.entries))
        }
        for (mode in withoutBalanced) {
            assertEquals(mode, mode.fallbackWithin(withoutBalanced))
        }
    }

    @Test
    fun `balanced falls back to quality where it is not offered`() {
        assertEquals(VideoEnhancementMode.QUALITY, VideoEnhancementMode.BALANCED.fallbackWithin(withoutBalanced))
    }

    @Test
    fun `modes without a supported fallback select off`() {
        val offOnly = listOf(VideoEnhancementMode.OFF)
        assertEquals(VideoEnhancementMode.OFF, VideoEnhancementMode.BALANCED.fallbackWithin(offOnly))
        assertEquals(VideoEnhancementMode.OFF, VideoEnhancementMode.QUALITY.fallbackWithin(offOnly))
    }

    @Test
    fun `default tier setting maps to the same player mode`() {
        assertEquals(VideoEnhancementMode.OFF, VideoEnhancementTier.OFF.toVideoEnhancementMode())
        assertEquals(VideoEnhancementMode.PERFORMANCE, VideoEnhancementTier.PERFORMANCE.toVideoEnhancementMode())
        assertEquals(VideoEnhancementMode.BALANCED, VideoEnhancementTier.BALANCED.toVideoEnhancementMode())
        assertEquals(VideoEnhancementMode.QUALITY, VideoEnhancementTier.QUALITY.toVideoEnhancementMode())
    }
}
