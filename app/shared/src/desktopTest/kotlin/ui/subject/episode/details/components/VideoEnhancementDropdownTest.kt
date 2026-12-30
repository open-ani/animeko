/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode.details.components

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.app.videoplayer.videoenhancement.VideoEnhancementController
import me.him188.ani.app.videoplayer.videoenhancement.VideoEnhancementMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VideoEnhancementDropdownTest {
    private class FakeVideoEnhancementController(
        initial: VideoEnhancementMode,
        override val supportedModes: List<VideoEnhancementMode> = VideoEnhancementMode.entries,
    ) : VideoEnhancementController {
        val mutableMode = MutableStateFlow(initial)
        override val mode: StateFlow<VideoEnhancementMode> = mutableMode
        override fun setMode(mode: VideoEnhancementMode) {
            mutableMode.value = mode
        }

        override fun setViewportSize(width: Int, height: Int) {}
        override fun close() {}
    }

    @Test
    fun `title is a heading and the current mode is selected but still enabled`() = runAniComposeUiTest {
        val controller = FakeVideoEnhancementController(VideoEnhancementMode.OFF)
        setContent {
            ProvideCompositionLocalsForPreview {
                VideoEnhancementDropdown(controller, showDropdown = true, onDismissRequest = {})
            }
        }

        onNodeWithText("Video enhancement", useUnmergedTree = true)
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            .assertHasNoClickAction()
        onNodeWithText("Off").assertIsSelected().assertIsEnabled().assertHasClickAction()
        onNodeWithText("Highest quality").assertIsNotSelected().assertIsEnabled()
        onNodeWithText("Balanced").assertIsNotSelected().assertIsEnabled()
        onNodeWithText("Prioritize performance").assertIsNotSelected().assertIsEnabled()
    }

    @Test
    fun `clicking an option switches the mode and closes the menu`() = runAniComposeUiTest {
        val controller = FakeVideoEnhancementController(VideoEnhancementMode.OFF)
        var dismissed = false
        setContent {
            ProvideCompositionLocalsForPreview {
                VideoEnhancementDropdown(controller, showDropdown = true, onDismissRequest = { dismissed = true })
            }
        }

        onNodeWithText("Highest quality").performClick()
        runOnIdle {
            assertEquals(VideoEnhancementMode.QUALITY, controller.mode.value)
            assertTrue(dismissed)
        }
    }

    @Test
    fun `controller offering balanced lists it between performance and quality`() = runAniComposeUiTest {
        val controller = FakeVideoEnhancementController(VideoEnhancementMode.OFF)
        setContent {
            ProvideCompositionLocalsForPreview {
                VideoEnhancementDropdown(controller, showDropdown = true, onDismissRequest = {})
            }
        }

        val options = onAllNodes(hasClickAction())
            .fetchSemanticsNodes()
            .mapNotNull { node -> node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } }
        assertEquals(listOf("Prioritize performance", "Balanced", "Highest quality", "Off"), options)

        onNodeWithText("Balanced").performClick()
        runOnIdle {
            assertEquals(VideoEnhancementMode.BALANCED, controller.mode.value)
        }
        onNodeWithText("Balanced").assertIsSelected()
    }

    @Test
    fun `controller without balanced does not list it`() = runAniComposeUiTest {
        val controller = FakeVideoEnhancementController(
            VideoEnhancementMode.QUALITY,
            supportedModes = listOf(VideoEnhancementMode.OFF, VideoEnhancementMode.PERFORMANCE, VideoEnhancementMode.QUALITY),
        )
        setContent {
            ProvideCompositionLocalsForPreview {
                VideoEnhancementDropdown(controller, showDropdown = true, onDismissRequest = {})
            }
        }

        onNodeWithText("Prioritize performance").assertIsNotSelected()
        onNodeWithText("Highest quality").assertIsSelected()
        onNodeWithText("Off").assertIsNotSelected()
        onNodeWithText("Balanced").assertDoesNotExist()
    }
}
