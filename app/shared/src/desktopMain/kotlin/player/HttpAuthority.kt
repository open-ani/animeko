/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.player

/**
 * http(s) 地址里的主机与端口.
 *
 * 媒体地址来自网页, 可能有 [io.ktor.http.Url] 或 [java.net.URI] 不接受而播放器接受的内容 (例如单独的 `%`, 主机名里的下划线),
 * 所以只取这一部分, 不解析路径和参数.
 *
 * @param host IPv6 地址不带方括号.
 */
internal data class HttpAuthority(val host: String, val port: Int) {
    companion object {
        /**
         * @return 不是 http(s) 地址, 或没有有效的主机和端口时返回 `null`.
         */
        fun parse(url: String): HttpAuthority? {
            val defaultPort = when (url.substringBefore("://", missingDelimiterValue = "").lowercase()) {
                "http" -> 80
                "https" -> 443
                else -> return null
            }
            val authority = url.substringAfter("://")
                .substringBefore('/').substringBefore('?').substringBefore('#')
                .substringAfterLast('@') // 用户名和密码
            return parse(authority, defaultPort)
        }

        /**
         * 解析 `host:port`. 没有写端口时使用 [defaultPort].
         */
        fun parse(authority: String, defaultPort: Int?): HttpAuthority? {
            val isIpv6 = authority.startsWith('[')
            val host = if (isIpv6) authority.substringBefore(']').drop(1) else authority.substringBefore(':')
            val rest = if (isIpv6) authority.substringAfter(']', missingDelimiterValue = "") else authority.drop(host.length)
            val port = when {
                rest.isEmpty() || rest == ":" -> defaultPort
                rest.startsWith(':') -> rest.drop(1).toIntOrNull()
                else -> null
            }
            if (host.isEmpty() || port == null || port !in 1..65535) return null
            return HttpAuthority(host, port)
        }
    }
}
