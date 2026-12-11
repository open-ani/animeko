/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.platform.window

import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Platform
import kotlinx.atomicfu.locks.ReentrantLock
import kotlinx.atomicfu.locks.withLock
import me.him188.ani.app.platform.PlatformWindow
import me.him188.ani.utils.logging.logger

internal class MacosWindowUtils : AwtWindowUtils() {
    @Suppress("FunctionName")
    interface Quartz : Library {
        // Function to hide the cursor
        fun CGDisplayHideCursor(displayID: Int)

        // Function to show the cursor
        fun CGDisplayShowCursor(displayID: Int)

        // Function to check if the cursor is visible
        fun CGCursorIsVisible(): Boolean

        companion object {
            val INSTANCE: Quartz = Native.load(if (Platform.isMac()) "Quartz" else "c", Quartz::class.java)
        }
    }

    override suspend fun setUndecoratedFullscreen(
        window: PlatformWindow,
        windowState: WindowState,
        undecorated: Boolean
    ) {
//        val awtWindow = (window.windowScope as? FrameWindowScope)?.window ?: return
        if (undecorated) {
            if (windowState.placement == WindowPlacement.Fullscreen) {
                return
            }

            windowState.placement = WindowPlacement.Fullscreen
        } else {
            if (windowState.placement == WindowPlacement.Floating) {
                return
            }

            windowState.placement = WindowPlacement.Floating
//            awtWindow.extendedState = awtWindow.extendedState and MAXIMIZED_BOTH.inv()
        }
    }

    override fun isCursorVisible(window: ComposeWindow): Boolean {
        return Quartz.INSTANCE.CGCursorIsVisible()
    }

    override fun setCursorVisible(window: ComposeWindow, visible: Boolean) {
        Quartz.INSTANCE.apply {
            if (visible) {
                CGDisplayShowCursor(0)
            } else {
                CGDisplayHideCursor(0)
            }
        }
    }


    private val preventScreenSaverLock = ReentrantLock()

    // guarded by preventScreenSaverLock
    private var displaySleepAssertion: MacosDisplaySleepAssertion? = null

    override fun setPreventScreenSaver(prevent: Boolean) {
        preventScreenSaverLock.withLock {
            try {
                if (prevent) {
                    if (displaySleepAssertion == null) {
                        displaySleepAssertion = MacosDisplaySleepAssertion.acquire(DISPLAY_SLEEP_ASSERTION_REASON)
                    }
                } else {
                    val assertion = displaySleepAssertion
                    displaySleepAssertion = null
                    assertion?.release()
                }
            } catch (e: Throwable) {
                // Throwable: 包括 IOKit 加载失败 (UnsatisfiedLinkError). 阻止不了休眠不应影响播放.
                logger.error("Failed to ${if (prevent) "create" else "release"} display sleep assertion, see cause", e)
            }
        }
    }

    private companion object {
        private val logger = logger<MacosWindowUtils>()

        private const val DISPLAY_SLEEP_ASSERTION_REASON = "Playing video"
    }
}