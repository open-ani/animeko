/*
 * Copyright (C) 2024-2025 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.episode.danmaku

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.him188.ani.danmaku.api.provider.DanmakuEpisode
import me.him188.ani.danmaku.api.provider.DanmakuFetchResult
import me.him188.ani.danmaku.api.provider.DanmakuSubject
import me.him188.ani.danmaku.api.provider.MatchingDanmakuProvider


/** 手动搜索条目、选择剧集以及等待首批弹幕时的界面状态。 */
data class MatchingDanmakuUiState(
    val initialQuery: String = "",
    val isLoadingSubjects: Boolean = false,
    val subjects: List<DanmakuSubject> = emptyList(),
    val subjectError: String? = null,

    val selectedSubject: DanmakuSubject? = null,
    val isLoadingEpisodes: Boolean = false,
    val episodes: List<DanmakuEpisode> = emptyList(),
    val episodeError: String? = null,

    val selectedEpisode: DanmakuEpisode? = null,
    val isLoadingDanmaku: Boolean = false,
    val danmakuError: String? = null,

    val hasAppliedResults: Boolean = false,
)

/** 每次手选只保留一次活动请求。首批结果送达后关闭选择界面，后续快照继续更新同一集。 */
class MatchingDanmakuPresenter(
    private val matchingDanmakuProvider: MatchingDanmakuProvider,
    private val coroutineScope: CoroutineScope,
    private val onResults: (List<DanmakuFetchResult>) -> Unit,
) {
    private val _uiState = MutableStateFlow(MatchingDanmakuUiState())
    val uiState: StateFlow<MatchingDanmakuUiState> = _uiState.asStateFlow()

    private var request: Job? = null

    fun submitQuery(query: String) {
        request?.cancel()
        _uiState.value = MatchingDanmakuUiState(isLoadingSubjects = true)
        request = coroutineScope.launch {
            try {
                val subjects = matchingDanmakuProvider.fetchSubjectList(query)
                currentCoroutineContext().ensureActive()
                _uiState.update { it.copy(isLoadingSubjects = false, subjects = subjects) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                _uiState.update { it.copy(isLoadingSubjects = false, subjectError = e.message) }
            }
        }
    }

    fun selectSubject(subject: DanmakuSubject) {
        request?.cancel()
        _uiState.update {
            MatchingDanmakuUiState(subjects = it.subjects, selectedSubject = subject, isLoadingEpisodes = true)
        }
        request = coroutineScope.launch {
            try {
                val episodes = matchingDanmakuProvider.fetchEpisodeList(subject)
                currentCoroutineContext().ensureActive()
                _uiState.update { it.copy(isLoadingEpisodes = false, episodes = episodes) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                _uiState.update { it.copy(isLoadingEpisodes = false, episodeError = e.message) }
            }
        }
    }

    fun selectEpisode(episode: DanmakuEpisode) {
        val subject = _uiState.value.selectedSubject ?: return
        request?.cancel()
        _uiState.update {
            it.copy(selectedEpisode = episode, isLoadingDanmaku = true, hasAppliedResults = false, danmakuError = null)
        }
        request = coroutineScope.launch {
            try {
                matchingDanmakuProvider.fetchDanmakuListUpdates(subject, episode).collect { results ->
                    currentCoroutineContext().ensureActive()
                    onResults(results)
                    _uiState.update { it.copy(isLoadingDanmaku = false, hasAppliedResults = true) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                _uiState.update { it.copy(isLoadingDanmaku = false, danmakuError = e.message) }
            }
        }
    }
}
