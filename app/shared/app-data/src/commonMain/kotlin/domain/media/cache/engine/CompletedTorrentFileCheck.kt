/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.cache.engine

import kotlinx.io.Buffer
import me.him188.ani.app.domain.cast.PositionedFileReader
import me.him188.ani.utils.io.DigestAlgorithm
import me.him188.ani.utils.io.SystemPath
import me.him188.ani.utils.io.absolutePath
import me.him188.ani.utils.io.exists
import me.him188.ani.utils.io.isDirectory
import me.him188.ani.utils.io.length
import me.him188.ani.utils.io.readAndDigest
import me.him188.ani.utils.io.resolve

/**
 * 对记为完成的 BT 文件的核对结果.
 */
internal sealed interface CompletedTorrentFileCheck {
    /**
     * 文件长度正确, 引擎记录覆盖文件的全部 piece, 首尾 piece 的内容与种子中的哈希一致.
     */
    data object Intact : CompletedTorrentFileCheck

    /**
     * 文件缺失、长度不符、引擎没有文件的全部 piece, 或首尾 piece 的内容与哈希不符.
     */
    data class Damaged(val reason: String) : CompletedTorrentFileCheck

    /**
     * 恢复数据缺失或无法解析, 无法核对.
     */
    data class Unverifiable(val reason: String) : CompletedTorrentFileCheck
}

/**
 * 用 libtorrent 的恢复数据 (fastresume) 核对记为完成的文件. 种子的文件保存在 [saveDirectory] 下, [pathInTorrent] 是文件在种子中的路径.
 *
 * Anitorrent 保存恢复数据时带有 info 字典, 其中有 piece 长度、文件布局和每个 piece 的 SHA-1;
 * 恢复数据的 `pieces` 是引擎已有 piece 的位图, 每个 piece 一个字节, 最低位表示已有.
 *
 * 核对依次检查文件长度、文件的每个 piece 是否已有, 以及完全落在文件内的第一个和最后一个 piece 的 SHA-1. 文件中间已有的 piece 不读取.
 * 恢复数据只在下载完成和有上传时保存, 可能晚于磁盘上的数据, 位图中缺失的 piece 读出来核对哈希: 一致则视为已有.
 * 与相邻文件共用的 piece 需要相邻文件在磁盘上且长度正确才能核对, 否则结果为 [CompletedTorrentFileCheck.Unverifiable].
 * 读取出错时同样无法核对. 只支持带 v1 piece 哈希的种子 (含 v1/v2 混合种子), 纯 v2 种子无法核对.
 */
internal fun checkCompletedTorrentFile(
    resumeData: ByteArray,
    pathInTorrent: String,
    saveDirectory: SystemPath,
): CompletedTorrentFileCheck {
    val layout = when (val parsed = parseTorrentResumeLayout(resumeData)) {
        is ResumeLayoutResult.Parsed -> parsed.layout
        is ResumeLayoutResult.Invalid -> return CompletedTorrentFileCheck.Unverifiable(parsed.reason)
    }
    val target = layout.files.firstOrNull { !it.isPadding && it.path == pathInTorrent.replace('\\', '/') }
        ?: return CompletedTorrentFileCheck.Unverifiable("File '$pathInTorrent' is not in the resume data")

    val file = saveDirectory.resolve(target.path)
    if (!file.exists() || file.isDirectory()) {
        return CompletedTorrentFileCheck.Damaged("File does not exist")
    }
    val actualSize = file.length()
    if (actualSize != target.length) {
        return CompletedTorrentFileCheck.Damaged("File size is $actualSize, expected ${target.length}")
    }
    if (target.length == 0L) return CompletedTorrentFileCheck.Intact

    val have = layout.havePieces
        ?: return CompletedTorrentFileCheck.Unverifiable("Resume data has no piece bitfield")
    val pieces = layout.piecesOf(target)
    if (have.size <= pieces.last) {
        return CompletedTorrentFileCheck.Unverifiable(
            "Piece bitfield has ${have.size} entries, file needs up to piece ${pieces.last}",
        )
    }

    val missing = pieces.filter { have[it].toInt() and 1 == 0 }
    val inside = listOfNotNull(layout.firstPieceInside(target), layout.lastPieceInside(target))
    return TorrentDataReader(layout, saveDirectory).use { reader ->
        for (piece in (missing + inside).distinct()) {
            when (reader.checkPiece(piece)) {
                PieceCheck.Match -> {}
                PieceCheck.Mismatch -> {
                    val reason = if (piece in missing) "is missing" else "does not match its hash"
                    return@use CompletedTorrentFileCheck.Damaged("Piece $piece $reason")
                }

                PieceCheck.Unreadable -> return@use CompletedTorrentFileCheck.Unverifiable("Cannot read piece $piece")
            }
        }
        CompletedTorrentFileCheck.Intact
    }
}

private enum class PieceCheck { Match, Mismatch, Unreadable }

/**
 * 按种子布局从 [saveDirectory] 下的文件读取 piece. 填充文件 (BEP 47) 不在磁盘上, 内容为零.
 */
private class TorrentDataReader(
    private val layout: TorrentResumeLayout,
    private val saveDirectory: SystemPath,
) : AutoCloseable {
    private val readers = mutableMapOf<String, PositionedFileReader?>()

    fun checkPiece(piece: Int): PieceCheck {
        val start = layout.pieceStart(piece)
        val end = layout.pieceEnd(piece)
        val bytes = ByteArray((end - start).toInt())
        for (span in layout.files) {
            val from = maxOf(start, span.offset)
            val until = minOf(end, span.offset + span.length)
            if (from >= until || span.isPadding) continue
            val reader = readerFor(span) ?: return PieceCheck.Unreadable
            var position = from
            while (position < until) {
                val n = try {
                    reader.read(position - span.offset, bytes, (position - start).toInt(), (until - position).toInt())
                } catch (_: Exception) {
                    return PieceCheck.Unreadable
                }
                if (n <= 0) return PieceCheck.Unreadable
                position += n
            }
        }
        val digest = Buffer().apply { write(bytes) }.readAndDigest(DigestAlgorithm.SHA1)
        return if (digest.contentEquals(layout.pieceHash(piece))) PieceCheck.Match else PieceCheck.Mismatch
    }

    /**
     * [span] 的文件不存在、长度不符或打不开时为 `null`.
     */
    private fun readerFor(span: TorrentFileSpan): PositionedFileReader? = readers.getOrPut(span.path) {
        val file = saveDirectory.resolve(span.path)
        try {
            if (!file.exists() || file.isDirectory() || file.length() != span.length) null
            else PositionedFileReader(file.absolutePath)
        } catch (_: Exception) {
            null
        }
    }

    override fun close() {
        readers.values.forEach { it?.close() }
    }
}

/**
 * 种子数据中的一个文件, 占种子数据的 `offset until offset + length`.
 */
internal data class TorrentFileSpan(
    val path: String,
    val offset: Long,
    val length: Long,
    /**
     * BEP 47 的填充文件, 内容为零, 不写到磁盘.
     */
    val isPadding: Boolean = false,
)

internal class TorrentResumeLayout(
    val pieceLength: Long,
    /**
     * 每个 piece 20 字节的 SHA-1, 依次连接.
     */
    val pieceHashes: ByteArray,
    /**
     * 引擎已有 piece 的位图, 每个 piece 一个字节. 恢复数据中没有时为 `null`.
     */
    val havePieces: ByteArray?,
    /**
     * 所有文件, 包括 BEP 47 的填充文件.
     */
    val files: List<TorrentFileSpan>,
) {
    val totalLength: Long = files.sumOf { it.length }
    val pieceCount: Int get() = pieceHashes.size / SHA1_LENGTH

    fun pieceStart(piece: Int): Long = piece * pieceLength
    fun pieceEnd(piece: Int): Long = minOf(pieceStart(piece) + pieceLength, totalLength)
    fun pieceHash(piece: Int): ByteArray = pieceHashes.copyOfRange(piece * SHA1_LENGTH, (piece + 1) * SHA1_LENGTH)

    /**
     * 与非空文件 [file] 有重叠的 piece.
     */
    fun piecesOf(file: TorrentFileSpan): IntRange =
        (file.offset / pieceLength).toInt()..((file.offset + file.length - 1) / pieceLength).toInt()

    /**
     * 完全落在 [file] 内的第一个 piece, 没有时为 `null`.
     */
    fun firstPieceInside(file: TorrentFileSpan): Int? {
        val piece = ((file.offset + pieceLength - 1) / pieceLength).toInt()
        return piece.takeIf { it < pieceCount && isInside(it, file) }
    }

    /**
     * 完全落在 [file] 内的最后一个 piece, 没有时为 `null`.
     */
    fun lastPieceInside(file: TorrentFileSpan): Int? {
        val fileEnd = file.offset + file.length
        val piece = if (fileEnd == totalLength) pieceCount - 1 else (fileEnd / pieceLength).toInt() - 1
        return piece.takeIf { it >= 0 && isInside(it, file) }
    }

    private fun isInside(piece: Int, file: TorrentFileSpan): Boolean =
        pieceStart(piece) >= file.offset && pieceEnd(piece) <= file.offset + file.length
}

internal sealed interface ResumeLayoutResult {
    class Parsed(val layout: TorrentResumeLayout) : ResumeLayoutResult
    class Invalid(val reason: String) : ResumeLayoutResult
}

internal fun parseTorrentResumeLayout(resumeData: ByteArray): ResumeLayoutResult {
    fun invalid(reason: String) = ResumeLayoutResult.Invalid(reason)

    val root = try {
        Bencode.decode(resumeData)
    } catch (e: IllegalArgumentException) {
        return invalid("Malformed resume data: ${e.message}")
    } as? Map<*, *> ?: return invalid("Resume data is not a dictionary")

    val info = root["info"] as? Map<*, *> ?: return invalid("Resume data has no info dictionary")
    val pieceLength = (info["piece length"] as? Long)?.takeIf { it > 0 }
        ?: return invalid("Info dictionary has no piece length")
    val pieceHashes = (info["pieces"] as? ByteArray)?.takeIf { it.isNotEmpty() && it.size % SHA1_LENGTH == 0 }
        ?: return invalid("Info dictionary has no v1 piece hashes")
    val name = (info.utf8String("name.utf-8") ?: info.utf8String("name"))
        ?: return invalid("Info dictionary has no name")

    val files = mutableListOf<TorrentFileSpan>()
    var offset = 0L
    val fileList = info["files"] as? List<*>
    if (fileList != null) {
        for (entry in fileList) {
            val dict = entry as? Map<*, *> ?: return invalid("Malformed file entry")
            val length = (dict["length"] as? Long)?.takeIf { it >= 0 } ?: return invalid("File entry has no length")
            val segments = (dict["path.utf-8"] ?: dict["path"]) as? List<*> ?: return invalid("File entry has no path")
            val path = buildString {
                append(name)
                for (segment in segments) {
                    append('/')
                    append((segment as? ByteArray)?.decodeToString() ?: return invalid("Malformed file path"))
                }
            }
            val isPadding = (dict["attr"] as? ByteArray)?.decodeToString()?.contains('p') == true
            files += TorrentFileSpan(path, offset, length, isPadding)
            offset += length
        }
    } else {
        val length = (info["length"] as? Long)?.takeIf { it >= 0 } ?: return invalid("Info dictionary has no length")
        files += TorrentFileSpan(name, 0, length)
        offset = length
    }

    val layout = TorrentResumeLayout(
        pieceLength = pieceLength,
        pieceHashes = pieceHashes,
        havePieces = root["pieces"] as? ByteArray,
        files = files,
    )
    val expectedPieces = (offset + pieceLength - 1) / pieceLength
    if (expectedPieces != layout.pieceCount.toLong()) {
        return invalid("Torrent has ${layout.pieceCount} piece hashes, its files need $expectedPieces")
    }
    return ResumeLayoutResult.Parsed(layout)
}

private fun Map<*, *>.utf8String(key: String): String? = (this[key] as? ByteArray)?.decodeToString()

private const val SHA1_LENGTH = 20

/**
 * 最小的 bencode 解码器. 整数解码为 [Long], 字节串为 [ByteArray], 列表为 [List], 字典为键是 [String] 的 [Map].
 */
internal object Bencode {
    /**
     * @throws IllegalArgumentException 数据格式错误
     */
    fun decode(data: ByteArray): Any {
        val reader = Reader(data)
        val value = reader.readValue(depth = 0)
        require(reader.position == data.size) { "Trailing data at ${reader.position}" }
        return value
    }

    private class Reader(private val data: ByteArray) {
        var position = 0

        private fun peek(): Char {
            require(position < data.size) { "Unexpected end of data" }
            return data[position].toInt().toChar()
        }

        fun readValue(depth: Int): Any {
            require(depth < MAX_DEPTH) { "Nesting too deep" }
            return when (val c = peek()) {
                'i' -> {
                    position++
                    readLong('e')
                }

                'l' -> {
                    position++
                    buildList {
                        while (peek() != 'e') add(readValue(depth + 1))
                        position++
                    }
                }

                'd' -> {
                    position++
                    buildMap {
                        while (peek() != 'e') {
                            val key = readBytes().decodeToString()
                            put(key, readValue(depth + 1))
                        }
                        position++
                    }
                }

                in '0'..'9' -> readBytes()
                else -> throw IllegalArgumentException("Unexpected '$c' at $position")
            }
        }

        private fun readBytes(): ByteArray {
            val length = readLong(':')
            require(length >= 0 && length <= data.size - position) { "Invalid string length $length at $position" }
            val start = position
            position += length.toInt()
            return data.copyOfRange(start, position)
        }

        private fun readLong(terminator: Char): Long {
            val start = position
            while (peek() != terminator) position++
            val text = data.copyOfRange(start, position).decodeToString()
            position++
            return text.toLongOrNull() ?: throw IllegalArgumentException("Invalid integer '$text' at $start")
        }
    }

    private const val MAX_DEPTH = 64
}
