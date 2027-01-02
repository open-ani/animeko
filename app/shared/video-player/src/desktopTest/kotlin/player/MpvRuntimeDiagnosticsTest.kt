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
    private val macos = MpvRuntimePlatform("macos", "arm64")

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
    fun `deleted library makes each of its versioned copies missing`() {
        // 包里 libmpv.so.2.6.0、libmpv.so.2、libmpv.so 是三份独立的拷贝, 不是符号链接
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
    fun `only the soname copy of each Linux library is loaded`() {
        writeManifest(
            linux,
            "libbz2.so.1.0", "libglib-2.0.so.0",
            "libavutil.so.60.8.100", "libavutil.so.60", "libavutil.so",
            "libmpv.so.2.6.0", "libmpv.so.2", "libmpv.so",
            "libmediampv.so",
        )
        createFiles("libmediampv.so")
        createFiles(
            "libbz2.so.1.0", "libglib-2.0.so.0",
            "libavutil.so.60.8.100", "libavutil.so.60", "libavutil.so",
            "libmpv.so.2.6.0", "libmpv.so.2", "libmpv.so",
            directory = runtimeDirectory.resolve("native"),
        )
        val probe = FakeProbe()

        val diagnosis = MpvRuntimeDiagnostics.diagnose(runtimeDirectory, probe, linux)

        assertTrue(diagnosis.isHealthy)
        // 每份拷贝都会被系统加载器当成另一个库映射一次, 所以只加载 libmpv.so.2 这样的 SONAME 拷贝
        assertEquals(
            listOf("libbz2.so.1.0", "libglib-2.0.so.0", "libavutil.so.60", "libmpv.so.2", "libmediampv.so"),
            probe.loaded,
        )
    }

    @Test
    fun `only the referenced copy of each macOS library is loaded`() {
        writeManifest(
            macos,
            "libavutil.60.8.100.dylib", "libavutil.60.dylib", "libavutil.dylib",
            "libmpv.2.dylib", "libmpv.dylib", "libmediampv.dylib",
        )
        createFiles(
            "libavutil.60.8.100.dylib", "libavutil.60.dylib", "libavutil.dylib",
            "libmpv.2.dylib", "libmpv.dylib", "libmediampv.dylib",
        )
        val probe = FakeProbe()

        val diagnosis = MpvRuntimeDiagnostics.diagnose(runtimeDirectory, probe, macos)

        assertTrue(diagnosis.isHealthy)
        // libmpv.dylib 是另一份拷贝, 加载它会把 libmpv 里的 Objective-C 和 Swift 类再定义一次
        assertEquals(listOf("libavutil.60.dylib", "libmpv.2.dylib", "libmediampv.dylib"), probe.loaded)
    }

    @Test
    fun `another copy is loaded when the soname copy is missing`() {
        writeManifest(linux, "libmpv.so.2.6.0", "libmpv.so.2", "libmpv.so", "libmediampv.so")
        createFiles("libmpv.so.2.6.0", "libmpv.so", "libmediampv.so")
        val probe = FakeProbe(
            mapOf("libmediampv.so" to NativeLibraryLoadError(null, "libmpv.so.2: cannot open shared object file: No such file or directory")),
        )

        val diagnosis = MpvRuntimeDiagnostics.diagnose(runtimeDirectory, probe, linux)

        assertEquals(listOf("libmpv.so.2"), diagnosis.missingFiles)
        assertEquals("libmediampv.so", diagnosis.loadFailure?.fileName)
        // 其他拷贝能加载, 说明问题只是缺了 libmpv.so.2
        assertEquals(listOf("libmpv.so.2.6.0", "libmediampv.so"), probe.loaded)
    }

    @Test
    fun `names that resolve to the same file are loaded once`() {
        createFiles("libmpv.so.2")
        try {
            // 不同库名指向同一个文件: 按版本名分组认不出来, 靠 isSameFile
            Files.createSymbolicLink(runtimeDirectory.resolve("libmpv-alias.so.2").toPath(), runtimeDirectory.resolve("libmpv.so.2").toPath())
        } catch (_: Exception) {
            return // 创建符号链接需要权限 (Windows)
        }
        writeManifest(linux, "libmpv.so.2", "libmpv-alias.so.2", "libmediampv.so")
        createFiles("libmediampv.so")
        val probe = FakeProbe()

        val diagnosis = MpvRuntimeDiagnostics.diagnose(runtimeDirectory, probe, linux)

        assertTrue(diagnosis.isHealthy)
        assertEquals(listOf("libmpv.so.2", "libmediampv.so"), probe.loaded)
    }

    @Test
    fun `versioned library names are grouped by library`() {
        fun parse(name: String, os: String) = VersionedLibraryName.parse(name, os)?.let { it.library to it.versionComponents }

        assertEquals("libavutil" to 3, parse("libavutil.so.60.8.100", "linux"))
        assertEquals("libavutil" to 1, parse("libavutil.so.60", "linux"))
        assertEquals("libavutil" to 0, parse("libavutil.so", "linux"))
        assertEquals("libglib-2.0" to 1, parse("libglib-2.0.so.0", "linux"))
        assertEquals("libbz2" to 2, parse("libbz2.so.1.0", "linux"))
        assertEquals("libavutil" to 3, parse("libavutil.60.8.100.dylib", "macos"))
        assertEquals("libmpv" to 1, parse("libmpv.2.dylib", "macos"))
        assertEquals("libmpv" to 0, parse("libmpv.dylib", "macos"))
        assertNull(parse("libmpv-2.dll", "windows"))
        assertNull(parse("mpv-natives-linux-x64.txt", "linux"))
    }

    @Test
    fun `dangling symbolic link counts as missing`() {
        // 打包的库是普通文件. 这里覆盖用户 (或解压工具) 把某个名字换成了指向已删除文件的符号链接的情况
        val native = runtimeDirectory.resolve("native").apply { mkdirs() }
        try {
            Files.createSymbolicLink(native.resolve("libmpv.so.2").toPath(), native.resolve("libmpv.so.2.6.0").toPath())
        } catch (_: Exception) {
            return // 创建符号链接需要权限 (Windows)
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
    fun `error description names the failed file or its dependencies`() {
        val ownError = NativeLibraryLoadFailure("libass-9.dll", NativeLibraryLoadError(193, "%1 is not a valid Win32 application."))
        assertEquals("libass-9.dll is not a valid Win32 application.", ownError.describeError())

        val dependencyError = NativeLibraryLoadFailure(
            "libharfbuzz-0.dll",
            NativeLibraryLoadError(193, "%1 is not a valid Win32 application.", mayBeCausedByDependency = true),
        )
        assertEquals(
            "libharfbuzz-0.dll or a file it depends on is not a valid Win32 application.",
            dependencyError.describeError(),
        )

        val noInsert = NativeLibraryLoadFailure("libmpv-2.dll", NativeLibraryLoadError(126, "The specified module could not be found."))
        assertEquals("The specified module could not be found.", noInsert.describeError())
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
