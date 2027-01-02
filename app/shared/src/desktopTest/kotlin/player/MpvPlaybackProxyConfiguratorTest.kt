/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.player

import me.him188.ani.app.data.models.preference.ProxyAuthorization
import me.him188.ani.app.data.models.preference.ProxyConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MpvPlaybackProxyConfiguratorTest {
    private val config = ProxyConfig("http://127.0.0.1:7890")

    @Test
    fun `mpv only accepts a plain http proxy address`() {
        assertEquals("http://127.0.0.1:7890", config.toMpvHttpProxy())
        // 应用的 HTTP client 也把 https:// 写法当作普通的 HTTP 代理
        assertEquals("http://proxy.lan:8443", ProxyConfig("https://proxy.lan:8443/").toMpvHttpProxy())
        assertEquals("http://[::1]:7890", ProxyConfig("http://[::1]:7890").toMpvHttpProxy())
        assertNull(ProxyConfig("http://127.0.0.1:port").toMpvHttpProxy())
    }

    @Test
    fun `encodes credentials`() {
        assertEquals(
            "http://us%40er:p%3Ass%20%2F@127.0.0.1:7890",
            config.copy(authorization = ProxyAuthorization("us@er", "p:ss /")).toMpvHttpProxy(),
        )
    }

    @Test
    fun `uses the proxy for both http and https media`() {
        assertTrue(config.appliesTo("http://cdn.example.com/a.m3u8"))
        assertTrue(config.appliesTo("https://cdn.example.com/a.mp4"))
    }

    @Test
    fun `connects directly to local addresses`() {
        assertFalse(config.appliesTo("http://127.0.0.1:18080/playlist.m3u8"))
        assertFalse(config.appliesTo("http://localhost:18080/a.mp4"))
        assertFalse(config.appliesTo("http://[::1]:18080/a.mp4"))
        assertFalse(config.appliesTo("file:///videos/a.mkv"))
    }

    @Test
    fun `respects bypass rules`() {
        val config = config.copy(bypassHosts = listOf("*.example.com", "192.168.0.0/16"))
        assertFalse(config.appliesTo("https://cdn.example.com/a.mp4"))
        assertFalse(config.appliesTo("http://192.168.1.2:8096/a.mp4"))
        assertTrue(config.appliesTo("https://a.com/a.mp4"))
    }

    @Test
    fun `accepts media urls that url parsers reject`() {
        val config = config.copy(bypassHosts = listOf("my_nas"))
        assertTrue(config.appliesTo("https://cdn.example.com/100%.mp4"))
        assertTrue(config.appliesTo("https://cdn.example.com/a.mp4?name=%u7b2c01&t=5%"))
        assertTrue(config.appliesTo("https://v_1.example.com/第 1 集.mp4"))
        assertFalse(config.appliesTo("http://my_nas:8096/a.mp4"))
    }

    @Test
    fun `parses the host and port of media urls`() {
        assertEquals(HttpAuthority("a.com", 80), HttpAuthority.parse("http://a.com"))
        assertEquals(HttpAuthority("a.com", 443), HttpAuthority.parse("HTTPS://a.com?x=http://b.com:1/"))
        assertEquals(HttpAuthority("a.com", 8443), HttpAuthority.parse("https://user:p:w@a.com:8443/@b"))
        assertEquals(HttpAuthority("fd00::1", 80), HttpAuthority.parse("http://[fd00::1]/a"))
        assertEquals(HttpAuthority("fd00::1", 8096), HttpAuthority.parse("http://[fd00::1]:8096/a"))
        assertNull(HttpAuthority.parse("http://a.com:port/a"))
        assertNull(HttpAuthority.parse("file:///videos/a.mkv"))
    }
}
