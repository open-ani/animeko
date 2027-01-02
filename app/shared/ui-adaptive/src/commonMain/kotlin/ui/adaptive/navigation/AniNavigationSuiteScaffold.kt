/*
 * Copyright (C) 2024-2025 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.adaptive.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.MutableWindowInsets
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.only
import androidx.compose.material3.Surface
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldLayout
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import me.him188.ani.app.ui.foundation.interaction.WindowDragArea
import me.him188.ani.app.platform.DuoSystemBarLayout
import me.him188.ani.app.platform.DuoSystemBarGeometry
import me.him188.ani.app.ui.foundation.layout.AniWindowInsets
import me.him188.ani.app.ui.foundation.layout.Zero
import me.him188.ani.app.ui.foundation.layout.currentWindowAdaptiveInfo1
import me.him188.ani.app.ui.foundation.layout.isHeightCompact
import me.him188.ani.app.ui.foundation.layout.isWidthAtLeastExpanded
import me.him188.ani.app.ui.foundation.layout.isWidthAtLeastMedium
import me.him188.ani.app.ui.foundation.theme.AniThemeDefaults
import me.him188.ani.app.ui.foundation.theme.LocalAppChromeOverlayInsets
import me.him188.ani.app.ui.foundation.theme.isAppChromeFrostedGlassActive

/**
 * @param navigationSuite use [AniNavigationSuite]
 *
 * @see NavigationSuiteScaffoldLayout
 * @see NavigationSuiteScaffold
 */
val LocalDuoNativeBarGeometry = staticCompositionLocalOf<DuoSystemBarGeometry?> { null }

/** True for content sharing its viewport with the Duo-specific vertical navigation rail. */
val LocalDuoDockActive = staticCompositionLocalOf { false }

@Composable
fun currentDuoNativeBarGeometry(): DuoSystemBarGeometry? {
    val geometry by DuoSystemBarLayout.geometry.collectAsState()
    val size = LocalWindowInfo.current.containerSize
    return with(LocalDensity.current) {
        geometry?.takeIf { it.matches(size.width.toDp().value.toDouble(), size.height.toDp().value.toDouble()) }
    }
}

@Composable
fun AniNavigationSuiteLayout(
    navigationSuite: @Composable () -> Unit, // Ani modified
    modifier: Modifier = Modifier,
    layoutType: NavigationSuiteType =
        AniNavigationSuiteDefaults.calculateLayoutType(currentWindowAdaptiveInfo1()),
//    navigationSuiteColors: NavigationSuiteColors = NavigationSuiteDefaults.colors(), // Ani modified
    navigationContainerColor: Color = AniThemeDefaults.navigationContainerColor,
    navigationContentColor: Color = contentColorFor(AniThemeDefaults.navigationContainerColor),
    navigationRailAtEnd: Boolean = false,
    content: @Composable () -> Unit = {},
) {
    // 毛玻璃导航栏需要内容延伸到导航栏下方, 才有内容可以模糊.
    val overlayNavigationBar = isAppChromeFrostedGlassActive() &&
            layoutType == NavigationSuiteType.NavigationBar

    val nativeBar = if (navigationRailAtEnd && layoutType == NavigationSuiteType.NavigationRail) currentDuoNativeBarGeometry() else null
    Surface(modifier = modifier, color = navigationContainerColor, contentColor = navigationContentColor) {
        val consumedInsets = when (layoutType) {
            NavigationSuiteType.NavigationBar ->
                AniWindowInsets.forNavigationBar().only(WindowInsetsSides.Bottom)

            NavigationSuiteType.NavigationRail ->
                if (navigationRailAtEnd) AniWindowInsets.safeDrawing.only(if (nativeBar?.onLeft == true) WindowInsetsSides.Start else WindowInsetsSides.End)
                else AniWindowInsets.forNavigationRail().only(WindowInsetsSides.Start)

            NavigationSuiteType.NavigationDrawer ->
                AniWindowInsets.forNavigationDrawer().only(WindowInsetsSides.Start)

            else -> WindowInsets.Zero
        }

        if (navigationRailAtEnd) {
            // This layout retains the same content slot when the dock collapses into a bottom bar.
            CompositionLocalProvider(LocalDuoNativeBarGeometry provides nativeBar) {
                AniEndDockLayout(
                    rail = layoutType == NavigationSuiteType.NavigationRail,
                    nativeBar = nativeBar,
                    navigationSuite = { navigationSuite() },
                    content = {
                        CompositionLocalProvider(LocalDuoDockActive provides (layoutType == NavigationSuiteType.NavigationRail)) {
                            Box(Modifier.consumeWindowInsets(consumedInsets)) { content() }
                        }
                    },
                )
            }
        } else if (overlayNavigationBar) {
            AniNavigationBarOverlayLayout(
                navigationSuite = {
                    WindowDragArea { // Ani modified: add WindowDragArea
                        navigationSuite()
                    }
                },
                content = {
                    Box(Modifier.consumeWindowInsets(consumedInsets)) {
                        content()
                    }
                },
            )
        } else {
            NavigationSuiteScaffoldLayout(
                navigationSuite = {
                    WindowDragArea { // Ani modified: add WindowDragArea
                        navigationSuite()
                    }
                },
                layoutType = layoutType,
                content = {
                    Box(Modifier.consumeWindowInsets(consumedInsets)) {
                        content()
                    }
                },
            )
        }
    }
}

/** Measure the dock before content so cards and pages receive the remaining width. */
@Composable
private fun AniEndDockLayout(
    rail: Boolean,
    nativeBar: DuoSystemBarGeometry?,
    navigationSuite: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val safeEnd = AniWindowInsets.safeDrawing.only(WindowInsetsSides.End)
    Layout(
        content = {
            Box(Modifier.layoutId("dock")) { navigationSuite() }
            Box(Modifier.layoutId("page").then(if (nativeBar != null) Modifier.testTag("DuoDockContent") else Modifier)) { content() }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        if (rail && nativeBar != null && nativeBar.matches(width.toDp().value.toDouble(), height.toDp().value.toDouble())) {
            val left = nativeBar.x.toFloat().dp.roundToPx().coerceIn(0, width)
            val top = nativeBar.y.toFloat().dp.roundToPx().coerceIn(0, height)
            val barWidth = nativeBar.width.toFloat().dp.roundToPx().coerceIn(0, width - left)
            val barHeight = nativeBar.height.toFloat().dp.roundToPx().coerceIn(0, height - top)
            // Keep the native button axis fixed, with equal clearance toward the screen edge and page.
            val center = left + barWidth / 2
            val occupied = if (nativeBar.onLeft) {
                maxOf(left + barWidth, center * 2)
            } else {
                maxOf(width - left, (width - center) * 2)
            }.coerceAtMost(width)
            val dock = measurables.first { it.layoutId == "dock" }.measure(Constraints.fixed(barWidth, barHeight))
            val page = measurables.first { it.layoutId == "page" }.measure(Constraints.fixed((width - occupied).coerceAtLeast(0), height))
            return@Layout layout(width, height) {
                page.place(if (nativeBar.onLeft) occupied else 0, 0)
                dock.place(left, top)
            }
        }
        val endInset = if (layoutDirection == LayoutDirection.Ltr) safeEnd.getRight(this, layoutDirection)
            else safeEnd.getLeft(this, layoutDirection)
        // The system status strip is separate from the app dock. Avoid spending another 80dp
        // on the outer display or landscape; only wide inner portrait keeps the roomy rail.
        val compactDock = width > height || minOf(width, height) < 540.dp.roundToPx()
        val railWidth = if (compactDock) 48.dp else 80.dp
        val dockMaxWidth = if (rail) (railWidth.roundToPx() + endInset).coerceAtMost(width) else width
        val dock = measurables.first { it.layoutId == "dock" }
            .measure(constraints.copy(minWidth = 0, minHeight = 0, maxWidth = dockMaxWidth))
        val pageWidth = if (rail) (width - dock.width).coerceAtLeast(0) else width
        val pageHeight = if (rail) height else (height - dock.height).coerceAtLeast(0)
        val page = measurables.first { it.layoutId == "page" }.measure(Constraints.fixed(pageWidth, pageHeight))
        layout(width, height) {
            page.placeRelative(0, 0)
            dock.placeRelative(if (rail) pageWidth else 0, if (rail) 0 else pageHeight)
        }
    }
}

/**
 * Places [content] at full size with [navigationSuite] overlaid at the bottom, so that content can
 * scroll behind the frosted-glass navigation bar.
 *
 * The measured height of the navigation bar is published via [LocalAppChromeOverlayInsets] so that
 * page content can pad its scrollable content accordingly.
 */
@Composable
private fun AniNavigationBarOverlayLayout(
    navigationSuite: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val overlayInsets = remember { MutableWindowInsets() }
    CompositionLocalProvider(LocalAppChromeOverlayInsets provides overlayInsets) {
        Layout(
            content = {
                Box(Modifier.layoutId("navigationSuite")) { navigationSuite() }
                Box(Modifier.layoutId("content")) { content() }
            },
        ) { measurables, constraints ->
            val looseConstraints = constraints.copy(minWidth = 0, minHeight = 0)
            // Measure the navigation bar first and publish its height, so that content measured
            // below reads the up-to-date insets in the same pass.
            val navigationPlaceable = measurables.first { it.layoutId == "navigationSuite" }
                .measure(looseConstraints)
            overlayInsets.insets = WindowInsets(bottom = navigationPlaceable.height)

            val layoutWidth = constraints.maxWidth
            val layoutHeight = constraints.maxHeight
            val contentPlaceable = measurables.first { it.layoutId == "content" }
                .measure(constraints)

            layout(layoutWidth, layoutHeight) {
                contentPlaceable.place(0, 0)
                navigationPlaceable.place(0, layoutHeight - navigationPlaceable.height)
            }
        }
    }
}

@Stable
object AniNavigationSuiteDefaults {
    fun calculateLayoutType(adaptiveInfo: WindowAdaptiveInfo): NavigationSuiteType {
        return with(adaptiveInfo) {
            // ani changed: use NavigationRail on landscape phones
            if (windowSizeClass.isHeightCompact
                && windowSizeClass.isWidthAtLeastMedium
            ) {
                return NavigationSuiteType.NavigationRail
            }
            // below is original logic

            if (windowPosture.isTabletop ||
                windowSizeClass.isHeightCompact
            ) {
                NavigationSuiteType.NavigationBar
            } else if (windowSizeClass.isWidthAtLeastExpanded ||
                windowSizeClass.isWidthAtLeastMedium
            ) {
                NavigationSuiteType.NavigationRail
            } else {
                NavigationSuiteType.NavigationBar
            }
        }
    }
}
