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

/**
 * 用真实的系统加载器验证 [SystemNativeLibraryProbe]. Windows 上走 `LoadLibraryExW` 和 `GetLastError`, 其他系统走 `dlopen`.
 */
class SystemNativeLibraryProbeTest {
    private val platform = MpvRuntimePlatform.current()
    private val directory: File = Files.createTempDirectory("native-library-probe").toFile()

    @AfterTest
    fun cleanup() {
        directory.deleteRecursively()
    }

    @Test
    fun `loads a native library of the running JVM`() {
        val javaHome = File(System.getProperty("java.home"))
        val library = when (platform.os) {
            "windows" -> javaHome.resolve("bin/java.dll")
            "macos" -> javaHome.resolve("lib/libjava.dylib")
            else -> javaHome.resolve("lib/libjava.so")
        }
        assertTrue(library.isFile, "$library does not exist")

        assertNull(SystemNativeLibraryProbe.load(library))
    }

    @Test
    fun `reports the system error for a file that is not a library`() {
        val file = directory.resolve(if (platform.os == "windows") "broken.dll" else "libbroken.so")
        file.writeText("not a native library")

        val error = assertNotNull(SystemNativeLibraryProbe.load(file))

        assertTrue(error.message.isNotBlank())
        if (platform.os == "windows") {
            assertEquals(193, error.code, error.message) // ERROR_BAD_EXE_FORMAT
            // 文件自己没有 PE 头, 说明里的 %1 指它自己, 不说"或它依赖的文件"
            assertFalse(error.mayBeCausedByDependency, error.message)
            val description = NativeLibraryLoadFailure(file.name, error).describeError()
            assertTrue("%1" !in description, description)
            assertTrue(file.name in description, description)
        } else {
            assertNull(error.code)
            assertTrue(error.message.contains(file.name), error.message)
        }
    }

    @Test
    fun `native libraries of the running JVM are recognized as PE images only on Windows`() {
        val javaHome = File(System.getProperty("java.home"))
        val library = when (platform.os) {
            "windows" -> javaHome.resolve("bin/java.dll")
            "macos" -> javaHome.resolve("lib/libjava.dylib")
            else -> javaHome.resolve("lib/libjava.so")
        }

        assertEquals(platform.os == "windows", PeImage.isLoadableByCurrentProcess(library))
    }

    @Test
    fun `reports the system error for a file that does not exist`() {
        val file = directory.resolve(if (platform.os == "windows") "absent.dll" else "libabsent.so")

        val error = assertNotNull(SystemNativeLibraryProbe.load(file))

        if (platform.os == "windows") {
            assertEquals(126, error.code, error.message) // ERROR_MOD_NOT_FOUND
        } else {
            assertTrue(error.message.contains(file.name), error.message)
        }
    }
}
