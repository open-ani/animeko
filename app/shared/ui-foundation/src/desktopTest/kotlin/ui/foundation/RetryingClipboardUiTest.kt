/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.foundation

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 系统剪贴板被其他程序占用时 (#3688), 在提供了 [rememberRetryingClipboard] 的窗口里使用文本框.
 */
class RetryingClipboardUiTest {
    private val held = BusyAwtClipboard(busyTimes = Int.MAX_VALUE, text = "pasted")

    @Composable
    private fun ProvideHeldClipboard(content: @Composable () -> Unit) {
        // 先换掉窗口的平台剪贴板, 再与应用的窗口一样包装它
        CompositionLocalProvider(LocalClipboard provides remember { PlatformClipboard(held) }) {
            CompositionLocalProvider(LocalClipboard provides rememberRetryingClipboard(), content)
        }
    }

    @Test
    fun `paste into a text field is dropped`() = runAniComposeUiTest {
        var value by mutableStateOf("text")
        setContent {
            ProvideHeldClipboard {
                TextField(value, { value = it }, Modifier.testTag("field"))
            }
        }

        onNodeWithTag("field").performClick()
        onNodeWithTag("field").performKeyInput {
            // Compose 按平台映射粘贴的快捷键
            val isMac = System.getProperty("os.name").startsWith("Mac")
            withKeyDown(if (isMac) Key.MetaLeft else Key.CtrlLeft) { pressKey(Key.V) }
        }
        mainClock.advanceTimeBy(500)
        waitForIdle()

        assertEquals("text", value)
        assertEquals(4, held.attempts)
    }

    @Test
    fun `right click on a state based text field does not throw`() = runAniComposeUiTest {
        // TextFieldState 的文本框直接查询 AWT 剪贴板, 不经过 Clipboard.getClipEntry
        setContent {
            ProvideHeldClipboard {
                BasicTextField(remember { TextFieldState("text") }, Modifier.testTag("field").size(200.dp, 40.dp))
            }
        }

        onNodeWithTag("field").performMouseInput { rightClick() }
        mainClock.advanceTimeBy(500)
        waitForIdle()

        assertTrue(held.attempts > 0, "the menu should have checked whether there is something to paste")
    }
}
