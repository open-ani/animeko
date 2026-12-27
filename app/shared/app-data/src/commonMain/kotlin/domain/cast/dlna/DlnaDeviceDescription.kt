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
     * @param location 取得 [xml] 的地址, 文档里的相对地址以它为基准 (文档声明了 `URLBase` 时以后者为准;
     * `URLBase` 不是 HTTP 地址时当它没有声明).
     */
    fun parse(xml: String, location: String): CastDevice? {
        val document = try {
            Xml.parse(xml)
        } catch (_: Exception) {
            return null
        }
        val host = httpHostOf(location) ?: return null
        val baseUrl = document.getElementsByTag("URLBase").firstOrNull()?.text()?.trim()
            ?.takeIf { isHttpUrl(it) }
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
        if (!isHttpUrl(url)) return null
        return runCatching { Url(url).host }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    private fun isHttpUrl(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)

    /**
     * 把描述文档里的地址 [url] 相对于 [baseUrl] 解析为绝对地址.
     *
     * 不交给通用的 URI 解析: 设备给出的相对地址不一定是合法的 URI 引用. 一类常见的接收端的控制地址形如
     * `_urn:schemas-upnp-org:service:AVTransport_control`, 第一段里带着冒号, 按规范得写成 `./_urn:…` 才算相对地址,
     * 通用的解析要么拒绝它, 要么把冒号之前当成协议. 所以这里只把以 `http://` 或 `https://` 开头的当作绝对地址,
     * 其余的一律相对于 [baseUrl].
     *
     * @param baseUrl 一个 HTTP 地址.
     */
    internal fun resolveUrl(baseUrl: String, url: String): String {
        if (isHttpUrl(url)) return url
        val pathStart = baseUrl.indexOf('/', baseUrl.indexOf("://") + 3)
        val origin = (if (pathStart < 0) baseUrl else baseUrl.substring(0, pathStart))
            .substringBefore('?').substringBefore('#')
        val basePath = if (pathStart < 0) "/" else baseUrl.substring(pathStart).substringBefore('?').substringBefore('#')

        val pathEnd = url.indexOfFirst { it == '?' || it == '#' }.let { if (it < 0) url.length else it }
        val path = url.substring(0, pathEnd)
        val combined = when {
            path.isEmpty() -> basePath
            path.startsWith("/") -> path
            else -> basePath.substringBeforeLast('/') + "/" + path
        }

        // 去掉 "." 与 ".." 段. 设备上的 HTTP 服务多半不会替调用方规整路径
        val parts = combined.split('/')
        val segments = ArrayList<String>(parts.size)
        for ((index, part) in parts.withIndex()) {
            when (part) {
                "." -> if (index == parts.lastIndex) segments += ""
                ".." -> {
                    // 第一个元素是开头的 "/" 之前的空串, 不能越过它
                    if (segments.size > 1) segments.removeAt(segments.lastIndex)
                    if (index == parts.lastIndex) segments += ""
                }

                else -> segments += part
            }
        }
        return origin + segments.joinToString("/") + url.substring(pathEnd)
    }

    private fun List<Element>.findService(name: String, baseUrl: String): DlnaService? {
        for (service in this) {
            val type = service.directChildText("serviceType") ?: continue
            if (!type.contains(":service:$name:", ignoreCase = true)) continue
            val controlUrl = resolveUrl(baseUrl, service.directChildText("controlURL") ?: continue)
            // 发不出请求的地址不留给调用动作的一方: 那里的失败一律当作设备不可达
            if (runCatching { Url(controlUrl) }.isFailure) continue
            return DlnaService(type, controlUrl)
        }
        return null
    }

    private fun Element.directChild(tag: String): Element? =
        children().firstOrNull { it.tagName().equals(tag, ignoreCase = true) }

    private fun Element.directChildText(tag: String): String? =
        directChild(tag)?.text()?.trim()?.takeIf { it.isNotEmpty() }
}
