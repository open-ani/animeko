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

private val logger = logger<JvmSsdpTransport>()

internal actual val PlatformSsdpTransport: SsdpTransport = JvmSsdpTransport()

internal actual suspend fun routedLocalAddress(remoteHost: String): String? = withContext(Dispatchers.IO) {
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

internal actual fun localIpv4Networks(): List<Ipv4Network> = lanAddresses().map { it.network }

private class LanAddress(val networkInterface: NetworkInterface, val address: Inet4Address, val network: Ipv4Network)

/**
 * 本机在各张局域网网卡上的 IPv4 地址. 回环与点对点链路 (VPN, 蜂窝网络) 不算, 也不算不支持组播的网卡.
 */
private fun lanAddresses(): List<LanAddress> {
    val interfaces = try {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
    } catch (e: SocketException) {
        logger.warn(e) { "Failed to enumerate network interfaces" }
        emptyList()
    }
    val addresses = ArrayList<LanAddress>()
    for (networkInterface in interfaces) {
        val usable = try {
            networkInterface.isUp && !networkInterface.isLoopback && !networkInterface.isPointToPoint &&
                    networkInterface.supportsMulticast()
        } catch (_: SocketException) {
            false
        }
        if (!usable) continue
        for (interfaceAddress in networkInterface.interfaceAddresses) {
            val address = interfaceAddress.address as? Inet4Address ?: continue
            val network = Ipv4Network(address.hostAddress, interfaceAddress.networkPrefixLength.toInt())
            addresses += LanAddress(networkInterface, address, network)
        }
    }
    return addresses
}

/**
 * 基于 [MulticastSocket] 的实现: 每个可用的 IPv4 网卡各开一个 socket, 并把它设为该 socket 的组播出口.
 *
 * 组播报文默认从系统默认路由所在的网卡发出. 开着 VPN, 或同时有虚拟网卡时, 默认路由往往不是连着电视的那张网卡,
 * 所以逐个网卡发送. 逐个发给网段内各地址的报文也从各自网卡的 socket 发出.
 *
 * 每个 socket 绑定在网卡的地址上, 收到的报文据此带上 [SsdpMessage.localAddress].
 *
 * @param port 设备接收搜索的端口. 只有测试会改.
 * @param multicast 是否发组播. 只有测试会关, 用来单独验证逐个地址发送这条途径.
 */
internal class JvmSsdpTransport(
    private val port: Int = Ssdp.PORT,
    private val multicast: Boolean = true,
) : SsdpTransport {

    override fun search(
        requests: List<String>,
        resendInterval: Duration,
        knownHosts: () -> List<String>,
    ): Flow<SsdpMessage> = channelFlow {
        val interfaces = openSockets()
        if (interfaces.isEmpty()) throw IOException("No network interface available for SSDP")
        val sockets = interfaces.map { it.socket }
        try {
            for (networkSocket in interfaces) {
                val socket = networkSocket.socket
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
                        send(
                            SsdpMessage(
                                String(packet.data, packet.offset, packet.length, Charsets.UTF_8),
                                localAddress = networkSocket.network.address,
                            ),
                        )
                    }
                }
            }

            val target = InetSocketAddress(InetAddress.getByName(Ssdp.MULTICAST_ADDRESS), port)
            val payloads = requests.map { it.toByteArray(Charsets.UTF_8) }
            var roundsUntilSweep = 0
            var sweepFailureLogged = false
            while (currentCoroutineContext().isActive) {
                for (socket in if (multicast) sockets else emptyList()) {
                    for (payload in payloads) {
                        try {
                            socket.send(DatagramPacket(payload, payload.size, target))
                        } catch (e: IOException) {
                            // 这张网卡发不出去 (例如刚断开); 其他网卡照常
                            logger.warn(e) { "Failed to send SSDP search request from ${socket.localAddress}" }
                        }
                    }
                }
                val sweeping = roundsUntilSweep-- <= 0
                val knownHostsNow = knownHosts()
                var sent = 0
                var attempted = false
                for (networkSocket in interfaces) {
                    // 从设备所在网段的那张网卡问它, 应答才回得来
                    val known = knownHostsNow.filter { it in networkSocket.network }
                    val targets = if (sweeping) (known + networkSocket.network.sweepTargets()).distinct() else known
                    attempted = attempted || targets.isNotEmpty()
                    sent += sendToEach(targets, payloads.size) { host, payloadIndex ->
                        val payload = payloads[payloadIndex]
                        networkSocket.socket.send(
                            DatagramPacket(payload, payload.size, InetSocketAddress(InetAddress.getByName(host), port)),
                        )
                    }
                }
                if (sweeping) {
                    // 一个都没发出去 (例如系统还没有允许访问局域网) 就下一轮再试
                    roundsUntilSweep = if (sent > 0) SWEEP_EVERY_ROUNDS - 1 else 0
                    if (sent == 0 && attempted && !sweepFailureLogged) {
                        sweepFailureLogged = true
                        logger.warn { "Failed to send SSDP search to any address of the local network" }
                    }
                }
                delay(resendInterval)
            }
        } finally {
            sockets.forEach { runCatching { it.close() } }
        }
    }.flowOn(Dispatchers.IO)

    private class NetworkSocket(val socket: MulticastSocket, val network: Ipv4Network)

    private fun openSockets(): List<NetworkSocket> {
        val sockets = ArrayList<NetworkSocket>()
        for (lanAddress in lanAddresses()) {
            try {
                val socket = MulticastSocket(InetSocketAddress(lanAddress.address, 0)).apply {
                    setNetworkInterface(lanAddress.networkInterface)
                    timeToLive = 4
                    soTimeout = RECEIVE_TIMEOUT_MILLIS
                }
                sockets += NetworkSocket(socket, lanAddress.network)
            } catch (e: IOException) {
                logger.warn(e) { "Failed to open SSDP socket on ${lanAddress.address}" }
            }
        }
        return sockets
    }

    private companion object {
        const val RECEIVE_TIMEOUT_MILLIS = 1000
        const val MAX_DATAGRAM_SIZE = 8 * 1024
    }
}
