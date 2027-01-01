/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.player

import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MpvRuntimeStatusTest {
    private val windows = MpvRuntimePlatform("windows", "x64")
    private val runtimeDirectory = File("ani-test-install").absoluteFile.resolve("app")

    @Test
    fun `status starts loading and records the load result`() {
        val status = MpvRuntimeStatus()
        assertEquals(PlayerRuntimeState.Loading, status.state.value)

        status.markAvailable()
        assertEquals(PlayerRuntimeState.Available, status.state.value)

        val failure = createMpvRuntimeFailure(UnsatisfiedLinkError("x"), null, "1.0.0", windows)
        status.markUnavailable(failure)
        assertSame(failure, assertIs<PlayerRuntimeState.Unavailable>(status.state.value).failure)
    }

    @Test
    fun `loading that fails before recording a result marks the runtime unavailable`() = runTest {
        val status = MpvRuntimeStatus()
        val cause = IllegalStateException("reading the proxy settings failed")

        val thrown = assertFailsWith<IllegalStateException> {
            status.trackLoading("6.7.0") { throw cause }
        }

        assertSame(cause, thrown)
        // 否则播放页一直显示加载中
        val failure = assertIs<PlayerRuntimeState.Unavailable>(status.state.value).failure
        assertEquals(cause.toString(), failure.exceptionMessage)
        assertTrue("Ani: 6.7.0" in failure.details, failure.details)
    }

    @Test
    fun `loading that returns without a result marks the runtime unavailable`() = runTest {
        val status = MpvRuntimeStatus()

        status.trackLoading("6.7.0") { }

        val failure = assertIs<PlayerRuntimeState.Unavailable>(status.state.value).failure
        assertTrue("without a result" in failure.exceptionMessage.orEmpty(), failure.exceptionMessage)
    }

    @Test
    fun `loading keeps the result it recorded`() = runTest {
        val available = MpvRuntimeStatus()
        available.trackLoading("6.7.0") { available.markAvailable() }
        assertEquals(PlayerRuntimeState.Available, available.state.value)

        // 记下诊断结果之后才抛出异常: 保留诊断结果
        val unavailable = MpvRuntimeStatus()
        val recorded = createMpvRuntimeFailure(UnsatisfiedLinkError("x"), null, "6.7.0", windows)
        assertFailsWith<IllegalStateException> {
            unavailable.trackLoading("6.7.0") {
                unavailable.markUnavailable(recorded)
                throw IllegalStateException("later")
            }
        }
        assertSame(recorded, assertIs<PlayerRuntimeState.Unavailable>(unavailable.state.value).failure)
    }

    @Test
    fun `failure carries the first failing file, the system error and the missing files`() {
        val cause = UnsatisfiedLinkError("garbled message")
        val diagnosis = MpvRuntimeDiagnosis(
            runtimeDirectory = runtimeDirectory,
            missingFiles = listOf("libass-9.dll"),
            loadFailure = NativeLibraryLoadFailure(
                "libmpv-2.dll",
                NativeLibraryLoadError(126, "找不到指定的模块。"),
            ),
        )

        val failure = createMpvRuntimeFailure(cause, diagnosis, "6.7.0", windows)

        assertEquals(runtimeDirectory.absolutePath, failure.runtimeDirectory)
        assertEquals(listOf("libass-9.dll"), failure.missingFiles)
        assertEquals("libmpv-2.dll", failure.failedFile)
        assertEquals(126, failure.systemErrorCode)
        assertEquals("找不到指定的模块。", failure.systemErrorMessage)
        assertEquals(cause.toString(), failure.exceptionMessage)

        val details = failure.details
        assertTrue("Ani: 6.7.0" in details, details)
        assertTrue("Platform: windows-x64" in details, details)
        assertTrue("Runtime directory: ${runtimeDirectory.absolutePath}" in details, details)
        assertTrue("Missing files (1): libass-9.dll" in details, details)
        assertTrue("First load failure: libmpv-2.dll: error 126: 找不到指定的模块。" in details, details)
        assertTrue("java.lang.UnsatisfiedLinkError: garbled message" in details, details)
        assertTrue("at ${MpvRuntimeStatusTest::class.qualifiedName}" in details, details)
    }

    @Test
    fun `error that may come from a dependency is not blamed on the failed file alone`() {
        val diagnosis = MpvRuntimeDiagnosis(
            runtimeDirectory = runtimeDirectory,
            missingFiles = emptyList(),
            loadFailure = NativeLibraryLoadFailure(
                "libharfbuzz-0.dll",
                NativeLibraryLoadError(193, "%1 不是有效的 Win32 应用程序。", mayBeCausedByDependency = true),
            ),
        )

        val failure = createMpvRuntimeFailure(UnsatisfiedLinkError("x"), diagnosis, "6.7.0", windows)

        assertTrue(failure.systemErrorMayBeCausedByDependency)
        assertEquals("%1 不是有效的 Win32 应用程序。", failure.systemErrorMessage)
        assertEquals("X 不是有效的 Win32 应用程序。", failure.formatSystemErrorMessage("X"))
        assertTrue(
            "First load failure: libharfbuzz-0.dll: error 193: libharfbuzz-0.dll or a file it depends on 不是有效的 Win32 应用程序。" in failure.details,
            failure.details,
        )

        val ownFailure = createMpvRuntimeFailure(
            UnsatisfiedLinkError("x"),
            MpvRuntimeDiagnosis(
                runtimeDirectory,
                emptyList(),
                NativeLibraryLoadFailure("libass-9.dll", NativeLibraryLoadError(193, "%1 不是有效的 Win32 应用程序。")),
            ),
            "6.7.0",
            windows,
        )
        assertFalse(ownFailure.systemErrorMayBeCausedByDependency)
        assertTrue("First load failure: libass-9.dll: error 193: libass-9.dll 不是有效的 Win32 应用程序。" in ownFailure.details)
    }

    @Test
    fun `failure without a system error code shows the loader message`() {
        val diagnosis = MpvRuntimeDiagnosis(
            runtimeDirectory = runtimeDirectory,
            missingFiles = emptyList(),
            loadFailure = NativeLibraryLoadFailure(
                "libmediampv.so",
                NativeLibraryLoadError(null, "libmpv.so.2: cannot open shared object file: No such file or directory"),
            ),
        )

        val failure = createMpvRuntimeFailure(UnsatisfiedLinkError("x"), diagnosis, "6.7.0", windows)

        assertNull(failure.systemErrorCode)
        assertTrue(
            "First load failure: libmediampv.so: libmpv.so.2: cannot open shared object file" in failure.details,
            failure.details,
        )
        assertTrue("Missing files: none" in failure.details, failure.details)
    }

    @Test
    fun `failure without a diagnosis keeps the exception`() {
        val cause = IllegalStateException("mpv native runtime not found")

        val failure = createMpvRuntimeFailure(cause, null, "6.7.0", windows)

        assertNull(failure.runtimeDirectory)
        assertNull(failure.failedFile)
        assertNull(failure.systemErrorCode)
        assertEquals(emptyList(), failure.missingFiles)
        assertEquals(cause.toString(), failure.exceptionMessage)
        assertTrue("Runtime directory: unknown, no diagnosis" in failure.details, failure.details)
        assertTrue("java.lang.IllegalStateException: mpv native runtime not found" in failure.details, failure.details)
    }
}
