/*
 * Copyright (C) 2024-2025 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.repository.subject

import kotlinx.coroutines.flow.first
import me.him188.ani.app.data.repository.episode.EpisodeCollectionRepository
import me.him188.ani.app.domain.danmaku.DanmakuRepository
import me.him188.ani.app.domain.media.cache.DeleteSubjectCachesWhenDoneUseCase
import me.him188.ani.datasources.api.topic.UnifiedCollectionType

/**
 * 用户在界面上修改条目的收藏类型. 同步等自动修改收藏的流程直接使用仓库, 不经过这里.
 */
interface SetSubjectCollectionTypeOrDeleteUseCase {
    suspend operator fun invoke(subjectId: Int, collectionType: UnifiedCollectionType?)
}

class SetSubjectCollectionTypeOrDeleteUseCaseImpl(
    private val subjectRepository: SubjectCollectionRepository,
    private val episodeRepository: EpisodeCollectionRepository,
    private val danmakuRepository: DanmakuRepository,
    private val deleteSubjectCachesWhenDone: DeleteSubjectCachesWhenDoneUseCase,
) : SetSubjectCollectionTypeOrDeleteUseCase {
    override suspend fun invoke(subjectId: Int, collectionType: UnifiedCollectionType?) {
        subjectRepository.setSubjectCollectionTypeOrDelete(subjectId, collectionType)
        if (collectionType == UnifiedCollectionType.DONE) {
            deleteSubjectCachesWhenDone(subjectId)
        }
        if (collectionType != UnifiedCollectionType.DOING) {
            episodeRepository.subjectEpisodeCollectionInfosFlow(subjectId).first().forEach {
                danmakuRepository.deleteDanmakuIfDontNeeded(subjectId, it.episodeId)
            }
        }
    }
}
