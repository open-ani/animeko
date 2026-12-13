/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.platform.window

import org.junit.jupiter.api.Assumptions.assumeTrue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * 用系统的 `pmset -g assertions` 核对断言确实登记和撤销了. 只在 macOS 上运行.
 */
class MacosDisplaySleepAssertionTest {
    @Test
    fun `assertion is listed for this process while held and gone after release`() {
        assumeTrue(System.getProperty("os.name").startsWith("Mac"), "macOS only")
        val reason = "MacosDisplaySleepAssertionTest ${System.nanoTime()}"
        assertEquals(emptyList(), systemAssertionsNamed(reason))

        val assertion = assertNotNull(MacosDisplaySleepAssertion.acquire(reason))
        try {
            val line = systemAssertionsNamed(reason).single()
            assertContains(line, "pid ${ProcessHandle.current().pid()}(")
            assertContains(line, "PreventUserIdleDisplaySleep")
        } finally {
            assertion.release()
        }

        assertEquals(emptyList(), systemAssertionsNamed(reason))
    }

    @Test
    fun `setPreventScreenSaver holds a single assertion until it is turned off`() {
        assumeTrue(System.getProperty("os.name").startsWith("Mac"), "macOS only")
        val utils = MacosWindowUtils()
        val before = displaySleepAssertionsOfThisProcess()

        utils.setPreventScreenSaver(true)
        try {
            utils.setPreventScreenSaver(true)
            assertEquals(before + 1, displaySleepAssertionsOfThisProcess())
        } finally {
            utils.setPreventScreenSaver(false)
        }
        assertEquals(before, displaySleepAssertionsOfThisProcess())

        utils.setPreventScreenSaver(false)
        assertEquals(before, displaySleepAssertionsOfThisProcess())
    }

    private fun systemAssertionsNamed(reason: String): List<String> =
        systemAssertions().filter { "named: \"$reason\"" in it }

    private fun displaySleepAssertionsOfThisProcess(): Int =
        systemAssertions().count {
            "pid ${ProcessHandle.current().pid()}(" in it && "PreventUserIdleDisplaySleep" in it
        }

    /**
     * 每个断言一行, 形如
     * `pid 123(java): [0x0001] 00:00:05 PreventUserIdleDisplaySleep named: "reason"`.
     */
    private fun systemAssertions(): List<String> {
        val process = ProcessBuilder("pmset", "-g", "assertions").redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        assumeTrue(process.waitFor(10, TimeUnit.SECONDS) && process.exitValue() == 0, "pmset is unavailable")
        return output.lines().filter { it.trimStart().startsWith("pid ") }
    }
}
