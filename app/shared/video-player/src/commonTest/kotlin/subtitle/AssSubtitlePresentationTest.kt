/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 * https://github.com/open-ani/animeko/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.subtitle

import kotlinx.coroutines.test.runTest
import me.him188.ani.app.data.models.preference.SubtitleStyle
import me.him188.ani.app.data.models.preference.SubtitleTextConversion
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AssSubtitlePresentationTest {
    @Test
    fun `keeps layout while applying text and appearance settings`() = runTest {
        val presentation = AssSubtitlePresentation(
            SubtitleAppearance(
                fontScale = 1.5f,
                style = SubtitleStyle(
                    preserveAssEffects = false, bold = true, textColor = 0xFFFF0000,
                    backgroundEnabled = true, backgroundOpacity = 0.5f,
                    verticalPosition = 0.25f, overrideVerticalPosition = true,
                ),
            ),
            SubtitleTextConversion.SIMPLIFIED,
        )
        val script = presentation.apply(fixture)
        assertTrue(presentation.needsEditedScript)
        assertContains(script, """{\an7\pos(420,52)\fs48.0\fn@Noto Sans CJK SC}字幕转换\N你好,世界""")
        assertContains(script, """{\an5\pos(320,90)}普通对白""")
        assertContains(script, "&H000000FF")
        assertContains(script, "&H80000000,-1,4")
        assertFalse("""\fad""" in script)
        assertFalse("""\t(""" in script)
        assertFalse("""\k20""" in script)
        assertFalse("m 0 0" in script)
        assertFalse("""\1c&HFFFFFF&""" in script)
    }

    @Test
    fun `keeps effects without keeping authored positions`() = runTest {
        val script = AssSubtitlePresentation(
            SubtitleAppearance(style = SubtitleStyle(preserveAssLayout = false, preserveAssEffects = true)),
            SubtitleTextConversion.ORIGINAL,
        ).apply(fixture)
        assertFalse("""\move""" in script)
        assertFalse("""\an7""" in script)
        assertContains(script, """\fad(100,200)\t(0,100,\1c&H010203&)""")
        assertContains(script, """{\p1}m 0 0 l 10 10{\p0}""")
    }

    @Test
    fun `default does not replace the native track`() {
        assertFalse(AssSubtitlePresentation(SubtitleAppearance(), SubtitleTextConversion.ORIGINAL).needsEditedScript)
        assertFalse(
            AssSubtitlePresentation(SubtitleAppearance(style = SubtitleStyle(preserveAssLayout = false)), SubtitleTextConversion.ORIGINAL)
                .keepsScript,
        )
    }

    private val fixture = """
        [Script Info]
        ScriptType: v4.00+
        PlayResX: 640
        PlayResY: 360

        [V4+ Styles]
        Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV
        Style: Default,Arial,32,&H00FFFFFF,&H00FFFFFF,&H00000000,&H00000000,0,1,2,0,2,0,0,16

        [Events]
        Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
        Dialogue: 0,0:00:00.00,0:00:04.00,Default,,0,0,0,,{\an7\move(420,52,450,52)\fs32\fn@Noto Sans CJK SC\b0\1c&HFFFFFF&\fad(100,200)\t(0,100,\1c&H010203&)\k20}字幕轉換\N你好,世界
        Dialogue: 1,0:00:00.00,0:00:04.00,Default,,0,0,0,,普通對白
        Dialogue: 2,0:00:00.00,0:00:04.00,Default,,0,0,0,,{\p1}m 0 0 l 10 10{\p0}
    """.trimIndent()
}
