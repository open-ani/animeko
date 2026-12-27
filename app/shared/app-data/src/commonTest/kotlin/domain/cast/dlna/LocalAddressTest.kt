/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.dlna

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LocalAddressTest {
    private val wifi = Ipv4Network("192.168.1.2", 24)
    private val vmBridge = Ipv4Network("192.168.64.1", 24)

    /** 代理或 VPN 的虚拟网卡的地址. 它是点对点链路, 不在局域网网卡之列. */
    private val tunnel = "198.18.0.1"

    @Test
    fun `the address the device answered at is preferred`() {
        // 设备在别的网段, 默认路由又被代理接管: 只有应答到达的地址说得准
        assertEquals(
            "192.168.1.2",
            chooseLocalAddress("10.8.0.50", answeredAt = "192.168.1.2", listOf(vmBridge, wifi), routed = tunnel),
        )
    }

    @Test
    fun `an address this machine no longer has is not used`() {
        // 搜到设备之后换了网络
        val current = Ipv4Network("10.0.0.7", 24)
        assertEquals(
            "10.0.0.7",
            chooseLocalAddress("10.0.0.50", answeredAt = "192.168.1.2", listOf(current), routed = "10.0.0.7"),
        )
    }

    @Test
    fun `the interface on the network of the device is used`() {
        assertEquals(
            "192.168.1.2",
            chooseLocalAddress("192.168.1.50", answeredAt = null, listOf(vmBridge, wifi), routed = tunnel),
        )
        assertEquals(
            "192.168.64.1",
            chooseLocalAddress("192.168.64.20", answeredAt = null, listOf(vmBridge, wifi), routed = "192.168.1.2"),
        )
    }

    @Test
    fun `a device on this machine is given the address it listens on`() {
        assertEquals(
            "127.0.0.1",
            chooseLocalAddress("127.0.0.1", answeredAt = null, listOf(vmBridge, wifi), routed = "127.0.0.1"),
        )
    }

    @Test
    fun `the routed address is used for a device on another network`() {
        assertEquals(
            "192.168.1.2",
            chooseLocalAddress("10.8.0.50", answeredAt = null, listOf(vmBridge, wifi), routed = "192.168.1.2"),
        )
    }

    @Test
    fun `the address of a tunnel is not handed to the device`() {
        assertEquals(
            "192.168.1.2",
            chooseLocalAddress("10.8.0.50", answeredAt = null, listOf(wifi), routed = tunnel),
        )
        // 应答到达的地址也一样: 它得是局域网网卡的地址
        assertEquals(
            "192.168.1.2",
            chooseLocalAddress("10.8.0.50", answeredAt = tunnel, listOf(wifi), routed = tunnel),
        )
    }

    @Test
    fun `the routed address is the last resort when the interfaces are unknown`() {
        assertEquals("192.168.1.2", chooseLocalAddress("192.168.1.50", answeredAt = null, emptyList(), "192.168.1.2"))
        assertEquals("192.168.1.2", chooseLocalAddress("192.168.1.50", answeredAt = "192.168.1.2", emptyList(), "192.168.1.2"))
        assertNull(chooseLocalAddress("192.168.1.50", answeredAt = null, emptyList(), routed = null))
    }
}
