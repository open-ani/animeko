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
import kotlinx.coroutines.Dispatchers
import me.him188.ani.utils.coroutines.IO_
import kotlin.coroutines.cancellation.CancellationException

internal actual val PlatformSsdpTransport: SsdpTransport get() = KtorNetworkSsdpTransport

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
