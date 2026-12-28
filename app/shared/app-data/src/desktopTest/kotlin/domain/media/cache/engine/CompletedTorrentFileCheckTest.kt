/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.cache.engine

import me.him188.ani.utils.io.inSystem
import me.him188.ani.utils.io.toKtPath
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.security.MessageDigest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class CompletedTorrentFileCheckTest {
    @TempDir
    lateinit var dir: File

    private val pieceLength = 1000

    @Test
    fun `intact single file passes`() {
        val torrent = TestTorrent(single = "a.mkv" to 4500)
        assertEquals(CompletedTorrentFileCheck.Intact, torrent.check("a.mkv"))
    }

    @Test
    fun `piece missing from the bitfield whose data does not match is damaged`() {
        val torrent = TestTorrent(single = "a.mkv" to 4500, missing = setOf(2), corruptAt = listOf(2500L))
        assertIs<CompletedTorrentFileCheck.Damaged>(torrent.check("a.mkv"))
    }

    @Test
    fun `piece missing from an outdated bitfield whose data matches passes`() {
        // 恢复数据保存得比磁盘上的数据早.
        val torrent = TestTorrent(single = "a.mkv" to 4500, missing = setOf(2, 4))
        assertEquals(CompletedTorrentFileCheck.Intact, torrent.check("a.mkv"))
    }

    @Test
    fun `corrupted first piece is damaged`() {
        val torrent = TestTorrent(single = "a.mkv" to 4500, corruptAt = listOf(10L))
        assertIs<CompletedTorrentFileCheck.Damaged>(torrent.check("a.mkv"))
    }

    @Test
    fun `corrupted last piece is damaged`() {
        val torrent = TestTorrent(single = "a.mkv" to 4500, corruptAt = listOf(4400L))
        assertIs<CompletedTorrentFileCheck.Damaged>(torrent.check("a.mkv"))
    }

    @Test
    fun `content in the middle is not read`() {
        val torrent = TestTorrent(single = "a.mkv" to 4500, corruptAt = listOf(2500L))
        assertEquals(CompletedTorrentFileCheck.Intact, torrent.check("a.mkv"))
    }

    @Test
    fun `file with a wrong size is damaged`() {
        val torrent = TestTorrent(single = "a.mkv" to 4500)
        torrent.file("a.mkv").appendBytes(byteArrayOf(1))
        assertIs<CompletedTorrentFileCheck.Damaged>(torrent.check("a.mkv"))
    }

    @Test
    fun `missing file is damaged`() {
        val torrent = TestTorrent(single = "a.mkv" to 4500)
        torrent.file("a.mkv").delete()
        assertIs<CompletedTorrentFileCheck.Damaged>(torrent.check("a.mkv"))
    }

    @Test
    fun `pack file is checked by its own pieces only`() {
        // b.mkv 占 700 until 5300: piece 0 与 a.mkv 共用, piece 5 与 c.mkv 共用, 1..4 完全落在文件内.
        val pack = listOf("a.mkv" to 700, "b.mkv" to 4600, "c.mkv" to 700)
        val torrent = TestTorrent(pack = pack, write = setOf("b.mkv"))
        assertEquals(CompletedTorrentFileCheck.Intact, torrent.check("pack/b.mkv"))
    }

    @Test
    fun `missing shared piece cannot be verified without the neighbour file`() {
        val pack = listOf("a.mkv" to 700, "b.mkv" to 4600, "c.mkv" to 700)
        val torrent = TestTorrent(pack = pack, write = setOf("b.mkv"), missing = setOf(5))
        assertIs<CompletedTorrentFileCheck.Unverifiable>(torrent.check("pack/b.mkv"))
    }

    @Test
    fun `missing shared piece is read across the neighbour file`() {
        val pack = listOf("a.mkv" to 700, "b.mkv" to 4600, "c.mkv" to 700)
        assertEquals(
            CompletedTorrentFileCheck.Intact,
            TestTorrent(pack = pack, missing = setOf(5)).check("pack/b.mkv"),
        )
        // piece 5 占种子偏移 5000 until 6000, 其中 5000 until 5300 属于 b.mkv.
        assertIs<CompletedTorrentFileCheck.Damaged>(
            TestTorrent(pack = pack, missing = setOf(5), corruptAt = listOf(5100L)).check("pack/b.mkv"),
        )
    }

    @Test
    fun `padding files are read as zeros`() {
        val pack = listOf("a.mkv" to 700, ".pad/300" to 300, "b.mkv" to 4000)
        val torrent = TestTorrent(pack = pack, padding = setOf(".pad/300"), missing = setOf(0))
        assertEquals(CompletedTorrentFileCheck.Intact, torrent.check("pack/a.mkv"))
    }

    @Test
    fun `pack file is damaged when its first inner piece is corrupted`() {
        val pack = listOf("a.mkv" to 700, "b.mkv" to 4600, "c.mkv" to 700)
        // piece 1 从种子偏移 1000 开始, 即 b.mkv 内偏移 300.
        val torrent = TestTorrent(pack = pack, write = setOf("b.mkv"), corruptAt = listOf(1000L))
        assertIs<CompletedTorrentFileCheck.Damaged>(torrent.check("pack/b.mkv"))
    }

    @Test
    fun `resume data without info dictionary cannot be verified`() {
        val torrent = TestTorrent(single = "a.mkv" to 4500, includeInfo = false)
        assertIs<CompletedTorrentFileCheck.Unverifiable>(torrent.check("a.mkv"))
    }

    @Test
    fun `resume data without bitfield cannot be verified`() {
        val torrent = TestTorrent(single = "a.mkv" to 4500, includeBitfield = false)
        assertIs<CompletedTorrentFileCheck.Unverifiable>(torrent.check("a.mkv"))
    }

    @Test
    fun `file not in the torrent cannot be verified`() {
        val torrent = TestTorrent(single = "a.mkv" to 4500)
        assertIs<CompletedTorrentFileCheck.Unverifiable>(torrent.check("other.mkv"))
    }

    @Test
    fun `malformed resume data cannot be verified`() {
        val file = File(dir, "a.mkv").apply { writeBytes(ByteArray(10)) }
        val result = checkCompletedTorrentFile("d4:info".encodeToByteArray(), "a.mkv", dir.toKtPath().inSystem)
        assertIs<CompletedTorrentFileCheck.Unverifiable>(result)
    }

    /**
     * 在 [dir] 下按种子布局写出文件, 并生成 Anitorrent 格式的恢复数据. 合集的文件写在 `pack/` 目录下, 与 libtorrent 一致.
     *
     * @param write 合集中实际写到磁盘上的文件, 默认全部写出
     * @param missing 位图中记为缺失的 piece
     * @param corruptAt 生成哈希后再改写的字节, 以种子数据中的偏移计
     */
    private inner class TestTorrent(
        single: Pair<String, Int>? = null,
        pack: List<Pair<String, Int>>? = null,
        write: Set<String>? = null,
        missing: Set<Int> = emptySet(),
        corruptAt: List<Long> = emptyList(),
        includeInfo: Boolean = true,
        includeBitfield: Boolean = true,
        padding: Set<String> = emptySet(),
    ) {
        private val files = single?.let { listOf(it) } ?: checkNotNull(pack)
        private val isPack = pack != null
        val resumeData: ByteArray

        init {
            val data = Random(42).nextBytes(files.sumOf { it.second })
            var paddingOffset = 0
            for ((name, length) in files) {
                if (name in padding) data.fill(0, paddingOffset, paddingOffset + length)
                paddingOffset += length
            }
            val pieceCount = (data.size + pieceLength - 1) / pieceLength
            val hashes = (0 until pieceCount).fold(ByteArray(0)) { acc, i ->
                val end = minOf((i + 1) * pieceLength, data.size)
                acc + MessageDigest.getInstance("SHA-1").digest(data.copyOfRange(i * pieceLength, end))
            }
            corruptAt.forEach { data[it.toInt()] = (data[it.toInt()] + 1).toByte() }

            var offset = 0
            for ((name, length) in files) {
                if ((write == null || name in write) && name !in padding) {
                    file(if (isPack) "pack/$name" else name).apply {
                        parentFile.mkdirs()
                        writeBytes(data.copyOfRange(offset, offset + length))
                    }
                }
                offset += length
            }

            val info = buildMap<String, Any> {
                put("piece length", pieceLength.toLong())
                put("pieces", hashes)
                if (isPack) {
                    put("name", "pack")
                    put(
                        "files",
                        files.map { (name, length) ->
                            buildMap {
                                put("length", length.toLong())
                                put("path", name.split('/'))
                                if (name in padding) put("attr", "p")
                            }
                        },
                    )
                } else {
                    put("name", files.single().first)
                    put("length", files.single().second.toLong())
                }
            }
            val root = buildMap<String, Any> {
                put("file-format", "libtorrent resume file")
                if (includeInfo) put("info", info)
                if (includeBitfield) put("pieces", ByteArray(pieceCount) { if (it in missing) 0 else 3 })
            }
            resumeData = bencode(root)
        }

        fun file(pathInTorrent: String) = File(dir, pathInTorrent)

        fun check(pathInTorrent: String): CompletedTorrentFileCheck =
            checkCompletedTorrentFile(resumeData, pathInTorrent, dir.toKtPath().inSystem)
    }
}

internal fun bencode(value: Any): ByteArray = when (value) {
    is Long -> "i${value}e".encodeToByteArray()
    is Int -> "i${value}e".encodeToByteArray()
    is String -> bencode(value.encodeToByteArray())
    is ByteArray -> "${value.size}:".encodeToByteArray() + value
    is List<*> -> "l".encodeToByteArray() + value.fold(ByteArray(0)) { acc, v -> acc + bencode(v!!) } + "e".encodeToByteArray()
    is Map<*, *> -> "d".encodeToByteArray() +
            value.entries.sortedBy { it.key as String }.fold(ByteArray(0)) { acc, (k, v) -> acc + bencode(k!!) + bencode(v!!) } +
            "e".encodeToByteArray()

    else -> error("Cannot bencode $value")
}
