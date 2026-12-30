/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.settings.tabs.app

import me.him188.ani.app.data.models.preference.VideoEnhancementTier
import me.him188.ani.utils.platform.Arch
import me.him188.ani.utils.platform.Platform
import kotlin.test.Test
import kotlin.test.assertEquals

class VideoEnhancementDefaultTierOptionsTest {
    @Test
    fun `desktop offers balanced between performance and quality`() {
        val expected = listOf(
            VideoEnhancementTier.PERFORMANCE,
            VideoEnhancementTier.BALANCED,
            VideoEnhancementTier.QUALITY,
            VideoEnhancementTier.OFF,
        )
        for (platform in listOf(Platform.Windows(Arch.X86_64), Platform.MacOS(Arch.AARCH64), Platform.Linux(Arch.X86_64))) {
            assertEquals(expected, videoEnhancementDefaultTierOptions(platform), platform.toString())
        }
    }

    @Test
    fun `mobile platforms do not offer balanced`() {
        val expected = listOf(
            VideoEnhancementTier.PERFORMANCE,
            VideoEnhancementTier.QUALITY,
            VideoEnhancementTier.OFF,
        )
        for (platform in listOf(Platform.Android(Arch.ARMV8A), Platform.Android(Arch.ARMV8A, isTv = true), Platform.Ios)) {
            assertEquals(expected, videoEnhancementDefaultTierOptions(platform), platform.toString())
        }
    }
}
