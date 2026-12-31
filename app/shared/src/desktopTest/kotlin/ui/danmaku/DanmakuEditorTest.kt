/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.danmaku

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import me.him188.ani.app.data.network.danmaku.DanmakuRejectedException
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.boundsInNormalAndUnboundedDialogLayers
import me.him188.ani.app.ui.framework.hasPaneTitle
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.app.ui.subject.episode.DetachedDanmakuEditorSheet
import me.him188.ani.danmaku.api.DanmakuContent
import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.DanmakuLocation
import me.him188.ani.danmaku.api.DanmakuServiceId
import me.him188.ani.danmaku.api.canSendDanmaku
import me.him188.ani.danmaku.api.danmakuCodePointCount
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DanmakuEditorTest {
    @Test
    fun `validation counts trimmed Unicode code points`() {
        assertEquals(100, danmakuCodePointCount("  " + "😀".repeat(100) + "\n"))
        assertTrue(canSendDanmaku("😀".repeat(100)))
        assertFalse(canSendDanmaku("😀".repeat(101)))
        assertFalse(canSendDanmaku(" \n\t "))
    }

    @Test
    fun `over limit cannot send by click or Enter and editing restores sending`() = runAniComposeUiTest {
        var text by mutableStateOf("")
        var sends = 0
        setContent {
            ProvideCompositionLocalsForPreview {
                PlayerDanmakuEditor(
                    text, { text = it }, { false }, "Danmaku",
                    onSend = { sends++ }, modifier = Modifier.testTag("editor"),
                )
            }
        }
        onNodeWithTag("editor").performTextReplacement("😀".repeat(101))
        onNodeWithTag("danmaku-length", useUnmergedTree = true).assertExists()
        onNodeWithTag("danmaku-send").assertIsNotEnabled().performClick()
        onNodeWithTag("editor").performKeyInput { pressKey(Key.Enter) }
        runOnIdle { assertEquals(0, sends) }
        onNodeWithTag("editor").performTextReplacement("😀".repeat(100))
        onNodeWithTag("danmaku-send").performClick()
        runOnIdle { assertEquals(1, sends) }
        onNodeWithTag("editor").performTextReplacement("   ")
        onNodeWithTag("danmaku-send").assertIsNotEnabled()
    }

    @Test
    fun `failed send retains input and reports the error`() = runAniComposeUiTest {
        lateinit var state: DanmakuEditorState
        setContent {
            ProvideCompositionLocalsForPreview {
                val scope = rememberCoroutineScope()
                var notice by remember { mutableStateOf("") }
                state = remember {
                    DanmakuEditorState(
                        onPost = { throw DanmakuRejectedException() }, onPostSuccess = {},
                        onPostFailure = { notice = danmakuSendErrorMessage(it) },
                    )
                }
                val sending by state.isSending.collectAsState()
                Column {
                    PlayerDanmakuEditor(
                        state.text, { state.text = it }, { sending }, "Danmaku",
                        onSend = { text -> scope.launch { state.post(content(text)) } },
                        modifier = Modifier.testTag("editor"),
                    )
                    if (notice.isNotEmpty()) Text(notice, Modifier.testTag("error"))
                }
            }
        }
        onNodeWithTag("editor").performTextReplacement("hello")
        onNodeWithTag("danmaku-send").performClick()
        waitUntil { !state.isSending.value }
        onNodeWithText("hello").assertExists()
        onNodeWithTag("error").assertExists()
        runOnIdle { assertEquals("hello", state.text) }
    }

    @Test
    fun `phone sheet keeps draft and playback paused until retry succeeds`() = runAniComposeUiTest {
        val attempts = mutableListOf<DanmakuContent>()
        var dismissed = 0
        var failures = 0
        var visible by mutableStateOf(true)
        val state = DanmakuEditorState(
            onPost = { info ->
                attempts += info
                if (attempts.size == 1) throw DanmakuRejectedException()
                DanmakuInfo("id", DanmakuServiceId.Animeko, "self", info)
            },
            onPostSuccess = {},
            onPostFailure = { failures++ },
        )
        setContent {
            ProvideCompositionLocalsForPreview {
                if (visible) {
                    DetachedDanmakuEditorSheet(
                        state,
                        currentPositionMillis = { 1200L },
                        onDismiss = {
                            dismissed++
                            visible = false
                        },
                    )
                }
            }
        }
        onNode(hasSetTextAction()).performTextReplacement("draft")
        onNodeWithTag("danmaku-send").performClick()
        onNodeWithText("draft").assertExists()
        runOnIdle {
            assertEquals(1, failures)
            assertEquals(0, dismissed)
            assertFalse(state.isSending.value)
        }

        onNode(hasSetTextAction()).performImeAction()
        onNodeWithTag("danmaku-send").assertDoesNotExist()
        runOnIdle {
            assertEquals(2, attempts.size)
            assertEquals("draft", attempts.first().text)
            assertEquals(1200L, attempts.first().playTimeMillis)
            assertEquals(attempts.first(), attempts.last())
            assertEquals(1, dismissed)
            assertEquals("", state.text)
        }
    }

    /**
     * iOS 的弹窗图层有时用无限高度测量 sheet (#3724). 编辑器是 verticalScroll 的 Column, 不能因此闪退, sheet 仍在原来的位置.
     */
    @Test
    fun `phone sheet measures in an unbounded dialog layer`() {
        val (normal, unbounded) = boundsInNormalAndUnboundedDialogLayers(hasPaneTitle()) {
            ProvideCompositionLocalsForPreview {
                DetachedDanmakuEditorSheet(
                    remember { DanmakuEditorState(onPost = { error("not sent") }, onPostSuccess = {}) },
                    currentPositionMillis = { 0L },
                    onDismiss = {},
                )
            }
        }
        assertTrue(normal.top >= 0.dp && normal.top < 768.dp, "normal=$normal")
        assertEquals(normal, unbounded)
    }

    @Test
    fun `phone sheet keeps the next draft when a pending send succeeds`() = runAniComposeUiTest {
        val response = CompletableDeferred<DanmakuInfo>()
        var calls = 0
        var dismissed = false
        val state = DanmakuEditorState(
            onPost = {
                calls++
                response.await()
            },
            onPostSuccess = {},
        )
        setContent {
            ProvideCompositionLocalsForPreview {
                DetachedDanmakuEditorSheet(state, currentPositionMillis = { 0L }, onDismiss = { dismissed = true })
            }
        }
        onNode(hasSetTextAction()).performTextReplacement("first")
        onNodeWithTag("danmaku-send").performClick()
        waitUntil { state.isSending.value }
        onNode(hasSetTextAction()).performTextReplacement("next")
        onNode(hasSetTextAction()).performImeAction()
        runOnIdle { assertEquals(1, calls) }
        response.complete(DanmakuInfo("id", DanmakuServiceId.Animeko, "self", content("first")))
        waitUntil { !state.isSending.value }
        onNodeWithText("next").assertExists()
        runOnIdle { assertFalse(dismissed) }
    }

    @Test
    fun `in flight send blocks Enter and preserves text edited before completion`() = runAniComposeUiTest {
        val response = CompletableDeferred<DanmakuInfo>()
        var calls = 0
        lateinit var state: DanmakuEditorState
        setContent {
            ProvideCompositionLocalsForPreview {
                val scope = rememberCoroutineScope()
                state = remember {
                    DanmakuEditorState(
                        onPost = { calls++; response.await() }, onPostSuccess = {},
                    )
                }
                val sending by state.isSending.collectAsState()
                PlayerDanmakuEditor(
                    state.text, { state.text = it }, { sending }, "Danmaku",
                    onSend = { text -> scope.launch { state.post(content(text)) } },
                    modifier = Modifier.testTag("editor"),
                )
            }
        }
        onNodeWithTag("editor").performTextReplacement("first")
        onNodeWithTag("danmaku-send").performClick()
        waitUntil { state.isSending.value }
        onNodeWithTag("editor").performTextReplacement("next")
        onNodeWithTag("editor").performKeyInput { pressKey(Key.Enter) }
        runOnIdle { assertEquals(1, calls) }
        response.complete(DanmakuInfo("id", DanmakuServiceId.Animeko, "self", content("first")))
        waitUntil { !state.isSending.value }
        runOnIdle { assertEquals("next", state.text) }
    }

    private fun content(text: String) = DanmakuContent(0, 0xFFFFFF, text, DanmakuLocation.NORMAL)
}
