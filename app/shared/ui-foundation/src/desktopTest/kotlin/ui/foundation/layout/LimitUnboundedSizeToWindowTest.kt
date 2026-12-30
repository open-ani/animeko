/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.foundation.layout

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.center
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import me.him188.ani.app.ui.framework.AniComposeUiTest
import me.him188.ani.app.ui.framework.boundsInNormalAndUnboundedDialogLayers
import me.him188.ani.app.ui.framework.hasPaneTitle
import me.him188.ani.app.ui.framework.measureDialogLayersWithUnboundedConstraints
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LimitUnboundedSizeToWindowTest {
    private class Measured {
        var window = IntSize.Zero
        var node = IntSize.Zero
        var child = IntSize.Zero
        var childPosition = Offset.Unspecified
        var expectedChild = IntSize.Zero
    }

    /**
     * 用 [constraints] 测量一个带 [guard] 的节点, 里面是 100x50dp 的内容. 外层占满窗口, 节点放在 (0, 0).
     */
    private fun AniComposeUiTest.measureGuarded(constraints: Constraints, guard: Modifier): Measured {
        val measured = Measured()
        setContent {
            measured.window = LocalWindowInfo.current.containerSize
            measured.expectedChild = with(LocalDensity.current) { IntSize(100.dp.roundToPx(), 50.dp.roundToPx()) }
            Layout(
                content = {
                    Box(guard) {
                        Box(
                            Modifier.size(100.dp, 50.dp).onGloballyPositioned {
                                measured.child = it.size
                                measured.childPosition = it.positionInRoot()
                            },
                        )
                    }
                },
            ) { measurables, rootConstraints ->
                val placeable = measurables.single().measure(constraints)
                measured.node = IntSize(placeable.width, placeable.height)
                layout(rootConstraints.maxWidth, rootConstraints.maxHeight) { placeable.place(0, 0) }
            }
        }
        waitForIdle()
        return measured
    }

    @Test
    fun `keeps the content size in unbounded dimensions by default`() = runAniComposeUiTest {
        val measured = measureGuarded(Constraints(), Modifier.limitUnboundedSizeToWindow())
        assertEquals(measured.expectedChild, measured.child)
        assertEquals(measured.child, measured.node)
        assertEquals(Offset.Zero, measured.childPosition)
    }

    @Test
    fun `takes the window height in an unbounded height when filling it`() = runAniComposeUiTest {
        val measured = measureGuarded(Constraints(), Modifier.limitUnboundedSizeToWindow(fillUnboundedHeight = true))
        assertEquals(measured.expectedChild, measured.child)
        assertEquals(IntSize(measured.child.width, measured.window.height), measured.node)
        assertEquals(Offset.Zero, measured.childPosition)
    }

    @Test
    fun `takes the window size when filling both unbounded dimensions`() = runAniComposeUiTest {
        val measured = measureGuarded(
            Constraints(),
            Modifier.limitUnboundedSizeToWindow(fillUnboundedWidth = true, fillUnboundedHeight = true),
        )
        assertEquals(measured.expectedChild, measured.child)
        assertEquals(measured.window, measured.node)
        assertEquals(Offset.Zero, measured.childPosition)
    }

    @Test
    fun `fills only the unbounded dimension`() = runAniComposeUiTest {
        val measured = measureGuarded(
            Constraints(maxWidth = 300),
            Modifier.limitUnboundedSizeToWindow(fillUnboundedWidth = true, fillUnboundedHeight = true),
        )
        assertEquals(measured.expectedChild, measured.child)
        assertEquals(IntSize(measured.child.width, measured.window.height), measured.node)
    }

    @Test
    fun `takes the content size when both dimensions are bounded`() = runAniComposeUiTest {
        val measured = measureGuarded(
            Constraints(maxWidth = 300, maxHeight = 200),
            Modifier.limitUnboundedSizeToWindow(fillUnboundedWidth = true, fillUnboundedHeight = true),
        )
        assertEquals(measured.expectedChild, measured.child)
        assertEquals(measured.child, measured.node)
    }

    @Test
    fun `bounded constraints are passed through unchanged`() = runAniComposeUiTest {
        setContent {
            Box(Modifier.size(width = 120.dp, height = 80.dp)) {
                Box(
                    Modifier
                        .limitUnboundedSizeToWindow(fillUnboundedWidth = true, fillUnboundedHeight = true)
                        .fillMaxSize()
                        .testTag("box"),
                )
            }
        }

        onNodeWithTag("box")
            .assertWidthIsEqualTo(120.dp)
            .assertHeightIsEqualTo(80.dp)
    }

    @Test
    fun `intrinsic sizes come from the content`() = runAniComposeUiTest {
        val guard = Modifier.limitUnboundedSizeToWindow(fillUnboundedWidth = true, fillUnboundedHeight = true)
        setContent {
            Column {
                Box(Modifier.width(IntrinsicSize.Min).height(IntrinsicSize.Min).testTag("min")) {
                    Box(guard.size(100.dp, 50.dp))
                }
                Box(Modifier.width(IntrinsicSize.Max).height(IntrinsicSize.Max).testTag("max")) {
                    Box(guard.size(100.dp, 50.dp))
                }
            }
        }

        onNodeWithTag("min")
            .assertWidthIsEqualTo(100.dp)
            .assertHeightIsEqualTo(50.dp)
        onNodeWithTag("max")
            .assertWidthIsEqualTo(100.dp)
            .assertHeightIsEqualTo(50.dp)
    }

    /**
     * iOS 弹窗图层的场景还没有大小时, 根节点用 `Constraints()` (宽高都无限) 测量内容.
     */
    @Test
    fun `lazy column is limited to the window when measured with unbounded constraints`() = runAniComposeUiTest {
        setContent {
            Layout(
                content = {
                    LazyColumn(Modifier.limitUnboundedSizeToWindow().testTag("list")) {
                        items(200) { Text("item $it", Modifier.height(40.dp)) }
                    }
                },
            ) { measurables, rootConstraints ->
                val placeable = measurables.single().measure(Constraints())
                layout(rootConstraints.maxWidth, rootConstraints.maxHeight) { placeable.place(0, 0) }
            }
        }

        val window = onRoot().getUnclippedBoundsInRoot()
        val list = onNodeWithTag("list").getUnclippedBoundsInRoot()
        assertEquals(window.height, list.height)
    }

    @Test
    fun `short bottom sheet is centred at the window bottom in an unbounded dialog layer`() = runAniComposeUiTest {
        assertBottomSheetCentredAtBottom(LayoutDirection.Ltr)
    }

    @Test
    fun `short bottom sheet is centred at the window bottom in an unbounded dialog layer in rtl`() =
        runAniComposeUiTest {
            assertBottomSheetCentredAtBottom(LayoutDirection.Rtl)
        }

    /**
     * ModalBottomSheet 在无限约束的 iOS 弹窗图层里的几何关系: 图层 (ComposeSceneLayerMeasurePolicy) 用 `Constraints()` 测量内容,
     * 再按 Dialog 的规则把内容居中在窗口里; 内容是 M3 的 `Box(fillMaxSize)`, sheet 以 `align(TopCenter)` 放在里面,
     * 宽度不超过 640dp, 展开时 draggableAnchors 把 sheet 偏移 "最大高度 - sheet 高度".
     * 测试窗口 (1024x768px, 密度 1) 比 sheet 宽, 矮的 sheet 应当水平居中并贴在窗口底部.
     */
    private fun AniComposeUiTest.assertBottomSheetCentredAtBottom(layoutDirection: LayoutDirection) {
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                UnboundedDialogLayer {
                    Box(Modifier.fillMaxSize()) {
                        Box(
                            Modifier
                                .align(Alignment.TopCenter)
                                .limitUnboundedSizeToWindow(fillUnboundedHeight = true)
                                .padding(top = 24.dp) // statusBarsPadding
                                .widthIn(max = 640.dp)
                                .fillMaxWidth()
                                .expandedSheetOffset(),
                        ) {
                            Box(Modifier.fillMaxWidth().height(200.dp).testTag("sheet"))
                        }
                    }
                }
            }
        }

        val window = onRoot().getUnclippedBoundsInRoot()
        val sheet = onNodeWithTag("sheet").getUnclippedBoundsInRoot()
        assertTrue(window.width > 640.dp, "window=$window")
        assertEquals(640f, sheet.width.value, absoluteTolerance = 1f)
        assertEquals(200f, sheet.height.value, absoluteTolerance = 1f)
        assertEquals(window.bottom.value, sheet.bottom.value, absoluteTolerance = 1f)
        assertEquals((sheet.left - window.left).value, (window.right - sheet.right).value, absoluteTolerance = 1f)
    }

    /**
     * ModalSideSheet 的结构: Dialog 里的 `Box(fillMaxSize)` 带 scrim, sheet 以 `fillMaxHeight().align(CenterEnd)` 放在里面.
     * 无限约束的图层里, sheet 应当贴在窗口末端并占满高度, scrim 盖住整个窗口.
     */
    @Test
    fun `side sheet sits at the end edge with full height in an unbounded dialog layer`() = runAniComposeUiTest {
        setContent {
            UnboundedDialogLayer {
                Box(
                    Modifier
                        .limitUnboundedSizeToWindow(fillUnboundedWidth = true, fillUnboundedHeight = true)
                        .fillMaxSize(),
                ) {
                    Box(Modifier.fillMaxSize().testTag("scrim"))
                    Box(Modifier.fillMaxHeight().width(400.dp).align(Alignment.CenterEnd).testTag("side"))
                }
            }
        }

        val window = onRoot().getUnclippedBoundsInRoot()
        val scrim = onNodeWithTag("scrim").getUnclippedBoundsInRoot()
        val side = onNodeWithTag("side").getUnclippedBoundsInRoot()
        assertEquals(window, scrim)
        assertEquals(400f, side.width.value, absoluteTolerance = 1f)
        assertEquals(window.right.value, side.right.value, absoluteTolerance = 1f)
        assertEquals(window.top.value, side.top.value, absoluteTolerance = 1f)
        assertEquals(window.bottom.value, side.bottom.value, absoluteTolerance = 1f)
    }

    /**
     * 测试工具 [measureDialogLayersWithUnboundedConstraints] 能复现 #3724: 真实的 M3 ModalBottomSheet 把无限的最大高度原样交给内容,
     * 里面的滚动列表测量时抛出与 iOS 崩溃日志相同的异常.
     */
    @Test
    fun `scrolling content of a modal bottom sheet crashes in an unbounded dialog layer`() {
        val error = assertFailsWith<IllegalStateException> {
            runAniComposeUiTest {
                measureDialogLayersWithUnboundedConstraints()
                setContent { SheetWithList(Modifier, itemCount = 100) }
                waitForIdle()
            }
        }
        assertContains(error.message.orEmpty(), "infinity maximum height")
    }

    /**
     * modifier 最外层用 `fillUnboundedHeight = true` 时, 真实的 ModalBottomSheet 在无限约束的图层里不闪退,
     * 并且与在普通图层里的位置相同: 长 sheet 占满高度, 短 sheet 贴在窗口底部, 都水平居中.
     */
    @Test
    fun `modal bottom sheet filling the unbounded height sits where it does in a normal dialog layer`() {
        for (itemCount in listOf(3, 100)) {
            val (normal, unbounded) = boundsInNormalAndUnboundedDialogLayers(hasPaneTitle()) {
                SheetWithList(Modifier.limitUnboundedSizeToWindow(fillUnboundedHeight = true), itemCount)
            }
            // 测试窗口 1024x768px, 密度 1
            assertEquals(768.dp, normal.bottom, "itemCount=$itemCount normal=$normal")
            assertEquals(normal.left, 1024.dp - normal.right, "itemCount=$itemCount normal=$normal")
            assertEquals(normal, unbounded, "itemCount=$itemCount")
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun SheetWithList(modifier: Modifier, itemCount: Int) {
        ModalBottomSheet(
            onDismissRequest = {},
            modifier = modifier,
            sheetState = rememberBottomSheetState(SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)),
        ) {
            LazyColumn {
                items(itemCount) { Text("item $it", Modifier.height(40.dp)) }
            }
        }
    }

    /**
     * 场景没有大小时的 iOS 弹窗图层: 用 `Constraints()` 测量内容, 按内容大小居中在窗口里
     * (与 ComposeSceneLayerMeasurePolicy 和 Dialog 的 calculatePosition 相同, platformInsets 为 0).
     */
    @Composable
    private fun UnboundedDialogLayer(content: @Composable () -> Unit) {
        val windowSize = LocalWindowInfo.current.containerSize
        Layout(content) { measurables, rootConstraints ->
            val placeables = measurables.map { it.measure(Constraints()) }
            val contentSize = IntSize(placeables.maxOf { it.width }, placeables.maxOf { it.height })
            val position = windowSize.center - contentSize.center
            layout(rootConstraints.maxWidth, rootConstraints.maxHeight) {
                placeables.forEach { it.place(position) }
            }
        }
    }

    /**
     * BottomSheet 的 draggableAnchors 在展开状态下的摆放: Expanded 锚点 = max(0, 最大高度 - sheet 高度).
     */
    private fun Modifier.expandedSheetOffset(): Modifier = layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val offset = (constraints.maxHeight.toFloat() - placeable.height).coerceAtLeast(0f)
        layout(placeable.width, placeable.height) {
            placeable.place(IntOffset(0, offset.roundToInt()))
        }
    }
}
