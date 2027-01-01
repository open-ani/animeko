/*
 * Copyright (C) 2024-2025 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.adaptive.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemColors
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuite
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteColors
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteItemColors
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import me.him188.ani.app.ui.foundation.layout.AniWindowInsets
import me.him188.ani.app.ui.foundation.layout.currentWindowAdaptiveInfo1
import me.him188.ani.app.ui.foundation.layout.isHeightAtLeastMedium
import me.him188.ani.app.ui.foundation.theme.appChromeFrostedGlass
import me.him188.ani.app.ui.foundation.theme.isAppChromeFrostedGlassActive
import me.him188.ani.utils.platform.currentTimeMillis

/**
 * @see NavigationSuite with Ani modifications:
 * - Added `windowInsets` parameter
 * - Added `navigationRailHeader` parameter
 * - Added `navigationRailItemSpacing` parameter, to better comply M3 design
 */
@Composable
fun AniNavigationSuite(
    modifier: Modifier = Modifier,
    layoutType: NavigationSuiteType =
        NavigationSuiteScaffoldDefaults.calculateFromAdaptiveInfo(currentWindowAdaptiveInfo1()),
    colors: NavigationSuiteColors = NavigationSuiteDefaults.colors(),
    navigationRailHeader: @Composable (NavigationRailItemScope.() -> Unit)? = null, // Ani added
    navigationRailFooter: @Composable (NavigationRailItemScope.() -> Unit)? = null, // Ani added
    navigationRailItemSpacing: Dp = 0.dp, // Ani added
    navigationRailAtEnd: Boolean = false,
    iconOnlyRail: Boolean = false,
    content: NavigationSuiteScope.() -> Unit
) {
    val scope by rememberStateOfItems(content)
    // Define defaultItemColors here since we can't set NavigationSuiteDefaults.itemColors() as a
    // default for the colors param of the NavigationSuiteScope.item non-composable function.
    val defaultItemColors by rememberUpdatedState(NavigationSuiteDefaults.itemColors())

    val viewConfiguration = LocalViewConfiguration.current
    // 毛玻璃效果仅对底部导航栏启用: 只有 NavigationBar 布局会将内容延伸到导航栏下方.
    val frostedGlassActive = isAppChromeFrostedGlassActive() &&
            layoutType == NavigationSuiteType.NavigationBar

    @Composable
    fun withDoubleClick(
        onClick: () -> Unit,
        onDoubleClick: (() -> Unit)?,
    ): () -> Unit {
        if (onDoubleClick == null) {
            return onClick
        }

        var lastClickTime by rememberSaveable { mutableStateOf(-1L) }
        return {
            onClick()

            val currentTime = currentTimeMillis()
            if (currentTime - lastClickTime < viewConfiguration.doubleTapTimeoutMillis) {
                onDoubleClick()
            } else {
                lastClickTime = currentTime
            }
        }
    }

    when (layoutType) {
        NavigationSuiteType.NavigationBar -> {
            NavigationBar(
                modifier = modifier.appChromeFrostedGlass(
                    enabled = frostedGlassActive,
                    containerColor = colors.navigationBarContainerColor,
                ),
                containerColor = if (frostedGlassActive) Color.Transparent else colors.navigationBarContainerColor,
                contentColor = colors.navigationBarContentColor,
                windowInsets = AniWindowInsets.forNavigationBar(), // Ani added
            ) {
                scope.itemList.forEach { item ->
                    NavigationBarItem(
                        modifier = item.modifier,
                        selected = item.selected,
                        onClick = withDoubleClick(onClick = item.onClick, item.onDoubleClick),
                        icon = { NavigationItemIcon(icon = item.icon, badge = item.badge) },
                        enabled = item.enabled,
                        label = item.label,
                        alwaysShowLabel = item.alwaysShowLabel,
                        colors = item.colors?.navigationBarItemColors
                            ?: defaultItemColors.navigationBarItemColors,
                        interactionSource = item.interactionSource,
                    )
                }
            }
        }

        NavigationSuiteType.NavigationRail -> {
            val nativeBar = LocalDuoNativeBarGeometry.current
            @Composable
            fun RenderRailItems() {
                scope.itemList.forEach { item ->
                    if (iconOnlyRail) {
                        IconButton(
                            onClick = withDoubleClick(onClick = item.onClick, item.onDoubleClick),
                            modifier = item.modifier.then(Modifier.padding(bottom = navigationRailItemSpacing))
                                .size(48.dp).semantics { selected = item.selected },
                            enabled = item.enabled,
                            interactionSource = item.interactionSource,
                            colors = IconButtonDefaults.iconButtonColors(
                                contentColor = if (item.selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                        ) {
                            Box(
                                Modifier.size(36.dp).background(
                                    if (item.selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent,
                                    CircleShape,
                                ),
                                contentAlignment = Alignment.Center,
                            ) {
                                NavigationItemIcon(icon = item.icon, badge = item.badge)
                            }
                        }
                    } else NavigationRailItem(
                        modifier = item.modifier.then(Modifier.padding(bottom = navigationRailItemSpacing))
                            .then(if (nativeBar != null) Modifier.width(48.dp) else Modifier),
                        selected = item.selected,
                        onClick = withDoubleClick(onClick = item.onClick, item.onDoubleClick),
                        icon = { NavigationItemIcon(icon = item.icon, badge = item.badge) },
                        enabled = item.enabled,
                        label = item.label,
                        alwaysShowLabel = item.alwaysShowLabel,
                        colors = item.colors?.navigationRailItemColors
                            ?: defaultItemColors.navigationRailItemColors,
                        interactionSource = item.interactionSource,
                    )
                }

            }

            NavigationRail(
                modifier = modifier.then(if (nativeBar != null) Modifier.testTag("DuoNativeDock") else Modifier),
                containerColor = colors.navigationRailContainerColor,
                contentColor = colors.navigationRailContentColor,
                windowInsets = if (nativeBar != null) WindowInsets(0.dp)
                    else if (navigationRailAtEnd) AniWindowInsets.safeDrawing.only(WindowInsetsSides.End + WindowInsetsSides.Vertical)
                    else AniWindowInsets.forNavigationRail(),
                header = {
                    if (iconOnlyRail) {
                        DuoDockGlassGroup("DuoDockTools") {
                            val itemScope = remember(this) {
                                NavigationRailItemScopeImpl(this, { defaultItemColors }, { navigationRailItemSpacing })
                            }
                            navigationRailHeader?.invoke(itemScope)
                            navigationRailFooter?.invoke(itemScope)
                        }
                    } else {
                        navigationRailHeader?.let { lambda ->
                            val itemScope = remember(this) {
                                NavigationRailItemScopeImpl(this, { defaultItemColors }, { navigationRailItemSpacing })
                            }
                            lambda(itemScope)
                        }
                    }
                },
            ) {
                if (iconOnlyRail) {
                    Spacer(Modifier.weight(1f))
                    DuoDockGlassGroup("DuoDockTabs") { RenderRailItems() }
                } else {
                    if (nativeBar != null) {
                        navigationRailFooter?.let { footer ->
                            val itemScope = remember(this) {
                                NavigationRailItemScopeImpl(this, { defaultItemColors }, { navigationRailItemSpacing })
                            }
                            footer(itemScope)
                        }
                        Spacer(Modifier.weight(1f))
                    }
                    RenderRailItems()
                    if (nativeBar == null) Spacer(Modifier.weight(1f))
                    if (nativeBar == null && navigationRailFooter != null && (navigationRailAtEnd || currentWindowAdaptiveInfo1().windowSizeClass.isHeightAtLeastMedium)) {
                        val itemScope = remember(this) {
                            NavigationRailItemScopeImpl(this, { defaultItemColors }, { navigationRailItemSpacing })
                        }
                        navigationRailFooter(itemScope)
                    }
                }
            }
        }

        NavigationSuiteType.NavigationDrawer -> {
            PermanentDrawerSheet(
                modifier = modifier,
                drawerContainerColor = colors.navigationDrawerContainerColor,
                drawerContentColor = colors.navigationDrawerContentColor,
                windowInsets = AniWindowInsets.forNavigationDrawer(), // Ani added
            ) {
                scope.itemList.forEach { item ->
                    NavigationDrawerItem(
                        modifier = item.modifier,
                        selected = item.selected,
                        onClick = withDoubleClick(onClick = item.onClick, item.onDoubleClick),
                        icon = item.icon,
                        badge = item.badge,
                        label = { item.label?.invoke() ?: Text("") },
                        colors = item.colors?.navigationDrawerItemColors
                            ?: defaultItemColors.navigationDrawerItemColors,
                        interactionSource = item.interactionSource,
                    )
                }
            }
        }

        NavigationSuiteType.None -> { /* Do nothing. */
        }
    }
}

/** The two vertical dock groups share the native bar axis and a translucent capsule. */
@Composable
private fun DuoDockGlassGroup(tag: String, content: @Composable ColumnScope.() -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val glass = Brush.verticalGradient(
        listOf(scheme.surfaceVariant.copy(alpha = 0.60f), scheme.surfaceVariant.copy(alpha = 0.26f)),
    )
    val rim = Brush.verticalGradient(
        listOf(scheme.onSurface.copy(alpha = 0.20f), scheme.onSurface.copy(alpha = 0.08f)),
    )
    Column(
        Modifier.width(48.dp).testTag(tag).clip(CircleShape)
            .appChromeFrostedGlass(isAppChromeFrostedGlassActive(), scheme.surface)
            .background(glass, CircleShape)
            .border(0.7.dp, rim, CircleShape)
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(0.dp),
        content = content,
    )
}

private class NavigationRailItemScopeImpl(
    columnScope: ColumnScope,
    private val defaultItemColors: () -> NavigationSuiteItemColors,
    private val navigationRailItemSpacing: () -> Dp,
) : NavigationRailItemScope, ColumnScope by columnScope {
    override val itemColors: NavigationRailItemColors
        get() = defaultItemColors().navigationRailItemColors
    override val itemSpacing: Dp
        get() = navigationRailItemSpacing()
}

@Stable
interface NavigationRailItemScope : ColumnScope {
    val itemColors: NavigationRailItemColors
    val itemSpacing: Dp
}

@Composable
private fun NavigationItemIcon(
    icon: @Composable () -> Unit,
    badge: (@Composable () -> Unit)? = null,
) {
    if (badge != null) {
        BadgedBox(badge = { badge.invoke() }) {
            icon()
        }
    } else {
        icon()
    }
}
