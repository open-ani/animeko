/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.dlna

import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.aSocket
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import me.him188.ani.utils.coroutines.IO_
import platform.darwin.freeifaddrs
import platform.darwin.getifaddrs
import platform.darwin.ifaddrs
import platform.posix.AF_INET
import platform.posix.IFF_LOOPBACK
import platform.posix.IFF_POINTOPOINT
import platform.posix.IFF_UP
import platform.posix.sockaddr_in
import kotlin.coroutines.cancellation.CancellationException

internal actual val PlatformSsdpTransport: SsdpTransport = KtorNetworkSsdpTransport(::localIpv4Networks)

/**
 * 本机各张网卡所在的 IPv4 网段, 不含回环与点对点链路 (蜂窝网络, VPN).
 */
@OptIn(ExperimentalForeignApi::class)
internal fun localIpv4Networks(): List<Ipv4Network> = memScoped {
    val head = alloc<CPointerVar<ifaddrs>>()
    if (getifaddrs(head.ptr) != 0) return emptyList()
    try {
        val networks = ArrayList<Ipv4Network>()
        var cursor = head.value
        while (cursor != null) {
            val entry = cursor.pointed
            val flags = entry.ifa_flags.toInt()
            val address = entry.ifa_addr
            val netmask = entry.ifa_netmask
            if (address != null && netmask != null && address.pointed.sa_family.toInt() == AF_INET &&
                flags and IFF_UP != 0 && flags and IFF_LOOPBACK == 0 && flags and IFF_POINTOPOINT == 0
            ) {
                // s_addr 按网络字节序存放, 在小端机器上最低的字节是地址的第一段
                val ip = address.reinterpret<sockaddr_in>().pointed.sin_addr.s_addr
                val mask = netmask.reinterpret<sockaddr_in>().pointed.sin_addr.s_addr
                networks += Ipv4Network(
                    address = "${ip and 0xFFu}.${ip shr 8 and 0xFFu}.${ip shr 16 and 0xFFu}.${ip shr 24 and 0xFFu}",
                    prefixLength = mask.countOneBits(),
                )
            }
            cursor = entry.ifa_next
        }
        networks
    } finally {
        freeifaddrs(head.value)
    }
}

internal actual suspend fun localAddressFor(remoteHost: String): String? {
    val selector = SelectorManager(Dispatchers.IO_)
    return try {
        // UDP 的 connect 不发包, 只让系统按路由表选出本地地址
        val socket = aSocket(selector).udp().connect(InetSocketAddress(remoteHost, Ssdp.PORT))
        try {
            (socket.localAddress as? InetSocketAddress)?.hostname?.takeUnless { it == "0.0.0.0" || it == "::" }
        } finally {
            socket.close()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    } finally {
        selector.close()
    }
}
