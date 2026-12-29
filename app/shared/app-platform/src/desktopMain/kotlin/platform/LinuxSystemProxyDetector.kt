/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.platform

import io.ktor.http.Url
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds

/**
 * 应用使用一个全局代理地址。优先使用进程的环境变量，其次读取当前桌面的手动代理。
 * 多个协议分别配置时，优先选取 HTTPS 请求使用的代理。
 */
internal class LinuxSystemProxyDetector(
    private val env: Map<String, String> = System.getenv(),
    private val readGSettings: () -> String? = ::readGnomeProxySettings,
) : DesktopSystemProxyDetector() {
    override val refreshInterval = 30.seconds

    override fun detect(): SystemProxyInfo? {
        if ((env["no_proxy"] ?: env["NO_PROXY"])?.trim() == "*") return null
        for (key in listOf("https_proxy", "HTTPS_PROXY", "http_proxy", "HTTP_PROXY", "all_proxy", "ALL_PROXY")) {
            parseProxy(env[key])?.let { return it }
        }

        val desktop = sequenceOf("XDG_CURRENT_DESKTOP", "XDG_SESSION_DESKTOP", "DESKTOP_SESSION")
            .firstNotNullOfOrNull { env[it]?.takeIf(String::isNotBlank) }
            ?.lowercase()?.split(':').orEmpty()
        return try {
            when {
                "kde" in desktop || "plasma" in desktop || "plasmawayland" in desktop -> kdeProxy()
                "gnome" in desktop || "unity" in desktop || "x-cinnamon" in desktop -> gnomeProxy()
                else -> null
            }
        } catch (_: IOException) {
            null
        }
    }

    private fun kdeProxy(): SystemProxyInfo? {
        val configHome = env["XDG_CONFIG_HOME"]?.let(::File)?.takeIf { it.isAbsolute }
            ?: File(env["HOME"] ?: System.getProperty("user.home"), ".config")
        val file = configHome.resolve("kioslaverc")
        if (!file.isFile) return null
        val settings = file.useLines { lines ->
            lines.map(String::trim)
                .dropWhile { it != "[Proxy Settings]" }.drop(1)
                .takeWhile { !it.startsWith('[') }
                .filter { '=' in it }
                .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim().removeSurrounding("\"") }
        }
        if (settings["ProxyType"] != "1") return null

        // KIO 的端口分隔符可以是空格或冒号。
        return proxyProtocols.firstNotNullOfOrNull { protocol ->
            val value = settings[protocol + "Proxy"]?.replace(' ', ':')
            parseProxy(value, protocol)
        }
    }

    private fun gnomeProxy(): SystemProxyInfo? {
        val output = readGSettings() ?: return null
        val settings = output.lineSequence().mapNotNull { line ->
            val (key, value) = gsettingsEntry.matchEntire(line)?.destructured ?: return@mapNotNull null
            key to value.removeSurrounding("'")
        }.toMap()
        if (settings["mode"] != "manual") return null

        val protocols = if (settings["use-same-proxy"] == "true") {
            listOf("http", "https", "socks")
        } else {
            proxyProtocols
        }
        return protocols.firstNotNullOfOrNull { protocol ->
            val host = settings["$protocol host"]?.takeIf { it.isNotBlank() } ?: return@firstNotNullOfOrNull null
            val port = settings["$protocol port"]?.toIntOrNull() ?: return@firstNotNullOfOrNull null
            val address = if (':' in host && !host.startsWith('[')) "[$host]" else host
            parseProxy("$address:$port", protocol)
        }
    }
}

private val proxyProtocols = listOf("https", "http", "socks")
private val gsettingsEntry = Regex(
    """org\.gnome\.system\.proxy[. ](mode|use-same-proxy|(?:https?|socks) (?:host|port)) (.+)""",
)

private fun readGnomeProxySettings(): String? {
    val process = ProcessBuilder("gsettings", "list-recursively", "org.gnome.system.proxy")
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .start()
    try {
        // 启动时需要等待检测结果。读取输出的同时限制进程运行时间，避免过长的排除列表堵塞管道。
        process.onExit().orTimeout(1, TimeUnit.SECONDS).exceptionally { process.destroyForcibly() }
        val output = process.inputReader().use { it.readText() }
        return output.takeIf { process.waitFor() == 0 }
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        return null
    } finally {
        if (process.isAlive) process.destroyForcibly()
    }
}

private fun parseProxy(raw: String?, targetProtocol: String = "http"): SystemProxyInfo? {
    val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    // HTTPS 请求通常通过 HTTP 代理的 CONNECT 隧道传输。
    val defaultScheme = if (targetProtocol == "socks") "socks5" else "http"
    val hasScheme = "://" in value
    val uri = try {
        URI(if (hasScheme) value else "$defaultScheme://$value")
    } catch (_: URISyntaxException) {
        return null
    }
    val host = uri.host ?: return null
    if (uri.rawPath !in listOf("", "/") || uri.rawQuery != null || uri.rawFragment != null) return null
    val scheme = when (val scheme = uri.scheme.lowercase()) {
        "http", "https" -> scheme
        "socks", "socks5", "socks5h" -> "socks5"
        else -> return null
    }
    val port = when {
        uri.port in 1..65535 -> uri.port
        uri.port != -1 || !hasScheme || uri.rawAuthority.endsWith(':') -> return null
        scheme == "socks5" -> 1080
        scheme == "https" -> 443
        else -> 80
    }
    // 检测结果会显示在设置页和日志里，只保留协议、主机和端口。
    return SystemProxyInfo(Url("$scheme://$host:$port"))
}
