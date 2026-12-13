/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.episode.danmaku

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.him188.ani.danmaku.api.DanmakuServiceId
import me.him188.ani.danmaku.api.provider.DanmakuEpisode
import me.him188.ani.danmaku.api.provider.DanmakuFetchRequest
import me.him188.ani.danmaku.api.provider.DanmakuFetchResult
import me.him188.ani.danmaku.api.provider.DanmakuMatchInfo
import me.him188.ani.danmaku.api.provider.DanmakuMatchMethod
import me.him188.ani.danmaku.api.provider.DanmakuProviderId
import me.him188.ani.danmaku.api.provider.DanmakuSubject
import me.him188.ani.danmaku.api.provider.MatchingDanmakuProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class MatchingDanmakuPresenterTest {
    private val subject = DanmakuSubject("1", "Show")
    private val first = DanmakuEpisode("11", "One")
    private val second = DanmakuEpisode("12", "Two")

    @Test
    fun `first snapshot finishes selection while the filtered pool is still loading`() = runTest {
        val direct = snapshot(first)
        val filtered = snapshot(first, filtered = true)
        val ready = CompletableDeferred<Unit>()
        val provider = Provider {
            flow {
                emit(direct)
                ready.await()
                emit(filtered)
            }
        }
        val published = mutableListOf<List<DanmakuFetchResult>>()
        val presenter = MatchingDanmakuPresenter(provider, backgroundScope) { published.add(it) }

        presenter.selectSubject(subject)
        runCurrent()
        presenter.selectEpisode(first)
        runCurrent()

        assertEquals(listOf(direct), published)
        assertTrue(presenter.uiState.value.hasAppliedResults)
        assertFalse(presenter.uiState.value.isLoadingDanmaku)

        ready.complete(Unit)
        runCurrent()
        assertEquals(listOf(direct, filtered), published)
    }

    @Test
    fun `new selection cancels the previous pool update`() = runTest {
        var cancelled = false
        val initial = snapshot(first)
        val replacement = snapshot(second, filtered = true)
        val provider = Provider { episode ->
            flow {
                if (episode == first) {
                    emit(initial)
                    try {
                        awaitCancellation()
                    } finally {
                        cancelled = true
                    }
                } else {
                    emit(replacement)
                }
            }
        }
        val published = mutableListOf<List<DanmakuFetchResult>>()
        val presenter = MatchingDanmakuPresenter(provider, backgroundScope) { published.add(it) }
        presenter.selectSubject(subject)
        runCurrent()
        presenter.selectEpisode(first)
        runCurrent()
        presenter.selectEpisode(second)
        runCurrent()

        assertTrue(cancelled)
        assertEquals(listOf(initial, replacement), published)
        assertEquals(second, presenter.uiState.value.selectedEpisode)
    }

    private inner class Provider(
        private val updates: (DanmakuEpisode) -> Flow<List<DanmakuFetchResult>>,
    ) : MatchingDanmakuProvider {
        override val providerId = DanmakuProviderId.Dandanplay
        override val mainServiceId = DanmakuServiceId.Dandanplay
        override suspend fun fetchSubjectList(name: String) = listOf(subject)
        override suspend fun fetchEpisodeList(subject: DanmakuSubject) = listOf(first, second)
        override fun fetchDanmakuListUpdates(subject: DanmakuSubject, episode: DanmakuEpisode) = updates(episode)
        override suspend fun fetchDanmakuList(subject: DanmakuSubject, episode: DanmakuEpisode): Nothing =
            error("Expected streaming match")

        override suspend fun fetchAutomatic(request: DanmakuFetchRequest): Nothing = error("Expected manual match")
    }

    private fun snapshot(episode: DanmakuEpisode, filtered: Boolean = false) = listOf(
        DanmakuFetchResult(
            DanmakuProviderId.Dandanplay,
            DanmakuMatchInfo(DanmakuServiceId.Dandanplay, 0, DanmakuMatchMethod.Exact(subject.name, episode.name)),
            emptyList(),
            filteredDandanplayEpisodeId = if (filtered) episode.id.toLong() else null,
        ),
    )
}
