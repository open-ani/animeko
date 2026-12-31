/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.player

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MpvRuntimeDiagnosticsTest {
    private val windows = MpvRuntimePlatform("windows", "x64")
    private val linux = MpvRuntimePlatform("linux", "x64")

    private val runtimeDirectory: File = Files.createTempDirectory("mpv-runtime-diagnostics").toFile()

    @AfterTest
    fun cleanup() {
        runtimeDirectory.deleteRecursively()
    }

    /**
     * 记录加载顺序, 对 [failures] 中的文件返回对应的错误.
     */
    private class FakeProbe(
        private val failures: Map<String, NativeLibraryLoadError> = emptyMap(),
    ) : NativeLibraryProbe {
        val loaded = mutableListOf<String>()

        override fun load(file: File): NativeLibraryLoadError? {
            loaded += file.name
            return failures[file.name]
        }
    }

    private fun writeManifest(platform: MpvRuntimePlatform, vararg entries: String) {
        runtimeDirectory.resolve(platform.manifestFileName).writeText(entries.joinToString("\n"))
    }

    private fun createFiles(vararg names: String, directory: File = runtimeDirectory) {
        directory.mkdirs()
        for (name in names) {
            directory.resolve(name).writeText("library")
        }
    }

    @Test
    fun `healthy runtime loads every file in manifest order`() {
        writeManifest(windows, "libz-1.dll", "libass-9.dll", "libmpv-2.dll", "mediampv.dll")
        createFiles("libz-1.dll", "libass-9.dll", "libmpv-2.dll", "mediampv.dll")
        val probe = FakeProbe()

        val diagnosis = MpvRuntimeDiagnostics.diagnose(runtimeDirectory, probe, windows)

        assertTrue(diagnosis.isHealthy)
        assertEquals(emptyList(), diagnosis.missingFiles)
        assertNull(diagnosis.loadFailure)
        assertEquals(listOf("libz-1.dll", "libass-9.dll", "libmpv-2.dll", "mediampv.dll"), probe.loaded)
    }

    @Test
    fun `missing dependency is listed and the first library that fails to load is reported`() {
        writeManifest(windows, "libz-1.dll", "libass-9.dll", "libmpv-2.dll", "mediampv.dll")
        createFiles("libz-1.dll", "libmpv-2.dll", "mediampv.dll")
        val probe = FakeProbe(
            mapOf(
                "libmpv-2.dll" to NativeLibraryLoadError(126, "The specified module could not be found."),
                "mediampv.dll" to NativeLibraryLoadError(126, "The specified module could not be found."),
            ),
        )

        val diagnosis = MpvRuntimeDiagnostics.diagnose(runtimeDirectory, probe, windows)

        assertFalse(diagnosis.isHealthy)
        assertEquals(listOf("libass-9.dll"), diagnosis.missingFiles)
        val failure = assertNotNull(diagnosis.loadFailure)
        assertEquals("libmpv-2.dll", failure.fileName)
        assertEquals(126, failure.error.code)
        assertEquals("The specified module could not be found.", failure.error.message)
        // 缺失的文件不交给加载器, 第一个失败之后的文件也不加载
        assertEquals(listOf("libz-1.dll", "libmpv-2.dll"), probe.loaded)
    }

    @Test
    fun `files after the first load failure are still checked on disk`() {
        writeManifest(windows, "libz-1.dll", "libmpv-2.dll", "mediampv.dll")
        createFiles("libz-1.dll", "libmpv-2.dll")
        val probe = FakeProbe(mapOf("libmpv-2.dll" to NativeLibraryLoadError(193, "%1 is not a valid Win32 application.")))

        val diagnosis = MpvRuntimeDiagnostics.diagnose(runtimeDirectory, probe, windows)

        assertEquals(listOf("mediampv.dll"), diagnosis.missingFiles)
        assertEquals("libmpv-2.dll", diagnosis.loadFailure?.fileName)
        assertEquals(listOf("libz-1.dll", "libmpv-2.dll"), probe.loaded)
    }

    @Test
    fun `libraries moved into the native subdirectory are found`() {
        writeManifest(linux, "libavutil.so.60", "libmpv.so.2", "libmediampv.so")
        createFiles("libmediampv.so")
        createFiles("libavutil.so.60", "libmpv.so.2", directory = runtimeDirectory.resolve("native"))
        val probe = FakeProbe()

        val diagnosis = MpvRuntimeDiagnostics.diagnose(runtimeDirectory, probe, linux)

        assertTrue(diagnosis.isHealthy)
        assertEquals(listOf("libavutil.so.60", "libmpv.so.2", "libmediampv.so"), probe.loaded)
    }

    @Test
    fun `deleted library makes its versioned names missing`() {
        writeManifest(linux, "libass.so.9", "libmpv.so.2.6.0", "libmpv.so.2", "libmpv.so", "libmediampv.so")
        createFiles("libmediampv.so")
        createFiles("libass.so.9", directory = runtimeDirectory.resolve("native"))
        val probe = FakeProbe(
            mapOf("libmediampv.so" to NativeLibraryLoadError(null, "libmpv.so.2: cannot open shared object file: No such file or directory")),
        )

        val diagnosis = MpvRuntimeDiagnostics.diagnose(runtimeDirectory, probe, linux)

        assertEquals(listOf("libmpv.so.2.6.0", "libmpv.so.2", "libmpv.so"), diagnosis.missingFiles)
        val failure = assertNotNull(diagnosis.loadFailure)
        assertEquals("libmediampv.so", failure.fileName)
        assertNull(failure.error.code)
        assertEquals(listOf("libass.so.9", "libmediampv.so"), probe.loaded)
    }

    @Test
    fun `dangling symbolic link counts as missing`() {
        val native = runtimeDirectory.resolve("native").apply { mkdirs() }
        try {
            Files.createSymbolicLink(native.resolve("libmpv.so.2").toPath(), native.resolve("libmpv.so.2.6.0").toPath())
        } catch (_: Exception) {
            return // 创建符号链接需要权限 (Windows), 这种布局只出现在 Linux 包里
        }
        writeManifest(linux, "libmpv.so.2", "libmediampv.so")
        createFiles("libmediampv.so")

        val diagnosis = MpvRuntimeDiagnostics.diagnose(runtimeDirectory, FakeProbe(), linux)

        assertEquals(listOf("libmpv.so.2"), diagnosis.missingFiles)
    }

    @Test
    fun `missing manifest is reported and the wrapper is still probed`() {
        createFiles("mediampv.dll")
        val probe = FakeProbe(mapOf("mediampv.dll" to NativeLibraryLoadError(126, "The specified module could not be found.")))

        val diagnosis = MpvRuntimeDiagnostics.diagnose(runtimeDirectory, probe, windows)

        assertEquals(listOf("mpv-natives-windows-x64.txt"), diagnosis.missingFiles)
        assertEquals("mediampv.dll", diagnosis.loadFailure?.fileName)
        assertEquals(listOf("mediampv.dll"), probe.loaded)
    }

    @Test
    fun `missing manifest and wrapper are both reported`() {
        val diagnosis = MpvRuntimeDiagnostics.diagnose(runtimeDirectory, FakeProbe(), windows)

        assertEquals(listOf("mpv-natives-windows-x64.txt", "mediampv.dll"), diagnosis.missingFiles)
        assertNull(diagnosis.loadFailure)
    }

    @Test
    fun `legacy manifest is used when the platform manifest is absent`() {
        runtimeDirectory.resolve("mpv-natives.txt").writeText("libmpv-2.dll\nmediampv.dll")
        createFiles("libmpv-2.dll", "mediampv.dll")
        val probe = FakeProbe()

        val diagnosis = MpvRuntimeDiagnostics.diagnose(runtimeDirectory, probe, windows)

        assertTrue(diagnosis.isHealthy)
        assertEquals(listOf("libmpv-2.dll", "mediampv.dll"), probe.loaded)
    }

    @Test
    fun `blank lines and surrounding spaces in the manifest are ignored`() {
        runtimeDirectory.resolve(windows.manifestFileName).writeText("\nlibmpv-2.dll \r\n\n  mediampv.dll\n\n")
        createFiles("libmpv-2.dll", "mediampv.dll")
        val probe = FakeProbe()

        val diagnosis = MpvRuntimeDiagnostics.diagnose(runtimeDirectory, probe, windows)

        assertTrue(diagnosis.isHealthy)
        assertEquals(listOf("libmpv-2.dll", "mediampv.dll"), probe.loaded)
    }

    @Test
    fun `platform names match the mediamp runtime artifacts`() {
        val windows = MpvRuntimePlatform.of("Windows 11", "amd64")
        assertEquals("windows-x64", windows.suffix)
        assertEquals("mpv-natives-windows-x64.txt", windows.manifestFileName)
        assertEquals("mediampv.dll", windows.wrapperFileName)

        val windowsArm = MpvRuntimePlatform.of("Windows 11", "aarch64")
        assertEquals("mpv-natives-windows-arm64.txt", windowsArm.manifestFileName)

        val macos = MpvRuntimePlatform.of("Mac OS X", "aarch64")
        assertEquals("mpv-natives-macos-arm64.txt", macos.manifestFileName)
        assertEquals("libmediampv.dylib", macos.wrapperFileName)

        val linux = MpvRuntimePlatform.of("Linux", "amd64")
        assertEquals("mpv-natives-linux-x64.txt", linux.manifestFileName)
        assertEquals("libmediampv.so", linux.wrapperFileName)
    }
}
