/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.media

import kotlinx.coroutines.flow.StateFlow

/** Local playback gain, independent of device volume. */
interface VolumeBoost {
    val boostState: StateFlow<VolumeBoostState>
    fun setBoostLevel(level: BoostLevel)
}

data class VolumeBoostState(
    val level: BoostLevel = BoostLevel.OFF,
    val available: Boolean = false,
)

enum class BoostLevel(val decibels: Int) {
    OFF(0), LOW(3), HIGH(6)
}
