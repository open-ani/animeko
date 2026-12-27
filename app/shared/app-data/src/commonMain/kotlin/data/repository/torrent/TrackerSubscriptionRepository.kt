/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.repository.torrent

import androidx.datastore.core.DataStore
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import me.him188.ani.app.data.models.preference.AnitorrentConfig
import me.him188.ani.utils.ktor.ScopedHttpClient
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.warn
import me.him188.ani.utils.platform.currentTimeMillis
import kotlin.time.Duration.Companion.hours

/**
 * Tracker 列表订阅 ([AnitorrentConfig.trackerSubscriptionUrls]).
 *
 * 从订阅地址获取 tracker 列表, 与内置及额外 tracker 一起交给 BT 引擎 (见 [withSubscribedTrackers]).
 * 每个地址保存最近一次成功获取的结果 ([TrackerSubscriptionEntry]), 获取失败时继续使用它.
 *
 * @param urls 当前设置的订阅地址, 见 [trackerSubscriptionUrlList]
 */
class TrackerSubscriptionRepository(
    private val urls: Flow<List<String>>,
    private val dataStore: DataStore<TrackerSubscriptionSaveData>,
    private val httpClient: ScopedHttpClient,
    private val clock: () -> Long = { currentTimeMillis() },
) {
    private val logger = logger<TrackerSubscriptionRepository>()
    private val refreshLock = Mutex()

    /**
     * 当前设置的各个地址的状态, 按设置的顺序. 尚未获取过的地址为空记录.
     */
    val entries: Flow<List<TrackerSubscriptionEntry>> = combine(urls, dataStore.data) { urls, data ->
        urls.map { url -> data.entries.firstOrNull { it.url == url } ?: TrackerSubscriptionEntry(url) }
    }

    /**
     * 当前设置的地址获取到的全部 tracker, 已去重.
     */
    val trackers: Flow<List<String>> = entries
        .map { list -> list.flatMap { it.trackers }.distinct() }
        .distinctUntilChanged()

    /**
     * 订阅地址变化时立即获取, 之后每 [CHECK_INTERVAL] 检查一次, 超过 [REFRESH_AFTER] 的地址重新获取.
     * 不会返回, 由调用方的作用域取消.
     */
    suspend fun keepUpdated() {
        urls.distinctUntilChanged().collectLatest {
            while (true) {
                refresh(reuseRecent = true)
                delay(CHECK_INTERVAL)
            }
        }
    }

    /**
     * 获取当前设置的全部地址, 返回各地址的状态. 获取失败的地址保留上次的结果并记录原因; 不再设置的地址被移除.
     *
     * @param reuseRecent 为 `true` 时跳过 [REFRESH_AFTER] 内成功获取过的地址. 用户手动更新时传 `false`.
     */
    suspend fun refresh(reuseRecent: Boolean = false): List<TrackerSubscriptionEntry> = refreshLock.withLock {
        val current = urls.first()
        val saved = dataStore.data.first().entries.associateBy { it.url }
        val updated = current.map { url ->
            val old = saved[url] ?: TrackerSubscriptionEntry(url)
            if (reuseRecent && old.isFresh()) old else fetch(old)
        }
        dataStore.updateData { TrackerSubscriptionSaveData(updated) }
        updated
    }

    private suspend fun fetch(old: TrackerSubscriptionEntry): TrackerSubscriptionEntry {
        val text = try {
            httpClient.use {
                val response = get(old.url)
                if (!response.status.isSuccess()) {
                    logger.warn { "Tracker subscription ${old.url} returned HTTP ${response.status.value}" }
                    return old.copy(error = "HTTP ${response.status.value}")
                }
                response.bodyAsText()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "Failed to fetch tracker subscription ${old.url}, keeping ${old.trackers.size} trackers" }
            return old.copy(error = e.message?.takeIf { it.isNotBlank() } ?: e::class.simpleName ?: "error")
        }
        val trackers = parseTrackerList(text)
        if (trackers.isEmpty()) {
            logger.warn { "Tracker subscription ${old.url} lists no tracker, keeping ${old.trackers.size} trackers" }
            return old.copy(error = TrackerSubscriptionEntry.ERROR_EMPTY_LIST)
        }
        logger.info { "Tracker subscription ${old.url}: ${trackers.size} trackers" }
        return TrackerSubscriptionEntry(old.url, trackers, lastSuccessTimeMillis = clock())
    }

    private fun TrackerSubscriptionEntry.isFresh(): Boolean =
        trackers.isNotEmpty() && error == null && clock() - lastSuccessTimeMillis < REFRESH_AFTER.inWholeMilliseconds

    private companion object {
        /**
         * 常见的公共列表每天更新一次.
         */
        val REFRESH_AFTER = 24.hours
        val CHECK_INTERVAL = 6.hours
    }
}

@Serializable
data class TrackerSubscriptionSaveData(
    val entries: List<TrackerSubscriptionEntry> = emptyList(),
) {
    companion object {
        val Default = TrackerSubscriptionSaveData()
    }
}

/**
 * 一个订阅地址最近一次获取的结果.
 */
@Serializable
data class TrackerSubscriptionEntry(
    val url: String,
    /**
     * 最近一次成功获取的 tracker.
     */
    val trackers: List<String> = emptyList(),
    /**
     * 最近一次成功获取的时间, 从未成功时为 `0`.
     */
    val lastSuccessTimeMillis: Long = 0,
    /**
     * 最近一次获取失败的原因, 成功后清除. [ERROR_EMPTY_LIST] 表示获取成功但内容中没有 tracker.
     */
    val error: String? = null,
) {
    companion object {
        const val ERROR_EMPTY_LIST = "empty"
    }
}

/**
 * 设置的订阅地址: 每行一个, 去掉空行与重复.
 */
fun AnitorrentConfig.trackerSubscriptionUrlList(): List<String> =
    trackerSubscriptionUrls.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.distinct().toList()

/**
 * 交给 BT 引擎的配置: [AnitorrentConfig.extraTrackers] 后接订阅获取的 [subscribed]. 与内置 tracker 重复的由下载器去重.
 */
fun AnitorrentConfig.withSubscribedTrackers(subscribed: List<String>): AnitorrentConfig {
    if (subscribed.isEmpty()) return this
    val extra = extraTrackers.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
    return copy(extraTrackers = (extra + subscribed).distinct().joinToString("\n"))
}

/**
 * 从订阅内容中提取 tracker. 支持每行一个或逗号分隔, `#` 开头的行是注释.
 * 只接受 tracker 形式的地址: HTTP(S) 地址须包含 `/announce`, 以免把错误页或登录页中的链接当作 tracker. 最多 [MAX_TRACKERS] 个.
 */
internal fun parseTrackerList(text: String): List<String> = text.lineSequence()
    .map { it.trim() }
    .filterNot { it.startsWith('#') }
    .flatMap { line -> line.split(',', ' ', '\t').asSequence() }
    .map { it.trim() }
    .filter { it.looksLikeTracker() }
    .distinct()
    .take(MAX_TRACKERS)
    .toList()

private fun String.looksLikeTracker(): Boolean {
    if (any { it == '<' || it == '>' || it == '"' || it == '\'' }) return false
    val scheme = substringBefore("://", missingDelimiterValue = "").lowercase()
    val rest = substringAfter("://", missingDelimiterValue = "")
    if (rest.isEmpty() || rest.startsWith('/')) return false
    return when (scheme) {
        "udp", "ws", "wss" -> true
        "http", "https" -> rest.contains("/announce")
        else -> false
    }
}

private const val MAX_TRACKERS = 500
