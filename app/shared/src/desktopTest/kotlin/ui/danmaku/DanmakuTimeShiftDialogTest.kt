/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.danmaku

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import me.him188.ani.app.ui.episode.danmaku.DanmakuTimeShiftDialog
import me.him188.ani.app.ui.episode.danmaku.parseDanmakuShiftSeconds
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DanmakuTimeShiftDialogTest {
    private fun SemanticsNodeInteraction.inputText(): String =
        fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun ImageBitmap.alphaAt(x: Int, y: Int): Float = toPixelMap()[x, y].alpha

    private fun ImageBitmap.opaquePixelCount(): Int {
        val pixels = toPixelMap()
        var count = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (pixels[x, y].alpha > 0f) count++
            }
        }
        return count
    }

    @Test
    fun `dialog keeps exact decimals beyond slider range and restores original`() = runAniComposeUiTest {
        var open by mutableStateOf(true)
        var committed: Long? = null
        val previews = mutableListOf<Long?>()
        setContent {
            ProvideCompositionLocalsForPreview {
                if (open) {
                    DanmakuTimeShiftDialog(
                        serviceName = "Dandanplay",
                        currentShiftMillis = -120_125L,
                        onDismissRequest = { open = false },
                        onConfirm = {
                            committed = it
                            open = false
                        },
                        onPreviewShift = { previews += it },
                    )
                }
            }
        }
        onNodeWithTag("danmaku-time-shift-dialog").assertIsDisplayed()
        runOnIdle { assertTrue(previews.isEmpty(), "opening dialog must not trigger preview") }
        assertEquals("-120.125", onNodeWithTag("danmaku-shift-input").inputText())
        var range = onNodeWithTag("danmaku-shift-slider")
            .fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(-120f, range.current)
        assertEquals(-120f, range.range.start)
        assertEquals(120f, range.range.endInclusive)
        assertEquals(0, range.steps)

        for ((label, expected) in listOf(
            "+0.1 s" to "-120.025", "+0.5 s" to "-119.525",
            "-0.1 s" to "-119.625", "-0.5 s" to "-120.125",
        )) {
            onNodeWithText(label).performClick()
            assertEquals(expected, onNodeWithTag("danmaku-shift-input").inputText())
            runOnIdle { assertEquals(parseDanmakuShiftSeconds(expected), previews.last()) }
        }

        onNodeWithTag("danmaku-shift-increase").performClick()
        assertEquals("-119.125", onNodeWithTag("danmaku-shift-input").inputText())
        runOnIdle { assertEquals(-119_125L, previews.last()) }

        onNodeWithTag("danmaku-shift-decrease").performClick()
        onNodeWithTag("danmaku-shift-decrease").performClick()
        assertEquals("-121.125", onNodeWithTag("danmaku-shift-input").inputText())
        runOnIdle { assertEquals(-121_125L, previews.last()) }
        range = onNodeWithTag("danmaku-shift-slider")
            .fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(-120f, range.current)

        onNodeWithTag("danmaku-shift-slider").performSemanticsAction(SemanticsActions.SetProgress) { it(30.4f) }
        assertEquals("30", onNodeWithTag("danmaku-shift-input").inputText())
        runOnIdle { assertEquals(30_000L, previews.last()) }

        onNodeWithTag("danmaku-shift-reset").performClick()
        assertEquals("0", onNodeWithTag("danmaku-shift-input").inputText())
        onNodeWithTag("danmaku-shift-restore").performClick()
        assertEquals("-120.125", onNodeWithTag("danmaku-shift-input").inputText())

        onNodeWithTag("danmaku-shift-input").performTextReplacement("150.25")
        assertEquals("150.25", onNodeWithTag("danmaku-shift-input").inputText())
        runOnIdle { assertEquals(150_250L, previews.last()) }
        range = onNodeWithTag("danmaku-shift-slider")
            .fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(120f, range.current)

        onNodeWithTag("danmaku-shift-confirm").performClick()
        onNodeWithTag("danmaku-time-shift-dialog").assertDoesNotExist()
        runOnIdle { assertEquals(150_250L, committed) }
    }

    @Test
    fun `invalid input disables confirm and cancel rolls back preview`() = runAniComposeUiTest {
        var open by mutableStateOf(true)
        var committed: Long? = null
        val previews = mutableListOf<Long?>()
        setContent {
            ProvideCompositionLocalsForPreview {
                if (open) {
                    DanmakuTimeShiftDialog(
                        serviceName = "Dandanplay",
                        currentShiftMillis = 2_500L,
                        onDismissRequest = { open = false },
                        onConfirm = {
                            committed = it
                            open = false
                        },
                        onPreviewShift = { previews += it },
                    )
                }
            }
        }
        onNodeWithTag("danmaku-shift-input").performTextReplacement("12.3456")
        onNodeWithTag("danmaku-shift-confirm").assertIsNotEnabled()
        runOnIdle { assertTrue(previews.none { it == 1_234_560L || it == 12_345L }) }

        onNodeWithTag("danmaku-shift-input").performTextReplacement("-90.125")
        onNodeWithTag("danmaku-shift-confirm").assertIsEnabled()
        runOnIdle { assertEquals(-90_125L, previews.last()) }

        onNodeWithTag("danmaku-shift-cancel").performClick()
        onNodeWithTag("danmaku-time-shift-dialog").assertDoesNotExist()
        runOnIdle {
            assertNull(committed)
            assertNull(previews.last())
        }
    }

    @Test
    fun `external close rolls back active preview`() = runAniComposeUiTest {
        var open by mutableStateOf(true)
        var committed: Long? = null
        val previews = mutableListOf<Long?>()
        setContent {
            ProvideCompositionLocalsForPreview {
                if (open) {
                    DanmakuTimeShiftDialog(
                        serviceName = "Dandanplay",
                        currentShiftMillis = 0L,
                        onDismissRequest = { open = false },
                        onConfirm = {
                            committed = it
                            open = false
                        },
                        onPreviewShift = { previews += it },
                    )
                }
            }
        }
        onNodeWithTag("danmaku-shift-input").performTextReplacement("5")
        runOnIdle { assertEquals(5_000L, previews.last()) }

        runOnIdle { open = false }
        waitForIdle()
        runOnIdle {
            assertNull(committed)
            assertNull(previews.last())
        }
    }

    @Test
    fun `real slider drag keeps single slider in place and hides other dialog content until release`() = runAniComposeUiTest {
        var open by mutableStateOf(true)
        var committed: Long? = null
        val previews = mutableListOf<Long?>()
        val previewing = mutableListOf<Boolean>()
        setContent {
            ProvideCompositionLocalsForPreview {
                if (open) {
                    DanmakuTimeShiftDialog(
                        serviceName = "Dandanplay",
                        currentShiftMillis = 0L,
                        onDismissRequest = { open = false },
                        onConfirm = {
                            committed = it
                            open = false
                        },
                        onPreviewShift = { previews += it },
                        onPreviewingChange = { previewing += it },
                    )
                }
            }
        }
        runOnIdle { assertTrue(previews.isEmpty(), "opening dialog must not trigger preview") }

        val dialogTag = "danmaku-time-shift-dialog"
        val sliderTag = "danmaku-shift-slider"
        val inputTag = "danmaku-shift-input"
        val boundsBefore = onNodeWithTag(sliderTag).fetchSemanticsNode().boundsInRoot
        val dialogBounds = onNodeWithTag(dialogTag).fetchSemanticsNode().boundsInRoot
        val inputBounds = onNodeWithTag(inputTag).fetchSemanticsNode().boundsInRoot
        val inputCenterX = ((inputBounds.left + inputBounds.right) / 2f - dialogBounds.left).toInt()
        val inputCenterY = ((inputBounds.top + inputBounds.bottom) / 2f - dialogBounds.top).toInt()
        val imageBefore = onNodeWithTag(dialogTag).captureToImage()
        val panelTopBefore = imageBefore.alphaAt(imageBefore.width / 2, 6)
        val contentBefore = imageBefore.alphaAt(inputCenterX, inputCenterY)
        assertTrue(panelTopBefore > 0.99f, "panel background should be opaque before drag, was $panelTopBefore")
        assertTrue(contentBefore > 0.99f, "dialog content should be opaque before drag, was $contentBefore")

        // 按下并移动，不松手。
        onNodeWithTag(sliderTag).performTouchInput {
            down(center)
            moveBy(Offset(40f, 0f))
            advanceEventTime(200)
            moveBy(Offset(80f, 0f))
        }
        waitForIdle()
        mainClock.advanceTimeBy(300)
        waitForIdle()

        runOnIdle { assertEquals(true, previewing.last(), "dragging should be reported while pointer is down") }
        onAllNodesWithTag(sliderTag).assertCountEquals(1)
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).assertCountEquals(1)
        onNodeWithTag("danmaku-shift-preview").assertDoesNotExist()
        onNodeWithTag(sliderTag).assertIsDisplayed()
        val boundsDuring = onNodeWithTag(sliderTag).fetchSemanticsNode().boundsInRoot
        assertEquals(boundsBefore, boundsDuring, "slider must keep its original position and width while dragging")
        onNodeWithTag(inputTag).assertExists("non-slider content should remain in layout, only transparent")

        val imageDuring = onNodeWithTag(dialogTag).captureToImage()
        assertEquals(
            0f,
            imageDuring.alphaAt(imageDuring.width / 2, 6),
            "panel background/shadow should be transparent while dragging",
        )
        assertEquals(
            0f,
            imageDuring.alphaAt(inputCenterX, inputCenterY),
            "input should be transparent while dragging",
        )
        val offset = onNodeWithTag("danmaku-shift-current").assertIsDisplayed()
        val seconds = onNodeWithTag(inputTag).inputText().toLong()
        assertTrue(seconds > 0)
        assertTrue(offset.fetchSemanticsNode().config[SemanticsProperties.Text].single().text.endsWith("+$seconds s"))
        val labelImage = offset.captureToImage()
        assertTrue(labelImage.alphaAt(labelImage.width / 2, labelImage.height / 2) >= 0.7f)
        assertTrue(labelImage.alphaAt(labelImage.width / 2, 1) >= 0.7f)
        val sliderImageDuring = onNodeWithTag(sliderTag).captureToImage()
        assertTrue(
            sliderImageDuring.opaquePixelCount() > 0,
            "slider must still be actually drawn while dragging",
        )

        // 在拖动后的位置松手。
        onNodeWithTag(sliderTag).performTouchInput {
            moveTo(center + Offset(120f, 0f))
            up()
        }
        waitForIdle()
        mainClock.advanceTimeBy(300)
        waitForIdle()

        runOnIdle {
            assertTrue(previewing.any { it }, "dragging should be reported")
            assertFalse(previewing.last(), "previewing should end after release")
        }
        onAllNodesWithTag(sliderTag).assertCountEquals(1)
        onNodeWithTag(sliderTag).assertIsDisplayed()
        val boundsAfter = onNodeWithTag(sliderTag).fetchSemanticsNode().boundsInRoot
        assertEquals(boundsBefore, boundsAfter, "slider bounds should be unchanged after release")
        val imageAfter = onNodeWithTag(dialogTag).captureToImage()
        assertTrue(
            imageAfter.alphaAt(imageAfter.width / 2, 6) > 0.99f,
            "panel background should be restored after release",
        )
        assertTrue(
            imageAfter.alphaAt(inputCenterX, inputCenterY) > 0.99f,
            "dialog content should be restored after release",
        )

        val previewed = previews.filterNotNull().lastOrNull()
        assertNotNull(previewed, "slider drag should produce a preview value")
        assertTrue(previewed != 0L, "slider drag should move the value away from zero")
        val input = onNodeWithTag(inputTag).inputText()
        assertEquals(previewed, parseDanmakuShiftSeconds(input))

        onNodeWithTag("danmaku-shift-confirm").performClick()
        onNodeWithTag(dialogTag).assertDoesNotExist()
        runOnIdle { assertEquals(previewed, committed) }
    }

    @Test
    fun `input error disappearing during drag does not move slider`() = runAniComposeUiTest {
        var open by mutableStateOf(true)
        val previews = mutableListOf<Long?>()
        setContent {
            ProvideCompositionLocalsForPreview {
                if (open) {
                    DanmakuTimeShiftDialog(
                        serviceName = "Dandanplay",
                        currentShiftMillis = 0L,
                        onDismissRequest = { open = false },
                        onConfirm = { open = false },
                        onPreviewShift = { previews += it },
                    )
                }
            }
        }
        onNodeWithTag("danmaku-shift-input").performTextReplacement("12.3456")
        onNodeWithTag("danmaku-shift-confirm").assertIsNotEnabled()
        waitForIdle()
        val boundsWithError = onNodeWithTag("danmaku-shift-slider").fetchSemanticsNode().boundsInRoot

        onNodeWithTag("danmaku-shift-slider").performTouchInput {
            down(center)
            moveBy(Offset(60f, 0f))
        }
        waitForIdle()
        mainClock.advanceTimeBy(300)
        waitForIdle()

        onNodeWithTag("danmaku-shift-slider").assertIsDisplayed()
        val boundsDuring = onNodeWithTag("danmaku-shift-slider").fetchSemanticsNode().boundsInRoot
        assertEquals(boundsWithError, boundsDuring, "hiding the input error must not shift the slider")

        onNodeWithTag("danmaku-shift-slider").performTouchInput {
            moveTo(center + Offset(60f, 0f))
            up()
        }
        waitForIdle()
        mainClock.advanceTimeBy(300)
        waitForIdle()

        val input = onNodeWithTag("danmaku-shift-input").inputText()
        val previewed = previews.filterNotNull().lastOrNull()
        assertNotNull(previewed, "slider drag should produce a preview value")
        assertEquals(previewed, parseDanmakuShiftSeconds(input))
        onNodeWithTag("danmaku-shift-confirm").assertIsEnabled()
    }
}
