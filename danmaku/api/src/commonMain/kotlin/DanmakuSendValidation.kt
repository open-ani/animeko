/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.danmaku.api

const val MAX_DANMAKU_CODE_POINTS = 100

/** 与服务端一致, 去掉首尾空白后按 Unicode 码点计数, 一个代理对计为一个码点. */
fun danmakuCodePointCount(text: String): Int {
    val trimmed = text.trim()
    var count = 0
    var index = 0
    while (index < trimmed.length) {
        val char = trimmed[index++]
        if (char.isHighSurrogate() && index < trimmed.length && trimmed[index].isLowSurrogate()) index++
        count++
    }
    return count
}

fun canSendDanmaku(text: String): Boolean = danmakuCodePointCount(text) in 1..MAX_DANMAKU_CODE_POINTS
