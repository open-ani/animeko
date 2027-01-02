/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.desktop

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import me.him188.ani.app.data.models.preference.MediaCacheSettings
import me.him188.ani.app.data.repository.user.Settings
import me.him188.ani.utils.io.absolutePath
import me.him188.ani.utils.io.inSystem
import me.him188.ani.utils.io.resolve
import me.him188.ani.utils.io.toKtPath
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.io.path.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlinx.io.files.Path as KtPath

class DesktopMediaSaveDirTest {
    @Test
    fun `first startup persists the default directory and preserves other settings`() = runBlocking {
        val settings = TestSettings(MediaCacheSettings(enabled = true, maxCountPerSubject = 5))
        val defaultDir = File("default-cache").absolutePath

        assertEquals(defaultDir, resolveDesktopMediaSaveDir(settings, defaultDir))
        assertEquals(MediaCacheSettings(enabled = true, maxCountPerSubject = 5, saveDir = defaultDir), settings.flow.value)
        assertEquals(1, settings.writes)
        assertEquals(defaultDir, resolveDesktopMediaSaveDir(settings, defaultDir))
        assertEquals(1, settings.writes)
    }

    @Test
    fun `unavailable directory survives repeated startups without rewriting settings`() = runBlocking {
        val root = createTempDirectory("ani-cache-dir-test").toFile()
        try {
            val configuredDir = root.resolve("unmounted-share/cache")
            val settings = TestSettings(MediaCacheSettings(saveDir = configuredDir.path))
            repeat(2) {
                assertEquals(configuredDir.absolutePath, resolveDesktopMediaSaveDir(settings, root.resolve("default").path))
                assertEquals(configuredDir.path, settings.flow.value.saveDir)
            }
            assertEquals(0, settings.writes)
            assertFalse(configuredDir.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `existing directory remains selected`() = runBlocking {
        val root = createTempDirectory("ani-cache-dir-test").toFile()
        try {
            val settings = TestSettings(MediaCacheSettings(saveDir = root.path))
            assertEquals(root.absolutePath, resolveDesktopMediaSaveDir(settings, root.resolve("default").path))
            assertEquals(0, settings.writes)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `blank directory is treated as not configured`() = runBlocking {
        val settings = TestSettings(MediaCacheSettings(saveDir = " "))
        val defaultDir = File("default-cache").absolutePath

        // 不能退回到工作目录.
        assertEquals(defaultDir, resolveDesktopMediaSaveDir(settings, defaultDir))
        assertEquals(defaultDir, settings.flow.value.saveDir)
    }

    @Test
    fun `torrent engine paths round trip through the runtime directory`() = runBlocking {
        // 只转换字符串, 不访问文件系统: 这些盘符和共享都不存在.
        // 不是 Windows 时, Windows 形式的路径按相对路径处理, 往返仍须成立.
        val configuredDirs = listOf(
            "Z:/anitorrent",
            "Z:/anitorrent/",
            "Z:\\anitorrent",
            "Z:\\",
            "//nas/share/anitorrent",
            "\\\\nas\\share\\anitorrent",
            "/mnt/share//anitorrent/",
            "/",
            "relative/cache",
        )
        for (configuredDir in configuredDirs) {
            val settings = TestSettings(MediaCacheSettings(saveDir = configuredDir))
            val baseDir = resolveDesktopMediaSaveDir(settings, "default-cache")

            // 与 getDesktopModules, DefaultTorrentManager, AnitorrentTorrentDownloader.getSaveDirForTorrent 相同.
            val torrentDir = Path(baseDir).toKtPath().inSystem
                .resolve("anitorrent").resolve("pieces").resolve("123")
                .absolutePath
            // TorrentMediaCacheEngine.createCache 记录相对路径, 恢复时再拼回去.
            val relativeDir = torrentDir.substringAfter(baseDir)
            assertNotEquals(torrentDir, relativeDir, "base $baseDir is not a prefix of $torrentDir")
            assertEquals(torrentDir, KtPath(baseDir, relativeDir).inSystem.absolutePath, configuredDir)

            assertEquals(configuredDir, settings.flow.value.saveDir)
            assertEquals(0, settings.writes)
        }
    }

    @Test
    fun `Windows paths use backslashes without accessing the drive`() = runBlocking {
        assumeTrue(File.separatorChar == '\\', "Windows only")
        val expected = mapOf(
            "Z:/anitorrent" to "Z:\\anitorrent",
            "Z:/anitorrent/" to "Z:\\anitorrent",
            "Z:\\anitorrent\\" to "Z:\\anitorrent",
            "Z:\\" to "Z:\\",
            "//nas/share/anitorrent" to "\\\\nas\\share\\anitorrent",
            "\\\\nas\\share\\anitorrent\\" to "\\\\nas\\share\\anitorrent",
        )
        for ((configuredDir, runtimeDir) in expected) {
            assertEquals(runtimeDir, resolveDesktopMediaSaveDir(TestSettings(MediaCacheSettings(saveDir = configuredDir)), "default"))
        }
    }

    @Test
    fun `POSIX paths are normalized`() = runBlocking {
        assumeTrue(File.separatorChar == '/', "POSIX only")
        val expected = mapOf(
            "/mnt/share/anitorrent/" to "/mnt/share/anitorrent",
            "/mnt//share/anitorrent" to "/mnt/share/anitorrent",
            "/" to "/",
        )
        for ((configuredDir, runtimeDir) in expected) {
            assertEquals(runtimeDir, resolveDesktopMediaSaveDir(TestSettings(MediaCacheSettings(saveDir = configuredDir)), "default"))
        }
    }

    private class TestSettings(initial: MediaCacheSettings) : Settings<MediaCacheSettings> {
        override val flow = MutableStateFlow(initial)
        var writes = 0
            private set

        override suspend fun set(value: MediaCacheSettings) {
            writes++
            flow.value = value
        }
    }
}
