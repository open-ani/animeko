/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.dlna

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.warn
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketException
import java.net.SocketTimeoutException
import kotlin.time.Duration

internal actual val PlatformSsdpTransport: SsdpTransport get() = JvmSsdpTransport

internal actual suspend fun localAddressFor(remoteHost: String): String? = withContext(Dispatchers.IO) {
    try {
        // UDP 的 connect 不发包, 只让系统按路由表选出本地地址
        DatagramSocket().use { socket ->
            socket.connect(InetAddress.getByName(remoteHost), Ssdp.PORT)
            socket.localAddress?.takeUnless { it.isAnyLocalAddress }?.hostAddress
        }
    } catch (_: IOException) {
        null
    }
}

/**
 * 基于 [MulticastSocket] 的实现: 每个可用的 IPv4 网卡各开一个 socket, 并把它设为该 socket 的组播出口.
 *
 * 组播报文默认从系统默认路由所在的网卡发出. 开着 VPN, 或同时有虚拟网卡时, 默认路由往往不是连着电视的那张网卡,
 * 所以逐个网卡发送.
 */
internal object JvmSsdpTransport : SsdpTransport {
    private val logger = logger<JvmSsdpTransport>()
    private const val RECEIVE_TIMEOUT_MILLIS = 1000
    private const val MAX_DATAGRAM_SIZE = 8 * 1024

    override fun search(requests: List<String>, resendInterval: Duration): Flow<String> = channelFlow {
        val sockets = openSockets()
        if (sockets.isEmpty()) throw IOException("No network interface available for SSDP")
        try {
            for (socket in sockets) {
                launch {
                    val buffer = ByteArray(MAX_DATAGRAM_SIZE)
                    while (currentCoroutineContext().isActive) {
                        val packet = DatagramPacket(buffer, buffer.size)
                        try {
                            // 带超时的阻塞接收: 取消时由外层关闭 socket 使它立即返回
                            socket.receive(packet)
                        } catch (_: SocketTimeoutException) {
                            continue
                        } catch (_: SocketException) {
                            break // socket 已关闭
                        } catch (e: IOException) {
                            logger.warn(e) { "Failed to receive SSDP response on ${socket.localAddress}" }
                            break
                        }
                        send(String(packet.data, packet.offset, packet.length, Charsets.UTF_8))
                    }
                }
            }

            val target = InetSocketAddress(InetAddress.getByName(Ssdp.MULTICAST_ADDRESS), Ssdp.PORT)
            val payloads = requests.map { it.toByteArray(Charsets.UTF_8) }
            while (currentCoroutineContext().isActive) {
                for (socket in sockets) {
                    for (payload in payloads) {
                        try {
                            socket.send(DatagramPacket(payload, payload.size, target))
                        } catch (e: IOException) {
                            // 这张网卡发不出去 (例如刚断开); 其他网卡照常
                            logger.warn(e) { "Failed to send SSDP search request from ${socket.localAddress}" }
                        }
                    }
                }
                delay(resendInterval)
            }
        } finally {
            sockets.forEach { runCatching { it.close() } }
        }
    }.flowOn(Dispatchers.IO)

    private fun openSockets(): List<MulticastSocket> {
        val sockets = ArrayList<MulticastSocket>()
        val interfaces = try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        } catch (e: SocketException) {
            logger.warn(e) { "Failed to enumerate network interfaces" }
            emptyList()
        }
        for (networkInterface in interfaces) {
            val usable = try {
                networkInterface.isUp && !networkInterface.isLoopback && !networkInterface.isPointToPoint &&
                        networkInterface.supportsMulticast()
            } catch (_: SocketException) {
                false
            }
            if (!usable) continue
            for (address in networkInterface.inetAddresses) {
                if (address !is Inet4Address) continue
                try {
                    sockets += MulticastSocket(InetSocketAddress(address, 0)).apply {
                        setNetworkInterface(networkInterface)
                        timeToLive = 4
                        soTimeout = RECEIVE_TIMEOUT_MILLIS
                    }
                } catch (e: IOException) {
                    logger.warn(e) { "Failed to open SSDP socket on $address" }
                }
            }
        }
        return sockets
    }
}
