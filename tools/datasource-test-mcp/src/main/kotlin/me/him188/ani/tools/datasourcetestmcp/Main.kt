/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.tools.datasourcetestmcp

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.BrowserUserAgent
import io.ktor.client.plugins.HttpRedirect
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json
import me.him188.ani.app.domain.foundation.WebSourceIdentityFeatureHandler
import me.him188.ani.app.domain.mediasource.web.DefaultSelectorMediaSourceEngine
import me.him188.ani.app.domain.mediasource.web.captcha.WebSourceCookieJar
import me.him188.ani.app.domain.mediasource.web.captcha.WebSourceIdentityRegistry
import me.him188.ani.tools.datasourcetestmcp.captcha.WebSourceSession
import me.him188.ani.tools.datasourcetestmcp.info.AniInfoService
import me.him188.ani.tools.datasourcetestmcp.mcp.McpRequestHandler
import me.him188.ani.tools.datasourcetestmcp.mcp.buildToolRegistrations
import me.him188.ani.tools.datasourcetestmcp.mcp.runHttpMcpServer
import me.him188.ani.tools.datasourcetestmcp.resolver.WebViewVideoResolverEngine
import me.him188.ani.tools.datasourcetestmcp.selector.SelectorEngineService
import me.him188.ani.tools.datasourcetestmcp.source.DataSourceRegistry
import me.him188.ani.tools.datasourcetestmcp.source.SourceMatchService
import me.him188.ani.tools.datasourcetestmcp.source.SourceTestService
import me.him188.ani.tools.datasourcetestmcp.video.M3u8AdAnalyzer
import me.him188.ani.tools.datasourcetestmcp.video.MpvVideoAnalyzer
import me.him188.ani.tools.datasourcetestmcp.video.VideoProbe
import me.him188.ani.tools.datasourcetestmcp.video.VideoService
import me.him188.ani.utils.ktor.asScopedHttpClient
import kotlin.time.Duration.Companion.seconds

private const val DEFAULT_HOST = "127.0.0.1"
private const val DEFAULT_PORT = 8264

fun main(args: Array<String>) {
    val host = cliOption(args, "--host") ?: DEFAULT_HOST
    val port = cliOption(args, "--port")?.toIntOrNull() ?: DEFAULT_PORT

    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        prettyPrint = true
    }

    // web 数据源的统一身份: 浏览器解完验证码收集到的 cookie / UA 都落到这两处,
    // 必须先于 HttpClient 建立, 才能作为 client 的 cookie 存储注入
    val webSourceCookieJar = WebSourceCookieJar()
    val webSourceIdentityRegistry = WebSourceIdentityRegistry()

    val client = HttpClient(OkHttp) {
        install(ContentNegotiation) {
            json(json)
        }
        install(HttpRequestRetry) {
            maxRetries = 1
            delayMillis { 1_000 }
        }
        install(HttpCookies) {
            storage = webSourceCookieJar
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 300.seconds.inWholeMilliseconds
            connectTimeoutMillis = 30.seconds.inWholeMilliseconds
            // Ani API 搜索接口冷启动可能需要 40s+
            socketTimeoutMillis = 90.seconds.inWholeMilliseconds
        }
        BrowserUserAgent()
        followRedirects = true
        install(HttpRedirect) {
            checkHttpMethod = false
            allowHttpsDowngrade = true
        }
        expectSuccess = true
    }
    // cf_clearance 等 cookie 绑定 UA: 已解决的 host 用浏览器的真实 UA 发后续 HTTP 请求
    WebSourceIdentityFeatureHandler.applyToClient(client, webSourceIdentityRegistry)

    client.use { client ->
        val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val scopedClient = client.asScopedHttpClient()
        val resolver = WebViewVideoResolverEngine()
        val probe = VideoProbe(client)

        val webSourceSession = WebSourceSession(
            client = scopedClient,
            cookieJar = webSourceCookieJar,
            identityRegistry = webSourceIdentityRegistry,
            backgroundScope = backgroundScope,
        )

        val aniInfoService = AniInfoService(client)
        val selectorEngineService = SelectorEngineService(
            engine = DefaultSelectorMediaSourceEngine(scopedClient),
            webSource = webSourceSession,
            aniInfoService = aniInfoService,
            json = json,
            resolver = resolver,
            probe = probe,
        )
        val videoService = VideoService(
            probe = probe,
            analyzer = MpvVideoAnalyzer(),
            adAnalyzer = M3u8AdAnalyzer(client),
        )
        val dataSourceRegistry = DataSourceRegistry(scopedClient, webSourceSession.sessionManager)
        val sourceTestService = SourceTestService(
            httpClient = client,
            registry = dataSourceRegistry,
            json = json,
            resolver = resolver,
            probe = probe,
        )
        val sourceMatchService = SourceMatchService(client, dataSourceRegistry, json)

        val handler = McpRequestHandler(
            registrations = buildToolRegistrations(
                json = json,
                aniInfoService = aniInfoService,
                selectorEngineService = selectorEngineService,
                videoService = videoService,
                sourceTestService = sourceTestService,
                sourceMatchService = sourceMatchService,
            ),
            json = json,
        )
        println("animeko-datasource-test-mcp: starting HTTP MCP server at http://$host:$port/mcp")
        runHttpMcpServer(host = host, port = port, handler = handler)
    }
}

/** 支持 `--port 8264` 与 `--port=8264` 两种写法 */
private fun cliOption(args: Array<String>, name: String): String? {
    args.forEachIndexed { index, arg ->
        if (arg == name) return args.getOrNull(index + 1)
        if (arg.startsWith("$name=")) return arg.substringAfter('=')
    }
    return null
}
