/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.torrent.anitorrent

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import me.him188.ani.app.torrent.anitorrent.test.TestAnitorrentTorrentDownloader
import me.him188.ani.app.torrent.api.HttpFileDownloader
import me.him188.ani.utils.io.inSystem
import me.him188.ani.utils.io.isDirectory
import me.him188.ani.utils.io.toKtPath
import me.him188.ani.utils.platform.annotations.TestOnly
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@OptIn(TestOnly::class)
class AnitorrentTorrentDownloaderTest {
    @TempDir
    lateinit var dir: File

    private fun TestScope.createDownloader(
        rootDataDirectory: File,
        httpFileDownloader: HttpFileDownloader = object : HttpFileDownloader {
            override suspend fun download(url: String): ByteArray = error("Not used")
            override fun close() {}
        },
    ) = TestAnitorrentTorrentDownloader(
        rootDataDirectory.toKtPath().inSystem,
        httpFileDownloader,
        backgroundScope.coroutineContext,
    )

    /**
     * 返回固定的 .torrent 内容, 记录下载次数.
     */
    private class CountingHttpFileDownloader : HttpFileDownloader {
        var downloads = 0
        override suspend fun download(url: String): ByteArray {
            downloads++
            return byteArrayOf(1, 2, 3)
        }

        override fun close() {}
    }

    @Test
    fun `startDownload creates the save directory`() = runTest {
        val downloader = createDownloader(dir.resolve("anitorrent"))
        val data = downloader.fetchTorrent("magnet:?xt=urn:btih:1")

        downloader.startDownload(data, backgroundScope.coroutineContext)

        assertTrue(downloader.getSaveDirForTorrent(data).isDirectory())
        assertEquals(1, downloader.openSessions.value.size)
    }

    @Test
    fun `startDownload fails when the save directory cannot be created`() = runTest {
        // 父路径是普通文件, 目录无法创建, 与网络盘没有挂载时一样.
        val offlineDrive = dir.resolve("offline-drive").apply { writeText("") }
        val downloader = createDownloader(offlineDrive.resolve("anitorrent"))
        val data = downloader.fetchTorrent("magnet:?xt=urn:btih:1")

        val e = assertFailsWith<IllegalStateException> {
            downloader.startDownload(data, backgroundScope.coroutineContext)
        }
        assertTrue(e.message!!.startsWith("Torrent save directory is not available"), e.message)
        assertTrue(downloader.openSessions.value.isEmpty())
    }

    @Test
    fun `HTTP torrent file fails at startDownload when the save directory cannot be created`() = runTest {
        // HTTP 种子文件 (例如 Mikan) 先写入 torrentFiles/ 缓存. 写入失败不能变成 IOException (会显示成网络错误),
        // 要走到 startDownload 的目录检查.
        val offlineDrive = dir.resolve("offline-drive").apply { writeText("") }
        val http = CountingHttpFileDownloader()
        val downloader = createDownloader(offlineDrive.resolve("anitorrent"), http)

        val data = downloader.fetchTorrent("https://example.com/a.torrent")
        assertEquals(1, http.downloads)

        val e = assertFailsWith<IllegalStateException> {
            downloader.startDownload(data, backgroundScope.coroutineContext)
        }
        assertTrue(e.message!!.startsWith("Torrent save directory is not available"), e.message)
        assertTrue(downloader.openSessions.value.isEmpty())
    }

    @Test
    fun `HTTP torrent file works once the save directory becomes available`() = runTest {
        // 创建 downloader 时网络盘没有挂载.
        val offlineDrive = dir.resolve("offline-drive").apply { writeText("") }
        val http = CountingHttpFileDownloader()
        val downloader = createDownloader(offlineDrive.resolve("anitorrent"), http)
        val uri = "https://example.com/a.torrent"
        assertFailsWith<IllegalStateException> {
            downloader.startDownload(downloader.fetchTorrent(uri), backgroundScope.coroutineContext)
        }

        // 同一次运行中网络盘恢复, 不重启.
        assertTrue(offlineDrive.delete())
        val data = downloader.fetchTorrent(uri)
        downloader.startDownload(data, backgroundScope.coroutineContext)

        assertTrue(downloader.getSaveDirForTorrent(data).isDirectory())
        assertEquals(1, downloader.openSessions.value.size)
        // 种子文件缓存也写入了, 下次不再下载.
        assertEquals(1, offlineDrive.resolve("anitorrent/torrentFiles").listFiles()?.size)
        assertEquals(2, http.downloads)
        assertTrue(data.data.contentEquals(downloader.fetchTorrent(uri).data))
        assertEquals(2, http.downloads)
    }
}
