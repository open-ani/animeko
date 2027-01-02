/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.foundation

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.call.HttpClientCall
import io.ktor.client.call.save
import io.ktor.client.plugins.BrowserUserAgent
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.SendCountExceedException
import io.ktor.client.plugins.Sender
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.plugins.auth.Auth
import io.ktor.client.plugins.auth.providers.BearerTokens
import io.ktor.client.plugins.auth.providers.bearer
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.plugin
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.encodedPath
import io.ktor.util.appendIfNameAbsent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.io.IOException
import me.him188.ani.app.platform.getAniUserAgent
import me.him188.ani.utils.coroutines.Symbol
import me.him188.ani.utils.coroutines.runCatchingCancellable
import me.him188.ani.utils.ktor.engineMaxRequestsPerHost
import me.him188.ani.utils.ktor.userAgent
import me.him188.ani.utils.logging.debug
import me.him188.ani.utils.logging.logger
import kotlin.coroutines.cancellation.CancellationException
import kotlin.jvm.JvmField


/**
 * @param V type of the feature value.
 */ // stable equals required
data class ScopedHttpClientFeatureKey<V>(
    // must be unique
    val id: String,
)

/**
 * 用于在 [HttpClientProvider] 构造新的 [HttpClient] 时，根据请求的 [ScopedHttpClientFeatureKeyValue] 来配置 [HttpClient] 的特性.
 *
 * 有两个 [applyToConfig] 方法，接受 [HttpClientConfig] 参数的会被优先调用.
 * 待所有 [handler][ScopedHttpClientFeatureHandler] 的 [applyToConfig] 方法调用完毕后，
 * 才会分别调用它们的 [applyToClient] 方法.
 */
abstract class ScopedHttpClientFeatureHandler<V>(
    val key: ScopedHttpClientFeatureKey<V>,
) {
    /**
     * 如果这个 feature 是在 client 之前就可以设置 (修改 [HttpClientConfig]), 则应该重写这个方法.
     */
    open fun applyToConfig(config: HttpClientConfig<*>, value: V) {}

    /**
     * 如果这个 feature 是在 client 创建后才可以设置, 则应该重写这个方法.
     */
    open fun applyToClient(client: HttpClient, value: V) {}
}

/**
 * 为一个特性 [this] 指定一个值.
 * @see HttpClientProvider.get
 */
fun <T> ScopedHttpClientFeatureKey<T>.withValue(value: T): ScopedHttpClientFeatureKeyValue<T> =
    ScopedHttpClientFeatureKeyValue.create(this, value)

/**
 * 为一个特性 [key] 指定的值.
 * @see HttpClientProvider.get
 */
@ConsistentCopyVisibility
data class ScopedHttpClientFeatureKeyValue<V> private constructor(
    val key: ScopedHttpClientFeatureKey<V>,
    internal val value: Any?,
) {
    companion object {
        /**
         * 为 [key] 指定值为 [value].
         */
        fun <V> create(
            key: ScopedHttpClientFeatureKey<V>,
            value: V,
        ): ScopedHttpClientFeatureKeyValue<V> {
            require(value != FEATURE_NOT_SET) { "Value must not be FEATURE_NOT_SET" }
            return ScopedHttpClientFeatureKeyValue(key, value)
        }

        /**
         * 为 [key] 采用默认值.
         */
        fun <V> createNotSet(key: ScopedHttpClientFeatureKey<V>): ScopedHttpClientFeatureKeyValue<V> {
            return ScopedHttpClientFeatureKeyValue(key, FEATURE_NOT_SET)
        }
    }
}

@JvmField
internal val FEATURE_NOT_SET = Symbol("NOT_REQUESTED")


// region UserAgent
val UserAgentFeature = ScopedHttpClientFeatureKey<ScopedHttpClientUserAgent>("UserAgent")

object UserAgentFeatureHandler :
    ScopedHttpClientFeatureHandler<ScopedHttpClientUserAgent>(UserAgentFeature) {
    override fun applyToConfig(config: HttpClientConfig<*>, value: ScopedHttpClientUserAgent) {
        when (value) {
            ScopedHttpClientUserAgent.ANI -> config.userAgent(getAniUserAgent())
            ScopedHttpClientUserAgent.BROWSER -> config.BrowserUserAgent()

            ScopedHttpClientUserAgent.NONE -> {}
        }
    }
}

enum class ScopedHttpClientUserAgent {
    ANI,
    BROWSER,
    // The SDK supplies its own User-Agent; the plugin appends another value and breaks PikPak captcha.
    NONE
}

// endregion

/**
 * 用 [Auth] 插件给请求加上 bearer token. 收到 401 时由 [Auth] 调用 `onRefresh`, 拿到新 token 后重发一次.
 * 其他失败的响应原样交给调用方: 上传图片、发评论等请求重发会被重复执行, 并消耗用户在服务器上的频率限制.
 */
abstract class AbstractBearerTokenHandler(
    key: ScopedHttpClientFeatureKey<Boolean>,
    private val bearerToken: Flow<String?>,
    private val onRefresh: suspend () -> BearerTokens?,
) : ScopedHttpClientFeatureHandler<Boolean>(key) {
    override fun applyToConfig(config: HttpClientConfig<*>, value: Boolean) {
        if (!value) return
        config.install(Auth) {
            bearer {
                loadTokens {
                    bearerToken.first()?.let {
                        BearerTokens(it, "")
                    }
                }

                refreshTokens {
                    onRefresh()
                }
            }
        }
    }
}

// region UseBangumiToken = ScopedHttpClientFeatureKey<Boolean>("UseBangumiToken")
val UseAniTokenFeature = ScopedHttpClientFeatureKey<Boolean>("UseAniToken")

class UseAniTokenFeatureHandler(
    bearerToken: Flow<String?>,
    onRefresh: suspend () -> BearerTokens?,
) : AbstractBearerTokenHandler(UseAniTokenFeature, bearerToken, onRefresh)

// endregion


typealias DistributionChannelProvider = () -> String?

abstract class AbstractDistributionChannelHandler(
    key: ScopedHttpClientFeatureKey<DistributionChannelProvider>,
    private val defaultProvider: () -> String,
) : ScopedHttpClientFeatureHandler<DistributionChannelProvider>(key) {
    override fun applyToConfig(config: HttpClientConfig<*>, value: DistributionChannelProvider) {
        config.defaultRequest {
            headers.appendIfNameAbsent(HEADER_DISTRO_CHANNEL, value.invoke() ?: defaultProvider())
        }
    }

    companion object {
        const val HEADER_DISTRO_CHANNEL = "X-Ani-Distro-Channel"
    }
}

// region DistributionChannelFeature
val DistributionChannelFeature = ScopedHttpClientFeatureKey<DistributionChannelProvider>("DistributionChannel")

class DistributionChannelFeatureHandler(defaultProvider: () -> String) :
    AbstractDistributionChannelHandler(DistributionChannelFeature, defaultProvider)

// endregion

// region AniInstallIdFeature
/**
 * 在发往 Ani 服务器的请求上附加本机安装 ID ([AniInstallIdFeatureHandler.HEADER_INSTALL_ID]).
 * 只应对访问 Ani 服务器的 client 启用.
 */
val AniInstallIdFeature = ScopedHttpClientFeatureKey<Boolean>("AniInstallId")

/**
 * 实现 [AniInstallIdFeature]. 只给 host 为 [ServerListFeatureConfig.MAGIC_ANI_SERVER_HOST] 的请求加 header,
 * 即使启用了此特性的 client 被用来请求其他网站, 安装 ID 也不会发出去.
 *
 * @param installId 当前的安装 ID. 每个请求都会调用, 必须不阻塞; 返回 `null` 时不加 header.
 */
class AniInstallIdFeatureHandler(
    private val installId: () -> String?,
) : ScopedHttpClientFeatureHandler<Boolean>(AniInstallIdFeature) {
    internal val plugin = createClientPlugin("AniInstallId") {
        onRequest { request, _ ->
            // ServerListFeature 在发送阶段才把 MAGIC_ANI_SERVER 替换成真实地址, 这里看到的还是 MAGIC host
            if (!request.url.host.equals(ServerListFeatureConfig.MAGIC_ANI_SERVER_HOST, ignoreCase = true)) {
                return@onRequest
            }
            val id = installId() ?: return@onRequest
            request.headers.appendIfNameAbsent(HEADER_INSTALL_ID, id)
        }
    }

    override fun applyToConfig(config: HttpClientConfig<*>, value: Boolean) {
        if (value) config.install(plugin)
    }

    companion object {
        const val HEADER_INSTALL_ID = "X-Ani-Install-Id"
    }
}

// endregion

// region ServerListFeature
/**
 * 自动替换请求中的 host, 使用多个 URL 重试.
 */
val ServerListFeature = ScopedHttpClientFeatureKey<ServerListFeatureConfig>("ServerList")

data class ServerListFeatureConfig(
    val aniServerRules: AniServerRule?,
) {
    data class AniServerRule(
        /**
         * 如果请求的 host 为其中任何一个, 则替换为 ani 服务器地址, 并依次重试.
         */
        val hostMatches: Set<String>,
    ) {
        init {
            require(hostMatches.isNotEmpty()) { "hostMatches must not be empty" }
        }
    }

    companion object {
        const val MAGIC_ANI_SERVER_HOST = "MAGIC_ANI_SERVER"
        const val MAGIC_ANI_SERVER = "https://$MAGIC_ANI_SERVER_HOST/"

        val Default = ServerListFeatureConfig(
            aniServerRules = AniServerRule(
                hostMatches = setOf(MAGIC_ANI_SERVER_HOST),
            ),
        )
    }
}

data class ServerListFeatureHandler(
    private val aniServerUrls: Flow<List<Url>>,
) : ScopedHttpClientFeatureHandler<ServerListFeatureConfig>(ServerListFeature) {
    // Sticky selection state: remembers the last successful server index for the
    // current list of servers. Reset when the server list changes (by signature).
    private data class SelectionState(val signature: Int, val index: Int)

    private val selectionState = kotlinx.atomicfu.atomic<SelectionState?>(null)
    override fun applyToClient(client: HttpClient, value: ServerListFeatureConfig) {
        client.plugin(HttpSend).intercept { request ->
            value.aniServerRules?.let { rule ->
                handleAniRule(rule, request)
            }?.let {
                return@intercept it
            }

            execute(request)
        }
    }

    /**
     * @return non-null if this rule is applied, which means further processing is NOT needed.
     * Returns `null` if the request does not match this rule, so further handling is needed.
     */
    private suspend fun Sender.handleAniRule(
        rule: ServerListFeatureConfig.AniServerRule,
        request: HttpRequestBuilder
    ): HttpClientCall? {
        if (rule.hostMatches.isEmpty() || rule.hostMatches.none { request.url.host.startsWith(it) }) {
            return null
        }

        val urls = aniServerUrls.first()
        if (urls.isEmpty()) {
            error("No server URL to try for ani server request")
        }

        // compute a signature for the current server list to know when to reset stickiness
        val signature = urls.joinToString("|") { it.toString() }.hashCode()

        // determine starting index using sticky selection
        val startIndex = selectionState.value
            .takeIf { it != null && it.signature == signature && it.index in urls.indices }
            ?.index ?: 0

        val isDanmakuPost = request.method == HttpMethod.Post && DANMAKU_POST_PATH.matches(request.url.encodedPath)
        var lastCall: HttpClientCall? = null
        // iterate servers in cyclic order starting from startIndex
        for (i in urls.indices) {
            val index = (startIndex + i) % urls.size // 从上次成功的 index 开始
            val serverUrl = urls[index]
            replaceUrl(request.url, serverUrl)

            if (lastCall != null) { // 第二个请求了, 就开始打日志
                logger.debug { "Trying alternative server $serverUrl for request ${request.url}" }
            }
            val thisCall = try {
                // HttpCallValidator 在所有 HttpSend 拦截器的外层, 即使 expectSuccess 为 true, 4xx/5xx 在这里也是正常返回的响应
                val call = execute(request)
                // 地址切换与发送结果都要检查弹幕错误正文，保留它供两处读取。
                if (isDanmakuPost && call.response.status in DANMAKU_ERRORS_WITH_MESSAGE) call.save() else call
            } catch (e: CancellationException) {
                throw e // don't prevent cancellation
            } catch (e: ClientRequestException) {
                // client error, don't retry
                throw e
            } catch (_: ResponseException) {
                continue // server error try next server
            } catch (_: IOException) {
                continue // try next server
            }
            lastCall = thisCall

            val status = thisCall.response.status
            if (status.value in 100..399 || status in FINAL_ERROR_STATUSES ||
                thisCall.response.headers.contains(ERROR_CODE_HEADER) ||
                (isDanmakuPost && thisCall.response.isDanmakuRejection())
            ) {
                // the server is reachable: remember the index for next time
                selectionState.value = SelectionState(signature, index)
                return thisCall
            } else {
                // failed
                continue // try next server
            }
        }

        // all servers failed, return the last failure (for exception and logging)
        return lastCall ?: throw IOException(
            "All servers failed for request ${request.url}. Tried: " +
                    "\n${urls.joinToString("\n")}",
        )
    }

    private val logger = logger<ServerListFeatureHandler>()

    internal companion object {
        private val DANMAKU_POST_PATH = Regex("""/v1/danmaku/[0-9]+|/v2/danmaku/episodes/[0-9]+/ani""")

        /**
         * Ani 服务器按业务规则给出的错误: 冲突 (409)、请求内容不被接受 (422) 和请求过于频繁 (429). 收到时直接返回, 不换服务器.
         *
         * 所有服务器地址都通向同一个后端, 换一个地址只会得到同样的回答, 而上传图片、发评论等请求会被重复执行,
         * 并消耗用户在服务器上的频率限制, 后面的请求因此被限流, 调用方就看不到第一次响应里的错误码.
         *
         * 代理或 CDN 可能用 400、403、404、413 等回应. 弹幕发送通过 [isDanmakuRejection] 识别业务拒绝, 其余情况换地址.
         */
        internal val FINAL_ERROR_STATUSES = setOf(
            HttpStatusCode.Conflict,
            HttpStatusCode.UnprocessableEntity,
            HttpStatusCode.TooManyRequests,
        )

        /**
         * Ani 服务器在业务错误的响应上带的错误码. 带这个头的响应来自后端本身而不是某个地址前面的代理, 无论状态码是什么都直接返回,
         * 例如图片处理服务暂时不可用时的 503.
         */
        internal const val ERROR_CODE_HEADER = "X-Ani-Error-Code"

        // for testing
        internal fun replaceUrl(urlBuilder: URLBuilder, newServerUrl: Url) {
            // Apply server URL to request
            urlBuilder.protocol = newServerUrl.protocol
            urlBuilder.host = newServerUrl.host
            urlBuilder.port = newServerUrl.port
            urlBuilder.encodedUser = newServerUrl.encodedUser
            urlBuilder.encodedPassword = newServerUrl.encodedPassword
        }
    }
}

private val DANMAKU_ERRORS_WITH_MESSAGE = setOf(
    HttpStatusCode.BadRequest, HttpStatusCode.Forbidden, HttpStatusCode.NotFound,
)

/**
 * 弹幕接口在校验内容前就会计入发送限额. 没有业务错误码时, 按服务端的纯文本错误识别业务拒绝.
 * 代理也可能返回相同的状态码, 甚至带 X-Request-Id, 此时仍应尝试其他地址.
 */
internal suspend fun HttpResponse.isDanmakuRejection(): Boolean {
    if (headers.contains(ServerListFeatureHandler.ERROR_CODE_HEADER) || status.value == 441) return true
    if (status !in DANMAKU_ERRORS_WITH_MESSAGE) return false
    val message = runCatchingCancellable { bodyAsText().trim() }.getOrNull() ?: return false
    return when (status) {
        HttpStatusCode.BadRequest -> message == "Danmaku content is not allowed" ||
                message.startsWith("Danmaku is too long,") || message == "Invalid episodeId"
        HttpStatusCode.Forbidden -> message.startsWith("HTTP 403: User is suspended until ")
        HttpStatusCode.NotFound -> message == "Episode not found"
        else -> false
    }
}

// endregion


// region ConvertSendCountExceedExceptionFeature

val ConvertSendCountExceedExceptionFeature = ScopedHttpClientFeatureKey<Boolean>("ConvertSendCountExceedException")

data object ConvertSendCountExceedExceptionFeatureHandler : ScopedHttpClientFeatureHandler<Boolean>(
    ConvertSendCountExceedExceptionFeature,
) {
    override fun applyToClient(client: HttpClient, value: Boolean) {
        if (!value) return
        client.plugin(HttpSend).intercept { request ->
            try {
                execute(request)
            } catch (e: SendCountExceedException) {
                throw IOException("Send count exceeded for url ${request.url}, see cause", e)
            }
        }
    }
}

// endregion

// region EngineDispatcherFeature

/** 引擎调度器参与客户端池的匹配. 调用方应复用同一实例, 让同一用途的请求共享连接和并发额度. */
val EngineDispatcherFeature = ScopedHttpClientFeatureKey<CoroutineDispatcher>("EngineDispatcher")

data object EngineDispatcherFeatureHandler : ScopedHttpClientFeatureHandler<CoroutineDispatcher>(EngineDispatcherFeature) {
    override fun applyToConfig(config: HttpClientConfig<*>, value: CoroutineDispatcher) {
        config.engine { dispatcher = value }
    }
}

// endregion

// region MaxRequestsPerHostFeature

/**
 * 引擎对单个 host 的并发请求上限. 用于需要对同一源站同时发出大量短请求的调用方, 例如 HLS 时间戳探测.
 *
 * 只作用于带这个特性借出的 client. 共享的默认 client 保持引擎默认值, 否则全应用对每个源站的并发都会跟着变.
 */
val MaxRequestsPerHostFeature = ScopedHttpClientFeatureKey<Int>("MaxRequestsPerHost")

data object MaxRequestsPerHostFeatureHandler : ScopedHttpClientFeatureHandler<Int>(MaxRequestsPerHostFeature) {
    override fun applyToConfig(config: HttpClientConfig<*>, value: Int) {
        config.engineMaxRequestsPerHost(value)
    }
}

// endregion
