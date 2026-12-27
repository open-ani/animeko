/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.danmaku

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onEmpty
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.update
import me.him188.ani.app.data.models.episode.allNames
import me.him188.ani.app.data.models.episode.displayName
import me.him188.ani.app.data.repository.danmaku.SearchDanmakuRequest
import me.him188.ani.danmaku.api.DanmakuCollection
import me.him188.ani.danmaku.api.DanmakuServiceId
import me.him188.ani.danmaku.api.provider.DanmakuFetchRequest
import me.him188.ani.danmaku.api.provider.DanmakuFetchResult
import me.him188.ani.danmaku.api.provider.DanmakuMatchMethod
import me.him188.ani.danmaku.api.provider.DanmakuProviderId
import kotlin.concurrent.Volatile

/**
 * A general danmaku loader, that fetches danmaku from the network and cache and provides a [Flow] of [DanmakuCollection]
 */
sealed interface DanmakuLoader {
    val danmakuLoadingStateFlow: StateFlow<DanmakuLoadingState>
    val fetchResultFlow: Flow<List<DanmakuFetchResult>?>
}

internal data class DanmakuLoadSnapshot(
    val results: List<DanmakuFetchResult>,
    val state: DanmakuLoadingState,
)

class DanmakuLoaderImpl internal constructor(
    requestFlow: Flow<SearchDanmakuRequest?>,
    flowScope: CoroutineScope,
    private val fetchUpdates: (SearchDanmakuRequest) -> Flow<List<DanmakuFetchResult>>,
    private val cacheManualResults: (Int, Int, List<DanmakuFetchResult>) -> Unit,
    sharingStarted: SharingStarted = SharingStarted.WhileSubscribed(),
) : DanmakuLoader {
    override val danmakuLoadingStateFlow = MutableStateFlow<DanmakuLoadingState>(DanmakuLoadingState.Idle)

    private data class EpisodeKey(val subjectId: Int, val episodeId: Int)

    private data class ManualResults(
        val episode: EpisodeKey,
        val providers: Map<DanmakuProviderId, List<DanmakuFetchResult>>,
    )

    private val manualResults = MutableStateFlow<ManualResults?>(null)

    @Volatile
    private var currentEpisode: EpisodeKey? = null

    /** 结果与加载状态来自同一批更新。手动匹配覆盖对应来源，其他来源保留各自的最新结果。 */
    internal val loadFlow: Flow<DanmakuLoadSnapshot> = requestFlow
        .distinctUntilChangedBy { it?.let { EpisodeKey(it.subjectInfo.subjectId, it.episodeId) } }
        .flatMapLatest { request ->
            val episode = request?.let { EpisodeKey(it.subjectInfo.subjectId, it.episodeId) }
            if (currentEpisode != episode) manualResults.value = null
            currentEpisode = episode
            if (request == null) {
                return@flatMapLatest flowOf(DanmakuLoadSnapshot(emptyList(), DanmakuLoadingState.Idle))
            }

            val sources = mutableMapOf<DanmakuProviderId, List<DanmakuFetchResult>>()
            fun snapshot(state: DanmakuLoadingState) = sources.toMap() to state
            val automatic = flow {
                emit(snapshot(DanmakuLoadingState.Loading))
                fetchUpdates(request).onEmpty { emit(emptyList()) }.collect { batch ->
                    for ((provider, results) in batch.groupBy { it.sourceProvider }) {
                        val current = sources[provider]
                        if (current != null && current.any { it.isMatch }) {
                            val previous = current.first()
                            // 临时匹配确认后仅更新缓存，播放器沿用同一次请求的分组。
                            if (previous.isProvisional && previous.matchInfo === results.first().matchInfo) continue
                            val wasDirect = previous.providerId == DanmakuProviderId.Dandanplay &&
                                    previous.filteredDandanplayEpisodeId == null
                            // 文件变化或服务端纠正映射时，可以撤销临时直连结果。
                            val fileMatch = previous.matchInfo.method is DanmakuMatchMethod.Fuzzy
                            val revokedCache = results.first().providerId == DanmakuProviderId.Local &&
                                    previous.filteredDandanplayEpisodeId != null
                            if (results.none { it.isMatch } && !wasDirect && !fileMatch && !revokedCache) continue
                            if (results.first().providerId == DanmakuProviderId.Local &&
                                previous.providerId != DanmakuProviderId.Local
                            ) {
                                if (!wasDirect || results.first().filteredDandanplayEpisodeId == null) continue
                            }
                        }
                        sources[provider] = results
                    }
                    emit(snapshot(DanmakuLoadingState.Success))
                }
            }.catch { error ->
                if (error is CancellationException) throw error
                emit(snapshot(DanmakuLoadingState.Failed(error)))
            }
            combine(automatic, manualResults) { (automaticSources, state), manual ->
                val selected = manual?.takeIf { it.episode == episode }?.providers.orEmpty()
                DanmakuLoadSnapshot((automaticSources + selected).values.flatten(), state)
            }.distinctUntilChanged()
        }
        .onEach { danmakuLoadingStateFlow.value = it.state }
        .shareIn(flowScope, started = sharingStarted, replay = 1)

    override val fetchResultFlow: Flow<List<DanmakuFetchResult>?> = loadFlow.map { it.results }.distinctUntilChanged()

    fun overrideResults(subjectId: Int, episodeId: Int, provider: DanmakuProviderId, result: List<DanmakuFetchResult>) {
        val episode = EpisodeKey(subjectId, episodeId)
        if (currentEpisode != episode) return
        manualResults.update { previous ->
            val sources = previous?.takeIf { it.episode == episode }?.providers.orEmpty()
            ManualResults(episode, sources + (provider to result))
        }
        if (result.any { it.providerId != DanmakuProviderId.Local }) cacheManualResults(subjectId, episodeId, result)
    }
}

private val DanmakuFetchResult.isMatch get() = matchInfo.method !is DanmakuMatchMethod.NoMatch

internal val DanmakuFetchResult.sourceProvider: DanmakuProviderId
    get() = when {
        providerId != DanmakuProviderId.Local -> providerId
        matchInfo.serviceId == DanmakuServiceId.Animeko -> DanmakuProviderId.Animeko
        else -> DanmakuProviderId.Dandanplay
    }

internal fun SearchDanmakuRequest.toFetchRequest(): DanmakuFetchRequest {
    return DanmakuFetchRequest(
        subjectId = subjectInfo.subjectId,
        subjectPrimaryName = subjectInfo.displayName,
        subjectNames = subjectInfo.allNames,
        subjectPublishDate = subjectInfo.airDate,
        episodeId = episodeInfo.episodeId,
        episodeSort = episodeInfo.sort,
        episodeEp = episodeInfo.ep,
        episodeName = episodeInfo.displayName,
        episodeNames = episodeInfo.allNames,
        filename = filename,
        fileHash = fileHash,
        fileSize = fileLength,
        videoDuration = videoDuration,
        splitSeason = SplitSeasonDanmakuMatcher.create(
            splitSeason,
            subjectInfo.allNames,
            episodeInfo.sort,
            episodeInfo.ep,
        ),
    )
}

