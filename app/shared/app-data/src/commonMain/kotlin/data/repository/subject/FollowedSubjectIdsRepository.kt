/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.repository.subject

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import me.him188.ani.app.data.network.SubjectService
import me.him188.ani.app.data.persistent.database.dao.SubjectCollectionDao
import me.him188.ani.app.data.repository.RepositoryException
import me.him188.ani.app.domain.session.SessionState
import me.him188.ani.app.domain.session.SessionStateProvider
import me.him188.ani.client.models.AniCollectionType
import me.him188.ani.datasources.api.topic.UnifiedCollectionType
import kotlin.coroutines.CoroutineContext

fun interface FollowedSubjectIdsRepository {
    /** 所有「在看」条目的 ID. 未登录时为空, 加载失败时抛出异常. */
    fun followedSubjectIdsFlow(): Flow<Set<Int>>
}

class FollowedSubjectIdsRepositoryImpl(
    private val subjectService: SubjectService,
    private val subjectCollectionDao: SubjectCollectionDao,
    private val sessionStateProvider: SessionStateProvider,
    private val defaultDispatcher: CoroutineContext = Dispatchers.Default,
) : FollowedSubjectIdsRepository {
    override fun followedSubjectIdsFlow(): Flow<Set<Int>> = sessionStateProvider.stateFlow.flatMapLatest { session ->
        if (session !is SessionState.Valid) {
            flowOf(emptySet())
        } else {
            // 本地收藏变化触发刷新, 服务端分页提供完整列表, 不依赖已浏览过的收藏缓存.
            subjectCollectionDao.subjectIdsByCollectionType(UnifiedCollectionType.DOING)
                .map { it.toSet() }
                .distinctUntilChanged()
                .mapLatest {
                    loadFollowedSubjectIds { offset, limit ->
                        subjectService.getSubjectCollections(AniCollectionType.DOING, offset, limit)
                            .map { it.id.toInt() }
                    }
                }
        }
    }.catch { throw RepositoryException.wrapOrThrowCancellation(it) }
        .flowOn(defaultDispatcher)
}

internal suspend fun loadFollowedSubjectIds(fetchPage: suspend (offset: Int, limit: Int) -> List<Int>): Set<Int> {
    val ids = mutableSetOf<Int>()
    val pageSize = 100
    var offset = 0
    do {
        val page = fetchPage(offset, pageSize)
        ids.addAll(page)
        offset += page.size
    } while (page.size == pageSize)
    return ids
}
