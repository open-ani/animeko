/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.foundation.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import me.him188.ani.app.data.models.preference.ThemeSettings
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import kotlin.test.Test
import kotlin.test.assertNotEquals

class AppChromeFrostedGlassTest {
    @Test
    fun `frosted chrome renders and updates its backdrop`() = runAniComposeUiTest {
        val backdrop = mutableStateOf(Color.Red)
        val hazeState = HazeState()
        setContent {
            CompositionLocalProvider(
                LocalThemeSettings provides ThemeSettings(enableFrostedGlassEffect = true),
                LocalAppChromeHazeState provides hazeState,
            ) {
                Box(Modifier.size(100.dp).testTag("chrome")) {
                    Box(Modifier.fillMaxSize().appChromeHazeSource(Color.White).background(backdrop.value))
                    Box(Modifier.fillMaxSize().appChromeFrostedGlass(enabled = true, containerColor = Color.White))
                }
            }
        }

        // Pixel capture exercises the native blur renderer, including its Compose and Skiko linkage.
        val first = onNodeWithTag("chrome").captureToImage().toPixelMap()
        runOnIdle { backdrop.value = Color.Blue }
        val second = onNodeWithTag("chrome").captureToImage().toPixelMap()
        assertNotEquals(first[first.width / 2, first.height / 2], second[second.width / 2, second.height / 2])
    }
}
