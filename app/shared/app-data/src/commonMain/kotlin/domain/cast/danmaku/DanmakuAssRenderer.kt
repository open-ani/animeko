/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.danmaku

import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.DanmakuLocation
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 把一集的弹幕排成 ASS 字幕, 由 FFmpeg 的 `subtitles` 滤镜 (libass) 画进视频.
 *
 * 排布规则与本机的弹幕层一致: 滚动弹幕放进第一条放得下的轨道, 放不下就丢弃; 较长的弹幕更快;
 * 顶部与底部弹幕各占一条轨道, 停留固定的时长. 不同的是这里要一次排完整集, 而且拿不到字体的度量:
 * 弹幕的宽度按字符的种类估算.
 */
internal object DanmakuAssRenderer {
    /**
     * @param width 输出画面的宽度, 像素.
     * @param height 输出画面的高度, 像素.
     * @param fontName 字体的 family 名. 找不到时由渲染方回退到默认字体.
     */
    fun layout(danmaku: CastDanmaku, width: Int, height: Int, fontName: String): DanmakuAssScript {
        val style = danmaku.style
        val emSize = style.fontSize * height
        // ASS 的字号是行高 (ascent + descent) 而不是 em
        val assFontSize = emSize * LINE_HEIGHT_EM
        val trackHeight = assFontSize * TRACK_HEIGHT_RATIO
        val trackCount = max(1, floor(height * style.displayArea / trackHeight).toInt())
        val layout = Layout(
            width = width.toFloat(),
            height = height.toFloat(),
            emSize = emSize,
            trackHeight = trackHeight,
            trackCount = trackCount,
            baseSpeed = style.speed * height,
            separation = style.safeSeparation * height,
        )

        val events = ArrayList<DanmakuAssScript.Event>(danmaku.items.size)
        val floatingTracks = arrayOfNulls<Floating>(trackCount)
        val topTracks = LongArray(trackCount) { Long.MIN_VALUE }
        val bottomTracks = LongArray(trackCount) { Long.MIN_VALUE }
        for (item in danmaku.items.sortedBy { it.playTimeMillis }) {
            val drawable = removeEmoji(item.text)
            val start = max(0L, item.playTimeMillis)
            val text = escape(drawable) ?: continue
            val widthEm = estimateWidthEm(drawable)
            val color = colorOverride(item, style)
            when (item.location) {
                DanmakuLocation.NORMAL -> {
                    if (!style.enableFloating) continue
                    events += layout.placeFloating(floatingTracks, item, start, color, text, widthEm) ?: continue
                }

                DanmakuLocation.TOP -> {
                    if (!style.enableTop) continue
                    val track = takeFixedTrack(topTracks, start) ?: continue
                    val y = track * trackHeight + layout.trackPadding
                    events += DanmakuAssScript.Event(
                        start, start + FIXED_DURATION_MILLIS, layer = 1,
                        startX = width / 2, endX = width / 2, y = y.roundToInt(),
                        tags = "\\an8$color", text = text,
                    )
                }

                DanmakuLocation.BOTTOM -> {
                    if (!style.enableBottom) continue
                    val track = takeFixedTrack(bottomTracks, start) ?: continue
                    val y = height - track * trackHeight - layout.trackPadding
                    events += DanmakuAssScript.Event(
                        start, start + FIXED_DURATION_MILLIS, layer = 1,
                        startX = width / 2, endX = width / 2, y = y.roundToInt(),
                        tags = "\\an2$color", text = text,
                    )
                }
            }
        }

        return DanmakuAssScript(
            width = width,
            height = height,
            fontName = fontName,
            fontSize = assFontSize.roundToInt(),
            bold = style.bold,
            alpha = style.alpha,
            outline = max(0f, style.strokeWidth * height),
            events = events,
        )
    }

    /** 一条轨道上最后放进去的滚动弹幕. */
    private class Floating(val startMillis: Long, val width: Float, val speed: Float)

    private class Layout(
        val width: Float,
        val height: Float,
        val emSize: Float,
        val trackHeight: Float,
        val trackCount: Int,
        val baseSpeed: Float,
        val separation: Float,
    ) {
        val trackPadding: Float get() = (trackHeight - emSize * LINE_HEIGHT_EM) / 2

        fun placeFloating(
            tracks: Array<Floating?>,
            item: DanmakuInfo,
            startMillis: Long,
            color: String,
            text: String,
            widthEm: Float,
        ): DanmakuAssScript.Event? {
            val textWidth = widthEm * emSize
            // 与本机一致: 宽度每翻一倍, 速度乘以 SPEED_MULTIPLIER; 再加一点因弹幕而异的波动
            val multiplier = SPEED_MULTIPLIER.pow(log2(textWidth / (BASE_TEXT_WIDTH_EM * emSize))).coerceAtLeast(1f) +
                    speedFluctuation(item.id)
            val speed = baseSpeed * multiplier
            val candidate = Floating(startMillis, textWidth, speed)
            val track = tracks.indexOfFirst { it == null || canFollow(it, candidate) }
            if (track < 0) return null
            tracks[track] = candidate

            // 宽度是估出来的: 终点多留一些, 保证弹幕完全移出画面后才消失
            val endX = -(textWidth * WIDTH_SLACK + emSize)
            val durationMillis = ((width - endX) / speed * 1000).toLong()
            val y = (track * trackHeight + trackPadding).roundToInt()
            return DanmakuAssScript.Event(
                startMillis, startMillis + durationMillis, layer = 0,
                startX = width.roundToInt(), endX = endX.roundToInt(), y = y,
                tags = color, text = text,
            )
        }

        /**
         * [next] 能否跟在同一轨道的 [previous] 后面: [previous] 已经整条进入画面并留出了间距, 且在它离开之前不会被追上.
         */
        private fun canFollow(previous: Floating, next: Floating): Boolean {
            val elapsedSeconds = (next.startMillis - previous.startMillis) / 1000f
            val previousRight = width - previous.speed * elapsedSeconds + previous.width * WIDTH_SLACK + separation
            if (previousRight > width) return false
            return previousRight / previous.speed <= width / next.speed
        }
    }

    /** 第一条空闲的固定弹幕轨道, 并占用它. */
    private fun takeFixedTrack(tracks: LongArray, startMillis: Long): Int? {
        val track = tracks.indexOfFirst { it <= startMillis }
        if (track < 0) return null
        tracks[track] = startMillis + FIXED_DURATION_MILLIS
        return track
    }

    private fun colorOverride(item: DanmakuInfo, style: CastDanmakuStyle): String {
        val rgb = item.color and 0xFFFFFF
        if (!style.enableColor || rgb == 0xFFFFFF) return ""
        val r = rgb shr 16 and 0xFF
        val g = rgb shr 8 and 0xFF
        val b = rgb and 0xFF
        val fill = "\\c&H${hex(b)}${hex(g)}${hex(r)}&"
        // 深色的字配黑色描边看不清
        val luminance = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
        return if (luminance < DARK_LUMINANCE) "$fill\\3c&HFFFFFF&" else fill
    }

    /**
     * 去掉表情. 各系统的表情字体都是彩色位图, libass 只画轮廓字形, 它们画出来是方框.
     */
    private fun removeEmoji(text: String): String {
        if (text.none { it.isHighSurrogate() || it == VARIATION_SELECTOR_EMOJI || it == ZERO_WIDTH_JOINER }) return text
        val result = StringBuilder(text.length)
        var index = 0
        while (index < text.length) {
            val char = text[index]
            if (char.isHighSurrogate() && index + 1 < text.length && text[index + 1].isLowSurrogate()) {
                val codePoint = 0x10000 + ((char.code - 0xD800) shl 10) + (text[index + 1].code - 0xDC00)
                if (codePoint !in EMOJI_CODE_POINTS) result.append(char).append(text[index + 1])
                index += 2
                continue
            }
            // 这两个字符只用来组合表情, 本身没有宽度
            if (char != VARIATION_SELECTOR_EMOJI && char != ZERO_WIDTH_JOINER) result.append(char)
            index++
        }
        return result.toString()
    }

    /**
     * 让 [text] 在 ASS 里按字面显示. 没有可显示的内容时返回 `null`.
     */
    private fun escape(text: String): String? {
        val result = StringBuilder(text.length + 8)
        for (char in text) {
            when (char) {
                '\n', '\r', '\t' -> result.append(' ')
                '{' -> result.append("\\{")
                '}' -> result.append("\\}")
                // `\N`, `\n`, `\h` 是换行与空格的转义: 在反斜杠后面插入一个不可见字符把它们拆开
                '\\' -> result.append('\\').append(WORD_JOINER)
                else -> result.append(char)
            }
        }
        return result.toString().takeIf { it.isNotBlank() }
    }

    /**
     * 估算文字的宽度, 以 em 为单位. 全角字符 (汉字, 假名, 全角标点) 占 1 em, 其余按拉丁字母的平均宽度算.
     */
    internal fun estimateWidthEm(text: String): Float {
        var width = 0f
        var index = 0
        while (index < text.length) {
            val char = text[index]
            if (char.isHighSurrogate() && index + 1 < text.length) {
                // 辅助平面: 扩展汉字
                width += 1f
                index += 2
                continue
            }
            width += when {
                char == ' ' -> 0.3f
                char.code < 0x2E80 -> if (char.code in 0x0370..0x03FF || char.code in 0x0400..0x04FF) 0.65f else 0.6f
                else -> 1f
            }
            index++
        }
        return width
    }

    private fun hex(value: Int): String = value.toString(16).uppercase().padStart(2, '0')

    /** `[-SPEED_FLUCTUATION, SPEED_FLUCTUATION]` 内由弹幕 id 决定的值: 同一条弹幕每次排出来的速度相同. */
    private fun speedFluctuation(id: String): Float {
        val unit = (id.hashCode() and 0xFFFF) / 65535f
        return (unit - 0.5f) * 2f * SPEED_FLUCTUATION
    }

    /** 常见中文字体的行高 (ascent + descent) 与 em 之比. */
    private const val LINE_HEIGHT_EM = 1.4f

    /** 轨道高度与行高之比: 上下各留一点空隙. */
    private const val TRACK_HEIGHT_RATIO = 1.06f

    /** 速度为基础速度的弹幕的宽度, 相当于 "哈哈哈哈". */
    private const val BASE_TEXT_WIDTH_EM = 4f
    private const val SPEED_MULTIPLIER = 1.14f
    private const val SPEED_FLUCTUATION = 0.0875f
    private const val FIXED_DURATION_MILLIS = 5000L

    /** 估算宽度时留的余量. */
    private const val WIDTH_SLACK = 1.12f
    private const val DARK_LUMINANCE = 0.25f
    private const val WORD_JOINER = '\u2060'
    private const val VARIATION_SELECTOR_EMOJI = '\uFE0F'
    private const val ZERO_WIDTH_JOINER = '\u200D'

    /** 辅助平面里放表情和图形符号的那一段, 从麻将牌到 "符号与象形文字扩展 A". */
    private val EMOJI_CODE_POINTS = 0x1F000..0x1FAFF
}

/**
 * 排好的一集弹幕.
 *
 * @param alpha 不透明度, `0..1`.
 * @param outline 描边宽度, 像素.
 */
internal class DanmakuAssScript(
    val width: Int,
    val height: Int,
    val fontName: String,
    val fontSize: Int,
    val bold: Boolean,
    val alpha: Float,
    val outline: Float,
    val events: List<Event>,
) {
    /**
     * 一条弹幕. 在 [startMillis] 到 [endMillis] 之间从 [startX] 匀速移动到 [endX]; 固定弹幕的两者相同.
     *
     * @param tags 对齐方式与颜色的样式标签.
     * @param text 已转义的文字.
     */
    class Event(
        val startMillis: Long,
        val endMillis: Long,
        val layer: Int,
        val startX: Int,
        val endX: Int,
        val y: Int,
        val tags: String,
        val text: String,
    )

    /**
     * 输出 ASS 文本, 时间以 [fromMillis] 为零点. 在那之前就结束的弹幕不输出, 那时正在画面上的弹幕从它当时的位置继续.
     *
     * 一次转码可以从媒体中间开始, 而 FFmpeg 在那里把时间戳归零, 字幕要跟着平移.
     */
    fun render(fromMillis: Long = 0): String = buildString {
        append("[Script Info]\n")
        append("ScriptType: v4.00+\n")
        append("PlayResX: ").append(width).append('\n')
        append("PlayResY: ").append(height).append('\n')
        // 不自动换行: 弹幕只占一行
        append("WrapStyle: 2\n")
        append("ScaledBorderAndShadow: yes\n")
        append('\n')
        append("[V4+ Styles]\n")
        append("Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, ")
        append("Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, ")
        append("Alignment, MarginL, MarginR, MarginV, Encoding\n")
        // ASS 的 alpha 是透明度
        val transparency = ((1f - alpha.coerceIn(0f, 1f)) * 255).roundToInt().toString(16).uppercase().padStart(2, '0')
        append("Style: ").append(STYLE_NAME).append(',')
        append(fontName.replace(',', ' ')).append(',')
        append(fontSize).append(',')
        append("&H").append(transparency).append("FFFFFF,")
        append("&H").append(transparency).append("FFFFFF,")
        append("&H").append(transparency).append("000000,")
        append("&H").append(transparency).append("000000,")
        append(if (bold) "-1" else "0").append(",0,0,0,100,100,0,0,1,")
        append(formatDecimal(outline)).append(",0,7,0,0,0,1\n")
        append('\n')
        append("[Events]\n")
        append("Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n")
        for (event in events) {
            if (event.endMillis <= fromMillis) continue
            val start = max(event.startMillis, fromMillis)
            val startX = if (event.startMillis >= fromMillis || event.startX == event.endX) {
                event.startX
            } else {
                val progress = (fromMillis - event.startMillis).toDouble() / (event.endMillis - event.startMillis)
                (event.startX + (event.endX - event.startX) * progress).roundToInt()
            }
            append("Dialogue: ").append(event.layer).append(',')
            append(formatTime(start - fromMillis)).append(',')
            append(formatTime(event.endMillis - fromMillis)).append(',')
            append(STYLE_NAME).append(",,0,0,0,,{")
            if (startX == event.endX) {
                append("\\pos(").append(startX).append(',').append(event.y).append(')')
            } else {
                append("\\move(").append(startX).append(',').append(event.y).append(',')
                append(event.endX).append(',').append(event.y).append(')')
            }
            append(event.tags).append('}')
            append(event.text).append('\n')
        }
    }

    private fun formatTime(millis: Long): String {
        val centis = (millis + 5) / 10
        val hours = centis / 360000
        val minutes = centis / 6000 % 60
        val seconds = centis / 100 % 60
        return "$hours:${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}" +
                ".${(centis % 100).toString().padStart(2, '0')}"
    }

    private fun formatDecimal(value: Float): String {
        val tenths = (value * 10).roundToInt()
        return "${tenths / 10}.${tenths % 10}"
    }

    private companion object {
        const val STYLE_NAME = "Danmaku"
    }
}
