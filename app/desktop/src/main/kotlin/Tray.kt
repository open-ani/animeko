/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.window.ApplicationScope
import dev.nucleusframework.composenativetray.menu.api.TrayMenuBuilder
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.job
import me.him188.ani.app.data.models.preference.DesktopCloseBehavior
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.desktop_tray_open
import me.him188.ani.app.ui.lang.settings_app_close_behavior_exit
import org.jetbrains.compose.resources.stringResource
import java.awt.SystemTray
import dev.nucleusframework.composenativetray.tray.api.Tray as ComposeNativeTray

@Composable
fun rememberAniTrayState(): AniTrayState {
    val isTraySupported = remember { SystemTray.isSupported() }
    return remember(isTraySupported) {
        AniTrayState(isTraySupported = isTraySupported)
    }
}

@Stable
class AniTrayState internal constructor(
    val isTraySupported: Boolean,
) {
    var isWindowHiddenToTray by mutableStateOf(false)
        private set

    /**
     * 主窗口的内容里一直运行的协程. 重组或组合内的协程抛出异常时, Compose 取消整个窗口的组合, 它随之结束.
     */
    private var windowCompositionJob: Job? = null

    /**
     * 在主窗口的内容里调用, 让 [handleCloseRequest] 知道窗口的内容是否还会更新.
     */
    @Composable
    fun TrackWindowComposition() {
        LaunchedEffect(this) {
            windowCompositionJob = coroutineContext.job
            awaitCancellation()
        }
    }

    fun restoreWindow() {
        isWindowHiddenToTray = false
    }

    fun minimizeToTray(onExit: () -> Unit) {
        if (isTraySupported) {
            isWindowHiddenToTray = true
        } else {
            onExit()
        }
    }

    fun handleCloseRequest(
        closeBehavior: DesktopCloseBehavior,
        onExit: () -> Unit,
    ) {
        when {
            !isTraySupported -> onExit()
            // Compose 处理完窗口的异常后请求关闭窗口. 内容已经停止更新的窗口从托盘恢复后也不能用, 所以直接退出
            windowCompositionJob?.isActive != true -> onExit()
            closeBehavior == DesktopCloseBehavior.MINIMIZE -> minimizeToTray(onExit)
            else -> onExit()
        }
    }
}

@Composable
fun ApplicationScope.AniSystemTray(
    state: AniTrayState,
    icon: Painter,
    tooltip: String,
    onExit: () -> Unit,
) {
    if (!state.isTraySupported || !state.isWindowHiddenToTray) {
        return
    }

    val openTrayText = stringResource(Lang.desktop_tray_open)
    val exitTrayText = stringResource(Lang.settings_app_close_behavior_exit)

    NativeTray(
        icon = icon,
        tooltip = tooltip,
        primaryAction = state::restoreWindow,
    ) {
        Item(
            label = openTrayText,
            onClick = state::restoreWindow,
        )
        Divider()
        Item(
            label = exitTrayText,
            onClick = onExit,
        )
    }
}

@Composable
private fun ApplicationScope.NativeTray(
    icon: Painter,
    tooltip: String,
    primaryAction: () -> Unit,
    menuContent: TrayMenuBuilder.() -> Unit,
) {
    ComposeNativeTray(
        icon = icon,
        tooltip = tooltip,
        primaryAction = primaryAction,
        menuContent = menuContent,
    )
}
