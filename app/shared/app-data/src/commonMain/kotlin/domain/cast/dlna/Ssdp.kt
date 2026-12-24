/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.dlna

/**
 * SSDP 搜索报文的构造与应答解析.
 */
internal object Ssdp {
    const val MULTICAST_ADDRESS = "239.255.255.250"
    const val PORT = 1900

    const val MEDIA_RENDERER = "urn:schemas-upnp-org:device:MediaRenderer:1"
    const val AV_TRANSPORT = "urn:schemas-upnp-org:service:AVTransport:1"

    /**
     * 每轮搜索发出的目标. 有的设备只应答其中一种, 两种都发; 同一台设备的多个应答按 `LOCATION` 去重.
     */
    val SEARCH_TARGETS = listOf(MEDIA_RENDERER, AV_TRANSPORT)

    /**
     * @param mxSeconds 设备在这段时间内随机延迟后应答, 避免同时应答造成丢包.
     */
    fun searchRequest(searchTarget: String, mxSeconds: Int = 2): String = buildString {
        append("M-SEARCH * HTTP/1.1\r\n")
        append("HOST: ").append(MULTICAST_ADDRESS).append(':').append(PORT).append("\r\n")
        append("MAN: \"ssdp:discover\"\r\n")
        append("MX: ").append(mxSeconds).append("\r\n")
        append("ST: ").append(searchTarget).append("\r\n")
        append("\r\n")
    }

    /**
     * 解析搜索应答. 不是成功的应答 (例如其他控制点发出的 `M-SEARCH` 或设备的 `NOTIFY`), 或没有 `LOCATION` 时返回 `null`.
     */
    fun parseSearchResponse(text: String): SsdpSearchResponse? {
        val lines = text.lineSequence().iterator()
        if (!lines.hasNext()) return null
        val statusLine = lines.next().trim()
        // "HTTP/1.1 200 OK"
        val status = statusLine.split(' ').filter { it.isNotEmpty() }
        if (status.size < 2 || !status[0].startsWith("HTTP/", ignoreCase = true) || status[1] != "200") return null

        var location: String? = null
        var searchTarget: String? = null
        var usn: String? = null
        for (line in lines) {
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val value = line.substring(colon + 1).trim()
            when (line.substring(0, colon).trim().lowercase()) {
                "location" -> location = value
                "st" -> searchTarget = value
                "usn" -> usn = value
            }
        }
        if (location.isNullOrEmpty()) return null
        return SsdpSearchResponse(location, searchTarget, usn)
    }
}

/**
 * @param location 设备描述文档的地址.
 */
internal data class SsdpSearchResponse(
    val location: String,
    val searchTarget: String?,
    val usn: String?,
)
