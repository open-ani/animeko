/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.bilibili

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.BrowserUserAgent
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.request
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import me.him188.ani.utils.coroutines.IO_
import me.him188.ani.utils.ktor.getPlatformKtorEngine
import kotlin.coroutines.CoroutineContext

/**
 * 调用哔哩哔哩网页端的接口: 扫码登录与读取自己的追番列表. 一次导入使用一个实例, 用完 [close].
 *
 * 这些接口没有公开文档, 字段含义来自网页端的实际响应. 登录得到的 Cookie 只保存在 [BilibiliSession] 中, 不写入磁盘.
 * [httpClient] 不能安装 `HttpCookies`: 它会把登录 Cookie 留在客户端里, 还会按自己的编码重新拼接 `Cookie` 头,
 * 见 [createBilibiliHttpClient].
 */
class BilibiliClient(
    private val httpClient: HttpClient,
    private val ioDispatcher: CoroutineContext = Dispatchers.IO_,
) : AutoCloseable {
    override fun close() {
        httpClient.close()
    }

    /**
     * 生成一个登录二维码. 二维码约 3 分钟后失效.
     */
    suspend fun generateLoginQrCode(): BilibiliLoginQrCode = withContext(ioDispatcher) {
        val response = getJson<QrCodeData>("$PASSPORT/x/passport-login/web/qrcode/generate")
        val data = response.requireData()
        BilibiliLoginQrCode(url = data.url, key = data.qrcodeKey)
    }

    /**
     * 查询二维码的扫码状态. 用户在 App 中确认后返回 [BilibiliLoginPollResult.Confirmed].
     */
    suspend fun pollLoginQrCode(key: String): BilibiliLoginPollResult = withContext(ioDispatcher) {
        val httpResponse = httpClient.get("$PASSPORT/x/passport-login/web/qrcode/poll") {
            parameter("qrcode_key", key)
            addBrowserHeaders()
        }
        val response = decode<QrPollData>(httpResponse)
        val setCookies = httpResponse.headers.getAll(HttpHeaders.SetCookie).orEmpty()
        val data = response.requireData()
        when (data.code) {
            0 -> parseLoginSession(data.url, setCookies)?.let { BilibiliLoginPollResult.Confirmed(it) }
                ?: throw BilibiliApiException(data.code, "登录成功但没有得到 Cookie")

            86101 -> BilibiliLoginPollResult.WaitingForScan
            86090 -> BilibiliLoginPollResult.WaitingForConfirmation
            86038 -> BilibiliLoginPollResult.Expired
            else -> throw BilibiliApiException(data.code, data.message)
        }
    }

    /**
     * 读取 [session] 所属用户的追番列表 (番剧与国创) 的一页, [page] 从 1 开始.
     */
    suspend fun getFollowListPage(
        session: BilibiliSession,
        page: Int,
        pageSize: Int = MAX_FOLLOW_PAGE_SIZE,
    ): BilibiliFollowPage = withContext(ioDispatcher) {
        val response = decode<FollowListData>(
            httpClient.get("$API/x/space/bangumi/follow/list") {
                parameter("type", 1) // 1: 追番, 2: 追剧
                parameter("follow_status", 0) // 0: 全部
                parameter("pn", page)
                parameter("ps", pageSize)
                parameter("vmid", session.mid)
                addBrowserHeaders()
                header(HttpHeaders.Cookie, session.cookieHeader)
            },
        )
        val data = response.requireData()
        BilibiliFollowPage(
            items = data.list.orEmpty().map { it.toBilibiliFollow() },
            total = data.total,
        )
    }

    private suspend inline fun <reified T> getJson(url: String): BilibiliResponse<T> =
        decode<T>(httpClient.get(url) { addBrowserHeaders() })

    private fun HttpRequestBuilder.addBrowserHeaders() {
        header(HttpHeaders.Referrer, "https://www.bilibili.com/")
        header(HttpHeaders.Origin, "https://www.bilibili.com")
    }

    private suspend inline fun <reified T> decode(response: HttpResponse): BilibiliResponse<T> {
        if (!response.status.isSuccess()) throw BilibiliApiException(response.status.value, "HTTP ${response.status}")
        val body = response.bodyAsText()
        return try {
            json.decodeFromString(BilibiliResponse.serializer(serializer<T>()), body)
        } catch (_: SerializationException) {
            // 异常信息会带上部分响应, 而登录响应里有 Cookie
            throw BilibiliApiException(-1, "无法解析 ${response.request.url.encodedPath} 的响应")
        }
    }

    private fun <T> BilibiliResponse<T>.requireData(): T {
        if (code != 0) throw BilibiliApiException(code, message)
        return data ?: throw BilibiliApiException(code, "响应中没有数据")
    }

    @Serializable
    private class BilibiliResponse<T>(
        val code: Int,
        val message: String = "",
        val data: T? = null,
    )

    @Serializable
    private class QrCodeData(
        val url: String,
        @SerialName("qrcode_key") val qrcodeKey: String,
    )

    @Serializable
    private class QrPollData(
        val code: Int,
        val message: String = "",
        val url: String = "",
    )

    @Serializable
    private class FollowListData(
        val list: List<FollowItem>? = null,
        val total: Int = 0,
    )

    @Serializable
    private class FollowItem(
        @SerialName("media_id") val mediaId: Long,
        @SerialName("season_id") val seasonId: Long = 0,
        val title: String = "",
        @SerialName("season_type_name") val seasonTypeName: String = "",
        @SerialName("follow_status") val followStatus: Int = 0,
        val progress: String = "",
        @SerialName("total_count") val totalCount: Int = -1,
        val cover: String = "",
    ) {
        fun toBilibiliFollow() = BilibiliFollow(
            mediaId = mediaId,
            seasonId = seasonId,
            title = title,
            status = BilibiliFollowStatus.fromCode(followStatus),
            progress = progress,
            totalCount = totalCount.takeIf { it > 0 },
            coverUrl = cover.takeIf { it.isNotBlank() },
        )
    }

    companion object {
        private const val PASSPORT = "https://passport.bilibili.com"
        private const val API = "https://api.bilibili.com"

        /** 追番列表一页最多的条目数. */
        const val MAX_FOLLOW_PAGE_SIZE = 30

        private val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            explicitNulls = false
        }

        /**
         * 登录需要的 Cookie. 确认登录后的跳转地址的查询参数里带有它们的原始值 (未解码);
         * 部分平台的 HTTP 引擎不暴露 `Set-Cookie`, 所以优先用跳转地址.
         */
        private val SESSION_COOKIES = listOf("SESSDATA", "bili_jct", "DedeUserID", "DedeUserID__ckMd5")

        internal fun parseLoginSession(url: String, setCookies: List<String>): BilibiliSession? {
            val values = LinkedHashMap<String, String>()
            url.substringAfter('?', "").substringBefore('#').split('&').forEach { pair ->
                val name = pair.substringBefore('=')
                if (name in SESSION_COOKIES && '=' in pair) values[name] = pair.substringAfter('=')
            }
            for (header in setCookies) {
                val pair = header.substringBefore(';')
                val name = pair.substringBefore('=').trim()
                if (name in SESSION_COOKIES && name !in values) values[name] = pair.substringAfter('=').trim()
            }
            val mid = values["DedeUserID"]?.toLongOrNull() ?: return null
            if (values["SESSDATA"].isNullOrEmpty()) return null
            return BilibiliSession(mid, values.entries.joinToString("; ") { (k, v) -> "$k=$v" })
        }
    }
}

data class BilibiliLoginQrCode(
    /** 二维码的内容. */
    val url: String,
    val key: String,
)

sealed interface BilibiliLoginPollResult {
    data object WaitingForScan : BilibiliLoginPollResult
    data object WaitingForConfirmation : BilibiliLoginPollResult
    data object Expired : BilibiliLoginPollResult
    data class Confirmed(val session: BilibiliSession) : BilibiliLoginPollResult
}

/**
 * 一次登录得到的身份. [cookieHeader] 是登录凭据, 不要写入日志或磁盘.
 */
class BilibiliSession(
    val mid: Long,
    val cookieHeader: String,
) {
    override fun toString(): String = "BilibiliSession(mid=$mid)"
}

class BilibiliFollowPage(
    val items: List<BilibiliFollow>,
    /** 追番总数. */
    val total: Int,
)

class BilibiliApiException(val code: Int, message: String) : Exception("Bilibili API error $code: $message")

/**
 * 创建 [BilibiliClient] 专用的 [HttpClient]. 不使用 `HttpClientProvider` 的共享客户端, 因为它们安装了 `HttpCookies`,
 * 登录 Cookie 会留在应用全局共享的 Cookie 存储里. 不经过应用的代理设置.
 */
fun createBilibiliHttpClient(): HttpClient = HttpClient(getPlatformKtorEngine()) {
    configureBilibiliHttpClient()
}

internal fun HttpClientConfig<*>.configureBilibiliHttpClient() {
    install(HttpTimeout) {
        requestTimeoutMillis = 30_000
        connectTimeoutMillis = 15_000
    }
    BrowserUserAgent()
    followRedirects = false
}
