/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.danmaku

import me.him188.ani.danmaku.api.DanmakuContent
import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.DanmakuLocation
import me.him188.ani.danmaku.api.DanmakuServiceId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class DanmakuAssRendererTest {
    private val style = CastDanmakuStyle(
        fontSize = 0.05f, speed = 0.25f, safeSeparation = 0.05f, strokeWidth = 0.002f, bold = true, alpha = 0.8f,
        displayArea = 0.25f, enableColor = true, enableTop = true, enableFloating = true, enableBottom = true,
    )

    private var nextId = 0

    private fun danmaku(
        timeMillis: Long,
        text: String = "弹幕",
        location: DanmakuLocation = DanmakuLocation.NORMAL,
        color: Int = 0xFFFFFF,
    ) = DanmakuInfo(
        id = "id-${nextId++}",
        serviceId = DanmakuServiceId.Animeko,
        senderId = "sender",
        content = DanmakuContent(timeMillis, color, text, location),
    )

    private fun layout(vararg items: DanmakuInfo, style: CastDanmakuStyle = this.style) =
        DanmakuAssRenderer.layout(CastDanmaku(items.toList(), style), 1920, 1080, "Test Font")

    private fun dialogues(ass: String) = ass.lines().filter { it.startsWith("Dialogue:") }

    @Test
    fun `a floating danmaku crosses the frame from the right edge`() {
        val event = layout(danmaku(1_000)).events.single()
        assertEquals(1_000, event.startMillis)
        assertEquals(1920, event.startX)
        assertTrue(event.endX < 0, "must end outside the left edge, was ${event.endX}")
        // 基础速度 0.25 个画面高度每秒 = 270 px/s; 两个字的弹幕不加速, 只有随机波动
        val speed = (event.startX - event.endX) / ((event.endMillis - event.startMillis) / 1000.0)
        assertTrue(speed in 240.0..300.0, "speed was $speed")
    }

    @Test
    fun `danmaku at the same time go to different tracks`() {
        val events = layout(danmaku(1_000), danmaku(1_000), danmaku(1_000)).events
        assertEquals(3, events.map { it.y }.distinct().size)
        assertEquals(events.map { it.y }.sorted(), events.map { it.y })
    }

    @Test
    fun `a track is reused once the previous danmaku has fully entered`() {
        val events = layout(danmaku(1_000), danmaku(20_000)).events
        assertEquals(events[0].y, events[1].y)
    }

    @Test
    fun `danmaku that fit no track are dropped`() {
        // 显示区域只够一条轨道
        val narrow = style.copy(displayArea = 0.08f)
        val events = layout(danmaku(1_000), danmaku(1_050), style = narrow).events
        assertEquals(1, events.size)
    }

    @Test
    fun `a faster danmaku does not catch up with the one before it`() {
        // 后一条长得多因而更快: 即使前一条已经完全进入画面, 也要等到追不上它时才能进同一条轨道
        val long = "很长很长很长很长很长很长很长很长很长很长很长很长的弹幕"
        val events = layout(danmaku(1_000), danmaku(2_200, long), style = style.copy(displayArea = 0.08f)).events
        assertEquals(1, events.size)
        assertEquals(2, layout(danmaku(1_000), danmaku(9_000, long), style = style.copy(displayArea = 0.08f)).events.size)
    }

    @Test
    fun `fixed danmaku stay for five seconds at the top or the bottom`() {
        val events = layout(
            danmaku(2_000, location = DanmakuLocation.TOP),
            danmaku(2_000, location = DanmakuLocation.BOTTOM),
        ).events
        val (top, bottom) = events
        assertEquals(5_000, top.endMillis - top.startMillis)
        assertEquals(top.startX, top.endX)
        assertEquals(960, top.startX)
        assertTrue(top.y < 100)
        assertTrue(bottom.y > 980)
        assertTrue("an8" in top.tags)
        assertTrue("an2" in bottom.tags)
    }

    @Test
    fun `disabled kinds are left out`() {
        val items = arrayOf(
            danmaku(1_000),
            danmaku(1_000, location = DanmakuLocation.TOP),
            danmaku(1_000, location = DanmakuLocation.BOTTOM),
        )
        assertEquals(3, layout(*items).events.size)
        assertEquals(2, layout(*items, style = style.copy(enableFloating = false)).events.size)
        assertEquals(2, layout(*items, style = style.copy(enableTop = false)).events.size)
        assertEquals(2, layout(*items, style = style.copy(enableBottom = false)).events.size)
    }

    @Test
    fun `colors are written as BGR and can be disabled`() {
        val red = danmaku(1_000, color = 0xFF0000)
        assertTrue("\\c&H0000FF&" in layout(red).events.single().tags)
        assertEquals("", layout(red, style = style.copy(enableColor = false)).events.single().tags)
        assertEquals("", layout(danmaku(1_000, color = 0xFFFFFF)).events.single().tags)
    }

    @Test
    fun `dark text gets a light outline`() {
        assertTrue("\\3c&HFFFFFF&" in layout(danmaku(1_000, color = 0x101010)).events.single().tags)
    }

    @Test
    fun `text that looks like ASS markup is shown literally`() {
        val event = layout(danmaku(1_000, "{\\an8}a\\Nb")).events.single()
        // 花括号被转义, 反斜杠与后面的字母之间被隔开
        assertTrue(event.text.startsWith("\\{"), event.text)
        assertFalse("\\N" in event.text, event.text)
        assertFalse("\\an8" in event.text, event.text)
    }

    @Test
    fun `emoji are left out because they cannot be drawn`() {
        val events = layout(
            danmaku(1_000, "笑死\uD83D\uDE02\uD83D\uDE02"),
            // 只有表情的弹幕没有可显示的内容
            danmaku(2_000, "\uD83D\uDE02\uD83D\uDC4D\uD83C\uDFFB"),
            // 由多个表情组合成的一个, 以及带变体选择符的符号
            danmaku(3_000, "家\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67人 \u2764\uFE0F"),
            // 辅助平面的汉字不是表情
            danmaku(4_000, "\uD842\uDFB7野家"),
        ).events
        assertEquals(listOf("笑死", "家人 \u2764", "\uD842\uDFB7野家"), events.map { it.text })
        // 宽度按留下来的字算: 与两个汉字的弹幕一样宽
        assertEquals(layout(danmaku(1_000, "笑死")).events.single().endX, events[0].endX)
    }

    @Test
    fun `the script declares the frame size and the style`() {
        val ass = layout(danmaku(1_000)).render()
        assertTrue("PlayResX: 1920" in ass)
        assertTrue("PlayResY: 1080" in ass)
        // 0.8 的不透明度写成 0x33 的透明度; 字号是行高: 0.05 * 1080 * 1.4
        assertTrue("Style: Danmaku,Test Font,76,&H33FFFFFF," in ass, ass)
        val dialogue = dialogues(ass).single()
        assertTrue(dialogue.startsWith("Dialogue: 0,0:00:01.00,"), dialogue)
        assertTrue("\\move(1920," in dialogue, dialogue)
        assertTrue(dialogue.endsWith("}弹幕"), dialogue)
    }

    @Test
    fun `rendering from a later time shifts the events`() {
        val script = layout(danmaku(1_000), danmaku(60_000), danmaku(61_000, location = DanmakuLocation.TOP))
        val shifted = dialogues(script.render(fromMillis = 58_000))
        // 第一条在 58 秒之前就结束了
        assertEquals(2, shifted.size)
        assertTrue(shifted[0].startsWith("Dialogue: 0,0:00:02.00,"), shifted[0])
        assertTrue(shifted[1].startsWith("Dialogue: 1,0:00:03.00,0:00:08.00,"), shifted[1])
    }

    @Test
    fun `a danmaku on screen at the start time continues from where it was`() {
        val script = layout(danmaku(10_000), danmaku(10_000, location = DanmakuLocation.TOP))
        val floating = script.events.first { it.startX != it.endX }
        val middle = (floating.startMillis + floating.endMillis) / 2
        val lines = dialogues(script.render(fromMillis = middle))
        val moving = lines.first { "\\move" in it }
        assertTrue(moving.startsWith("Dialogue: 0,0:00:00.00,"), moving)
        val startX = Regex("""\\move\((-?\d+),""").find(moving)!!.groupValues[1].toInt()
        val expected = (floating.startX + floating.endX) / 2
        assertTrue(kotlin.math.abs(startX - expected) <= 2, "expected about $expected, was $startX")
        assertNotEquals(floating.startX, startX)
    }

    @Test
    fun `wide characters count as one em and latin as about half`() {
        assertEquals(4f, DanmakuAssRenderer.estimateWidthEm("哈哈哈哈"))
        assertEquals(2.4f, DanmakuAssRenderer.estimateWidthEm("abcd"), 0.001f)
        assertEquals(1f, DanmakuAssRenderer.estimateWidthEm("\uD83D\uDE00"))
    }
}
