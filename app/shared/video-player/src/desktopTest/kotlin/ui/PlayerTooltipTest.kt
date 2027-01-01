/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.dp
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import kotlin.test.Test

class PlayerTooltipTest {
    @Test
    fun `hovering a button shows its tooltip and the player keeps focus`() = runAniComposeUiTest {
        val playerFocus = FocusRequester()
        setContent {
            Column {
                Box(Modifier.size(100.dp).testTag("player").focusRequester(playerFocus).focusable())
                PlayerTooltip("Fullscreen") {
                    IconButton(onClick = {}, modifier = Modifier.testTag("button")) {
                        Icon(Icons.Rounded.Fullscreen, contentDescription = null)
                    }
                }
            }
        }
        runOnIdle { playerFocus.requestFocus() }
        onNodeWithTag("player").assertIsFocused()
        onNodeWithText("Fullscreen").assertDoesNotExist()

        onNodeWithTag("button").performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(2_000)
        waitForIdle()

        onNodeWithText("Fullscreen").assertExists()
        // 显示提示后播放器仍持有焦点.
        onNodeWithTag("player").assertIsFocused()
    }
}
