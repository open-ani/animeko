/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.danmaku.dandanplay

import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import me.him188.ani.danmaku.api.provider.DanmakuFetchResult
import me.him188.ani.danmaku.api.provider.DanmakuProviderId
import me.him188.ani.utils.coroutines.runCatchingCancellable

/**
 * 服务端池是此来源的完整快照. 有过滤缓存时先展示缓存并等待刷新.
 * 无缓存时, 池失败或等待超过两秒即发起直连, 服务端池就绪后替换临时结果.
 */
internal fun dandanplayPoolUpdates(
    filteredCache: suspend () -> List<DanmakuFetchResult>?,
    fetchPool: suspend () -> List<DanmakuFetchResult>?,
    awaitDirectDeadline: suspend () -> Unit = { delay(2.seconds) },
    fetchDirect: suspend () -> List<DanmakuFetchResult>,
): Flow<List<DanmakuFetchResult>> = flow {
    coroutineScope {
        val pool = async { runCatchingCancellable { fetchPool() }.getOrNull() }
        val deadline = launch { awaitDirectDeadline() }
        try {
            val fallback = async {
                runCatchingCancellable {
                    val cached = runCatchingCancellable { filteredCache() }.getOrNull()
                    if (cached != null) return@runCatchingCancellable cached
                    select {
                        pool.onJoin {}
                        deadline.onJoin {}
                    }
                    if (pool.isCompleted && pool.await() != null) null else fetchDirect()
                }
            }

            val fallbackFirst = select {
                pool.onJoin { false }
                fallback.onJoin { true }
            }
            val provisional = if (fallbackFirst) fallback.await().getOrNull() else null
            if (provisional != null) emit(provisional)

            val fresh = pool.await()
            if (fresh != null) {
                fallback.cancel()
                val direct = provisional?.takeIf { groups -> groups.any { it.list.isNotEmpty() } }?.firstOrNull()
                    ?.takeIf { it.providerId == DanmakuProviderId.Dandanplay }
                if (direct == null) {
                    emit(fresh)
                } else {
                    emit(fresh.map {
                        DanmakuFetchResult(it.providerId, it.matchInfo, it.list, it.filteredDandanplayEpisodeId, direct.matchInfo)
                    })
                }
            } else {
                val result = fallback.await().getOrThrow()
                if (!fallbackFirst && result != null) emit(result)
            }
        } finally {
            deadline.cancel()
        }
    }
}
