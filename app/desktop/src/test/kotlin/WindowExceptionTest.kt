/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.NativeClipboard
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.awaitApplication
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.him188.ani.app.data.models.preference.DesktopCloseBehavior
import me.him188.ani.app.ui.foundation.rememberRetryingClipboard
import me.him188.ani.utils.logging.Logger
import org.junit.jupiter.api.Assumptions.assumeFalse
import java.awt.GraphicsEnvironment
import java.awt.event.WindowEvent
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import javax.swing.JDialog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import java.awt.Window as AwtWindow

/**
 * 在真实窗口里抛出异常, 使用 Compose 默认的窗口异常处理器和应用的 [LoggingUncaughtExceptionHandler], [AniTrayState].
 * 关闭窗口的行为设为最小化到托盘. 需要图形环境, 无头环境下跳过.
 */
class WindowExceptionTest {
    private val logged = CopyOnWriteArrayList<Throwable>()
    private val passedToPrevious = CopyOnWriteArrayList<Throwable>()

    private val trayState = AniTrayState(isTraySupported = true)
    private var drawnWindow: AwtWindow? = null
    private var closeRequests = 0
    private var exits = 0

    private var drawException: Throwable? by mutableStateOf(null)
    private var coroutineException: Throwable? by mutableStateOf(null)

    @Test
    fun `exception while drawing is logged and requests closing the window`() {
        val exception = IllegalStateException("draw")
        runWindow { drawException = exception }

        assertEquals(listOf<Throwable>(exception), logged)
        assertEquals(listOf<Throwable>(exception), passedToPrevious)
        // 窗口的内容还在更新, 按用户的设置最小化到托盘
        assertEquals(0, exits)
        assertTrue(trayState.isWindowHiddenToTray)
    }

    @Test
    fun `exception that stops the composition is logged and exits instead of hiding to the tray`() {
        val exception = IllegalStateException("coroutine")
        runWindow { coroutineException = exception }

        assertEquals(listOf<Throwable>(exception), logged)
        assertEquals(listOf<Throwable>(exception), passedToPrevious)
        assertEquals(1, exits)
        assertFalse(trayState.isWindowHiddenToTray)
    }

    @Test
    fun `closing a working window hides it to the tray`() {
        runWindow { window -> window.dispatchEvent(WindowEvent(window, WindowEvent.WINDOW_CLOSING)) }

        assertEquals(emptyList(), logged)
        assertEquals(0, exits)
        assertTrue(trayState.isWindowHiddenToTray)
    }

    @Test
    fun `reading the clipboard held by another program keeps the window open`() {
        var readFinished by mutableStateOf(false)
        var updatedAfterRead = false
        runWindow(
            until = { updatedAfterRead },
            content = {
                CompositionLocalProvider(LocalClipboard provides HeldClipboard) {
                    val clipboard = rememberRetryingClipboard()
                    val scope = rememberCoroutineScope()
                    LaunchedEffect(Unit) {
                        // 与文本框处理粘贴一样, 在组合的协程里读取
                        scope.launch {
                            clipboard.getClipEntry()
                            readFinished = true
                        }
                    }
                    val finished = readFinished
                    SideEffect { updatedAfterRead = finished }
                }
            },
        )

        assertEquals(emptyList(), logged)
        assertEquals(0, closeRequests)
    }

    /**
     * 显示窗口, 执行 [trigger], 等到窗口收到关闭请求, 或者 [until] 成立.
     */
    private fun runWindow(
        until: () -> Boolean = { false },
        content: @Composable () -> Unit = {},
        trigger: (AwtWindow) -> Unit = {},
    ) {
        assumeFalse(GraphicsEnvironment.isHeadless(), "needs a display")
        val originalHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler(
            LoggingUncaughtExceptionHandler({ _, e -> passedToPrevious += e }, recordingLogger()),
        )
        try {
            runBlocking {
                withTimeout(30.seconds) {
                    awaitApplication {
                        Window(
                            onCloseRequest = {
                                closeRequests++
                                trayState.handleCloseRequest(DesktopCloseBehavior.MINIMIZE, onExit = { exits++ })
                            },
                        ) {
                            trayState.TrackWindowComposition()
                            val scope = rememberCoroutineScope()
                            LaunchedEffect(coroutineException) {
                                coroutineException?.let { scope.launch { throw it } }
                            }
                            Box(
                                Modifier.size(20.dp).drawBehind {
                                    drawException?.let {
                                        drawException = null
                                        throw it
                                    }
                                    drawnWindow = window
                                },
                            )
                            content()
                        }
                        LaunchedEffect(Unit) {
                            while (drawnWindow == null) delay(10)
                            trigger(drawnWindow!!)
                            while (closeRequests == 0 && !until()) {
                                dismissErrorDialogs()
                                delay(10)
                            }
                            exitApplication()
                        }
                    }
                }
            }
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(originalHandler)
        }
    }

    /**
     * Compose 默认的窗口异常处理器弹出模态对话框, 用户关掉它之后才请求关闭窗口.
     */
    private fun dismissErrorDialogs() {
        AwtWindow.getWindows().filter { it is JDialog && it.title == "Error" && it.isShowing }.forEach { it.dispose() }
    }

    private fun recordingLogger(): Logger =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Logger::class.java)) { _, method, args ->
            args?.filterIsInstanceTo(logged, Throwable::class.java)
            if (method.returnType == Boolean::class.javaPrimitiveType) true else null
        } as Logger

    /**
     * 像 Windows 上被其他程序占用时一样, 读取时抛出异常的平台剪贴板.
     */
    private object HeldClipboard : Clipboard {
        override suspend fun getClipEntry(): ClipEntry? = throw IllegalStateException("cannot open system clipboard")
        override suspend fun setClipEntry(clipEntry: ClipEntry?) = Unit

        @Deprecated("Use platform-specific extension to get platform reference")
        override val nativeClipboard: NativeClipboard get() = this
    }
}
