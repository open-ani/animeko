/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast

import kotlinx.io.IOException
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PositionedFileReaderTest {
    private fun withFile(bytes: ByteArray, block: (PositionedFileReader) -> Unit) {
        val file = Path(SystemTemporaryDirectory, "positioned-reader-${Random.nextInt(0, Int.MAX_VALUE)}.bin")
        SystemFileSystem.sink(file).buffered().use { it.write(bytes) }
        try {
            val reader = PositionedFileReader(file.toString())
            try {
                block(reader)
            } finally {
                reader.close()
            }
        } finally {
            SystemFileSystem.delete(file, mustExist = false)
        }
    }

    @Test
    fun `reads from any position without a shared cursor`() {
        val bytes = Random(1).nextBytes(100_000)
        withFile(bytes) { reader ->
            assertEquals(100_000L, reader.size)

            val tail = ByteArray(1000)
            assertEquals(1000, reader.read(99_000, tail, 0, 1000))
            assertContentEquals(bytes.copyOfRange(99_000, 100_000), tail)

            // 读过结尾之后再读开头, 不受上一次读取的影响
            val head = ByteArray(1000)
            assertEquals(1000, reader.read(0, head, 0, 1000))
            assertContentEquals(bytes.copyOfRange(0, 1000), head)
        }
    }

    @Test
    fun `reads into the given part of the buffer`() {
        val bytes = Random(2).nextBytes(10_000)
        withFile(bytes) { reader ->
            val buffer = ByteArray(300) { 7 }

            assertEquals(100, reader.read(5000, buffer, 100, 100))

            assertContentEquals(ByteArray(100) { 7 }, buffer.copyOfRange(0, 100))
            assertContentEquals(bytes.copyOfRange(5000, 5100), buffer.copyOfRange(100, 200))
            assertContentEquals(ByteArray(100) { 7 }, buffer.copyOfRange(200, 300))
        }
    }

    @Test
    fun `reads what is left near the end and reports the end`() {
        val bytes = Random(3).nextBytes(1000)
        withFile(bytes) { reader ->
            val buffer = ByteArray(500)

            assertEquals(100, reader.read(900, buffer, 0, 500))
            assertContentEquals(bytes.copyOfRange(900, 1000), buffer.copyOfRange(0, 100))
            assertEquals(-1, reader.read(1000, buffer, 0, 500))
            assertEquals(-1, reader.read(5000, buffer, 0, 500))
        }
    }

    @Test
    fun `reading a closed file fails`() {
        withFile(Random(4).nextBytes(1000)) { reader ->
            reader.close()

            assertFailsWith<IOException> { reader.read(0, ByteArray(10), 0, 10) }
            // 重复关闭是允许的
            reader.close()
        }
    }

    @Test
    fun `opening a missing file fails`() {
        val missing = Path(SystemTemporaryDirectory, "positioned-reader-missing-${Random.nextInt(0, Int.MAX_VALUE)}.bin")

        assertFailsWith<IOException> { PositionedFileReader(missing.toString()) }
    }
}
