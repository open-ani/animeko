/*
 * Copyright (C) 2024-2025 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.danmaku.api.provider

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * 通过请求, 查询出一些结果, 可能需要手动选择的 [DanmakuProvider].
 */
interface MatchingDanmakuProvider : DanmakuProvider {
    suspend fun fetchSubjectList(name: String): List<DanmakuSubject>

    suspend fun fetchEpisodeList(subject: DanmakuSubject): List<DanmakuEpisode>

    suspend fun fetchDanmakuList(
        subject: DanmakuSubject,
        episode: DanmakuEpisode,
    ): List<DanmakuFetchResult>

    /** 每次发射所选剧集在此来源下的完整快照. */
    fun fetchDanmakuListUpdates(
        subject: DanmakuSubject,
        episode: DanmakuEpisode,
    ): Flow<List<DanmakuFetchResult>> = flow { emit(fetchDanmakuList(subject, episode)) }
}

data class DanmakuSubject(
    val id: String,
    val name: String,
)

data class DanmakuEpisode(
    val id: String,
    val name: String,
)
