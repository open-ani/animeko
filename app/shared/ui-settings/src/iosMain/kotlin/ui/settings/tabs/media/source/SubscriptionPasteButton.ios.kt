/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.settings.tabs.media.source

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.UIKitInteropInteractionMode
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import me.him188.ani.app.platform.SwiftBridge

@Composable
internal actual fun SubscriptionPasteButton(
    enabled: Boolean,
    onPaste: (String?) -> Unit,
    fallback: @Composable () -> Unit,
) {
    val currentOnPaste by rememberUpdatedState(onPaste)
    val control = remember { SwiftBridge.createSubscriptionPasteControl { currentOnPaste(it) } }
    if (control == null || !enabled) {
        fallback()
        return
    }
    UIKitView(
        factory = { control },
        modifier = Modifier.size(48.dp),
        properties = UIKitInteropProperties(
            interactionMode = UIKitInteropInteractionMode.NonCooperative,
            isNativeAccessibilityEnabled = true,
        ),
    )
}
