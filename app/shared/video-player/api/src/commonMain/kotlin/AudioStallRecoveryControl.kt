/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer

/** 桌面端 mpv 音频输出卡死时的底层探测与恢复接口. */
interface AudioStallRecoveryControl {
    fun isAudioPlaybackActive(): Boolean
    fun reloadAudioOutput(): Boolean
    fun disableAudio(): String?
    fun restoreAudio(previousTrack: String): Boolean
    fun isAudioDisabled(): Boolean
}
