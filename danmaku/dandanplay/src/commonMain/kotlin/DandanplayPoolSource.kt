/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.danmaku.dandanplay

import me.him188.ani.danmaku.api.DanmakuInfo

/** 服务端过滤后的弹幕池. null 表示本次使用直连; 实现负责开关、请求失败和有限重试. */
interface DandanplayPoolSource {
    val enabled: Boolean get() = true

    /** 服务端已确认映射时立即提供弹弹play剧集 ID，供等待建池期间的直连请求复用。 */
    suspend fun byEpisode(bangumiEpisodeId: Int, onEpisodeMatched: (Long) -> Unit = {}): DandanplayPoolResult?
    suspend fun byDandanplayEpisode(dandanplayEpisodeId: Long): DandanplayPoolResult?
}

sealed interface DandanplayPoolResult {
    /** 空列表表示确认没有可展示的弹幕. 条目的 serviceId 是服务端给出的实际来源. */
    data class Ready(val episodeId: Long, val items: List<DanmakuInfo>) : DandanplayPoolResult

    data object Unmatched : DandanplayPoolResult
}
