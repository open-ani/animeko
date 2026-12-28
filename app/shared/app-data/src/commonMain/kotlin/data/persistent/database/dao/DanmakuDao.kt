/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.persistent.database.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import me.him188.ani.danmaku.api.DanmakuContent
import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.DanmakuServiceId
import me.him188.ani.danmaku.api.provider.DanmakuFetchRequest
import me.him188.ani.danmaku.api.provider.DanmakuFetchResult
import me.him188.ani.danmaku.api.provider.DanmakuMatchInfo
import me.him188.ani.danmaku.api.provider.DanmakuMatchMethod
import me.him188.ani.danmaku.api.provider.DanmakuProviderId
import me.him188.ani.danmaku.api.provider.SimpleDanmakuProvider

@Entity(
    tableName = "danmaku",
    primaryKeys = ["id"],
    foreignKeys = [
        ForeignKey(
            entity = SubjectCollectionEntity::class,
            parentColumns = ["subjectId"],
            childColumns = ["subjectId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = EpisodeCollectionEntity::class,
            parentColumns = ["subjectId", "episodeId"],
            childColumns = ["subjectId", "episodeId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["id"]),
        Index(value = ["subjectId"]),
        Index(value = ["subjectId", "episodeId"]),
    ],
)
class DanmakuEntity(
    val id: String,
    val subjectId: Int,
    val episodeId: Int,
    val serviceId: DanmakuServiceId, // 弹幕源的 service id
    val presentationServiceId: DanmakuServiceId, // 外显 service id, dandanplay 的 origin
    val senderId: String,
    @Embedded(prefix = "content_") val content: DanmakuContent,
    val quality: Int? = null,
)

private val dandanplayOrigins = setOf(
    DanmakuServiceId.Dandanplay, DanmakuServiceId.Baha, DanmakuServiceId.AcFun,
    DanmakuServiceId.Bilibili, DanmakuServiceId.Tucao,
)

@Dao
interface DanmakuDao {
    @Query(
        """
        SELECT (SELECT COUNT(*) FROM danmaku WHERE subjectId = :subjectId AND episodeId = :episodeId)
             + (SELECT COUNT(*) FROM filtered_danmaku_item JOIN filtered_danmaku_pool USING (snapshotId)
                WHERE subjectId = :subjectId AND episodeId = :episodeId AND isAutomatic)
        """,
    )
    fun countBySubjectAndEpisode(subjectId: Int, episodeId: Int): Flow<Int>

    @Query("SELECT * FROM danmaku WHERE subjectId = :subjectId AND episodeId = :episodeId")
    suspend fun getDanmaku(subjectId: Int, episodeId: Int): List<DanmakuEntity>

    @Upsert
    suspend fun upsertAll(danmaku: List<DanmakuEntity>)

    /** 原子替换已经成功获取的来源, 保留本次不可用的来源供离线播放. */
    @Transaction
    suspend fun replaceSources(
        subjectId: Int,
        episodeId: Int,
        services: Set<DanmakuServiceId>,
        items: List<DanmakuEntity>,
    ) {
        deleteSources(subjectId, episodeId, services)
        val hasFilteredPool = services.any { it in dandanplayOrigins } && getAutomaticPoolId(subjectId, episodeId) != null
        upsertAll(if (hasFilteredPool) items.filterNot { it.presentationServiceId in dandanplayOrigins } else items)
    }

    @Query("DELETE FROM danmaku WHERE subjectId = :subjectId AND episodeId = :episodeId AND presentationServiceId IN (:services)")
    suspend fun deleteSources(subjectId: Int, episodeId: Int, services: Set<DanmakuServiceId>)

    @Transaction
    @Query("SELECT * FROM filtered_danmaku_pool WHERE subjectId = :subjectId AND episodeId = :episodeId AND isAutomatic")
    suspend fun getAutomaticPool(subjectId: Int, episodeId: Int): FilteredDanmakuPool?

    @Transaction
    @Query("SELECT * FROM filtered_danmaku_pool WHERE dandanplayEpisodeId = :dandanplayEpisodeId ORDER BY snapshotId DESC LIMIT 1")
    suspend fun getPoolByDandanplayId(dandanplayEpisodeId: Long): FilteredDanmakuPool?

    @Query("SELECT dandanplayEpisodeId FROM filtered_danmaku_pool WHERE subjectId = :subjectId AND episodeId = :episodeId AND isAutomatic")
    suspend fun getAutomaticPoolId(subjectId: Int, episodeId: Int): Long?

    @Query(
        "UPDATE filtered_danmaku_pool SET isAutomatic = 0 " +
                "WHERE subjectId = :subjectId AND episodeId = :episodeId AND dandanplayEpisodeId = :previousId AND isAutomatic",
    )
    suspend fun clearAutomaticMapping(subjectId: Int, episodeId: Int, previousId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun replacePool(pool: FilteredDanmakuPoolEntity): Long

    @Insert
    suspend fun insertPoolItems(items: List<FilteredDanmakuItemEntity>)

    @Transaction
    suspend fun replaceFilteredPool(
        subjectId: Int,
        episodeId: Int,
        results: List<DanmakuFetchResult>,
        isAutomatic: Boolean,
    ) {
        val dandanplayId = requireNotNull(results.first().filteredDandanplayEpisodeId)
        require(results.all {
            it.providerId == DanmakuProviderId.Dandanplay && it.filteredDandanplayEpisodeId == dandanplayId
        })
        val previousId = getAutomaticPoolId(subjectId, episodeId)
        if (isAutomatic && previousId != null && previousId != dandanplayId) {
            clearAutomaticMapping(subjectId, episodeId, previousId)
        }
        val automatic = isAutomatic || previousId == dandanplayId
        // REPLACE 通过外键级联清除上一次快照的条目，空池同样替换原有条目。
        val snapshotId = replacePool(FilteredDanmakuPoolEntity(subjectId, episodeId, dandanplayId, automatic))
        insertPoolItems(
            results.flatMap { group ->
                group.list.map {
                    FilteredDanmakuItemEntity(snapshotId, it.id, it.serviceId, it.senderId, it.content, it.quality)
                }
            },
        )
        if (automatic) deleteSources(subjectId, episodeId, dandanplayOrigins)
    }

    @Transaction
    suspend fun getLocalResults(subjectId: Int, episodeId: Int): List<DanmakuFetchResult> {
        val filtered = getAutomaticPool(subjectId, episodeId)?.toFetchResults()
        val list = getDanmaku(subjectId, episodeId)
            .filter { filtered == null || it.presentationServiceId !in dandanplayOrigins }
            .groupBy { it.presentationServiceId }

        return list.map { (presentationServiceId, danmakus) ->
            DanmakuFetchResult(
                providerId = DanmakuProviderId.Local,
                matchInfo = DanmakuMatchInfo(
                    serviceId = presentationServiceId,
                    count = danmakus.size,
                    method = DanmakuMatchMethod.ExactId(subjectId, episodeId),
                ),
                list = danmakus.map {
                    DanmakuInfo(
                        id = it.id,
                        serviceId = it.serviceId,
                        senderId = it.senderId,
                        content = it.content,
                        quality = it.quality,
                    )
                },
            )
        } + filtered.orEmpty()
    }

    @Transaction
    suspend fun deleteBySubject(subjectId: Int) {
        deleteOrdinaryBySubject(subjectId)
        deletePoolsBySubject(subjectId)
    }

    @Transaction
    suspend fun deleteBySubjectAndEpisode(subjectId: Int, episodeId: Int) {
        deleteOrdinaryByEpisode(subjectId, episodeId)
        deletePoolsByEpisode(subjectId, episodeId)
    }

    @Query("DELETE FROM danmaku WHERE subjectId = :subjectId")
    suspend fun deleteOrdinaryBySubject(subjectId: Int)

    @Query("DELETE FROM danmaku WHERE subjectId = :subjectId AND episodeId = :episodeId")
    suspend fun deleteOrdinaryByEpisode(subjectId: Int, episodeId: Int)

    @Query("DELETE FROM filtered_danmaku_pool WHERE subjectId = :subjectId")
    suspend fun deletePoolsBySubject(subjectId: Int)

    @Query("DELETE FROM filtered_danmaku_pool WHERE subjectId = :subjectId AND episodeId = :episodeId")
    suspend fun deletePoolsByEpisode(subjectId: Int, episodeId: Int)
}


class LocalDanmakuProvider(
    private val danmakuDao: DanmakuDao,
) : SimpleDanmakuProvider {
    override val providerId: DanmakuProviderId = DanmakuProviderId.Local
    override val mainServiceId: DanmakuServiceId = DanmakuServiceId.Animeko

    suspend fun getFilteredDandanplay(subjectId: Int, episodeId: Int): List<DanmakuFetchResult>? =
        danmakuDao.getAutomaticPool(subjectId, episodeId)?.toFetchResults()

    suspend fun getFilteredDandanplayById(dandanplayEpisodeId: Long): List<DanmakuFetchResult>? =
        danmakuDao.getPoolByDandanplayId(dandanplayEpisodeId)?.toFetchResults()

    suspend fun saveFilteredDandanplay(
        subjectId: Int,
        episodeId: Int,
        results: List<DanmakuFetchResult>,
        isAutomatic: Boolean,
    ) = danmakuDao.replaceFilteredPool(subjectId, episodeId, results, isAutomatic)

    override suspend fun fetchAutomatic(request: DanmakuFetchRequest): List<DanmakuFetchResult> =
        danmakuDao.getLocalResults(request.subjectId, request.episodeId)
}
