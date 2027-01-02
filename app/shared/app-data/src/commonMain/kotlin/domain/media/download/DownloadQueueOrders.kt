/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.download

import kotlinx.serialization.Serializable
import me.him188.ani.datasources.api.MediaCacheMetadata

/**
 * 下载队列中用户调整过的顺序. 队列按顺序值从小到大下载; 没有调整过的下载以创建时间 ([MediaCacheMetadata.creationTime])
 * 为顺序值, 所以默认先加的先下, 一次添加的多集按添加的先后 (即集数) 下载.
 *
 * @property orders [MediaDownload.id] 到顺序值
 */
@Serializable
data class DownloadQueueOrders(
    val orders: Map<String, Long> = emptyMap(),
) {
    fun orderOf(id: String, creationTime: Long): Long = orders[id] ?: creationTime

    companion object {
        val Empty = DownloadQueueOrders()
    }
}

/**
 * 把 [ids] 对应的下载移到队列最前, 它们之间保持原来的先后. 同时去掉已经不在 [downloads] 中的下载的记录.
 *
 * @param downloads 全部下载的 id 与创建时间
 */
internal fun DownloadQueueOrders.movedToFront(
    downloads: List<Pair<String, Long>>,
    ids: Set<String>,
): DownloadQueueOrders {
    val orderOf = { (id, creationTime): Pair<String, Long> -> orderOf(id, creationTime) }
    val targets = downloads.filter { it.first in ids }.sortedBy(orderOf)
    if (targets.isEmpty()) return this
    val front = downloads.minOf(orderOf)
    val known = downloads.mapTo(HashSet()) { it.first }
    val next = orders.filterKeys { it in known }.toMutableMap()
    targets.forEachIndexed { index, (id, _) -> next[id] = front - targets.size + index }
    return DownloadQueueOrders(next)
}
