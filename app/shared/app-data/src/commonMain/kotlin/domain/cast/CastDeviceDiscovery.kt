/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast

import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import me.him188.ani.app.domain.cast.dlna.DlnaDeviceDescription
import me.him188.ani.app.domain.cast.dlna.PlatformSsdpTransport
import me.him188.ani.app.domain.cast.dlna.Ssdp
import me.him188.ani.app.domain.cast.dlna.SsdpTransport
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.warn
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * 搜索局域网内可以接收投屏的设备.
 */
interface CastDeviceDiscovery {
    /**
     * 当前能找到的设备, 按发现的先后排序.
     *
     * 有订阅者时才搜索, 并持续更新: 新设备出现时加入, 一段时间搜不到的设备移除. 重新订阅时先给出上次的结果.
     */
    val devices: Flow<List<CastDevice>>
}

/**
 * 用 SSDP 搜索 DLNA MediaRenderer.
 *
 * 每隔 [SEARCH_INTERVAL] 发一轮搜索. 设备的应答只带描述文档的地址, 取回并解析文档后才得到 [CastDevice];
 * 同一个地址只取一次.
 *
 * @param httpClient 用来取设备描述文档, 必须直连局域网 (不经过代理).
 */
internal class DlnaCastDeviceDiscovery(
    private val httpClient: () -> HttpClient,
    scope: CoroutineScope,
    private val transport: SsdpTransport = PlatformSsdpTransport,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) : CastDeviceDiscovery {
    private class Entry(val device: CastDevice, var lastSeen: TimeMark)

    /** 描述文档地址 -> 设备. 只在 [search] 的协程里访问; 停止搜索后保留, 下次搜索时沿用. */
    private val known = LinkedHashMap<String, Entry>()

    /** [known] 里各设备的地址, 供收发报文的协程读取. 与 [known] 一同更新. */
    private val knownHosts = MutableStateFlow<List<String>>(emptyList())

    override val devices: Flow<List<CastDevice>> = search().shareIn(
        scope,
        // 选择设备的界面关掉又立刻打开时不重启搜索
        SharingStarted.WhileSubscribed(stopTimeoutMillis = 3_000),
        replay = 1,
    )

    private sealed interface Event {
        class Response(val location: String, val localAddress: String?) : Event
        class Described(val location: String, val device: CastDevice?) : Event
        data object Tick : Event
    }

    private fun search(): Flow<List<CastDevice>> = channelFlow {
        val events = Channel<Event>(Channel.UNLIMITED)
        // 沿用上次结果的设备从现在起计时, 搜不到再移除
        known.values.forEach { it.lastSeen = timeSource.markNow() }
        send(currentDevices())

        launch {
            val requests = Ssdp.SEARCH_TARGETS.map { Ssdp.searchRequest(it) }
            while (true) {
                try {
                    transport.search(requests, SEARCH_INTERVAL, knownHosts::value).collect { message ->
                        Ssdp.parseSearchResponse(message.text)?.let {
                            events.send(Event.Response(it.location, message.localAddress))
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // 没有可用的网络, 或系统不允许访问局域网
                    logger.warn(e) { "SSDP search failed, retrying" }
                }
                delay(SEARCH_INTERVAL)
            }
        }
        launch {
            while (true) {
                delay(SEARCH_INTERVAL)
                events.send(Event.Tick)
            }
        }

        val describing = HashSet<String>()
        val failedAt = HashMap<String, TimeMark>()
        for (event in events) {
            when (event) {
                is Event.Response -> {
                    val location = event.location
                    val entry = known[location]
                    if (entry != null) {
                        entry.lastSeen = timeSource.markNow()
                        continue
                    }
                    if (location in describing) continue
                    if (failedAt[location]?.let { it.elapsedNow() < DESCRIBE_RETRY_INTERVAL } == true) continue
                    describing += location
                    launch {
                        val device = describe(location)?.copy(localAddress = event.localAddress)
                        events.send(Event.Described(location, device))
                    }
                }

                is Event.Described -> {
                    describing -= event.location
                    val device = event.device
                    if (device == null) {
                        failedAt[event.location] = timeSource.markNow()
                    } else {
                        logger.info {
                            "Found cast device ${device.name} (${device.model}) at ${device.host}, " +
                                    "control ${device.avTransport.controlUrl}, answered at ${device.localAddress}"
                        }
                        failedAt -= event.location
                        known[event.location] = Entry(device, timeSource.markNow())
                        knownHosts.value = known.values.map { it.device.host }.distinct()
                        send(currentDevices())
                    }
                }

                Event.Tick -> {
                    if (known.values.removeAll { it.lastSeen.elapsedNow() > DEVICE_EXPIRY }) {
                        knownHosts.value = known.values.map { it.device.host }.distinct()
                        send(currentDevices())
                    }
                }
            }
        }
    }

    /** 一台设备可能从多个地址应答 (多张网卡), 按 [CastDevice.id] 去重. */
    private fun currentDevices(): List<CastDevice> = known.values.map { it.device }.distinctBy { it.id }

    private suspend fun describe(location: String): CastDevice? {
        return try {
            val response = httpClient().get(location) {
                timeout { requestTimeoutMillis = DESCRIBE_TIMEOUT.inWholeMilliseconds }
            }
            if (!response.status.isSuccess()) return null
            DlnaDeviceDescription.parse(response.bodyAsText(), location)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "Failed to fetch device description from $location" }
            null
        }
    }

    internal companion object {
        private val logger = logger<DlnaCastDeviceDiscovery>()

        val SEARCH_INTERVAL: Duration = 3.seconds

        /**
         * 设备连续这么久没有应答就从列表移除. 应答走 UDP 可能丢失, 留出几轮搜索的余量.
         */
        val DEVICE_EXPIRY: Duration = 20.seconds

        private val DESCRIBE_TIMEOUT = 5.seconds
        private val DESCRIBE_RETRY_INTERVAL = 30.seconds
    }
}
