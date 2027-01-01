/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.framework

import androidx.compose.runtime.Composable
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.DpRect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.resetMain

/**
 * 让测试场景与之后打开的 Dialog / ModalBottomSheet 图层都用无限约束 (`Constraints()`) 测量内容,
 * 窗口 ([LocalWindowInfo]) 仍是测试窗口的大小. 在 `setContent` 之前调用.
 *
 * 复现 iOS 上 CMP-10790 的时机 (#3724): 弹窗图层还没拿到大小, 用无限约束测量内容, 再按内容大小把它居中在窗口里.
 * 内容里的 `verticalScroll` / `LazyColumn` 收到无限高度时, 测量抛 [IllegalStateException].
 * 测试窗口自身的根布局也没有大小, 所以 `setContent` 里只放弹窗.
 */
@OptIn(InternalComposeUiApi::class)
fun AniComposeUiTest.measureDialogLayersWithUnboundedConstraints() {
    val test = this as SkikoComposeUiTest
    runOnUiThread {
        test.scene.size = null
    }
}

/**
 * 分别在普通的测试窗口和 [measureDialogLayersWithUnboundedConstraints] 的测试窗口里组合 [content], 等弹窗的动画结束,
 * 返回 [node] 在两个窗口里的位置 (相对所在图层的根, 即窗口): `(普通, 无限约束)`.
 *
 * 用来检查弹窗在无限约束的图层里不闪退, 并且与平常摆在同一个位置. 无限约束下闪退时直接抛出测量的异常.
 */
fun boundsInNormalAndUnboundedDialogLayers(
    node: SemanticsMatcher,
    windowSize: Size = Size(1024f, 768f),
    content: @Composable () -> Unit,
): Pair<DpRect, DpRect> {
    fun bounds(unbounded: Boolean): DpRect {
        // 与 runAniComposeUiTest 相同, 否则与其他协程测试一起跑时 lifecycle 会卡住
        Dispatchers.resetMain()
        lateinit var result: DpRect
        // 能指定窗口大小, 调度方式与 runAniComposeUiTest 用的 runComposeUiTest 相同 (v2 默认改用 StandardTestDispatcher)
        @Suppress("DEPRECATION")
        runSkikoComposeUiTest(windowSize) {
            if (unbounded) measureDialogLayersWithUnboundedConstraints()
            setContent(content)
            waitForIdle()
            result = onNode(node, useUnmergedTree = true).getUnclippedBoundsInRoot()
        }
        return result
    }
    return bounds(unbounded = false) to bounds(unbounded = true)
}

/**
 * 带 paneTitle 的节点. M3 的 `ModalBottomSheet` 用它标记 sheet 本身 (Surface).
 */
fun hasPaneTitle(): SemanticsMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)
