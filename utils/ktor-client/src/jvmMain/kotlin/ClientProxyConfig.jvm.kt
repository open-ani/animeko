/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.utils.ktor

import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.okhttp.OkHttpConfig
import io.ktor.http.HttpHeaders
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

actual fun HttpClientConfig<*>.proxy(config: ClientProxyConfig?) {
    @Suppress("UNCHECKED_CAST")
    (this as HttpClientConfig<HttpClientEngineConfig>).engine {
        if (config == null || this !is OkHttpConfig) {
            setProxy(config)
            return@engine
        }

        val target = ClientProxyConfigValidator.parseProxy(config.url)
        // Ktor 的固定代理会覆盖 OkHttp 的 ProxySelector，两者只配置一个。
        proxy = target.takeIf { config.bypassHosts.isEmpty() }
        config {
            if (config.bypassHosts.isNotEmpty()) {
                proxySelector(BypassProxySelector(target, config.bypassHosts))
            }
            val authorization = config.authorization
            if (target.type() == Proxy.Type.HTTP && authorization != null) {
                // 认证仅作用于代理的 407 响应和 CONNECT 握手，直连和隧道内的请求不携带凭据。
                proxyAuthenticator { route, response ->
                    val request = response.request
                    if (route?.proxy != target ||
                        (request.url.isHttps && request.method != "CONNECT") ||
                        request.header(HttpHeaders.ProxyAuthorization) != null
                    ) {
                        null
                    } else {
                        request.newBuilder().header(HttpHeaders.ProxyAuthorization, authorization).build()
                    }
                }
            }
        }
    }
}

/**
 * 访问 [host] 的 [port] 是否命中 [ClientProxyConfig.bypassHosts], 即不使用代理.
 *
 * @param host 域名或 IP 地址, IPv6 地址不带方括号.
 */
fun ClientProxyConfig.bypassesProxy(host: String, port: Int): Boolean = BypassRules(bypassHosts).matches(host, port)

internal class BypassProxySelector(
    private val proxy: Proxy,
    bypassHosts: List<String>,
) : ProxySelector() {
    private val rules = BypassRules(bypassHosts)

    override fun select(uri: URI): List<Proxy> {
        val host = uri.host?.removeSurrounding("[", "]") ?: return listOf(proxy)
        val port = if (uri.port != -1) uri.port else if (uri.scheme == "https") 443 else 80
        return if (rules.matches(host, port)) listOf(Proxy.NO_PROXY) else listOf(proxy)
    }

    override fun connectFailed(uri: URI, sa: SocketAddress, ioe: IOException) = Unit
}

private class BypassRules(bypassHosts: List<String>) {
    private val rules = bypassHosts.mapNotNull { parseBypassRule(it.trim().lowercase()) }

    fun matches(host: String, port: Int): Boolean {
        val normalizedHost = host.trimEnd('.').lowercase()
        return rules.any { it(normalizedHost, port) }
    }
}

private typealias BypassRule = (host: String, port: Int) -> Boolean

private fun parseBypassRule(value: String): BypassRule? {
    if (value == "*") return { _, _ -> true }
    if (value == "<local>") return { host, _ -> '.' !in host && ':' !in host }

    val hasPort = "]:" in value || value.count { it == ':' } == 1
    val port = if (hasPort) value.substringAfterLast(':').toIntOrNull() ?: return null else null
    val address = if (hasPort) value.substringBeforeLast(':') else value
    val host = address.substringBefore('/').removeSurrounding("[", "]").trimEnd('.')
    val ip = host.ipBytes()
    if (ip != null) {
        val bits = if ('/' in address) address.substringAfter('/').toIntOrNull() ?: return null else ip.size * 8
        if (bits !in 0..ip.size * 8) return null
        return { candidate, candidatePort ->
            (port == null || candidatePort == port) && candidate.ipBytes()?.matchesPrefix(ip, bits) == true
        }
    }
    val domain = host.removePrefix("*.").removePrefix(".")
    if (domain.isEmpty() || '/' in address || ':' in domain || '*' in domain) return null
    return { candidate, candidatePort ->
        (port == null || candidatePort == port) && (candidate == domain || candidate.endsWith(".$domain"))
    }
}

// 仅解析数字地址。代理负责解析的域名不能在这里触发本地 DNS 查询。
private fun String.ipBytes(): ByteArray? {
    if (':' !in this && (count { it == '.' } != 3 || any { it != '.' && it !in '0'..'9' })) return null
    return try {
        InetAddress.getByName(this).address
    } catch (_: IOException) {
        null
    }
}

private fun ByteArray.matchesPrefix(network: ByteArray, bits: Int): Boolean =
    size == network.size && indices.all { index ->
        val mask = (0xff shl (8 - (bits - index * 8).coerceIn(0, 8))) and 0xff
        (this[index].toInt() xor network[index].toInt()) and mask == 0
    }
