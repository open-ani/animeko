/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.foundation

import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.NativeClipboard
import androidx.compose.ui.platform.asAwtTransferable
import androidx.compose.ui.platform.awtClipboard
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.him188.ani.utils.logging.Logger
import java.awt.datatransfer.ClipboardOwner
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import java.awt.datatransfer.Clipboard as AwtClipboard

class RetryingClipboardTest {
    private val logged = mutableListOf<Throwable>()
    private val logger = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Logger::class.java)) { _, method, args ->
        args?.filterIsInstanceTo(logged, Throwable::class.java)
        if (method.returnType == Boolean::class.javaPrimitiveType) true else null
    } as Logger

    @Test
    fun `write is retried until the clipboard is released`() = runTest {
        val awt = BusyAwtClipboard(busyTimes = 3)
        RetryingClipboard(PlatformClipboard(awt), logger).setClipEntryText("hello")

        assertEquals("hello", awt.text)
        assertEquals(4, awt.attempts)
        assertEquals(90, testScheduler.currentTime)
        assertEquals(emptyList(), logged)
    }

    @Test
    fun `write is dropped and logged when the clipboard stays busy`() = runTest {
        val awt = BusyAwtClipboard(busyTimes = Int.MAX_VALUE)
        RetryingClipboard(PlatformClipboard(awt), logger).setClipEntryText("hello")

        assertEquals(4, awt.attempts)
        assertEquals("cannot open system clipboard", logged.single().message)
    }

    @Test
    fun `read is retried until the clipboard is released`() = runTest {
        val awt = BusyAwtClipboard(busyTimes = 3, text = "hello")

        assertEquals("hello", RetryingClipboard(PlatformClipboard(awt), logger).getClipEntryText())
        assertEquals(4, awt.attempts)
        assertEquals(emptyList(), logged)
    }

    @Test
    fun `read returns null and is logged when the clipboard stays busy`() = runTest {
        val awt = BusyAwtClipboard(busyTimes = Int.MAX_VALUE, text = "hello")

        assertNull(RetryingClipboard(PlatformClipboard(awt), logger).getClipEntry())
        assertEquals(4, awt.attempts)
        assertEquals("cannot open system clipboard", logged.single().message)
    }

    @Test
    fun `older write that is still retrying does not replace a newer one`() = runTest {
        val awt = BusyAwtClipboard(busyTimes = 1)
        val clipboard = RetryingClipboard(PlatformClipboard(awt), logger)

        launch { clipboard.setClipEntryText("first") }
        runCurrent() // 第一次写入失败, 等待重试
        launch { clipboard.setClipEntryText("second") }
        testScheduler.advanceUntilIdle()

        assertEquals("second", awt.text)
    }

    @Test
    fun `cancellation while waiting to retry is not swallowed`() = runTest {
        val awt = BusyAwtClipboard(busyTimes = Int.MAX_VALUE)

        var returned = false
        val job = launch {
            RetryingClipboard(PlatformClipboard(awt), logger).setClipEntryText("hello")
            returned = true
        }
        runCurrent()
        job.cancel()
        job.join()

        assertFalse(returned)
        assertEquals(1, awt.attempts)
    }

    @Test
    fun `AWT clipboard is empty while the clipboard is busy`() {
        val awt = BusyAwtClipboard(busyTimes = 3, text = "hello")
        val awtView = assertNotNull(RetryingClipboard(PlatformClipboard(awt), logger).awtClipboard)

        assertFalse(awtView.isDataFlavorAvailable(DataFlavor.stringFlavor))
        assertEquals(0, awtView.availableDataFlavors.size)
        assertNull(awtView.getContents(null))
        assertEquals(3, logged.size)

        assertTrue(awtView.isDataFlavorAvailable(DataFlavor.stringFlavor))
        assertEquals("hello", awtView.getData(DataFlavor.stringFlavor))
    }
}

/**
 * 内容为 [text], 前 [busyTimes] 次读写像 Windows 上被其他程序占用时一样抛出异常的 AWT 剪贴板.
 */
internal class BusyAwtClipboard(private val busyTimes: Int, text: String? = null) : AwtClipboard("busy") {
    init {
        contents = text?.let(::StringSelection)
    }

    var attempts = 0
        private set

    val text: String? get() = contents?.getTransferData(DataFlavor.stringFlavor) as String?

    override fun setContents(contents: Transferable?, owner: ClipboardOwner?) {
        open()
        super.setContents(contents, owner)
    }

    // 查询有没有某种内容的方法也经过这里
    override fun getContents(requestor: Any?): Transferable? {
        open()
        return super.getContents(requestor)
    }

    private fun open() {
        if (attempts++ < busyTimes) throw IllegalStateException("cannot open system clipboard")
    }
}

/**
 * 以 [awt] 为系统剪贴板, 与 Compose 1.13 桌面端的平台剪贴板行为相同: 读取失败时抛出异常, 忽略写入失败.
 */
internal class PlatformClipboard(private val awt: AwtClipboard) : Clipboard {
    override suspend fun getClipEntry(): ClipEntry? = awt.getContents(null)?.let { ClipEntry(it) }

    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
        try {
            awt.setContents(clipEntry?.asAwtTransferable, null)
        } catch (_: IllegalStateException) {
        }
    }

    @Deprecated("Use platform-specific extension to get platform reference")
    override val nativeClipboard: NativeClipboard get() = awt
}
