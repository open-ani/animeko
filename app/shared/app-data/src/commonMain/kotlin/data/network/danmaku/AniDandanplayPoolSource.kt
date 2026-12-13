/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.network.danmaku

import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import me.him188.ani.client.apis.DanmakuAniApi
import me.him188.ani.client.models.AniDanmakuPool
import me.him188.ani.client.models.AniDanmakuPoolStatus
import me.him188.ani.danmaku.dandanplay.DandanplayPoolResult
import me.him188.ani.danmaku.dandanplay.DandanplayPoolSource
import me.him188.ani.utils.ktor.ApiInvoker
import me.him188.ani.utils.logging.thisLogger
import me.him188.ani.utils.logging.warn

/** 开关每次请求时读取. 每次查池的请求和退避共用 30 秒时限. */
class AniDandanplayPoolSource(
    private val api: ApiInvoker<DanmakuAniApi>,
    private val isEnabled: () -> Boolean,
) : DandanplayPoolSource {
    private val logger = thisLogger()
    override val enabled: Boolean get() = isEnabled()

    override suspend fun byEpisode(
        bangumiEpisodeId: Int,
        onEpisodeMatched: (Long) -> Unit,
    ): DandanplayPoolResult? = fetch {
        val pool = api { getDandanplayDanmaku(bangumiEpisodeId.toLong()).body() }
        if (pool.status == AniDanmakuPoolStatus.PENDING || pool.status == AniDanmakuPoolStatus.UNAVAILABLE) {
            pool.dandanplayEpisodeId?.takeIf { it > 0 }?.let(onEpisodeMatched)
        }
        pool
    }

    override suspend fun byDandanplayEpisode(dandanplayEpisodeId: Long): DandanplayPoolResult? =
        fetch(dandanplayEpisodeId) {
            api { getDandanplayDanmakuById(dandanplayEpisodeId).body() }
        }

    private suspend fun fetch(
        requestedEpisodeId: Long? = null,
        request: suspend () -> AniDanmakuPool,
    ): DandanplayPoolResult? {
        if (!isEnabled()) return null
        return try {
            withTimeoutOrNull(30.seconds) {
                var pool = request()
                while (pool.status == AniDanmakuPoolStatus.PENDING) {
                    delay((pool.retryAfterSeconds ?: 5).coerceAtLeast(1).seconds)
                    pool = request()
                }
                when (pool.status) {
                    AniDanmakuPoolStatus.READY -> {
                        val episodeId = pool.dandanplayEpisodeId ?: requestedEpisodeId
                        // 弹弹play的条目ID只在一集内唯一, 无剧集ID时不能安全缓存.
                        if (episodeId == null) null else DandanplayPoolResult.Ready(
                            episodeId, pool.items.map { it.toDanmakuInfo(episodeId) },
                        )
                    }

                    AniDanmakuPoolStatus.UNMATCHED -> DandanplayPoolResult.Unmatched
                    AniDanmakuPoolStatus.UNAVAILABLE, AniDanmakuPoolStatus.PENDING -> null
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "Server danmaku pool unavailable" }
            null
        }
    }
}
