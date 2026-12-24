/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 */

package me.him188.ani.app.ui.subject.episode

import kotlinx.coroutines.test.runTest
import me.him188.ani.app.videoplayer.subtitle.RememberedSubtitle
import me.him188.ani.app.videoplayer.subtitle.RememberedSubtitles
import me.him188.ani.utils.io.SystemPaths
import me.him188.ani.utils.io.createTempDirectory
import me.him188.ani.utils.io.deleteRecursively
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class FileExternalSubtitleMemoryTest {
    @Test
    fun `writes survive a new store and changing selection retains the original bytes`() = runTest {
        val directory = SystemPaths.createTempDirectory("external-subtitles-")
        try {
            val bytes = byteArrayOf(0, 1, -1)
            val state = RememberedSubtitles(listOf(RememberedSubtitle("字幕.ass", bytes, -700)), "字幕.ass")
            FileExternalSubtitleMemory(directory).save("episode/source/media", state)
            val reopened = FileExternalSubtitleMemory(directory)
            assertEquals("字幕.ass", reopened.load("episode/source/media")?.selectedName)
            reopened.save("episode/source/media", state.copy(selectedName = null))
            val saved = assertNotNull(FileExternalSubtitleMemory(directory).load("episode/source/media"))
            assertNull(saved.selectedName)
            assertEquals(-700L, saved.files.single().offsetMillis)
            assertContentEquals(bytes, saved.files.single().bytes)
            assertNull(reopened.load("episode/other/media"))
        } finally {
            directory.deleteRecursively()
        }
    }
}
