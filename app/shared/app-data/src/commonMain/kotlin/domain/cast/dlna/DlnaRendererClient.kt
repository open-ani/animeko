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
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.content.TextContent
import io.ktor.http.isSuccess
import kotlinx.io.IOException
import me.him188.ani.app.domain.cast.CastDevice
import me.him188.ani.app.domain.cast.DlnaService
import me.him188.ani.utils.xml.Document
import me.him188.ani.utils.xml.Xml
import kotlin.coroutines.cancellation.CancellationException

/**
 * 设备拒绝了一次动作调用: 设备在线并且应答了, 但不接受这个动作 (SOAP fault 或非 2xx 状态).
 *
 * 设备不可达 (连接失败, 超时) 时抛出的是 [IOException], 不是这个异常.
 *
 * @param errorCode UPnP 错误码, 例如 701 (当前状态下不能执行), 716 (找不到资源). 设备没有给出时为 `null`.
 */
internal class DlnaActionException(
    val action: String,
    val httpStatus: Int,
    val errorCode: Int?,
    val errorDescription: String?,
) : Exception("DLNA action $action failed: HTTP $httpStatus, UPnP error $errorCode ${errorDescription.orEmpty()}")

/**
 * AVTransport 的 `CurrentTransportState`.
 */
internal enum class DlnaTransportState {
    PLAYING,
    PAUSED,

    /** 正在加载或缓冲. */
    TRANSITIONING,
    STOPPED,
    NO_MEDIA,

    /** 设备上报了标准之外的状态. */
    UNKNOWN;

    companion object {
        fun parse(value: String?): DlnaTransportState = when (value?.trim()?.uppercase()) {
            "PLAYING" -> PLAYING
            "PAUSED_PLAYBACK", "PAUSED_RECORDING" -> PAUSED
            "TRANSITIONING" -> TRANSITIONING
            "STOPPED" -> STOPPED
            "NO_MEDIA_PRESENT" -> NO_MEDIA
            else -> UNKNOWN
        }
    }
}

/**
 * `GetTransportInfo` 的结果.
 *
 * @param errorOccurred 设备上报 `CurrentTransportStatus` 为 `ERROR_OCCURRED`: 它没能播放当前的媒体.
 */
internal data class DlnaTransportInfo(
    val state: DlnaTransportState,
    val errorOccurred: Boolean,
)

/**
 * @param positionMillis 当前播放位置. 设备没有上报或上报 `NOT_IMPLEMENTED` 时为 `null`.
 * @param durationMillis 媒体总时长. 未知 (含上报为 0) 时为 `null`.
 * @param trackUri 设备正在播放的地址.
 */
internal data class DlnaPositionInfo(
    val positionMillis: Long?,
    val durationMillis: Long?,
    val trackUri: String?,
)

/**
 * 调用一台 DLNA 设备的 AVTransport 与 RenderingControl 动作.
 *
 * 每个方法对应一次 SOAP 请求. 设备拒绝时抛出 [DlnaActionException], 设备不可达时抛出 [IOException].
 *
 * @param client 必须直连局域网 (不经过代理), 并且不把非 2xx 状态当作异常 (`expectSuccess = false`).
 */
internal class DlnaRendererClient(
    private val client: HttpClient,
    val device: CastDevice,
) {
    suspend fun setUri(uri: String, metadata: String) {
        invoke(
            device.avTransport, "SetAVTransportURI",
            "CurrentURI" to uri,
            "CurrentURIMetaData" to metadata,
        )
    }

    suspend fun play() {
        invoke(device.avTransport, "Play", "Speed" to "1")
    }

    suspend fun pause() {
        invoke(device.avTransport, "Pause")
    }

    suspend fun stop() {
        invoke(device.avTransport, "Stop")
    }

    suspend fun seek(positionMillis: Long) {
        invoke(device.avTransport, "Seek", "Unit" to "REL_TIME", "Target" to DlnaTime.format(positionMillis))
    }

    suspend fun getTransportInfo(): DlnaTransportInfo {
        val response = invoke(device.avTransport, "GetTransportInfo")
        return DlnaTransportInfo(
            state = DlnaTransportState.parse(response.argument("CurrentTransportState")),
            errorOccurred = response.argument("CurrentTransportStatus").equals("ERROR_OCCURRED", ignoreCase = true),
        )
    }

    suspend fun getTransportState(): DlnaTransportState = getTransportInfo().state

    suspend fun getPositionInfo(): DlnaPositionInfo {
        val response = invoke(device.avTransport, "GetPositionInfo")
        return DlnaPositionInfo(
            positionMillis = response.argument("RelTime")?.let(DlnaTime::parse),
            durationMillis = response.argument("TrackDuration")?.let(DlnaTime::parse)?.takeIf { it > 0 },
            trackUri = response.argument("TrackURI")?.takeIf { it.isNotEmpty() },
        )
    }

    /**
     * 设备音量, 取值范围通常是 0..100. 设备没有 RenderingControl 服务时返回 `null`.
     */
    suspend fun getVolume(): Int? {
        val service = device.renderingControl ?: return null
        return invoke(service, "GetVolume", "Channel" to "Master").argument("CurrentVolume")?.toIntOrNull()
    }

    suspend fun setVolume(volume: Int) {
        val service = device.renderingControl ?: return
        invoke(service, "SetVolume", "Channel" to "Master", "DesiredVolume" to volume.toString())
    }

    private suspend fun invoke(
        service: DlnaService,
        action: String,
        vararg arguments: Pair<String, String>,
    ): Document {
        val body = buildString {
            append("""<?xml version="1.0" encoding="utf-8"?>""")
            append("""<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" """)
            append("""s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body>""")
            append("<u:").append(action).append(" xmlns:u=\"").append(service.serviceType).append("\">")
            append("<InstanceID>0</InstanceID>")
            for ((name, value) in arguments) {
                append('<').append(name).append('>').append(value.escapeXml()).append("</").append(name).append('>')
            }
            append("</u:").append(action).append("></s:Body></s:Envelope>")
        }
        val response = try {
            client.post(service.controlUrl) {
                timeout {
                    requestTimeoutMillis = REQUEST_TIMEOUT_MILLIS
                    connectTimeoutMillis = REQUEST_TIMEOUT_MILLIS
                    socketTimeoutMillis = REQUEST_TIMEOUT_MILLIS
                }
                header("SOAPACTION", "\"${service.serviceType}#$action\"")
                // 不带 charset 参数的引号, 有的设备按字面比较 Content-Type
                setBody(TextContent(body, ContentType.Text.Xml.withParameter("charset", "utf-8")))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            // 引擎可能抛出各自的超时或连接异常类型, 对调用方统一为设备不可达
            throw IOException("Failed to reach ${device.name} for $action: ${e.message}", e)
        }
        val text = response.bodyAsText()
        val document = try {
            Xml.parse(text)
        } catch (_: Exception) {
            null
        }
        if (!response.status.isSuccess() || document?.getElementsByTag("errorCode")?.isNotEmpty() == true) {
            throw DlnaActionException(
                action = action,
                httpStatus = response.status.value,
                errorCode = document?.argument("errorCode")?.toIntOrNull(),
                errorDescription = document?.argument("errorDescription"),
            )
        }
        return document ?: Xml.parse("")
    }

    private fun Document.argument(name: String): String? = getElementsByTag(name).firstOrNull()?.text()?.trim()

    private companion object {
        /** 设备就在局域网内, 正常应答在几十毫秒内; 超时主要用来发现设备已经离线. */
        const val REQUEST_TIMEOUT_MILLIS = 5_000L
    }
}

/**
 * AVTransport 的时间格式 `H+:MM:SS[.F+]`.
 */
internal object DlnaTime {
    /**
     * 解析为毫秒. 设备不支持时会上报 `NOT_IMPLEMENTED` 等非时间文本, 此时返回 `null`.
     */
    fun parse(text: String): Long? {
        val parts = text.trim().split(':')
        if (parts.size != 3) return null
        val hours = parts[0].toLongOrNull() ?: return null
        val minutes = parts[1].toLongOrNull() ?: return null
        val seconds = parts[2].toDoubleOrNull() ?: return null
        if (hours < 0 || minutes < 0 || seconds < 0) return null
        return hours * 3_600_000 + minutes * 60_000 + (seconds * 1000).toLong()
    }

    fun format(millis: Long): String {
        val totalSeconds = millis.coerceAtLeast(0) / 1000
        val hours = totalSeconds / 3600
        val minutes = totalSeconds % 3600 / 60
        val seconds = totalSeconds % 60
        return buildString {
            append(hours.toString().padStart(2, '0')).append(':')
            append(minutes.toString().padStart(2, '0')).append(':')
            append(seconds.toString().padStart(2, '0'))
        }
    }
}

/**
 * 随 `SetAVTransportURI` 发给设备的媒体描述 (DIDL-Lite). 设备用它显示标题, 并据 MIME 类型选择解码方式.
 */
internal fun didlLiteMetadata(title: String, uri: String, mimeType: String): String = buildString {
    append("""<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" """)
    append("""xmlns:dc="http://purl.org/dc/elements/1.1/" """)
    append("""xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/">""")
    append("""<item id="0" parentID="-1" restricted="1">""")
    append("<dc:title>").append(title.escapeXml()).append("</dc:title>")
    append("<upnp:class>object.item.videoItem</upnp:class>")
    append("<res protocolInfo=\"http-get:*:").append(mimeType.escapeXml()).append(":*\">")
    append(uri.escapeXml())
    append("</res></item></DIDL-Lite>")
}

internal fun String.escapeXml(): String {
    if (none { it == '&' || it == '<' || it == '>' || it == '"' || it == '\'' }) return this
    return buildString(length + 16) {
        for (char in this@escapeXml) {
            when (char) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(char)
            }
        }
    }
}
