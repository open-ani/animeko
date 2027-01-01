/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.platform

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

/** UIKit bar layout guide in logical points, as measured by the host view. */
data class DuoSystemBarGeometry(
    val x: Double, val y: Double, val width: Double, val height: Double,
    val viewportWidth: Double, val viewportHeight: Double,
) {
    val onLeft: Boolean get() = x + width / 2 < viewportWidth / 2
    fun matches(viewWidth: Double, viewHeight: Double): Boolean =
        width >= 44 && height >= 120 &&
            abs(viewWidth - viewportWidth) < 5 && abs(viewHeight - viewportHeight) < 5
}

object DuoSystemBarLayout {
    private val mutableGeometry = MutableStateFlow<DuoSystemBarGeometry?>(null)
    val geometry = mutableGeometry.asStateFlow()
    private val mutableInnerViewport = MutableStateFlow(false)
    val innerViewport = mutableInnerViewport.asStateFlow()
    fun updateInnerViewport(active: Boolean) { mutableInnerViewport.value = active }
    fun update(x: Double, y: Double, width: Double, height: Double, viewportWidth: Double, viewportHeight: Double) {
        mutableGeometry.value = DuoSystemBarGeometry(x, y, width, height, viewportWidth, viewportHeight)
    }
    fun clear() { mutableGeometry.value = null }
}
