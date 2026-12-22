/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.episode.danmaku

import kotlin.math.roundToLong

/** 滑块只覆盖前后各 120 秒，手动输入不受此限制。 */
const val DANMAKU_SHIFT_SLIDER_MAX_SECONDS = 120L

/** 240 个 1 秒区间，区间之间有 239 个整秒刻度。 */
const val DANMAKU_SHIFT_SLIDER_STEPS = 239

/** 拖动滑块期间合并预览请求的间隔。 */
const val DANMAKU_SHIFT_PREVIEW_INTERVAL_MILLIS = 150L

private const val MILLIS_PER_SECOND = 1_000L
private const val MAX_ULONG_MAGNITUDE = 9_223_372_036_854_775_808uL
private const val MAX_LONG_MAGNITUDE = 9_223_372_036_854_775_807uL

/**
 * 把最多三位的带符号秒数原文解析为毫秒。
 *
 * 超出 [Long] 毫秒范围的输入返回 `null`，不会发生回绕。
 */
fun parseDanmakuShiftSeconds(input: String): Long? {
    val text = input.trim().replace('\u2212', '-')
    if (text.isEmpty()) return null

    var index = 0
    var negative = false
    when (text[0]) {
        '+' -> index++
        '-' -> {
            negative = true
            index++
        }
    }
    if (index >= text.length) return null

    val dotIndex = text.indexOf('.', startIndex = index)
    val integerPart: String
    val fractionPart: String?
    if (dotIndex >= 0) {
        if (text.indexOf('.', startIndex = dotIndex + 1) >= 0) return null
        integerPart = text.substring(index, dotIndex)
        fractionPart = text.substring(dotIndex + 1)
        if (fractionPart.isEmpty() || fractionPart.length > 3) return null
        if (!fractionPart.all { it in '0'..'9' }) return null
    } else {
        integerPart = text.substring(index)
        fractionPart = null
    }
    if (integerPart.isEmpty() && fractionPart == null) return null
    if (!integerPart.all { it in '0'..'9' }) return null

    val maxMagnitude = if (negative) MAX_ULONG_MAGNITUDE else MAX_LONG_MAGNITUDE
    var secondsMagnitude = 0uL
    for (char in integerPart) {
        val digit = (char - '0').toULong()
        if (secondsMagnitude > (maxMagnitude - digit) / 10u) return null
        secondsMagnitude = secondsMagnitude * 10u + digit
    }
    if (secondsMagnitude > maxMagnitude / MILLIS_PER_SECOND.toULong()) return null
    var millisMagnitude = secondsMagnitude * MILLIS_PER_SECOND.toULong()
    if (fractionPart != null) {
        val fractionMillis = (fractionPart + "000").take(3).toULong()
        if (millisMagnitude > maxMagnitude - fractionMillis) return null
        millisMagnitude += fractionMillis
    }
    return when {
        !negative -> millisMagnitude.toLong()
        millisMagnitude == MAX_ULONG_MAGNITUDE -> Long.MIN_VALUE
        else -> -(millisMagnitude.toLong())
    }
}

/**
 * 把毫秒格式化为精确到最多三位小数的秒数字符串。
 *
 * 不输出正号，0 输出 `"0"`；例如 `1234` 输出 `"1.234"`，`-500` 输出 `"-0.5"`。
 */
fun formatDanmakuShiftSeconds(millis: Long): String {
    if (millis == 0L) return "0"
    val negative = millis < 0
    val digits = if (millis == Long.MIN_VALUE) {
        "9223372036854775808"
    } else {
        (if (negative) -millis else millis).toString()
    }
    val padded = digits.padStart(4, '0')
    val whole = padded.dropLast(3).trimStart('0').ifEmpty { "0" }
    val fraction = padded.takeLast(3).trimEnd('0')
    val sign = if (negative) "-" else ""
    return if (fraction.isEmpty()) "$sign$whole" else "$sign$whole.$fraction"
}

/** 对话框当前偏移文案使用的精确秒数显示。 */
fun formatDanmakuShiftLabel(millis: Long): String {
    if (millis == 0L) return "0 s"
    val seconds = formatDanmakuShiftSeconds(millis)
    return if (millis > 0) "+$seconds s" else "$seconds s"
}

/** 毫秒加减，溢出时饱和到 [Long.MIN_VALUE] / [Long.MAX_VALUE]。 */
fun addDanmakuShiftMillis(millis: Long, deltaMillis: Long): Long {
    return when {
        deltaMillis > 0 && millis > Long.MAX_VALUE - deltaMillis -> Long.MAX_VALUE
        deltaMillis < 0 && millis < Long.MIN_VALUE - deltaMillis -> Long.MIN_VALUE
        else -> millis + deltaMillis
    }
}

/** 把任意偏移投影到滑块的 ±120 秒位置，不修改原草稿值。 */
fun projectDanmakuShiftToSliderSeconds(millis: Long): Float {
    val rangeMillis = DANMAKU_SHIFT_SLIDER_MAX_SECONDS * MILLIS_PER_SECOND
    return millis.coerceIn(-rangeMillis, rangeMillis) / MILLIS_PER_SECOND.toFloat()
}

/** 滑块只产生整秒偏移。 */
fun sliderSecondsToDanmakuShiftMillis(seconds: Float): Long {
    val secondsValue = seconds
        .coerceIn(-DANMAKU_SHIFT_SLIDER_MAX_SECONDS.toFloat(), DANMAKU_SHIFT_SLIDER_MAX_SECONDS.toFloat())
        .roundToLong()
        .coerceIn(-DANMAKU_SHIFT_SLIDER_MAX_SECONDS, DANMAKU_SHIFT_SLIDER_MAX_SECONDS)
    return secondsValue * MILLIS_PER_SECOND
}

/**
 * 合并在拖动滑块期间频繁产生的预览值。
 *
 * 非拖动输入立即返回需要发送的值；拖动期间只保留最后一个待发送值，由定时 tick 发送，
 * 拖动结束时再立即发送最终值。
 */
class DanmakuShiftPreviewBatcher(initialMillis: Long? = null) {
    private var lastEmitted: Long? = initialMillis
    private var pending: Long? = null

    fun onValueChange(value: Long, coalesce: Boolean): Long? {
        if (!coalesce) {
            pending = null
            return emitIfChanged(value)
        }
        pending = value
        return null
    }

    fun onTick(): Long? {
        val value = pending ?: return null
        pending = null
        return emitIfChanged(value)
    }

    fun flush(value: Long): Long? {
        pending = null
        return emitIfChanged(value)
    }

    private fun emitIfChanged(value: Long): Long? {
        if (lastEmitted == value) return null
        lastEmitted = value
        return value
    }
}
