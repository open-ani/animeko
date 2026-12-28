/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.torrent.api.files

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FileDownloadProgressTest {
    @Test
    fun `partial download is the ratio of downloaded bytes`() {
        assertEquals(0f, fileDownloadProgress(0, 1000))
        assertEquals(0.25f, fileDownloadProgress(250, 1000))
    }

    @Test
    fun `complete download is 1`() {
        assertEquals(1f, fileDownloadProgress(1000, 1000))
        assertEquals(1f, fileDownloadProgress(1001, 1000))
    }

    @Test
    fun `large file missing one byte is below 1`() {
        val length = 1L shl 30
        // 直接相除的结果舍入到 1f.
        assertEquals(1f, (length - 1).toFloat() / length)

        val progress = fileDownloadProgress(length - 1, length)
        assertTrue(progress < 1f, "progress=$progress")
        assertFalse(TorrentFileEntry.Stats(length - 1, progress).isDownloadFinished)
    }
}
