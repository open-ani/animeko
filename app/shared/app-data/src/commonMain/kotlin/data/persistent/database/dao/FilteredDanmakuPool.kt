/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.persistent.database.dao

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import me.him188.ani.danmaku.api.DanmakuContent
import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.DanmakuServiceId
import me.him188.ani.danmaku.api.provider.DanmakuFetchResult
import me.him188.ani.danmaku.api.provider.DanmakuMatchInfo
import me.him188.ani.danmaku.api.provider.DanmakuMatchMethod
import me.him188.ani.danmaku.api.provider.DanmakuProviderId

/** 一次 READY 响应。空池也保留剧集映射。 */
@Entity(
    tableName = "filtered_danmaku_pool",
    foreignKeys = [
        ForeignKey(
            entity = EpisodeCollectionEntity::class,
            parentColumns = ["subjectId", "episodeId"],
            childColumns = ["subjectId", "episodeId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["subjectId", "episodeId", "dandanplayEpisodeId"], unique = true),
        Index(value = ["dandanplayEpisodeId"]),
    ],
)
class FilteredDanmakuPoolEntity(
    val subjectId: Int,
    val episodeId: Int,
    val dandanplayEpisodeId: Long,
    val isAutomatic: Boolean,
    @PrimaryKey(autoGenerate = true) val snapshotId: Long = 0,
)

@Entity(
    tableName = "filtered_danmaku_item",
    primaryKeys = ["snapshotId", "serviceId", "id"],
    foreignKeys = [
        ForeignKey(
            entity = FilteredDanmakuPoolEntity::class,
            parentColumns = ["snapshotId"],
            childColumns = ["snapshotId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
class FilteredDanmakuItemEntity(
    val snapshotId: Long,
    val id: String,
    val serviceId: DanmakuServiceId,
    val senderId: String,
    @Embedded(prefix = "content_") val content: DanmakuContent,
    val quality: Int?,
)

class FilteredDanmakuPool(
    @Embedded val pool: FilteredDanmakuPoolEntity,
    @Relation(parentColumn = "snapshotId", entityColumn = "snapshotId") val items: List<FilteredDanmakuItemEntity>,
) {
    fun toFetchResults(): List<DanmakuFetchResult> {
        val groups = items.groupBy { it.serviceId }.toMutableMap()
        groups.getOrPut(DanmakuServiceId.Dandanplay) { emptyList() }
        return groups.map { (origin, items) ->
            DanmakuFetchResult(
                providerId = DanmakuProviderId.Local,
                matchInfo = DanmakuMatchInfo(
                    origin, items.size, DanmakuMatchMethod.ExactId(pool.subjectId, pool.episodeId),
                ),
                list = items.map { DanmakuInfo(it.id, it.serviceId, it.senderId, it.content, it.quality) },
                filteredDandanplayEpisodeId = pool.dandanplayEpisodeId,
            )
        }
    }
}
