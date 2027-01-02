/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.utils.ktor

import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals

class BypassProxySelectorTest {
    private val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 7890))
    private val selector = BypassProxySelector(
        proxy,
        listOf("localhost", ".example.org", "*.home.arpa", "127.0.0.0/8", "::1", "10.4.0.0/15", "media:8096", "192.168.0.1"),
    )

    @Test
    fun `bypasses names addresses and CIDR ranges`() {
        for (host in listOf(
            "LOCALHOST", "localhost.", "example.org", "www.example.org", "video.home.arpa",
            "127.0.0.1", "127.255.255.255", "[::1]", "[0:0:0:0:0:0:0:1]", "10.5.2.3", "media:8096", "192.168.0.1",
        )) {
            assertEquals(listOf(Proxy.NO_PROXY), selector.select(URI("http://$host/video")), host)
        }
    }

    @Test
    fun `uses only the proxy outside exact domain port and network boundaries`() {
        for (host in listOf(
            "notlocalhost", "notexample.org", "example.org.evil", "home.arpa.test", "126.0.0.1",
            "128.0.0.1", "[::2]", "10.6.0.1", "media:8080", "192.168.0.10",
        )) {
            assertEquals(listOf(proxy), selector.select(URI("https://$host/video")), host)
        }
    }
}
