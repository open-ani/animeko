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
import io.ktor.network.sockets.Datagram
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.aSocket
import io.ktor.utils.io.core.buildPacket
import io.ktor.utils.io.core.writeFully
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.io.readByteArray
import me.him188.ani.utils.coroutines.IO_
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.warn
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * SSDP 搜索用的 UDP 收发. 只负责 socket, 报文内容由 [Ssdp] 处理.
 */
internal fun interface SsdpTransport {
    /**
     * 发出 [requests] 中的每个报文, 之后每隔 [resendInterval] 重发一轮, 并持续给出收到的所有报文.
     *
     * 报文发往 SSDP 组播地址; 每隔几轮还逐个发给本机所在网段的每个地址 (见 [Ipv4Network.sweepTargets]).
     * 组播到不了设备的情况并不少见: iOS 不允许没有专门授权的应用发组播, 一部分路由器不在有线与无线、
     * 或不同频段之间转发组播. 设备的 SSDP socket 同样会收到直接发给它的搜索.
     *
     * 返回冷流: 开始收集时打开 socket, 取消收集时关闭. 无法打开 socket 时流以异常结束.
     *
     * @param knownHosts 已经找到的设备的地址, 每一轮查询一次. 这些地址每一轮都直接问,
     * 只靠逐个发送才找得到的设备因此不必等下一次问遍网段.
     */
    fun search(requests: List<String>, resendInterval: Duration, knownHosts: () -> List<String>): Flow<SsdpMessage>
}

/**
 * 收到的一个 SSDP 报文.
 *
 * @param localAddress 报文到达的本机地址. 对方往这个地址发了包, 说明它连得上这个地址.
 * 收发用的 socket 没有绑定到具体地址, 分辨不出报文到达哪一个时为 `null`.
 */
internal class SsdpMessage(
    val text: String,
    val localAddress: String?,
)

/**
 * 当前平台默认的 [SsdpTransport].
 */
internal expect val PlatformSsdpTransport: SsdpTransport

/**
 * 本机一张网卡所在的 IPv4 网段.
 *
 * @param address 本机在这个网段上的地址.
 */
internal data class Ipv4Network(
    val address: String,
    val prefixLength: Int,
) {
    /**
     * 逐个发送搜索时的目标: 网段内除网络地址与广播地址以外的所有地址, 包括本机自己的
     * (接收端可能就运行在本机上).
     *
     * 网段大于 [maxHosts] 个地址时只取本机地址所在的那一块: 向大量不存在的地址发包会让系统为每个地址做一次 ARP 查询,
     * 家用网络之外的大网段没有必要扫全.
     */
    fun sweepTargets(maxHosts: Int = MAX_SWEEP_HOSTS): List<String> {
        val ip = parseIpv4(address) ?: return emptyList()
        // /31 与 /32 是点对点链路, 没有网段可言
        if (prefixLength !in 0..30) return emptyList()
        var hostBits = 32 - prefixLength
        while (hostBits > 2 && (1L shl hostBits) - 2 > maxHosts) hostBits--
        val mask = (0xFFFF_FFFFL shl hostBits) and 0xFFFF_FFFFL
        val network = ip and mask
        val broadcast = network or (mask.inv() and 0xFFFF_FFFFL)
        return (network + 1 until broadcast).map(::formatIpv4)
    }

    /**
     * [host] 是否是这个网段里的地址.
     */
    operator fun contains(host: String): Boolean {
        val ip = parseIpv4(address) ?: return false
        val other = parseIpv4(host) ?: return false
        if (prefixLength !in 0..32) return false
        val mask = if (prefixLength == 0) 0L else (0xFFFF_FFFFL shl (32 - prefixLength)) and 0xFFFF_FFFFL
        return ip and mask == other and mask
    }

    companion object {
        /** 一个 /23 网段的地址数. */
        const val MAX_SWEEP_HOSTS = 510

        private fun parseIpv4(text: String): Long? {
            val parts = text.split('.')
            if (parts.size != 4) return null
            return parts.fold(0L) { acc, part ->
                val octet = part.toIntOrNull()?.takeIf { it in 0..255 } ?: return null
                (acc shl 8) or octet.toLong()
            }
        }

        private fun formatIpv4(value: Long): String =
            "${value shr 24 and 0xFF}.${value shr 16 and 0xFF}.${value shr 8 and 0xFF}.${value and 0xFF}"
    }
}

/**
 * 基于 ktor-network 的 [SsdpTransport], 不依赖 JVM.
 *
 * 只用一个绑定到通配地址的 socket: 组播报文从系统默认路由所在的网卡发出, 逐个发送的报文由系统按路由表选择网卡.
 * 收到的报文因此不带 [SsdpMessage.localAddress].
 *
 * @param localNetworks 本机所在的网段, 每次逐个发送前查询一次 (网络可能已经切换).
 * @param port 设备接收搜索的端口.
 * @param multicast 是否向组播地址发送. 测试里关闭它以单独验证逐个发送.
 */
internal class KtorNetworkSsdpTransport(
    private val localNetworks: () -> List<Ipv4Network>,
    private val port: Int = Ssdp.PORT,
    private val multicast: Boolean = true,
) : SsdpTransport {
    override fun search(
        requests: List<String>,
        resendInterval: Duration,
        knownHosts: () -> List<String>,
    ): Flow<SsdpMessage> = channelFlow {
        val selector = SelectorManager(Dispatchers.IO_)
        try {
            val socket = aSocket(selector).udp().bind()
            try {
                launch {
                    val payloads = requests.map { it.encodeToByteArray() }
                    val group = InetSocketAddress(Ssdp.MULTICAST_ADDRESS, port)
                    var multicastFailureLogged = false
                    var sweepFailureLogged = false
                    var roundsUntilSweep = 0
                    while (currentCoroutineContext().isActive) {
                        if (multicast) {
                            for (payload in payloads) {
                                try {
                                    socket.send(Datagram(buildPacket { writeFully(payload) }, group))
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Throwable) {
                                    // iOS 上没有组播授权时每次都会失败, 只记一次
                                    if (!multicastFailureLogged) {
                                        multicastFailureLogged = true
                                        logger.warn { "Failed to send SSDP search to the multicast group: ${e.message}" }
                                    }
                                }
                            }
                        }
                        val sweeping = roundsUntilSweep-- <= 0
                        val known = knownHosts()
                        val targets =
                            if (sweeping) (known + localNetworks().flatMap { it.sweepTargets() }).distinct() else known
                        val sent = sendToEach(targets, payloads.size) { host, payloadIndex ->
                            socket.send(
                                Datagram(buildPacket { writeFully(payloads[payloadIndex]) }, InetSocketAddress(host, port)),
                            )
                        }
                        if (sweeping) {
                            // 一个都没发出去 (例如用户还没有回答系统的局域网访问询问) 就下一轮再试
                            roundsUntilSweep = if (sent > 0) SWEEP_EVERY_ROUNDS - 1 else 0
                            if (sent == 0 && targets.isNotEmpty() && !sweepFailureLogged) {
                                sweepFailureLogged = true
                                logger.warn { "Failed to send SSDP search to any address of the local network" }
                            }
                        }
                        delay(resendInterval)
                    }
                }
                while (currentCoroutineContext().isActive) {
                    val datagram = try {
                        socket.receive()
                    } catch (_: ClosedReceiveChannelException) {
                        break
                    }
                    send(SsdpMessage(datagram.packet.readByteArray().decodeToString(), localAddress = null))
                }
            } finally {
                socket.close()
            }
        } finally {
            selector.close()
        }
    }.flowOn(Dispatchers.IO_)

    private companion object {
        private val logger = logger<KtorNetworkSsdpTransport>()
    }
}

/**
 * 把每个报文逐个发给 [hosts] 中的每个地址, 两个平台的 [SsdpTransport] 共用.
 *
 * 个别地址发不出去是常态, 不影响其余的: 一个地址上一次没有应答 ARP 时, 系统会记住它,
 * 之后直接以 "host is down" 拒绝发给它的报文. 网段里不存在的地址因此从第二次起大多发送失败.
 *
 * @param send 把第 `payloadIndex` 个报文发给 `host`, 发不出去时抛出异常.
 * @return 发出去的报文数. 为 0 说明网络不可用, 或系统不允许访问局域网.
 */
internal suspend inline fun sendToEach(
    hosts: List<String>,
    payloadCount: Int,
    send: (host: String, payloadIndex: Int) -> Unit,
): Int {
    var attempts = 0
    var sent = 0
    for (host in hosts) {
        for (payloadIndex in 0 until payloadCount) {
            try {
                send(host, payloadIndex)
                sent++
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
            if (++attempts % SWEEP_BURST == 0) delay(SWEEP_BURST_PAUSE)
        }
    }
    return sent
}

/** 每这么多轮搜索逐个发送一次. */
internal const val SWEEP_EVERY_ROUNDS = 3

/** 逐个发送时每发出这么多个报文停一下, 不让系统的发送队列与 ARP 查询堆积. */
internal const val SWEEP_BURST = 32
internal val SWEEP_BURST_PAUSE = 10.milliseconds
