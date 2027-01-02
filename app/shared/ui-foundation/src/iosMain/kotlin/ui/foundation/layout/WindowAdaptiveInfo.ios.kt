/*
 * Copyright (C) 2024 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

@file:Suppress("NOTHING_TO_INLINE")

package me.him188.ani.app.ui.foundation.layout

import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.window.core.layout.WindowSizeClass
import me.him188.ani.app.platform.DuoSystemBarLayout

/**
 * Calculates and returns [WindowAdaptiveInfo] of the provided context. It's a convenient function
 * that uses the default [WindowSizeClass] constructor and the default [Posture] calculation
 * functions to retrieve [WindowSizeClass] and [Posture].
 *
 * @return [WindowAdaptiveInfo] of the provided context
 */
@Composable
@Suppress("DEPRECATION")
actual fun currentWindowAdaptiveInfo1(): WindowAdaptiveInfo {
    val nativeInfo = androidx.compose.material3.adaptive.currentWindowAdaptiveInfo()
    val size = LocalWindowInfo.current.containerSize
    if (size.width <= 0 || size.height <= 0) return nativeInfo
    val geometry by DuoSystemBarLayout.geometry.collectAsState()
    val innerViewport by DuoSystemBarLayout.innerViewport.collectAsState()
    return with(LocalDensity.current) {
        val width = size.width.toDp().value
        val height = size.height.toDp().value
        if (!innerViewport && geometry?.matches(width.toDouble(), height.toDouble()) != true) {
            return@with nativeInfo
        }
        WindowAdaptiveInfo(
            WindowSizeClass.compute(width, height),
            nativeInfo.windowPosture,
        )
    }
}
