/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.tv.ui.episode.danmaku

import androidx.compose.ui.text.font.FontWeight
import me.him188.ani.app.data.models.danmaku.DanmakuQualityFilter
import me.him188.ani.danmaku.ui.DanmakuConfig
import me.him188.ani.danmaku.ui.DanmakuConfigRanges
import me.him188.ani.danmaku.ui.DanmakuStyle
import me.him188.ani.danmaku.ui.DanmakuTextConversion

internal fun DanmakuQualityFilter.adjustForTv(direction: Int): DanmakuQualityFilter {
    val values = DanmakuQualityFilter.entries
    return values[(ordinal + direction.coerceIn(-1, 1)).coerceIn(values.indices)]
}

internal fun DanmakuConfig.adjustForTv(property: TvDanmakuProperty, direction: Int): DanmakuConfig {
    val step = direction.coerceIn(-1, 1)
    return when (property) {
        TvDanmakuProperty.FontSize -> copy(
            style = style.copy(
                fontSize = DanmakuStyle.Default.fontSize *
                        (style.fontSize.value / DanmakuStyle.Default.fontSize.value + step * .05f)
                            .coerceIn(DanmakuConfigRanges.FontSizeScale),
            ),
        )

        TvDanmakuProperty.Opacity -> copy(
            style = style.copy(alpha = (style.alpha + step * .05f).coerceIn(DanmakuConfigRanges.Opacity)),
        )

        TvDanmakuProperty.Speed -> copy(
            speed = DanmakuConfig.Default.speed *
                    (speed / DanmakuConfig.Default.speed + step * .1f).coerceIn(DanmakuConfigRanges.SpeedScale),
        )

        TvDanmakuProperty.Density -> {
            val range = DanmakuConfigRanges.densitySeparation(desktop = false)
            copy(
                safeSeparation = DanmakuConfigRanges.separationForDensity(
                    DanmakuConfigRanges.densityLevel(safeSeparation, range) + step,
                    range,
                ),
            )
        }

        TvDanmakuProperty.Area -> copy(displayArea = (displayArea + step * .05f).coerceIn(DanmakuConfigRanges.DisplayArea))
        TvDanmakuProperty.Quality -> this // 质量由 DanmakuFilterConfig 管理。
        TvDanmakuProperty.Stroke -> copy(
            style = style.copy(
                strokeWidth = DanmakuStyle.Default.strokeWidth *
                        (style.strokeWidth / DanmakuStyle.Default.strokeWidth + step * .1f)
                            .coerceIn(DanmakuConfigRanges.StrokeWidthScale),
            ),
        )

        TvDanmakuProperty.Weight -> copy(
            style = style.copy(
                fontWeight = FontWeight((style.fontWeight.weight + step * 100).coerceIn(DanmakuConfigRanges.FontWeight)),
            ),
        )

        // 离散的目标文字: 步进到两端就停住, 与上面几个连续参数一致, 不会绕回另一端
        TvDanmakuProperty.TextConversion -> {
            val targets = DanmakuTextConversion.entries
            copy(textConversion = targets[(textConversion.ordinal + step).coerceIn(0, targets.lastIndex)])
        }

        TvDanmakuProperty.Top -> copy(enableTop = !enableTop)
        TvDanmakuProperty.Bottom -> copy(enableBottom = !enableBottom)
        TvDanmakuProperty.Floating -> copy(enableFloating = !enableFloating)
        TvDanmakuProperty.Color -> copy(enableColor = !enableColor)
    }
}
