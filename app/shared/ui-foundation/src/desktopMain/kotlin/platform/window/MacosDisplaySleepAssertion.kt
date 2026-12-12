/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.platform.window

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.platform.mac.CoreFoundation.CFStringRef
import com.sun.jna.ptr.IntByReference
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.warn

/**
 * macOS 的 `PreventUserIdleDisplaySleep` 电源断言: 持有期间显示器不会因用户空闲而休眠, 屏保也不会启动.
 *
 * 断言登记在本进程名下. 进程无论以何种方式结束 (正常退出、崩溃、被强杀), 系统都会回收它,
 * 所以应用退出后不会继续阻止显示器休眠, 也不需要退出钩子.
 */
internal class MacosDisplaySleepAssertion private constructor(
    private val id: Int,
) {
    fun release() {
        val result = IOKit.INSTANCE.IOPMAssertionRelease(id)
        if (result != IO_RETURN_SUCCESS) {
            logger.warn { "IOPMAssertionRelease failed: 0x${result.toUInt().toString(16)}" }
        }
    }

    @Suppress("FunctionName")
    private interface IOKit : Library {
        fun IOPMAssertionCreateWithName(
            assertionType: CFStringRef,
            assertionLevel: Int,
            assertionName: CFStringRef,
            assertionId: IntByReference,
        ): Int

        fun IOPMAssertionRelease(assertionId: Int): Int

        companion object {
            val INSTANCE: IOKit by lazy { Native.load("IOKit", IOKit::class.java) }
        }
    }

    companion object {
        private val logger = logger<MacosDisplaySleepAssertion>()

        private const val IO_RETURN_SUCCESS = 0
        private const val ASSERTION_TYPE = "PreventUserIdleDisplaySleep" // kIOPMAssertionTypePreventUserIdleDisplaySleep
        private const val ASSERTION_LEVEL_ON = 255 // kIOPMAssertionLevelOn

        /**
         * 创建断言. 只能在 macOS 上调用.
         *
         * @param reason 持有断言的原因. 系统会把它展示给用户, 例如 `pmset -g assertions`.
         * @return 创建失败时返回 `null`
         */
        fun acquire(reason: String): MacosDisplaySleepAssertion? {
            val type = CFStringRef.createCFString(ASSERTION_TYPE)
            val name = CFStringRef.createCFString(reason)
            try {
                val id = IntByReference()
                val result = IOKit.INSTANCE.IOPMAssertionCreateWithName(type, ASSERTION_LEVEL_ON, name, id)
                if (result != IO_RETURN_SUCCESS) {
                    logger.warn { "IOPMAssertionCreateWithName failed: 0x${result.toUInt().toString(16)}" }
                    return null
                }
                return MacosDisplaySleepAssertion(id.value)
            } finally {
                name.release()
                type.release()
            }
        }
    }
}
