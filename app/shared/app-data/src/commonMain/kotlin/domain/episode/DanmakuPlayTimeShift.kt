/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.episode

/** 叠加弹幕偏移，溢出时饱和，避免极端手动输入把弹幕时间回绕到另一端。 */
internal fun shiftDanmakuPlayTimeMillis(playTimeMillis: Long, shiftMillis: Long): Long = when {
    shiftMillis > 0 && playTimeMillis > Long.MAX_VALUE - shiftMillis -> Long.MAX_VALUE
    shiftMillis < 0 && playTimeMillis < Long.MIN_VALUE - shiftMillis -> Long.MIN_VALUE
    else -> playTimeMillis + shiftMillis
}
