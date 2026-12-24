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

/**
 * SSDP 搜索用的 UDP 收发. 只负责 socket, 报文内容由 [Ssdp] 处理.
 */
internal fun interface SsdpTransport {
    /**
     * 向 SSDP 组播地址发出 [requests] 中的每个报文, 之后每隔 [resendInterval] 重发一轮, 并持续给出收到的所有报文.
     *
     * 返回冷流: 开始收集时打开 socket, 取消收集时关闭. 无法打开 socket 时流以异常结束.
     */
    fun search(requests: List<String>, resendInterval: Duration): Flow<String>
}

/**
 * 当前平台默认的 [SsdpTransport].
 */
internal expect val PlatformSsdpTransport: SsdpTransport

/**
 * 本机与 [remoteHost] 通信时使用的本地地址, 即设备回连本机时应该使用的地址. 无法确定时返回 `null`.
 */
internal expect suspend fun localAddressFor(remoteHost: String): String?

/**
 * 基于 ktor-network 的 [SsdpTransport], 不依赖 JVM.
 *
 * 只用一个绑定到通配地址的 socket, 组播报文从系统默认路由所在的网卡发出.
 */
internal object KtorNetworkSsdpTransport : SsdpTransport {
    private val logger = logger<KtorNetworkSsdpTransport>()

    override fun search(requests: List<String>, resendInterval: Duration): Flow<String> = channelFlow {
        val selector = SelectorManager(Dispatchers.IO_)
        try {
            val socket = aSocket(selector).udp().bind()
            try {
                launch {
                    val target = InetSocketAddress(Ssdp.MULTICAST_ADDRESS, Ssdp.PORT)
                    while (currentCoroutineContext().isActive) {
                        for (request in requests) {
                            try {
                                socket.send(Datagram(buildPacket { writeFully(request.encodeToByteArray()) }, target))
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Throwable) {
                                // 例如网络暂时不可用; 下一轮再试
                                logger.warn(e) { "Failed to send SSDP search request" }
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
                    send(datagram.packet.readByteArray().decodeToString())
                }
            } finally {
                socket.close()
            }
        } finally {
            selector.close()
        }
    }.flowOn(Dispatchers.IO_)
}
