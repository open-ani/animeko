/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.dlna

import io.ktor.http.Url
import me.him188.ani.app.domain.cast.CastDevice
import me.him188.ani.app.domain.cast.DlnaService
import me.him188.ani.app.domain.media.hls.resolveHlsUri
import me.him188.ani.utils.xml.Element
import me.him188.ani.utils.xml.Xml

/**
 * 解析 UPnP 设备描述文档.
 */
internal object DlnaDeviceDescription {
    /**
     * 从设备描述中找出能接收投屏的设备, 即带有 AVTransport 服务的那个 (根设备或它的内嵌设备).
     * 文档无法解析或没有这样的设备时返回 `null`.
     *
     * @param location 取得 [xml] 的地址, 文档里的相对地址以它为基准 (文档声明了 `URLBase` 时以后者为准).
     */
    fun parse(xml: String, location: String): CastDevice? {
        val document = try {
            Xml.parse(xml)
        } catch (_: Exception) {
            return null
        }
        val host = httpHostOf(location) ?: return null
        val baseUrl = document.getElementsByTag("URLBase").firstOrNull()?.text()?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: location

        for (device in document.getElementsByTag("device")) {
            val services = device.directChild("serviceList")?.children().orEmpty()
                .filter { it.tagName().equals("service", ignoreCase = true) }
            val avTransport = services.findService("AVTransport", baseUrl) ?: continue
            val udn = device.directChildText("UDN") ?: continue
            val manufacturer = device.directChildText("manufacturer")
            val modelName = device.directChildText("modelName")
            return CastDevice(
                id = udn,
                name = device.directChildText("friendlyName") ?: modelName ?: host,
                model = listOfNotNull(manufacturer, modelName?.takeUnless { it == manufacturer })
                    .joinToString(" ")
                    .takeIf { it.isNotEmpty() },
                host = host,
                avTransport = avTransport,
                renderingControl = services.findService("RenderingControl", baseUrl),
            )
        }
        return null
    }

    /** [url] 是 HTTP 地址时返回它的主机. [Url] 对不成地址的输入也会给出一个默认主机, 所以先检查协议. */
    private fun httpHostOf(url: String): String? {
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            return null
        }
        return runCatching { Url(url).host }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    private fun List<Element>.findService(name: String, baseUrl: String): DlnaService? {
        for (service in this) {
            val type = service.directChildText("serviceType") ?: continue
            if (!type.contains(":service:$name:", ignoreCase = true)) continue
            val controlUrl = service.directChildText("controlURL") ?: continue
            return DlnaService(type, resolveHlsUri(baseUrl, controlUrl))
        }
        return null
    }

    private fun Element.directChild(tag: String): Element? =
        children().firstOrNull { it.tagName().equals(tag, ignoreCase = true) }

    private fun Element.directChildText(tag: String): String? =
        directChild(tag)?.text()?.trim()?.takeIf { it.isNotEmpty() }
}
