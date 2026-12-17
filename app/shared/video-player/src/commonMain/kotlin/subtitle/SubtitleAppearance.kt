/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.subtitle

import androidx.compose.runtime.compositionLocalOf
import me.him188.ani.app.data.models.preference.SubtitleStyle
import me.him188.ani.app.data.models.preference.SubtitleTextConversion

data class SubtitleAppearance(val fontScale: Float = 1f, val style: SubtitleStyle = SubtitleStyle.Default) {
    val effectiveStyle: SubtitleStyle get() = style.normalized()
    val requiresTextOverlay: Boolean
        get() = effectiveStyle.copy(preserveAssLayout = true, preserveAssEffects = true) != SubtitleStyle.Default
    val effectiveFontScale: Float get() = if (fontScale.isFinite()) fontScale.coerceIn(MinFontSize / DefaultFontSize, MaxFontSize / DefaultFontSize) else 1f
    val fontSize: Float get() = DefaultFontSize * effectiveFontScale

    companion object {
        const val DefaultFontSize = 38f
        const val MinFontSize = 12f
        const val MaxFontSize = 114f
    }
}

val LocalSubtitleAppearance = compositionLocalOf { SubtitleAppearance() }
val LocalSubtitleTextConversion = compositionLocalOf { SubtitleTextConversion.ORIGINAL }
val LocalSubtitleDelayMillis = compositionLocalOf { 0L }

/** 系统安全区及播放器控制栏分别在视频边缘占用的空间，单位为逻辑像素。 */
internal data class SubtitleSafeArea(
    val left: Double = 0.0,
    val top: Double = 0.0,
    val right: Double = 0.0,
    val bottom: Double = 0.0,
    val topControls: Double = 0.0,
    val bottomControls: Double = 0.0,
) {
    val topWithControls: Double get() = maxOf(top, topControls)
    val bottomWithControls: Double get() = maxOf(bottom, bottomControls)
}

internal val LocalSubtitleSafeArea = compositionLocalOf { SubtitleSafeArea() }

internal data class SubtitleRegion(val left: Double, val top: Double, val width: Double, val height: Double) {
    val bottom: Double get() = top + height
}

/** 字幕区域最多占视频高度的 35%。手动位置覆盖系统安全区内的全高，默认位置避开控制栏。 */
internal fun subtitleRegion(
    width: Double,
    height: Double,
    safeArea: SubtitleSafeArea,
    style: SubtitleStyle = SubtitleStyle.Default,
): SubtitleRegion {
    val w = width.coerceAtLeast(0.0)
    val h = height.coerceAtLeast(0.0)
    val left = maxOf(16.0, safeArea.left + 8.0).coerceIn(0.0, w)
    val right = maxOf(16.0, safeArea.right + 8.0).coerceIn(0.0, (w - left).coerceAtLeast(0.0))
    val manual = style.overrideVerticalPosition || style.verticalPosition != SubtitleStyle.Default.verticalPosition
    val topInset = if (manual) safeArea.top else maxOf(12.0, safeArea.topWithControls + 8.0)
    val bottomInset = if (manual) safeArea.bottom else maxOf(24.0, safeArea.bottomWithControls + 12.0)
    val top = topInset.coerceIn(0.0, h)
    val bottom = (h - bottomInset).coerceIn(top, h)
    val regionHeight = minOf(h * 0.35, bottom - top)
    val regionTop = top + (bottom - top - regionHeight) * style.verticalPosition
    return SubtitleRegion(left, regionTop, w - left - right, regionHeight)
}
