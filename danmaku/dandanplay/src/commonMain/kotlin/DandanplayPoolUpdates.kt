/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.danmaku.dandanplay

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import me.him188.ani.danmaku.api.provider.DanmakuFetchResult
import me.him188.ani.danmaku.api.provider.DanmakuProviderId
import me.him188.ani.utils.coroutines.runCatchingCancellable
import kotlin.time.Duration.Companion.seconds

/** 轮询期间映射可以被纠正。取池结束后，最后一次映射决定直连结果能否入库。 */
internal data class DandanplayMapping(val id: Long? = null, val settled: Boolean = false)

/**
 * 过滤缓存可以立即展示。普通缓存只在允许直连时兜底，慢查询与取池共用同一条直连期限。
 * 过滤池就绪后接替临时结果，包括确认没有弹幕的空池。
 */
internal fun dandanplayPoolUpdates(
    cachedResults: suspend () -> List<DanmakuFetchResult>?,
    fetchPool: suspend () -> List<DanmakuFetchResult>?,
    awaitDirectDeadline: suspend () -> Unit = { delay(2.seconds) },
    serverEpisode: StateFlow<DandanplayMapping>? = null,
    directUpdates: Flow<List<DanmakuFetchResult>>,
): Flow<List<DanmakuFetchResult>> = channelFlow {
    val pool = async { runCatchingCancellable { fetchPool() }.getOrNull() }
    var playingDirect: DanmakuFetchResult? = null
    val fallback = async {
        val cache = async { runCatchingCancellable { cachedResults() }.getOrNull() }
        val deadline = launch { awaitDirectDeadline() }
        fun startDirect() = async {
            runCatchingCancellable {
                directUpdates.collect { results ->
                    send(results)
                    playingDirect = results.firstOrNull()?.takeIf { results.any { it.list.isNotEmpty() } }
                }
            }.exceptionOrNull()
        }

        try {
            // Room 读取超过直连期限时，允许网络先返回弹幕。
            var direct = select<Deferred<Throwable?>?> {
                cache.onJoin { null }
                deadline.onJoin { startDirect() }
            }
            val snapshot = cache.await()
            val cachedId = snapshot?.firstOrNull()?.filteredDandanplayEpisodeId
            if (cachedId != null) {
                val knownId = serverEpisode?.value?.id
                if (knownId == null || knownId == cachedId) {
                    direct?.cancelAndJoin()
                    playingDirect = null
                    send(snapshot)
                    val confirmed = serverEpisode?.first { it.settled || (it.id != null && it.id != cachedId) }?.id
                    if (confirmed == null || confirmed == cachedId) return@async null

                    // 后端纠正了自动映射。旧池不能继续展示，也不能阻止正确剧集的直连。
                    send(listOf(DanmakuFetchResult.noMatch(DanmakuProviderId.Local, snapshot.first().matchInfo.serviceId)))
                    direct = null
                }
            }

            select {
                pool.onJoin {}
                deadline.onJoin {}
            }
            if (pool.isCompleted && pool.await() != null) return@async null
            val ordinary = snapshot?.takeIf { cachedId == null }
            if (ordinary != null) send(ordinary)
            (direct ?: startDirect()).await().takeIf { ordinary == null }
        } finally {
            deadline.cancel()
        }
    }

    val fresh = pool.await()
    if (fresh == null) {
        fallback.await()?.let { throw it }
    } else {
        fallback.cancelAndJoin()
        val previous = playingDirect?.takeIf {
            it.directDandanplayEpisodeId == fresh.firstOrNull()?.filteredDandanplayEpisodeId
        }?.matchInfo
        send(if (previous == null) fresh else fresh.map {
            DanmakuFetchResult(it.providerId, it.matchInfo, it.list, it.filteredDandanplayEpisodeId, previous)
        })
    }
}
