/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.navigation

import me.him188.ani.app.platform.Context
import java.io.IOException
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.fail

class DesktopBrowserNavigatorTest {
    private val context = object : Context() {}
    private val url = "https://bgm.tv/oauth/authorize?redirect_uri=https%3A%2F%2Fexample.org%2Fcallback&state=a%2Bb"
    private val unsupported: (URI) -> Unit = { throw UnsupportedOperationException("BROWSE") }

    @Test
    fun `supported desktop opens once without launching xdg-open`() {
        val opened = mutableListOf<URI>()
        val navigator = DesktopBrowserNavigator(true, { opened.add(it) }) { fail("Unexpected fallback") }

        assertEquals(OpenBrowserResult.Success, navigator.openBrowser(context, url))
        assertEquals(listOf(URI.create(url)), opened)
    }

    @Test
    fun `Linux passes the complete authorization URL as one argument when browse is unsupported`() {
        val commands = mutableListOf<List<String>>()
        val navigator = DesktopBrowserNavigator(true, unsupported) {
            commands.add(it)
            0
        }

        assertEquals(OpenBrowserResult.Success, navigator.openBrowser(context, url))
        assertEquals(listOf(listOf("xdg-open", url)), commands)
    }

    @Test
    fun `a running launcher does not trigger clipboard fallback`() {
        val navigator = DesktopBrowserNavigator(true, unsupported) { null }
        assertEquals(OpenBrowserResult.Success, navigator.intentActionView(context, "http://example.org"))
    }

    @Test
    fun `missing or failed launcher preserves the original URL for copying`() {
        val missing = IOException("xdg-open not found")
        val unavailable = DesktopBrowserNavigator(true, unsupported) { throw missing }
        val failed = DesktopBrowserNavigator(true, unsupported) { 4 }

        val result = assertIs<OpenBrowserResult.Failure>(unavailable.openBrowser(context, url))
        assertSame(missing, result.throwable)
        assertEquals(url, result.dest)
        assertEquals(url, assertIs<OpenBrowserResult.Failure>(failed.openBrowser(context, url)).dest)
    }

    @Test
    fun `xdg-open is limited to Linux web links`() {
        val other = DesktopBrowserNavigator(false, unsupported) { fail("Not Linux") }
        assertIs<OpenBrowserResult.Failure>(other.openBrowser(context, url))

        val linux = DesktopBrowserNavigator(true, unsupported) { fail("Not a web link") }
        for (value in listOf("file:///tmp/file", "--help", "https:relative", "https://bad url")) {
            assertIs<OpenBrowserResult.Failure>(linux.openBrowser(context, value))
        }
    }
}
