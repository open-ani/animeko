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
import kotlin.test.assertNull

class MpvPlaybackProxyConfiguratorTest {
    private val config = ProxyConfig("http://127.0.0.1:7890")

    @Test
    fun `uses the http proxy for both http and https media`() {
        assertEquals("http://127.0.0.1:7890", config.toMpvHttpProxy("http://cdn.example.com/a.m3u8"))
        assertEquals("http://127.0.0.1:7890", config.toMpvHttpProxy("https://cdn.example.com/a.mp4"))
    }

    @Test
    fun `mpv only accepts a plain http proxy address`() {
        // 应用的 HTTP client 也把 https:// 写法当作普通的 HTTP 代理
        assertEquals("http://proxy.lan:8443", ProxyConfig("https://proxy.lan:8443/").toMpvHttpProxy("https://a.com/a.mp4"))
        assertEquals("http://[::1]:7890", ProxyConfig("http://[::1]:7890").toMpvHttpProxy("https://a.com/a.mp4"))
    }

    @Test
    fun `encodes credentials`() {
        assertEquals(
            "http://us%40er:p%3Ass%20%2F@127.0.0.1:7890",
            config.copy(authorization = ProxyAuthorization("us@er", "p:ss /")).toMpvHttpProxy("https://a.com/a.mp4"),
        )
    }

    @Test
    fun `connects directly to local addresses`() {
        assertNull(config.toMpvHttpProxy("http://127.0.0.1:18080/playlist.m3u8"))
        assertNull(config.toMpvHttpProxy("http://localhost:18080/a.mp4"))
        assertNull(config.toMpvHttpProxy("http://[::1]:18080/a.mp4"))
        assertNull(config.toMpvHttpProxy("file:///videos/a.mkv"))
    }

    @Test
    fun `respects bypass rules`() {
        val config = config.copy(bypassHosts = listOf("*.example.com", "192.168.0.0/16"))
        assertNull(config.toMpvHttpProxy("https://cdn.example.com/a.mp4"))
        assertNull(config.toMpvHttpProxy("http://192.168.1.2:8096/a.mp4"))
        assertEquals("http://127.0.0.1:7890", config.toMpvHttpProxy("https://a.com/a.mp4"))
    }

    @Test
    fun `plays directly when the proxy is not usable by mpv`() {
        assertNull(ProxyConfig("socks5://127.0.0.1:1080").toMpvHttpProxy("https://a.com/a.mp4"))
        assertNull(ProxyConfig("http://127.0.0.1:port").toMpvHttpProxy("https://a.com/a.mp4"))
    }
}
