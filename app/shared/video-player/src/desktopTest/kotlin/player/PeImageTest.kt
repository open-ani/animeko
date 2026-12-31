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
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PeImageTest {
    private val directory: File = Files.createTempDirectory("pe-image").toFile()

    @AfterTest
    fun cleanup() {
        directory.deleteRecursively()
    }

    /**
     * 只有 DOS 头 (`MZ`, `e_lfanew`) 和 PE 签名加 COFF 头 Machine 字段的文件.
     */
    private fun peFile(
        machine: Int,
        name: String = "lib.dll",
        signature: ByteArray = byteArrayOf('P'.code.toByte(), 'E'.code.toByte(), 0, 0),
        peOffset: Int = 0x80,
    ): File {
        val bytes = ByteArray(maxOf(peOffset + 6, 0x40))
        bytes[0] = 'M'.code.toByte()
        bytes[1] = 'Z'.code.toByte()
        for (i in 0 until 4) bytes[0x3C + i] = (peOffset shr (8 * i)).toByte()
        if (peOffset + 6 <= bytes.size) {
            signature.copyInto(bytes, peOffset)
            bytes[peOffset + 4] = machine.toByte()
            bytes[peOffset + 5] = (machine shr 8).toByte()
        }
        return directory.resolve(name).apply { writeBytes(bytes) }
    }

    @Test
    fun `reads the machine of a PE image`() {
        assertEquals(PeImage.MACHINE_AMD64, PeImage.readMachine(peFile(PeImage.MACHINE_AMD64)))
        assertEquals(PeImage.MACHINE_ARM64, PeImage.readMachine(peFile(PeImage.MACHINE_ARM64)))
    }

    @Test
    fun `image is loadable only by a process of the same architecture`() {
        val x64 = peFile(PeImage.MACHINE_AMD64)

        assertTrue(PeImage.isLoadableByCurrentProcess(x64, osArch = "amd64"))
        // x64 的 DLL 放进 ARM64 的包里: 出错的是它自己
        assertFalse(PeImage.isLoadableByCurrentProcess(x64, osArch = "aarch64"))
        // 不认识的架构不比较
        assertTrue(PeImage.isLoadableByCurrentProcess(x64, osArch = "riscv64"))
    }

    @Test
    fun `files that are not PE images are not loadable`() {
        val text = directory.resolve("text.dll").apply { writeText("not a native library, but longer than a DOS header ..........") }
        assertNull(PeImage.readMachine(text))
        assertFalse(PeImage.isLoadableByCurrentProcess(text, osArch = "amd64"))

        val empty = directory.resolve("empty.dll").apply { writeBytes(ByteArray(0)) }
        assertNull(PeImage.readMachine(empty))

        val badSignature = peFile(PeImage.MACHINE_AMD64, "bad-signature.dll", signature = "NE\u0000\u0000".toByteArray())
        assertNull(PeImage.readMachine(badSignature))

        // e_lfanew 指到文件末尾之后: 文件被截断
        val truncated = peFile(PeImage.MACHINE_AMD64, "truncated.dll").apply {
            writeBytes(readBytes().copyOf(0x80))
        }
        assertNull(PeImage.readMachine(truncated))

        assertNull(PeImage.readMachine(directory.resolve("absent.dll")))
    }
}
