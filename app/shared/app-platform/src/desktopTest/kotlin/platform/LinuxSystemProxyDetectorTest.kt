/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.platform

import io.ktor.http.Url
import me.him188.ani.utils.platform.Platform
import me.him188.ani.utils.platform.currentPlatformDesktop
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class LinuxSystemProxyDetectorTest {
    @Test
    fun `desktop factory selects the Linux detector`() {
        if (currentPlatformDesktop() is Platform.Linux) {
            assertIs<LinuxSystemProxyDetector>(createSystemProxyDetector())
        }
    }

    @Test
    fun `environment takes precedence over desktop and prefers HTTPS traffic`() {
        val detector = LinuxSystemProxyDetector(
            mapOf(
                "XDG_CURRENT_DESKTOP" to "GNOME",
                "https_proxy" to " 127.0.0.1:7897 ",
                "HTTPS_PROXY" to "http://other:8080",
                "http_proxy" to "http://other:8081",
                "ALL_PROXY" to "socks5://other:1080",
            ),
        ) { error("The environment already supplies a proxy") }
        assertEquals(Url("http://127.0.0.1:7897"), detector.detect()?.url)
    }

    @Test
    fun `invalid addresses fall back to ALL_PROXY with IPv6 and SOCKS`() {
        val detector = LinuxSystemProxyDetector(
            mapOf(
                "HTTPS_PROXY" to "",
                "HTTP_PROXY" to "http://proxy:99999",
                "ALL_PROXY" to "socks5h://[::1]:1081",
            ),
        )
        assertEquals(Url("socks5://[::1]:1081"), detector.detect()?.url)
    }

    @Test
    fun `proxy address excludes credentials`() {
        val detector = LinuxSystemProxyDetector(mapOf("HTTP_PROXY" to "http://user:p%40ss@proxy.example:8080/"))
        assertEquals(Url("http://proxy.example:8080"), detector.detect()?.url)
    }

    @Test
    fun `wildcard bypass disables the proxy`() {
        val detector = LinuxSystemProxyDetector(mapOf("no_proxy" to "*", "https_proxy" to "http://proxy:8080"))
        assertNull(detector.detect())
    }

    @Test
    fun `empty or malformed settings do not produce a proxy`() {
        val invalid = listOf(
            "", " ", "invalid", "://", "http://", "http://:123", "host:0", "http://a:", "ftp://a:21", "http://a/proxy.pac",
        )
        for (value in invalid) {
            assertNull(LinuxSystemProxyDetector(mapOf("all_proxy" to value)).detect(), value)
        }
    }

    @Test
    fun `KDE reads only manual settings and detects changes`(@TempDir config: File) {
        val detector = LinuxSystemProxyDetector(
            mapOf("XDG_CURRENT_DESKTOP" to "KDE", "XDG_CONFIG_HOME" to config.path),
        ) { error("KDE must not use GNOME settings") }
        val file = config.resolve("kioslaverc")
        assertNull(detector.detect())
        for (type in listOf(1, 0, 2, 3, 4)) {
            file.writeText(
                """
                [Proxy Settings]
                ProxyType=$type
                httpProxy=http://127.0.0.1:7890
                httpsProxy=http://127.0.0.1 7897
                [Other]
                httpsProxy=http://unrelated:80
                """.trimIndent(),
            )
            val expected = if (type == 1) Url("http://127.0.0.1:7897") else null
            assertEquals(expected, detector.detect()?.url, "ProxyType=$type")
        }
    }

    @Test
    fun `Plasma reads SOCKS from the user config directory`(@TempDir home: File) {
        home.resolve(".config").mkdir()
        home.resolve(".config/kioslaverc").writeText("[Proxy Settings]\nProxyType=1\nsocksProxy=localhost 1080")
        val detector = LinuxSystemProxyDetector(mapOf("HOME" to home.path, "DESKTOP_SESSION" to "plasma"))
        assertEquals(Url("socks5://localhost:1080"), detector.detect()?.url)
    }

    @Test
    fun `GNOME distinguishes shared HTTP proxy separate HTTPS proxy and SOCKS fallback`() {
        val env = mapOf("XDG_CURRENT_DESKTOP" to "ubuntu:GNOME")
        fun detect(shared: Boolean, httpPort: Int, httpsPort: Int) = LinuxSystemProxyDetector(env) {
            """
            org.gnome.system.proxy mode 'manual'
            org.gnome.system.proxy use-same-proxy $shared
            org.gnome.system.proxy.http enabled false
            org.gnome.system.proxy.http host 'localhost'
            org.gnome.system.proxy.http port $httpPort
            org.gnome.system.proxy.https host 'proxy.example'
            org.gnome.system.proxy.https port $httpsPort
            org.gnome.system.proxy.socks host '::1'
            org.gnome.system.proxy.socks port 1080
            """.trimIndent()
        }.detect()?.url

        assertEquals(Url("http://localhost:8080"), detect(true, 8080, 8888))
        assertEquals(Url("http://proxy.example:8888"), detect(false, 8080, 8888))
        assertEquals(Url("socks5://[::1]:1080"), detect(false, 0, 0))
    }

    @Test
    fun `GNOME ignores stale manual settings and missing gsettings`() {
        val env = mapOf("XDG_CURRENT_DESKTOP" to "GNOME")
        for (mode in listOf("none", "auto")) {
            val detector = LinuxSystemProxyDetector(env) {
                """
                org.gnome.system.proxy mode '$mode'
                org.gnome.system.proxy.http host 'localhost'
                org.gnome.system.proxy.http port 7897
                """.trimIndent()
            }
            assertNull(detector.detect())
        }
        assertNull(LinuxSystemProxyDetector(env) { throw IOException("gsettings unavailable") }.detect())
        assertNull(LinuxSystemProxyDetector(env) { null }.detect())
    }
}
