/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.torrent.anitorrent.session

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path
import me.him188.ani.app.torrent.anitorrent.test.TestTorrentDescriptor
import me.him188.ani.app.torrent.anitorrent.test.TestTorrentFileInfo
import me.him188.ani.app.torrent.anitorrent.test.TestTorrentHandle
import me.him188.ani.app.torrent.api.files.TorrentFileEntry
import me.him188.ani.utils.io.inSystem
import me.him188.ani.utils.platform.annotations.TestOnly
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 文件的完成状态: 只有与文件有关的 piece 全部完成时才算下载完成.
 */
@OptIn(TestOnly::class)
class AnitorrentFileCompletionTest {
    @TempDir
    lateinit var dir: File

    @Test
    fun `file sharing its edge pieces is unfinished until every piece is finished`() = runTest {
        // 6 个 1000 字节的 piece. b.mkv 占 700..5299, 与 a.mkv 共用 piece 0, 与 c.mkv 共用 piece 5.
        val file = createSession(
            pieceLength = 1000,
            files = listOf("a.mkv" to 700L, "b.mkv" to 4600L, "c.mkv" to 700L),
        ) { session ->
            listOf(0, 1, 2, 3, 5).forEach { session.onPieceFinished(it) }
        }.file("b.mkv")

        // 已完成的 5 个 piece 共 5000 字节, 超过文件的 4600 字节, 但其中只有 3600 字节属于这个文件.
        val stats = file.fileStats.first()
        assertEquals(3600, stats.downloadedBytes)
        assertFalse(stats.isDownloadFinished)
    }

    @Test
    fun `file sharing its edge pieces is finished once every piece is finished`() = runTest {
        val file = createSession(
            pieceLength = 1000,
            files = listOf("a.mkv" to 700L, "b.mkv" to 4600L, "c.mkv" to 700L),
        ) { session ->
            (0..5).forEach { session.onPieceFinished(it) }
        }.file("b.mkv")

        val stats = file.fileStats.first()
        assertEquals(4600, stats.downloadedBytes)
        assertTrue(stats.isDownloadFinished)
    }

    @Test
    fun `neighbor files only count their own part of a shared piece`() = runTest {
        val session = createSession(
            pieceLength = 1000,
            files = listOf("a.mkv" to 700L, "b.mkv" to 4600L, "c.mkv" to 700L),
        ) { session ->
            session.onPieceFinished(0)
        }

        // piece 0 完成后 a.mkv 的全部数据都已下载, b.mkv 只有开头 300 字节.
        assertTrue(session.file("a.mkv").fileStats.first().isDownloadFinished)
        assertEquals(300, session.file("b.mkv").fileStats.first().downloadedBytes)
        assertEquals(0, session.file("c.mkv").fileStats.first().downloadedBytes)
    }

    @Test
    fun `large file missing a single byte is unfinished`() = runTest {
        // b.mkv 从 piece 0 的最后一个字节开始. 只缺 piece 0 时, 文件只差 1 个字节,
        // 这个差距小于 Float 在 1 附近的精度.
        val pieceLength = 4L * 1024 * 1024
        val fileLength = 1024L * 1024 * 1024
        val file = createSession(
            pieceLength = pieceLength,
            files = listOf("a.bin" to pieceLength - 1, "b.mkv" to fileLength),
        ) { session ->
            (1..256).forEach { session.onPieceFinished(it) }
        }.file("b.mkv")

        val stats = file.fileStats.first()
        assertEquals(fileLength - 1, stats.downloadedBytes)
        assertFalse(stats.isDownloadFinished)
    }

    @Test
    fun `file reported complete by the engine is finished`() = runTest {
        val file = createSession(
            pieceLength = 1000,
            files = listOf("a.mkv" to 700L, "b.mkv" to 4600L, "c.mkv" to 700L),
        ) { session ->
            session.onFileCompleted(1)
        }.file("b.mkv")

        val stats = file.fileStats.first()
        assertEquals(4600, stats.downloadedBytes)
        assertTrue(stats.isDownloadFinished)
    }

    private suspend fun AnitorrentDownloadSession.file(name: String): TorrentFileEntry =
        getFiles().single { it.fileName == name }

    private fun TestScope.createSession(
        pieceLength: Long,
        files: List<Pair<String, Long>>,
        events: (AnitorrentDownloadSession) -> Unit,
    ): AnitorrentDownloadSession {
        val totalSize = files.sumOf { it.second }
        val handle = object : TestTorrentHandle({ _, _ -> }) {
            init {
                descriptor = TestTorrentDescriptor(
                    name = "test",
                    numPieces = ((totalSize + pieceLength - 1) / pieceLength).toInt(),
                    lastPieceSize = (totalSize % pieceLength).takeIf { it != 0L } ?: pieceLength,
                    pieceLength = pieceLength,
                    files = files.mapTo(mutableListOf()) { (name, size) -> TestTorrentFileInfo(name, name, size) },
                )
            }
        }
        return AnitorrentDownloadSession(
            handle = handle,
            saveDirectory = Path(dir.absolutePath).inSystem,
            fastResumeFile = Path(dir.absolutePath, "fastresume").inSystem,
            onClose = {},
            onPostClose = {},
            onDelete = {},
            parentCoroutineContext = backgroundScope.coroutineContext,
            dispatcher = StandardTestDispatcher(testScheduler),
        ).also { session ->
            session.onTorrentChecked()
            events(session)
        }
    }
}
