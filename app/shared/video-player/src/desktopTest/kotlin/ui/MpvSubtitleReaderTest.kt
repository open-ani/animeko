/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.ui

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import me.him188.ani.app.data.models.preference.SubtitleStyle
import me.him188.ani.app.data.models.preference.SubtitleTextConversion
import me.him188.ani.app.domain.player.SubtitleTextConverter
import me.him188.ani.app.videoplayer.subtitle.AssSubtitlePresentation
import me.him188.ani.app.videoplayer.subtitle.MpvAssSource
import me.him188.ani.app.videoplayer.subtitle.SubtitleAppearance
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.openani.mediamp.ffmpeg.FFmpegKit
import org.openani.mediamp.mpv.MPVHandle

/** 使用应用的 mpv runtime 解码字幕，路径由测试环境提供。 */
@EnabledIfEnvironmentVariable(named = "ANI_TEST_MPV_DIR", matches = ".+")
class MpvSubtitleReaderTest {
    @Test
    fun `selected native text remains decoded during conversion and visibility is restored`() = runTest {
        MPVHandle.setRuntimeLibraryDirectory(checkNotNull(System.getenv("ANI_TEST_MPV_DIR")), false)
        val directory = Files.createTempDirectory("ani-subtitle-native-")
        try {
            val media = checkNotNull(System.getenv("ANI_TEST_MPV_MEDIA"))
            val caption = directory.resolve("caption.srt")
            Files.writeString(caption, "1\n00:00:00,000 --> 00:00:04,000\n软件與網絡\nHello\n")
            MPVHandle(Any()).use { handle ->
                handle.option("vo", "null")
                handle.option("ao", "null")
                handle.option("pause", "yes")
                handle.option("keep-open", "yes")
                assertTrue(handle.initialize())
                assertTrue(handle.command("loadfile", media))
                waitUntil { handle.getPropertyString("duration")?.toDoubleOrNull()?.let { it > 0 } == true }
                assertTrue(handle.command("sub-add", caption.toString(), "select"))
                assertTrue(handle.command("seek", "1", "absolute+exact"))
                waitUntil { handle.getPropertyString("sub-text")?.contains("软件與網絡") == true }
                MpvSubtitleReader(handle).use { reader ->
                    val original = reader.read(true)
                    assertEquals("软件與網絡\nHello", original)
                    assertFalse(handle.getPropertyBoolean("sub-visibility"))
                    assertEquals("軟件與網絡\nHello", SubtitleTextConverter().convert(original, SubtitleTextConversion.TRADITIONAL))
                    assertEquals("", reader.read(false))
                    assertTrue(handle.getPropertyBoolean("sub-visibility"))
                    assertTrue(handle.setPropertyDouble("sub-delay", 2.0))
                    assertTrue(handle.command("seek", "1", "absolute+exact"))
                    waitUntil { reader.read(true).isEmpty() }
                    assertTrue(handle.command("seek", "3", "absolute+exact"))
                    waitUntil { reader.read(true).contains("软件與網絡") }
                    assertTrue(handle.setPropertyDouble("sub-delay", -2.0))
                    assertTrue(handle.command("seek", "3", "absolute+exact"))
                    waitUntil { reader.read(true).isEmpty() }
                    assertTrue(handle.command("seek", "1", "absolute+exact"))
                    waitUntil { reader.read(true).contains("软件與網絡") }
                    assertTrue(handle.setPropertyString("sid", "no"))
                    waitUntil { reader.read(true).isEmpty() }
                }
                assertTrue(handle.getPropertyBoolean("sub-visibility"))
            }
        } finally {
            Files.list(directory).use { files -> files.forEach { Files.deleteIfExists(it) } }
            Files.deleteIfExists(directory)
        }
    }

    @Test
    fun `positioned ASS stays with mpv during text capture`() = runTest {
        val runtimeDirectory = checkNotNull(System.getenv("ANI_TEST_MPV_DIR"))
        MPVHandle.setRuntimeLibraryDirectory(runtimeDirectory, false)
        FFmpegKit.setRuntimeLibraryDirectory(runtimeDirectory, false)
        val caption = Files.createTempFile("ani-positioned-subtitle-", ".ass")
        val embeddedCaption = Files.createTempFile("ani-embedded-subtitle-", ".mks")
        try {
            Files.writeString(
                caption,
                """
                [Script Info]
                ScriptType: v4.00+
                PlayResX: 640
                PlayResY: 360

                [V4+ Styles]
                Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
                Style: Default,Arial,32,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,2,0,2,10,10,10,1

                [Events]
                Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
                Dialogue: 0,0:00:00.00,0:00:04.00,Default,,0,0,0,,{\an7\pos(400,42)}標\N題
                Dialogue: 0,0:00:00.00,0:00:04.00,Default,,0,0,0,,臺詞
                """.trimIndent() + "\n",
            )
            val muxing = FFmpegKit().execute(
                listOf(
                    "-nostdin", "-loglevel", "error", "-y", "-i", caption.toString(), "-c:s", "copy",
                    "-f", "matroska", embeddedCaption.toString(),
                ),
            )
            assertTrue(muxing.isSuccess)
            val media = checkNotNull(System.getenv("ANI_TEST_MPV_MEDIA"))
            MPVHandle(Any()).use { handle ->
                handle.option("vo", "null")
                handle.option("ao", "null")
                handle.option("pause", "yes")
                handle.option("keep-open", "yes")
                assertTrue(handle.initialize())
                assertTrue(handle.command("loadfile", media))
                waitUntil { handle.getPropertyString("duration")?.toDoubleOrNull()?.let { it > 0 } == true }
                assertTrue(handle.command("sub-add", caption.toString(), "select"))
                assertTrue(handle.command("seek", "1", "absolute+exact"))
                waitUntil { handle.getPropertyString("sub-text")?.contains("臺詞") == true }

                MpvSubtitleReader(handle).use { reader ->
                    assertEquals("", reader.read(true))
                    assertTrue(handle.getPropertyBoolean("sub-visibility"))
                }
                MpvSubtitleReader(handle, preserveAssLayout = false).use { reader ->
                    val text = reader.read(true)
                    assertContains(text, "標\n題")
                    assertContains(text, "臺詞")
                    assertFalse(handle.getPropertyBoolean("sub-visibility"))
                }
                assertTrue(handle.getPropertyBoolean("sub-visibility"))

                val originalId = handle.getPropertyInt("sid")
                val script = checkNotNull(MpvAssSource(embeddedCaption.toString(), streamIndex = 0).read())
                val edited = AssSubtitlePresentation(
                    SubtitleAppearance(
                        fontScale = 1.5f,
                        style = SubtitleStyle(
                            preserveAssEffects = false,
                            bold = true,
                            backgroundEnabled = true,
                            outlineWidth = 4f,
                            verticalPosition = 0.25f,
                            overrideVerticalPosition = true,
                        ),
                    ),
                    SubtitleTextConversion.SIMPLIFIED,
                ).apply(script)
                assertContains(edited, "Style: Default,Arial,48.0")
                assertContains(edited, """{\an7\pos(400,42)}标\N题""")
                assertContains(edited, """{\an5\pos(320,90)}台词""")
                assertContains(edited, ",&H66000000,-1,0,0,0,100,100,0,0,4,2.0,2.0,")
                val renderer = MpvEditedAssTrack(handle)
                try {
                    renderer.update(edited)
                    assertTrue(renderer.rendering)
                    assertEquals(originalId, handle.getPropertyInt("sid"))
                    assertFalse(handle.getPropertyBoolean("sub-visibility"))
                    waitUntil { handle.getPropertyString("secondary-sub-text")?.contains("标\n题") == true }
                } finally {
                    renderer.update(null)
                }
                assertEquals(originalId, handle.getPropertyInt("sid"))
                assertTrue(handle.getPropertyBoolean("sub-visibility"))
            }
        } finally {
            Files.deleteIfExists(caption)
            Files.deleteIfExists(embeddedCaption)
        }
    }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (!condition()) {
            assertTrue(System.nanoTime() < deadline, "mpv subtitle state did not settle")
            Thread.sleep(20)
        }
    }
}
