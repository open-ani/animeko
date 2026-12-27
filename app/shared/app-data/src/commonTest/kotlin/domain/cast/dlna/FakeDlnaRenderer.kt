/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.dlna

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.io.IOException
import me.him188.ani.app.domain.cast.CastDevice
import me.him188.ani.app.domain.cast.DlnaService

/**
 * 用 [MockEngine] 模拟的 DLNA MediaRenderer: 实现 AVTransport 与 RenderingControl 的状态机, 播放位置随 [now] 前进.
 *
 * @param now 当前时间 (毫秒), 测试中传入虚拟时间.
 * @param dispatcher 处理请求的 dispatcher. 传入测试的 dispatcher, 请求与被测代码就在同一个调度器上按虚拟时间推进.
 */
internal class FakeDlnaRenderer(
    private val now: () -> Long,
    dispatcher: CoroutineDispatcher,
) {
    val device = CastDevice(
        id = "uuid:fake-renderer",
        name = "Fake TV",
        model = "Fake Model",
        host = "192.168.1.50",
        avTransport = DlnaService(AV_TRANSPORT, "http://192.168.1.50:49152/avt/control"),
        renderingControl = DlnaService(RENDERING_CONTROL, "http://192.168.1.50:49152/rc/control"),
    )

    // ---------- 可配置的行为 ----------

    /** 媒体时长. */
    var durationMillis: Long = 24 * 60_000L

    /** 收到 Play 后停留在 TRANSITIONING 的时长. */
    var loadMillis: Long = 600L

    /** 加载结束后进入 STOPPED 而不是 PLAYING: 设备播不了这个媒体. */
    var failToPlay = false

    /** 播不了媒体时把 `CurrentTransportStatus` 上报为 `ERROR_OCCURRED`. */
    var reportErrorStatus = false

    /**
     * 收到 Play 立即上报 PLAYING, 媒体实际要再过 [loadMillis] 才加载完成; 期间收到的 Seek 应答成功但被丢掉.
     * 外壳套着播放器的接收端 (Macast, gmrender-resurrect) 是这样的.
     */
    var eagerPlayingState = false

    /** [eagerPlayingState] 下, 被丢掉的 Seek 的目标仍被上报为当前位置 (Macast), 而不是停在 0 (gmrender-resurrect). */
    var echoDroppedSeek = true

    /** [eagerPlayingState] 下播不了媒体时既不停止也不报错, 一直上报 PLAYING (gmrender-resurrect). */
    var hangOnFailure = false

    /** 媒体加载完成之前上报的时长: 一部分设备这时还报着上一个媒体的时长. */
    var staleDurationMillis: Long = 0

    /** 拒绝带元数据的 SetAVTransportURI. */
    var rejectMetadata = false

    /** 设备不应答: 所有请求以 [IOException] 失败. */
    var unreachable = false

    /** 拒绝 Seek. */
    var rejectSeek = false

    // ---------- 状态 ----------

    /** 收到的动作, 形如 `Play` 或 `Seek(00:10:00)`. */
    val actions = ArrayList<String>()

    var uri: String? = null
        private set
    var metadata: String? = null
        private set
    var volume: Int = 30

    private var state = DlnaTransportState.NO_MEDIA

    /** 正在加载时, 加载完成的时刻. */
    private var loadedAt = 0L

    /** [eagerPlayingState] 下媒体还在加载, 而 [state] 已经是 PLAYING 或 PAUSED. */
    private var loadingEagerly = false
    private var echoedSeekTargetMillis = 0L
    private var transportStatus = "OK"
    private var basePositionMillis = 0L

    /** 位置从 [basePositionMillis] 开始前进的时刻; 不在播放时为 `null`. */
    private var playingSince: Long? = null

    val transportState: DlnaTransportState
        get() {
            settle()
            return state
        }

    val positionMillis: Long
        get() {
            settle()
            return currentPosition()
        }

    /** 模拟用户用遥控器暂停. */
    fun pauseFromRemote() {
        settle()
        check(state == DlnaTransportState.PLAYING)
        basePositionMillis = currentPosition()
        playingSince = null
        state = DlnaTransportState.PAUSED
    }

    /** 模拟设备一侧停止播放 (用户退出了播放界面). */
    fun stopFromRemote() {
        settle()
        basePositionMillis = 0
        playingSince = null
        state = DlnaTransportState.STOPPED
    }

    /** 模拟设备播放途中出错停下. */
    fun failFromDevice() {
        settle()
        basePositionMillis = 0
        playingSince = null
        state = DlnaTransportState.STOPPED
        transportStatus = "ERROR_OCCURRED"
    }

    /** 把播放位置直接移到 [positionMillis], 不经过 Seek 动作. */
    fun jumpTo(positionMillis: Long) {
        settle()
        basePositionMillis = positionMillis
        if (playingSince != null) playingSince = now()
    }

    private fun currentPosition(): Long {
        if (loadingEagerly) return echoedSeekTargetMillis
        val since = playingSince ?: return basePositionMillis
        return (basePositionMillis + (now() - since)).coerceAtMost(durationMillis)
    }

    /** 按当前时间推进状态: 加载完成, 播到结尾. */
    private fun settle() {
        if (state == DlnaTransportState.TRANSITIONING && now() >= loadedAt) {
            if (failToPlay) {
                failLoading()
            } else {
                state = DlnaTransportState.PLAYING
                playingSince = loadedAt
            }
        }
        if (loadingEagerly && now() >= loadedAt) {
            loadingEagerly = false
            // 加载期间的 Seek 没有生效, 从头开始
            basePositionMillis = 0
            when {
                failToPlay -> if (!hangOnFailure) failLoading()
                state == DlnaTransportState.PLAYING -> playingSince = loadedAt
            }
        }
        if (state == DlnaTransportState.PLAYING && currentPosition() >= durationMillis) {
            state = DlnaTransportState.STOPPED
            basePositionMillis = 0
            playingSince = null
        }
    }

    private fun failLoading() {
        state = DlnaTransportState.STOPPED
        playingSince = null
        if (reportErrorStatus) transportStatus = "ERROR_OCCURRED"
    }

    val client = HttpClient(
        MockEngine.create {
            this.dispatcher = dispatcher
            addHandler { request -> handle(request) }
        },
    ) {
        expectSuccess = false
        install(HttpTimeout)
    }

    private fun MockRequestHandleScope.handle(request: HttpRequestData): HttpResponseData {
        if (unreachable) throw IOException("Connection refused")
        val soapAction = request.headers["SOAPACTION"]?.trim('"') ?: return fault(401, "Invalid Action")
        val serviceType = soapAction.substringBefore('#')
        val action = soapAction.substringAfter('#')
        val body = (request.body as TextContent).text
        check(request.url.toString() == if (serviceType == AV_TRANSPORT) device.avTransport.controlUrl else device.renderingControl!!.controlUrl) {
            "Action $soapAction was sent to the wrong control URL ${request.url}"
        }
        check("<u:$action xmlns:u=\"$serviceType\">" in body) { "Malformed SOAP body: $body" }
        val arguments = ARGUMENT_REGEX.findAll(body).associate { it.groupValues[1] to it.groupValues[2].unescapeXml() }
        check(arguments["InstanceID"] == "0")
        settle()

        when (action) {
            "SetAVTransportURI" -> {
                val newMetadata = arguments.getValue("CurrentURIMetaData")
                actions += "SetAVTransportURI"
                if (rejectMetadata && newMetadata.isNotEmpty()) return fault(402, "Invalid Args")
                uri = arguments.getValue("CurrentURI")
                metadata = newMetadata
                state = DlnaTransportState.STOPPED
                basePositionMillis = 0
                playingSince = null
                loadingEagerly = false
            }

            "Play" -> {
                actions += "Play"
                check(arguments["Speed"] == "1")
                when (state) {
                    DlnaTransportState.NO_MEDIA -> return fault(701, "Transition not available")
                    DlnaTransportState.STOPPED -> {
                        transportStatus = "OK"
                        loadedAt = now() + loadMillis
                        if (eagerPlayingState) {
                            state = DlnaTransportState.PLAYING
                            loadingEagerly = true
                            echoedSeekTargetMillis = 0
                        } else {
                            state = DlnaTransportState.TRANSITIONING
                        }
                    }

                    DlnaTransportState.PAUSED -> {
                        state = DlnaTransportState.PLAYING
                        playingSince = now()
                    }

                    else -> {}
                }
            }

            "Pause" -> {
                actions += "Pause"
                if (state != DlnaTransportState.PLAYING) return fault(701, "Transition not available")
                basePositionMillis = currentPosition()
                playingSince = null
                state = DlnaTransportState.PAUSED
            }

            "Stop" -> {
                actions += "Stop"
                if (state == DlnaTransportState.NO_MEDIA) return fault(701, "Transition not available")
                state = DlnaTransportState.STOPPED
                basePositionMillis = 0
                playingSince = null
                loadingEagerly = false
            }

            "Seek" -> {
                val target = arguments.getValue("Target")
                actions += "Seek($target)"
                check(arguments["Unit"] == "REL_TIME")
                if (loadingEagerly) {
                    if (echoDroppedSeek) echoedSeekTargetMillis = DlnaTime.parse(target)!!
                    return success(serviceType, action)
                }
                if (rejectSeek || state != DlnaTransportState.PLAYING && state != DlnaTransportState.PAUSED) {
                    return fault(710, "Seek mode not supported")
                }
                basePositionMillis = DlnaTime.parse(target)!!
                if (playingSince != null) playingSince = now()
            }

            "GetTransportInfo" -> return success(
                serviceType, action,
                "CurrentTransportState" to when (state) {
                    DlnaTransportState.PLAYING -> "PLAYING"
                    DlnaTransportState.PAUSED -> "PAUSED_PLAYBACK"
                    DlnaTransportState.TRANSITIONING -> "TRANSITIONING"
                    DlnaTransportState.STOPPED -> "STOPPED"
                    DlnaTransportState.NO_MEDIA, DlnaTransportState.UNKNOWN -> "NO_MEDIA_PRESENT"
                },
                "CurrentTransportStatus" to transportStatus,
                "CurrentSpeed" to "1",
            )

            "GetPositionInfo" -> {
                // 未加载完成时设备还不知道时长
                val loaded = !loadingEagerly &&
                        (state == DlnaTransportState.PLAYING || state == DlnaTransportState.PAUSED)
                return success(
                    serviceType, action,
                    "Track" to "1",
                    "TrackDuration" to formatTime(if (loaded) durationMillis else staleDurationMillis),
                    "TrackMetaData" to metadata.orEmpty(),
                    "TrackURI" to uri.orEmpty(),
                    "RelTime" to formatTime(currentPosition()),
                    "AbsTime" to "NOT_IMPLEMENTED",
                    "RelCount" to "2147483647",
                    "AbsCount" to "2147483647",
                )
            }

            "GetVolume" -> return success(serviceType, action, "CurrentVolume" to volume.toString())
            "SetVolume" -> {
                actions += "SetVolume(${arguments.getValue("DesiredVolume")})"
                volume = arguments.getValue("DesiredVolume").toInt()
            }

            else -> return fault(401, "Invalid Action")
        }
        return success(serviceType, action)
    }

    private fun MockRequestHandleScope.success(
        serviceType: String,
        action: String,
        vararg arguments: Pair<String, String>,
    ): HttpResponseData = respond(
        buildString {
            append("""<?xml version="1.0" encoding="utf-8"?>""")
            append("""<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" """)
            append("""s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body>""")
            append("<u:").append(action).append("Response xmlns:u=\"").append(serviceType).append("\">")
            for ((name, value) in arguments) {
                append('<').append(name).append('>').append(value.escapeXml()).append("</").append(name).append('>')
            }
            append("</u:").append(action).append("Response></s:Body></s:Envelope>")
        },
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType, ContentType.Text.Xml.toString()),
    )

    private fun MockRequestHandleScope.fault(code: Int, description: String): HttpResponseData = respond(
        """<?xml version="1.0"?>""" +
                """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><s:Fault>""" +
                """<faultcode>s:Client</faultcode><faultstring>UPnPError</faultstring><detail>""" +
                """<UPnPError xmlns="urn:schemas-upnp-org:control-1-0"><errorCode>$code</errorCode>""" +
                """<errorDescription>$description</errorDescription></UPnPError></detail></s:Fault></s:Body></s:Envelope>""",
        HttpStatusCode.InternalServerError,
        headersOf(HttpHeaders.ContentType, ContentType.Text.Xml.toString()),
    )

    private fun formatTime(millis: Long): String {
        val totalSeconds = millis / 1000
        val minutes = (totalSeconds % 3600 / 60).toString().padStart(2, '0')
        val seconds = (totalSeconds % 60).toString().padStart(2, '0')
        return "${totalSeconds / 3600}:$minutes:$seconds"
    }

    private fun String.unescapeXml(): String = replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")

    companion object {
        const val AV_TRANSPORT = "urn:schemas-upnp-org:service:AVTransport:1"
        const val RENDERING_CONTROL = "urn:schemas-upnp-org:service:RenderingControl:1"

        /** SOAP 请求里的参数都是不含子元素的叶子节点. */
        private val ARGUMENT_REGEX = Regex("""<(\w+)>([^<]*)</\1>""")
    }
}
