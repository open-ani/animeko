/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 * https://github.com/open-ani/animeko/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.subtitle

import kotlin.math.roundToInt
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import me.him188.ani.app.data.models.preference.SubtitleTextConversion
import me.him188.ani.app.domain.player.SubtitleTextConverter

internal data class AssSubtitlePresentation(
    val appearance: SubtitleAppearance,
    val conversion: SubtitleTextConversion,
) {
    private val style = appearance.effectiveStyle
    val keepsScript = style.preserveAssLayout || style.preserveAssEffects
    val needsEditedScript = keepsScript && (
        !style.preserveAssLayout || !style.preserveAssEffects || appearance.requiresTextOverlay ||
            conversion != SubtitleTextConversion.ORIGINAL
        )

    suspend fun apply(script: String): String {
        val converter = SubtitleTextConverter()
        val overrides = style.overrideEmbeddedStyle || style.textColor != 0xFFFFFFFF ||
            style.outlineColor != 0xFF000000 || style.outlineWidth != 2f || style.backgroundEnabled
        var section = ""
        var styleFields = emptyList<String>()
        var eventFields = emptyList<String>()
        var playResY = 0
        var playResX = 0
        for (line in script.lineSequence()) {
            if (line.startsWith("PlayResY:", ignoreCase = true)) playResY = line.substringAfter(':').trim().toIntOrNull() ?: 0
            if (line.startsWith("PlayResX:", ignoreCase = true)) playResX = line.substringAfter(':').trim().toIntOrNull() ?: 0
        }
        val scriptHeight = playResY.takeIf { it > 0 } ?: (playResX * 3 / 4).takeIf { it > 0 } ?: 288
        val scriptWidth = playResX.takeIf { it > 0 } ?: (scriptHeight * 4 / 3)
        val scale = appearance.effectiveFontScale
        val outline = style.outlineWidth * scriptHeight / 720f
        val position = style.verticalPosition.takeIf { style.overrideVerticalPosition }
        val output = StringBuilder(script.length)
        for (line in script.lineSequence()) {
            coroutineContext.ensureActive()
            val trimmed = line.trim()
            if (trimmed.startsWith('[') && trimmed.endsWith(']')) section = trimmed.lowercase()
            if (section in setOf("[v4+ styles]", "[v4 styles]") && trimmed.startsWith("Format:", ignoreCase = true)) {
                styleFields = trimmed.substringAfter(':').split(',').map { it.trim().lowercase() }
            }
            if (section == "[events]" && trimmed.startsWith("Format:", ignoreCase = true)) {
                eventFields = trimmed.substringAfter(':').split(',').map { it.trim().lowercase() }
            }
            val fields = when {
                trimmed.startsWith("Style:", ignoreCase = true) && section in setOf("[v4+ styles]", "[v4 styles]") -> styleFields
                trimmed.startsWith("Dialogue:", ignoreCase = true) && section == "[events]" -> eventFields
                else -> emptyList()
            }
            val values = if (fields.isEmpty()) emptyList() else trimmed.substringAfter(':').trimStart().split(',', limit = fields.size)
            if (fields.isEmpty() || values.size != fields.size) {
                output.appendLine(line)
                continue
            }
            val updated = values.toMutableList()
            fun change(field: String, value: String) {
                val index = fields.indexOf(field)
                if (index >= 0) updated[index] = value
            }
            if (section == "[events]") {
                if (!style.preserveAssEffects) change("effect", "")
                val index = fields.indexOf("text")
                if (index >= 0) {
                    val original = values[index]
                    val formatted = editDialogue(original, scale, overrides) {
                        converter.convert(it, conversion)
                    }
                    val anchored = style.preserveAssLayout && authoredPosition.containsMatchIn(original)
                    updated[index] = if (position != null && !anchored && formatted.isNotBlank()) {
                        val row = when {
                            position < 0.15f -> 8
                            position > 0.85f -> 2
                            else -> 5
                        }
                        "{\\an$row\\pos(${scriptWidth / 2},${(position * scriptHeight).roundToInt()})}" + formatted
                    } else formatted
                    if (updated[index].isBlank()) continue
                }
            } else {
                if (!style.preserveAssLayout) {
                    change("alignment", "2")
                    values.getOrNull(fields.indexOf("fontname"))?.trim()?.let {
                        change("fontname", it.removePrefix("@"))
                    }
                    change("marginl", "0")
                    change("marginr", "0")
                    change("marginv", (scriptHeight * 0.04).roundToInt().toString())
                }
                values.getOrNull(fields.indexOf("fontsize"))?.trim()?.toFloatOrNull()?.let { change("fontsize", (it * scale).toString()) }
                if (overrides) {
                    change("primarycolour", style.textColor.assColor())
                    change("secondarycolour", style.textColor.assColor())
                    change("outlinecolour", style.outlineColor.assColor())
                    change("tertiarycolour", style.outlineColor.assColor())
                    change("outline", outline.toString())
                    change("shadow", if (style.backgroundEnabled) (scriptHeight / 180f).toString() else "0")
                    change("borderstyle", if (style.backgroundEnabled) "4" else "1")
                    val alpha = ((1 - style.backgroundOpacity) * 255).roundToInt()
                    change("backcolour", style.backgroundColor.assColor(alpha))
                }
                if (style.bold) change("bold", "-1")
            }
            output.append(trimmed.substringBefore(':')).append(": ").appendLine(updated.joinToString(","))
        }
        return output.toString()
    }

    private suspend fun editDialogue(
        text: String,
        scale: Float,
        overrides: Boolean,
        convert: suspend (String) -> String,
    ): String {
        val result = StringBuilder(text.length)
        var end = 0
        var drawing = false
        suspend fun appendText(value: String) {
            if (!drawing) {
                var start = 0
                for (escape in textEscape.findAll(value)) {
                    result.append(convert(value.substring(start, escape.range.first)))
                    result.append(if (!style.preserveAssLayout && escape.value != "\\h") " " else escape.value)
                    start = escape.range.last + 1
                }
                result.append(convert(value.substring(start)))
            } else if (style.preserveAssEffects) {
                result.append(value)
            }
        }
        for (block in overrideBlock.findAll(text)) {
            appendText(text.substring(end, block.range.first))
            val tags = StringBuilder()
            for (tag in parseTags(block.groupValues[1])) {
                val name = tagName.find(tag)?.value.orEmpty()
                val value = tag.substring(name.length)
                if (name == "p") drawing = (value.trim().toIntOrNull() ?: 0) != 0
                if (!style.preserveAssLayout && name in positionTags) continue
                if (!style.preserveAssLayout && name == "move") continue
                if (!style.preserveAssEffects && name in effectTags) continue
                if (overrides && name in appearanceTags && !drawing) continue
                if (style.bold && name == "b") continue
                val edited = when (name) {
                    "move" -> if (!style.preserveAssEffects) {
                        val coordinates = value.trim().removeSurrounding("(", ")").split(',')
                        if (coordinates.size >= 4) "pos(${coordinates[0]},${coordinates[1]})" else ""
                    } else tag
                    "fs" -> value.trim().takeUnless { it.startsWith('+') || it.startsWith('-') }
                        ?.toFloatOrNull()?.let { "fs${it * scale}" } ?: tag
                    else -> if (!style.preserveAssLayout && tag.startsWith("fn@")) "fn" + tag.substring(3) else tag
                }
                if (edited.isNotEmpty()) tags.append('\\').append(edited)
            }
            if (tags.isNotEmpty()) result.append('{').append(tags).append('}')
            end = block.range.last + 1
        }
        appendText(text.substring(end))
        return result.toString()
    }
}

private val positionTags = setOf("an", "a", "pos", "org", "q", "fr", "frx", "fry", "frz", "fax", "fay", "fscx", "fscy", "fsp")
private val authoredPosition = Regex("""\\(?:pos|move)\s*\(""")
private val effectTags = setOf("t", "fad", "fade", "k", "K", "kf", "ko", "kt", "blur", "be", "clip", "iclip", "p", "pbo")
private val appearanceTags = setOf("c", "1c", "2c", "3c", "4c", "alpha", "1a", "2a", "3a", "4a", "bord", "xbord", "ybord", "shad", "xshad", "yshad")
private val tagName = Regex("^[1-4]?[A-Za-z]+")
private val textEscape = Regex("""\\[nNh]""")
private val overrideBlock = Regex("""\{([^}]*)}""")

private fun parseTags(block: String): List<String> {
    val tags = mutableListOf<String>()
    var start = -1
    var parentheses = 0
    for ((index, character) in block.withIndex()) {
        when (character) {
            '(' -> parentheses++
            ')' -> if (parentheses > 0) parentheses--
            '\\' -> if (parentheses == 0) {
                if (start >= 0) tags += block.substring(start, index)
                start = index + 1
            }
        }
    }
    if (start >= 0) tags += block.substring(start)
    return tags
}

private fun Long.assColor(alpha: Int = 0): String {
    val bgr = ((this and 255) shl 16) or (this and 0xFF00) or ((this shr 16) and 255)
    return "&H" + ((alpha.toLong() shl 24) or bgr).toString(16).padStart(8, '0').uppercase()
}
