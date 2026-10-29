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

/** 开关每次请求时读取. 包含请求及退避的总时限为 15 秒, 失败或超时交给客户端直连. */
class AniDandanplayPoolSource(
    private val api: ApiInvoker<DanmakuAniApi>,
    private val isEnabled: () -> Boolean,
) : DandanplayPoolSource {
    private val logger = thisLogger()

    override suspend fun byEpisode(bangumiEpisodeId: Int): DandanplayPoolResult? = fetch {
        api { getDandanplayDanmaku(bangumiEpisodeId.toLong()).body() }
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
            withTimeoutOrNull(15.seconds) {
                var pool = request()
                while (pool.status == AniDanmakuPoolStatus.PENDING) {
                    delay((pool.retryAfterSeconds ?: 5).coerceIn(1, 15).seconds)
                    pool = request()
                }
                when (pool.status) {
                    AniDanmakuPoolStatus.READY -> {
                        val episodeId = pool.dandanplayEpisodeId ?: requestedEpisodeId
                        // 弹弹play的条目ID只在一集内唯一, 无剧集ID时不能安全缓存.
                        if (episodeId == null) null else DandanplayPoolResult.Ready(
                            pool.items.map {
                                it.toDanmakuInfo(
                                    episodeId,
                                )
                            },
                        )
                    }

                    AniDanmakuPoolStatus.UNMATCHED -> DandanplayPoolResult.Unmatched
                    AniDanmakuPoolStatus.UNAVAILABLE, AniDanmakuPoolStatus.PENDING -> null
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "Server danmaku pool unavailable, using direct connection" }
            null
        }
    }
}
