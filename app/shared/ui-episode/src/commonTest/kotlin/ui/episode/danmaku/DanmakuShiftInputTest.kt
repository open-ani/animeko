/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.episode.danmaku

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DanmakuShiftInputTest {
    @Test
    fun `parse accepts signed integer and up to three decimal seconds`() {
        assertEquals(0L, parseDanmakuShiftSeconds("0"))
        assertEquals(120_000L, parseDanmakuShiftSeconds("120"))
        assertEquals(120_000L, parseDanmakuShiftSeconds("+120"))
        assertEquals(-90_500L, parseDanmakuShiftSeconds("-90.5"))
        assertEquals(-120_125L, parseDanmakuShiftSeconds(" -120.125 "))
        assertEquals(-120_125L, parseDanmakuShiftSeconds("\u2212120.125"))
        assertEquals(500L, parseDanmakuShiftSeconds(".5"))
        assertEquals(-500L, parseDanmakuShiftSeconds("-.5"))
        assertEquals(1_230L, parseDanmakuShiftSeconds("1.23"))
        assertEquals(1_234L, parseDanmakuShiftSeconds("1.234"))
        assertEquals(1_200L, parseDanmakuShiftSeconds("1.200"))
        assertEquals(86_400_000L, parseDanmakuShiftSeconds("86400"))
        assertEquals(86_400_125L, parseDanmakuShiftSeconds("86400.125"))
    }

    @Test
    fun `parse rejects malformed and over precision input`() {
        for (input in listOf(
            "",
            " ",
            "+",
            "-",
            ".",
            "1.",
            "1.2345",
            "1.2.3",
            "1,5",
            "abc",
            "1 s",
            "--1",
            "+-1",
            "1e3",
            "\u2212",
        )) {
            assertNull(parseDanmakuShiftSeconds(input), "expected invalid: <$input>")
        }
    }

    @Test
    fun `parse and format saturate at long bounds without wraparound`() {
        assertEquals(Long.MAX_VALUE, parseDanmakuShiftSeconds("9223372036854775.807"))
        assertEquals(Long.MAX_VALUE, parseDanmakuShiftSeconds(formatDanmakuShiftSeconds(Long.MAX_VALUE)))
        assertEquals(Long.MIN_VALUE, parseDanmakuShiftSeconds("-9223372036854775.808"))
        assertEquals(Long.MIN_VALUE, parseDanmakuShiftSeconds(formatDanmakuShiftSeconds(Long.MIN_VALUE)))
        assertNull(parseDanmakuShiftSeconds("9223372036854775.808"))
        assertNull(parseDanmakuShiftSeconds("-9223372036854775.809"))
        assertNull(parseDanmakuShiftSeconds("9223372036854776"))
        assertNull(parseDanmakuShiftSeconds("999999999999999999999999999999"))
        assertNull(parseDanmakuShiftSeconds("-999999999999999999999999999999"))
        assertEquals("9223372036854775.807", formatDanmakuShiftSeconds(Long.MAX_VALUE))
        assertEquals("-9223372036854775.808", formatDanmakuShiftSeconds(Long.MIN_VALUE))
    }

    @Test
    fun `format preserves exact milliseconds up to three decimals`() {
        assertEquals("0", formatDanmakuShiftSeconds(0))
        assertEquals("1", formatDanmakuShiftSeconds(1_000))
        assertEquals("-1", formatDanmakuShiftSeconds(-1_000))
        assertEquals("0.5", formatDanmakuShiftSeconds(500))
        assertEquals("-0.5", formatDanmakuShiftSeconds(-500))
        assertEquals("1.234", formatDanmakuShiftSeconds(1_234))
        assertEquals("-1.25", formatDanmakuShiftSeconds(-1_250))
        assertEquals("0.001", formatDanmakuShiftSeconds(1))
        assertEquals("-0.001", formatDanmakuShiftSeconds(-1))
        assertEquals("120.125", formatDanmakuShiftSeconds(120_125))
        assertEquals("121.5", formatDanmakuShiftSeconds(121_500))
        assertEquals("+1.234 s", formatDanmakuShiftLabel(1_234))
        assertEquals("-90.5 s", formatDanmakuShiftLabel(-90_500))
        assertEquals("0 s", formatDanmakuShiftLabel(0))
    }

    @Test
    fun `one second adjustments keep decimals and saturate on overflow`() {
        assertEquals(-119_125L, addDanmakuShiftMillis(-120_125L, 1_000L))
        assertEquals(-121_125L, addDanmakuShiftMillis(-120_125L, -1_000L))
        assertEquals(121_500L, addDanmakuShiftMillis(120_500L, 1_000L))
        assertEquals(Long.MAX_VALUE, addDanmakuShiftMillis(Long.MAX_VALUE, 1_000L))
        assertEquals(Long.MAX_VALUE, addDanmakuShiftMillis(Long.MAX_VALUE - 10L, 1_000L))
        assertEquals(Long.MIN_VALUE, addDanmakuShiftMillis(Long.MIN_VALUE, -1_000L))
        assertEquals(Long.MIN_VALUE, addDanmakuShiftMillis(Long.MIN_VALUE + 10L, -1_000L))
        assertEquals(Long.MAX_VALUE, addDanmakuShiftMillis(Long.MAX_VALUE, -1_000L) + 1_000L)
    }

    @Test
    fun `slider projects out of range values and only produces whole seconds`() {
        assertEquals(120L, DANMAKU_SHIFT_SLIDER_MAX_SECONDS)
        assertEquals(239, DANMAKU_SHIFT_SLIDER_STEPS)
        assertEquals(150L, DANMAKU_SHIFT_PREVIEW_INTERVAL_MILLIS)
        assertEquals(120f, projectDanmakuShiftToSliderSeconds(120_500L))
        assertEquals(-120f, projectDanmakuShiftToSliderSeconds(-120_500L))
        assertEquals(90.5f, projectDanmakuShiftToSliderSeconds(90_500L))
        assertEquals(120_000L, sliderSecondsToDanmakuShiftMillis(120f))
        assertEquals(-120_000L, sliderSecondsToDanmakuShiftMillis(-120f))
        assertEquals(30_000L, sliderSecondsToDanmakuShiftMillis(30.2f))
        assertEquals(-30_000L, sliderSecondsToDanmakuShiftMillis(-30.2f))
        assertEquals(120_000L, sliderSecondsToDanmakuShiftMillis(150f))
        assertEquals(-120_000L, sliderSecondsToDanmakuShiftMillis(-150f))
    }

    @Test
    fun `preview batcher coalesces drag values and flushes final value`() {
        val batcher = DanmakuShiftPreviewBatcher(initialMillis = 5_000L)
        assertNull(batcher.flush(5_000L))
        assertNull(batcher.onValueChange(6_000L, coalesce = true))
        assertNull(batcher.onValueChange(7_000L, coalesce = true))
        assertNull(batcher.onValueChange(8_000L, coalesce = true))
        assertEquals(8_000L, batcher.onTick())
        assertNull(batcher.onTick())
        assertNull(batcher.onValueChange(8_000L, coalesce = true))
        assertNull(batcher.onTick())
        assertNull(batcher.onValueChange(9_000L, coalesce = true))
        assertEquals(9_500L, batcher.flush(9_500L))
        assertNull(batcher.flush(9_500L))
        assertEquals(6_000L, batcher.onValueChange(6_000L, coalesce = false))
        assertNull(batcher.onValueChange(6_000L, coalesce = false))
    }
}
