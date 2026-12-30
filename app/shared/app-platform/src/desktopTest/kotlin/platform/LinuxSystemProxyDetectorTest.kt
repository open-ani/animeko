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
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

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
        assertEquals(Duration.INFINITE, detector.refreshInterval)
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
    fun `proxy credentials stay out of addresses and logs`() {
        val detector = LinuxSystemProxyDetector(
            mapOf(
                "HTTP_PROXY" to "http://u%2Bser:p%40ss%3Aword+1@proxy.example:8080/",
                "NO_PROXY" to "localhost, 127.0.0.1, .internal, ::1",
            ),
        )
        val proxy = requireNotNull(detector.detect())
        assertEquals(Url("http://proxy.example:8080"), proxy.url)
        assertEquals("u+ser", proxy.username)
        assertEquals("p@ss:word+1", proxy.password)
        assertEquals(listOf("localhost", "127.0.0.1", ".internal", "::1"), proxy.bypassHosts)
        assertFalse("p@ss" in proxy.toString())
        assertFalse("u+ser" in proxy.toString())
    }

    @Test
    fun `skips TLS endpoints and keeps HTTP proxies for HTTPS traffic`() {
        val unsupported = mapOf("HTTPS_PROXY" to "https://proxy.example:8443")
        assertNull(LinuxSystemProxyDetector(unsupported).detect())
        val fallback = unsupported + ("HTTP_PROXY" to "http://other:8080")
        assertEquals(Url("http://other:8080"), LinuxSystemProxyDetector(fallback).detect()?.url)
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
        assertEquals(30.seconds, detector.refreshInterval)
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
    fun `KDE combines desktop and environment exceptions`(@TempDir config: File) {
        val detector = LinuxSystemProxyDetector(
            mapOf("XDG_CURRENT_DESKTOP" to "KDE", "XDG_CONFIG_HOME" to config.path, "no_proxy" to "localhost"),
        )
        config.resolve("kioslaverc").writeText(
            "[Proxy Settings]\nProxyType=1\nhttpProxy=http://proxy 8080\nNoProxyFor=.internal, 10.0.0.0/8",
        )
        assertEquals(listOf("localhost", ".internal", "10.0.0.0/8"), detector.detect()?.bypassHosts)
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
    fun `GNOME carries authentication only for the matching HTTP endpoint`() {
        val settings = """
            org.gnome.system.proxy mode 'manual'
            org.gnome.system.proxy ignore-hosts ['localhost', '127.0.0.0/8', '::1']
            org.gnome.system.proxy.http host 'proxy.example'
            org.gnome.system.proxy.http port 3128
            org.gnome.system.proxy.http use-authentication true
            org.gnome.system.proxy.http authentication-user 'local user'
            org.gnome.system.proxy.http authentication-password "p'word"
        """.trimIndent()
        val env = mapOf("XDG_CURRENT_DESKTOP" to "GNOME")
        val proxy = requireNotNull(LinuxSystemProxyDetector(env) { settings }.detect())
        assertEquals("local user", proxy.username)
        assertEquals("p'word", proxy.password)
        assertEquals(listOf("localhost", "127.0.0.0/8", "::1"), proxy.bypassHosts)
        val distinct = LinuxSystemProxyDetector(env) {
            settings + "\norg.gnome.system.proxy.https host 'other'\norg.gnome.system.proxy.https port 3128"
        }.detect()
        assertEquals("other", distinct?.url?.host)
        assertNull(distinct?.username)
        assertNull(distinct?.password)
    }

    @Test
    fun `GNOME distinguishes disabled proxy from gsettings failures`() {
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
        assertFailsWith<IOException> { LinuxSystemProxyDetector(env) { throw IOException("unavailable") }.detect() }
        assertFailsWith<IOException> { LinuxSystemProxyDetector(env) { null }.detect() }
        assertFailsWith<IOException> { LinuxSystemProxyDetector(env) { "" }.detect() }
    }

    @Test
    fun `CEF receives address domain and loopback exclusions`() {
        assertEquals(
            "localhost;*.localhost;127.0.0.0/8;[::1];example.org;*.example.org",
            cefProxyBypassList(listOf("localhost", "127.0.0.0/8", "::1", ".example.org")),
        )
    }
}
