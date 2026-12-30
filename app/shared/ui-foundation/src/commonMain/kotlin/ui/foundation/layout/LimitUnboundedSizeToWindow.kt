/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.foundation.layout

import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Constraints

/**
 * 父布局给出无限的最大宽度或高度时, 内容在这一维以窗口大小 ([LocalWindowInfo]) 为上限测量, 摆在起始边 (顶部 / start).
 * 父布局在两个方向上都有界时原样传递约束与内容大小, 不改变布局; 固有尺寸 (intrinsics) 总是直接取内容的.
 *
 * iOS 上 Dialog 与 ModalBottomSheet 所在的图层在某些时机 (例如旋转屏幕后再打开, CMP-10790) 会用无限约束测量内容,
 * 里面的 `verticalScroll` 或 `LazyColumn` 收到无限高度就会抛 IllegalStateException 闪退 (#3724).
 *
 * 无限的一维上自身的大小:
 * - 默认取内容的大小. 用在滚动容器上, 只防止它收到无限约束.
 * - [fillUnboundedHeight] / [fillUnboundedWidth] 为 true 时取窗口大小. 用在弹窗的最外层: 图层按内容大小居中,
 *   内容是窗口大小时不产生偏移. ModalBottomSheet 的 modifier 用 `fillUnboundedHeight = true`: sheet 外层的
 *   `Box(fillMaxSize)` 因此是窗口高度, 展开的 sheet (按这里给出的最大高度计算位置) 贴在窗口底部;
 *   宽度仍取 sheet 的宽度, 由图层水平居中.
 */
@Stable
fun Modifier.limitUnboundedSizeToWindow(
    fillUnboundedWidth: Boolean = false,
    fillUnboundedHeight: Boolean = false,
): Modifier = this then LimitUnboundedSizeToWindowElement(fillUnboundedWidth, fillUnboundedHeight)

private data class LimitUnboundedSizeToWindowElement(
    val fillUnboundedWidth: Boolean,
    val fillUnboundedHeight: Boolean,
) : ModifierNodeElement<LimitUnboundedSizeToWindowNode>() {
    override fun create() = LimitUnboundedSizeToWindowNode(fillUnboundedWidth, fillUnboundedHeight)

    override fun update(node: LimitUnboundedSizeToWindowNode) {
        node.fillUnboundedWidth = fillUnboundedWidth
        node.fillUnboundedHeight = fillUnboundedHeight
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "limitUnboundedSizeToWindow"
        properties["fillUnboundedWidth"] = fillUnboundedWidth
        properties["fillUnboundedHeight"] = fillUnboundedHeight
    }
}

private class LimitUnboundedSizeToWindowNode(
    var fillUnboundedWidth: Boolean,
    var fillUnboundedHeight: Boolean,
) : Modifier.Node(), LayoutModifierNode, CompositionLocalConsumerModifierNode {
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        if (constraints.hasBoundedWidth && constraints.hasBoundedHeight) {
            val placeable = measurable.measure(constraints)
            return layout(placeable.width, placeable.height) {
                placeable.place(0, 0)
            }
        }

        // 窗口大小未知 (0) 时上限退到最小约束, 窗口大小更新后会重新测量.
        val windowSize = currentValueOf(LocalWindowInfo).containerSize
        val unboundedWidth = !constraints.hasBoundedWidth
        val unboundedHeight = !constraints.hasBoundedHeight
        val fillWidth = unboundedWidth && fillUnboundedWidth
        val fillHeight = unboundedHeight && fillUnboundedHeight
        val maxWidth = if (unboundedWidth) maxOf(constraints.minWidth, windowSize.width) else constraints.maxWidth
        val maxHeight = if (unboundedHeight) maxOf(constraints.minHeight, windowSize.height) else constraints.maxHeight
        val placeable = measurable.measure(
            Constraints(
                minWidth = if (fillWidth) 0 else constraints.minWidth,
                maxWidth = maxWidth,
                minHeight = if (fillHeight) 0 else constraints.minHeight,
                maxHeight = maxHeight,
            ),
        )
        return layout(
            if (fillWidth) maxWidth else placeable.width,
            if (fillHeight) maxHeight else placeable.height,
        ) {
            placeable.placeRelative(0, 0)
        }
    }

    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurable: IntrinsicMeasurable, height: Int): Int =
        measurable.minIntrinsicWidth(height)

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurable: IntrinsicMeasurable, height: Int): Int =
        measurable.maxIntrinsicWidth(height)

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int): Int =
        measurable.minIntrinsicHeight(width)

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int): Int =
        measurable.maxIntrinsicHeight(width)
}
