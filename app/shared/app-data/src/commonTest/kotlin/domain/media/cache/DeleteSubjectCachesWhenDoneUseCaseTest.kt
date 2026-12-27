/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.cache

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.him188.ani.app.data.models.preference.MediaCacheSettings
import me.him188.ani.app.data.repository.user.Settings
import me.him188.ani.app.domain.episode.PlayingEpisode
import me.him188.ani.app.domain.episode.PlayingEpisodeRegistry
import me.him188.ani.app.domain.media.download.DownloadOperations
import me.him188.ani.app.domain.media.download.DownloadTestStorage
import me.him188.ani.app.domain.media.download.MediaDownloadManager
import me.him188.ani.app.domain.media.download.testDownload
import kotlin.test.Test
import kotlin.test.assertEquals

class DeleteSubjectCachesWhenDoneUseCaseTest {
    private class MutableSettings<T>(initial: T) : Settings<T> {
        override val flow = MutableStateFlow(initial)
        override suspend fun set(value: T) {
            flow.value = value
        }
    }

    private class Fixture(scope: TestScope, enabled: Boolean) {
        val settings = MutableSettings(MediaCacheSettings(deleteCachesWhenSubjectDone = enabled))
        val storage = DownloadTestStorage()
        val downloadManager = MediaDownloadManager(listOf(storage), scope.backgroundScope)
        val playingEpisodes = PlayingEpisodeRegistry()
        var subjectDone = true
        val downloadOperations = DownloadOperations(
            downloadManager,
            deleteCache = object : DeleteCacheUseCase {
                override suspend fun invoke(cache: MediaCache) {
                    downloadManager.deleteDownload(cache)
                }
            },
            executionScope = scope.backgroundScope,
        )
        val useCase = DeleteSubjectCachesWhenDoneUseCaseImpl(
            settings = settings,
            downloadManager = downloadManager,
            downloadOperations = downloadOperations,
            playingEpisodes = playingEpisodes,
            isSubjectDone = { subjectDone },
            scope = scope.backgroundScope,
        )

        val remainingCacheIds: List<String> get() = storage.listFlow.value.map { it.cacheId }
    }

    @Test
    fun `does nothing when disabled`() = runTest {
        val fixture = Fixture(this, enabled = false)
        fixture.storage.listFlow.value = listOf(testDownload(1, subjectId = 1), testDownload(2, subjectId = 1))
        runCurrent()

        fixture.useCase(1)
        runCurrent()

        assertEquals(listOf(testDownload(1).cacheId, testDownload(2).cacheId), fixture.remainingCacheIds)
    }

    @Test
    fun `deletes all caches of the subject only`() = runTest {
        val fixture = Fixture(this, enabled = true)
        val otherSubject = testDownload(3, subjectId = 2)
        fixture.storage.listFlow.value = listOf(
            testDownload(1, subjectId = 1),
            testDownload(2, subjectId = 1),
            otherSubject,
        )
        runCurrent()

        fixture.useCase(1)
        runCurrent()

        assertEquals(listOf(otherSubject.cacheId), fixture.remainingCacheIds)
    }

    @Test
    fun `cache of the playing episode is deleted after playback leaves it`() = runTest {
        val fixture = Fixture(this, enabled = true)
        val playingCache = testDownload(2, subjectId = 1, episodeId = 2)
        fixture.storage.listFlow.value = listOf(testDownload(1, subjectId = 1, episodeId = 1), playingCache)
        runCurrent()
        val playback = backgroundScope.launch {
            fixture.playingEpisodes.trackPlaying(PlayingEpisode(subjectId = 1, episodeId = 2))
        }
        runCurrent()

        fixture.useCase(1)
        runCurrent()
        assertEquals(listOf(playingCache.cacheId), fixture.remainingCacheIds)

        playback.cancel()
        runCurrent()
        assertEquals(emptyList(), fixture.remainingCacheIds)
    }

    @Test
    fun `deferred cache is kept when the subject is no longer done`() = runTest {
        val fixture = Fixture(this, enabled = true)
        val playingCache = testDownload(2, subjectId = 1, episodeId = 2)
        fixture.storage.listFlow.value = listOf(playingCache)
        runCurrent()
        val playback = backgroundScope.launch {
            fixture.playingEpisodes.trackPlaying(PlayingEpisode(subjectId = 1, episodeId = 2))
        }
        runCurrent()

        fixture.useCase(1)
        runCurrent()
        fixture.subjectDone = false
        playback.cancel()
        runCurrent()

        assertEquals(listOf(playingCache.cacheId), fixture.remainingCacheIds)
    }

    @Test
    fun `deferred cache waits for every player of the episode`() = runTest {
        val fixture = Fixture(this, enabled = true)
        val playingCache = testDownload(2, subjectId = 1, episodeId = 2)
        fixture.storage.listFlow.value = listOf(playingCache)
        runCurrent()
        val episode = PlayingEpisode(subjectId = 1, episodeId = 2)
        val first = backgroundScope.launch { fixture.playingEpisodes.trackPlaying(episode) }
        val second = backgroundScope.launch { fixture.playingEpisodes.trackPlaying(episode) }
        runCurrent()

        fixture.useCase(1)
        first.cancel()
        runCurrent()
        assertEquals(listOf(playingCache.cacheId), fixture.remainingCacheIds)

        second.cancel()
        runCurrent()
        assertEquals(emptyList(), fixture.remainingCacheIds)
    }
}
