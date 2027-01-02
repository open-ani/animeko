/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.player

import kotlinx.coroutines.CoroutineScope
import me.him188.ani.app.videoplayer.AudioStallRecoveryControl
import org.openani.mediamp.MediampPlayer

actual fun MediampPlayer.isMpv(): Boolean {
    return false
}

actual fun MediampPlayer.applyMpvOptions(options: Map<String, String>) {

}

actual fun MediampPlayer.installMpvExtraSubtitles(scope: CoroutineScope) {

}

actual fun MediampPlayer.mpvAudioStallControl(): AudioStallRecoveryControl? = null