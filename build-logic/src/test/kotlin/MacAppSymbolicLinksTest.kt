/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

import org.gradle.api.GradleException
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MacAppSymbolicLinksTest {
    private val tempDir: Path = Files.createTempDirectory("mac-app-symbolic-links-test")

    @AfterTest
    fun cleanup() {
        tempDir.toFile().deleteRecursively()
    }

    private fun file(path: String, text: String): Path =
        tempDir.resolve(path).also {
            it.parent.createDirectories()
            it.writeText(text)
        }

    private fun link(path: String, target: String): Path {
        val link = tempDir.resolve(path)
        link.parent.createDirectories()
        val created = runCatching { Files.createSymbolicLink(link, Path.of(target)) }.isSuccess
        // Windows 上创建符号链接需要权限.
        assumeTrue(created, "Cannot create symbolic links on this machine")
        return link
    }

    @Test
    fun `file links become copies of their targets`() {
        val target = file("legal/java.base/LICENSE", "license text")
        val other = file("legal/java.desktop/colorimaging.md", "notice")
        val link = link("legal/java.desktop/LICENSE", "../java.base/LICENSE")

        assertEquals(1, replaceSymbolicLinksWithCopies(tempDir))

        assertFalse(Files.isSymbolicLink(link))
        assertTrue(Files.isRegularFile(link))
        assertEquals("license text", link.readText())
        assertEquals("license text", target.readText())
        assertEquals("notice", other.readText())
    }

    @Test
    fun `chained links resolve to the final file`() {
        file("a/real", "content")
        val middle = link("a/middle", "real")
        val outer = link("b/outer", "../a/middle")

        assertEquals(2, replaceSymbolicLinksWithCopies(tempDir))

        for (path in listOf(middle, outer)) {
            assertFalse(Files.isSymbolicLink(path))
            assertEquals("content", path.readText())
        }
    }

    @Test
    fun `a tree without links is left alone`() {
        val regular = file("a/b", "content")

        assertEquals(0, replaceSymbolicLinksWithCopies(tempDir))

        assertEquals("content", regular.readText())
    }

    @Test
    fun `a link to a directory is rejected`() {
        file("Versions/A/lib", "content")
        val link = link("Versions/Current", "A")

        assertFailsWith<GradleException> { replaceSymbolicLinksWithCopies(tempDir) }

        assertTrue(Files.isSymbolicLink(link))
    }
}
