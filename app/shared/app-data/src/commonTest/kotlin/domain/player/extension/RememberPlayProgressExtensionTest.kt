/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

@file:OptIn(UnsafeEpisodeSessionApi::class)

package me.him188.ani.app.domain.player.extension

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import me.him188.ani.app.data.models.player.EpisodeHistory
import me.him188.ani.app.data.persistent.MemoryDataStore
import me.him188.ani.app.data.persistent.database.dao.createMemoryPlaybackHistoryDao
import me.him188.ani.app.data.repository.player.EpisodeHistories
import me.him188.ani.app.data.repository.player.EpisodePlayHistoryRepository
import me.him188.ani.app.data.repository.player.EpisodePlayHistoryRepositoryImpl
import me.him188.ani.app.data.repository.player.PlaybackHistoryPendingOp
import me.him188.ani.app.domain.episode.EpisodeFetchSelectPlayState
import me.him188.ani.app.domain.episode.EpisodePlayerTestSuite
import me.him188.ani.app.domain.episode.UnsafeEpisodeSessionApi
import me.him188.ani.app.domain.episode.mediaSelectorFlow
import me.him188.ani.app.domain.episode.player
import me.him188.ani.app.domain.media.TestMediaList
import me.him188.ani.app.domain.media.resolver.MediaResolver
import me.him188.ani.app.domain.media.resolver.TestUniversalMediaResolver
import me.him188.ani.utils.coroutines.childScope
import org.openani.mediamp.PlaybackErrorCode
import org.openani.mediamp.PlaybackException
import org.openani.mediamp.test.TestMediampPlayer
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RememberPlayProgressExtensionTest : AbstractPlayerExtensionTest() {
    private val repository = EpisodePlayHistoryRepositoryImpl(
        MemoryDataStore(EpisodeHistories.Empty),
        createMemoryPlaybackHistoryDao(),
        nowMillis = { 0 },
    )

    /**
     * Loads a media through the fetch-select pipeline: [PlayerSession][me.him188.ani.app.domain.episode.PlayerSession]
     * calls `setMediaData(playWhenReady = true)`, so once settled the player is actually playing
     * (unlike v1 where tests had to write `playbackState.value = PLAYING` afterwards).
     *
     * With [advanceUntilSettled] the initial 5s report timer also fires (virtual time advances);
     * pass `false` (media loads within [runCurrent]) when the test must control timers itself.
     */
    @OptIn(UnsafeEpisodeSessionApi::class)
    private suspend fun TestScope.loadSelectedMedia(
        suite: EpisodePlayerTestSuite,
        state: EpisodeFetchSelectPlayState,
        durationMillis: Long? = 100_000L,
        mediaIndex: Int = 0,
        advanceUntilSettled: Boolean = true,
    ) {
        val media = TestMediaList[mediaIndex]
        val source = suite.mediaSelectorTestBuilder.delayedMediaSource("remember-$mediaIndex")
        source.complete(listOf(media))
        suite.setMediaDuration(durationMillis) // configure the properties reported at the open's Ready point
        state.mediaSelectorFlow.filterNotNull().first().select(media)
        if (advanceUntilSettled) {
            advanceUntilIdle()
        } else {
            runCurrent()
        }
    }

    private fun TestScope.createCase(
        periodicReportInterval: Duration = Duration.INFINITE,
        playHistoryRepository: EpisodePlayHistoryRepository = repository,
    ) = run {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))

        val testScope = this.childScope()
        val suite = EpisodePlayerTestSuite(this, testScope)
        suite.registerComponent<EpisodePlayHistoryRepository> { playHistoryRepository }
        suite.registerComponent<MediaResolver> { TestUniversalMediaResolver }

        val rememberPlayProgress = EpisodePlayerExtensionFactory { context, koin ->
            RememberPlayProgressExtension(context, koin, periodicReportInterval)
        }
        val state = suite.createState(
            listOf(
                rememberPlayProgress,
            ),
        )
        state.onUIReady()
        Triple(testScope, suite, state)
    }

    private suspend fun assertSavedHistory(
        positionMillis: Long,
        episodeId: Int = initialEpisodeId,
    ): EpisodeHistory {
        val history = repository.flow.first().single()
        assertEquals(episodeId, history.episodeId)
        assertEquals(positionMillis, history.positionMillis)
        return history
    }

    private suspend fun assertSingleSavedHistoryList(
        positionMillis: Long,
        episodeId: Int = initialEpisodeId,
    ) {
        assertSavedHistory(positionMillis, episodeId)
        assertEquals(1, repository.flow.first().size)
    }

    /** 看完的记录保留位置, 但不会再被恢复. */
    private suspend fun assertSingleFinishedHistory(
        positionMillis: Long,
        episodeId: Int = initialEpisodeId,
    ) {
        val history = assertSavedHistory(positionMillis, episodeId)
        assertTrue(history.isFinished, "expected finished: $history")
        assertEquals(1, repository.flow.first().size)
        assertNull(repository.getResumePositionMillisByEpisodeId(episodeId))
    }

    ///////////////////////////////////////////////////////////////////////////
    // Normal save cases
    ///////////////////////////////////////////////////////////////////////////

    @Test
    fun `reports after playback remains playing for five seconds`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()

        loadSelectedMedia(suite, state, advanceUntilSettled = false)
        runCurrent()
        assertEquals(emptyList(), repository.pendingOpsFlow.first())

        advanceTimeBy(4_999)
        runCurrent()
        assertEquals(emptyList(), repository.pendingOpsFlow.first())

        advanceTimeBy(1)
        runCurrent()

        assertSingleSavedHistoryList(0)
        assertEquals(
            listOf(0L),
            repository.pendingOpsFlow.first()
                .filterIsInstance<PlaybackHistoryPendingOp.Upsert>()
                .map { it.positionMillis },
        )

        testScope.cancel()
    }

    @Test
    fun `reports once per minute while playing`() = runTest {
        val (testScope, suite, state) = createCase(periodicReportInterval = 1.minutes)
        advanceUntilIdle()

        loadSelectedMedia(suite, state, advanceUntilSettled = false)
        runCurrent()
        assertEquals(emptyList(), repository.pendingOpsFlow.first())

        advanceTimeBy(5_000)
        runCurrent()

        assertEquals(
            listOf(0L),
            repository.pendingOpsFlow.first()
                .filterIsInstance<PlaybackHistoryPendingOp.Upsert>()
                .map { it.positionMillis },
        )

        suite.player.seekTo(2000)
        advanceTimeBy(59_999)
        runCurrent()
        assertEquals(1, repository.pendingOpsFlow.first().size)

        advanceTimeBy(1)
        runCurrent()
        assertEquals(
            listOf(2000L),
            repository.pendingOpsFlow.first()
                .filterIsInstance<PlaybackHistoryPendingOp.Upsert>()
                .map { it.positionMillis },
        )

        suite.player.pause()
        runCurrent()
        testScope.cancel()
    }

    @Test
    fun `reports initial and periodic progress despite short buffering hiccups`() = runTest {
        val (testScope, suite, state) = createCase(periodicReportInterval = 1.minutes)
        advanceUntilIdle()

        loadSelectedMedia(suite, state, advanceUntilSettled = false)
        suite.player.seekTo(10_000)
        runCurrent()

        // 模拟播放器每 2 秒短暂缓冲 100ms, 累计播放 5 秒后应完成首次保存
        repeat(3) {
            advanceTimeBy(2_000)
            runCurrent()
            suite.player.injectStall(true)
            advanceTimeBy(100)
            runCurrent()
            suite.player.injectStall(false)
            runCurrent()
        }
        assertEquals(
            listOf(10_000L),
            repository.pendingOpsFlow.first()
                .filterIsInstance<PlaybackHistoryPendingOp.Upsert>()
                .map { it.positionMillis },
        )

        // 继续在 2 秒播放 / 100ms 缓冲交替下累计播放满 1 分钟, 应触发定期保存
        suite.player.seekTo(70_000)
        runCurrent()
        repeat(30) {
            advanceTimeBy(2_000)
            runCurrent()
            suite.player.injectStall(true)
            advanceTimeBy(100)
            runCurrent()
            suite.player.injectStall(false)
            runCurrent()
        }
        assertEquals(
            listOf(70_000L),
            repository.pendingOpsFlow.first()
                .filterIsInstance<PlaybackHistoryPendingOp.Upsert>()
                .map { it.positionMillis },
        )

        suite.player.pause()
        runCurrent()
        testScope.cancel()
    }

    @Test
    fun `saves five seconds after playback resumes from a seek with two seconds of buffering`() = runTest {
        val (testScope, suite, state) = createCase(periodicReportInterval = 1.minutes)
        advanceUntilIdle()

        loadSelectedMedia(suite, state, advanceUntilSettled = false)
        advanceTimeBy(5_000)
        runCurrent()
        assertSingleSavedHistoryList(0)

        // 跳转并经历 2 秒缓冲 (>= 1s), 恢复播放后应在 5 秒时保存新位置
        suite.player.seekTo(15_000)
        suite.player.injectStall(true)
        advanceTimeBy(2_000)
        runCurrent()
        suite.player.injectStall(false)
        runCurrent()

        advanceTimeBy(4_999)
        runCurrent()
        assertSingleSavedHistoryList(0)

        advanceTimeBy(1)
        runCurrent()
        assertSingleSavedHistoryList(15_000)

        suite.player.pause()
        runCurrent()
        testScope.cancel()
    }

    @Test
    fun `saves immediately when paused during short buffering`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()

        loadSelectedMedia(suite, state)
        suite.player.seekTo(8_000)
        suite.player.injectStall(true)
        advanceTimeBy(200)
        runCurrent()

        suite.player.pause()
        runCurrent()
        assertSingleSavedHistoryList(8_000)

        testScope.cancel()
    }

    @Test
    fun `does nothing initially`() = runTest {
        val (testScope) = createCase()
        advanceUntilIdle()

        assertEquals(emptyList(), repository.flow.first())
        testScope.cancel()
    }

    @Test
    fun `saves play progress when pausing player`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()

        loadSelectedMedia(suite, state)

        suite.player.seekTo(1000)
        advanceUntilIdle()
        suite.player.pause()
        advanceUntilIdle()

        val history = assertSavedHistory(1000)
        assertEquals(1, history.subjectId)
        assertEquals(1f, history.episodeSort)
        assertEquals("中文条目名称", history.subjectName)
        assertEquals("", history.subjectImageUrl)
        assertEquals("Nita O'Donnell", history.episodeName)
        assertEquals(100_000, history.durationMillis)

        testScope.cancel()
    }

    @Test
    fun `when closing - saves play progress`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()

        loadSelectedMedia(suite, state)

        suite.player.seekTo(1000)
        state.onClose()
        advanceUntilIdle()

        val history = assertSavedHistory(1000)
        assertEquals(1, history.subjectId)
        assertEquals(1f, history.episodeSort)
        assertEquals("中文条目名称", history.subjectName)
        assertEquals("", history.subjectImageUrl)
        assertEquals("Nita O'Donnell", history.episodeName)
        assertEquals(100_000, history.durationMillis)
        assertEquals(1, repository.flow.first().size)

        testScope.cancel()
    }

    @Test
    fun `when position is -1 - dont save`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()

        // v2: a position fact requires a loaded media; load one without advancing timers.
        loadSelectedMedia(suite, state, advanceUntilSettled = false)

        suite.player.injectPosition(-1)
        runCurrent()
        suite.player.pause() // triggers a save evaluation at position -1
        advanceUntilIdle()

        assertEquals(
            listOf(),
            repository.flow.first(),
        )

        testScope.cancel()
    }

    @Test
    fun `when position is 0 - dont save`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()

        loadSelectedMedia(suite, state, advanceUntilSettled = false)

        suite.player.pause() // triggers a save evaluation at position 0 (not allowed for pause saves)
        advanceUntilIdle()

        assertEquals(
            listOf(),
            repository.flow.first(),
        )

        testScope.cancel()
    }

    @Test
    fun `when position is -1 - dont remove`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()
        repository.saveOrUpdate(episodeId = initialEpisodeId, 1000)

        loadSelectedMedia(suite, state, advanceUntilSettled = false)

        suite.player.injectPosition(-1)
        runCurrent()
        suite.player.pause()
        advanceUntilIdle()

        assertSingleSavedHistoryList(1000)

        testScope.cancel()
    }

    @Test
    fun `when position is 0 - dont remove`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()
        repository.saveOrUpdate(episodeId = initialEpisodeId, 1000)

        loadSelectedMedia(suite, state, advanceUntilSettled = false)

        suite.player.injectPosition(0)
        runCurrent()
        suite.player.pause()
        advanceUntilIdle()

        assertSingleSavedHistoryList(1000)

        testScope.cancel()
    }

    @Test
    fun `when finish at 1 percent - saves play progress`() = runTest {
        // v2: a natural end with a known duration snaps the position to the duration, so
        // "ended at 1%" only exists when the backend learns the real duration after the end.
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()

        loadSelectedMedia(suite, state, durationMillis = null, advanceUntilSettled = false)

        suite.player.injectPosition(1000)
        runCurrent()
        suite.player.injectEnded() // ends at 1000 while the duration is still unknown
        suite.setMediaDuration(100_000) // the duration becomes known right after the end
        advanceUntilIdle()

        assertSingleSavedHistoryList(1000)

        testScope.cancel()
    }

    @Test
    fun `when finish at end - keeps play progress but does not resume`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()
        repository.saveOrUpdate(episodeId = initialEpisodeId, 500)

        loadSelectedMedia(suite, state)

        suite.player.seekTo(100_000 - 1)
        advanceUntilIdle()
        suite.player.injectEnded() // 播放结束时播放器把位置推到时长
        advanceUntilIdle()

        assertSingleFinishedHistory(100_000)

        testScope.cancel()
    }

    @Test
    @Ignore // TODO: This behavior is currently not implemented. We should implement according to the test.
    fun `when stopPlayback at 1 percent - saves play progress`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()

        loadSelectedMedia(suite, state, advanceUntilSettled = false)

        suite.player.injectPosition(1000)
        runCurrent()
        state.player.stopPlayback()
        advanceUntilIdle()

        assertSingleSavedHistoryList(1000)

        testScope.cancel()
    }

    @Test
    @Ignore // TODO: This behavior is currently not implemented. We should implement according to the test.
    fun `when stopPlayback at end - keeps play progress but does not resume`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()
        repository.saveOrUpdate(episodeId = initialEpisodeId, 500)

        loadSelectedMedia(suite, state, advanceUntilSettled = false)

        suite.player.injectPosition(100_000 - 1)
        runCurrent()
        state.player.stopPlayback()
        advanceUntilIdle()

        assertSingleFinishedHistory(100_000 - 1)

        testScope.cancel()
    }

    @Test
    fun `when closing - does not save play progress if duration is zero`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()

        loadSelectedMedia(suite, state, advanceUntilSettled = false)

        suite.player.injectPosition(1000)
        runCurrent()
        suite.setMediaDuration(0) // duration becomes invalid before closing
        runCurrent()
        state.onClose()
        advanceUntilIdle()

        assertEquals(listOf(), repository.flow.first())

        testScope.cancel()
    }

    @Test
    fun `advancing position when paused does not save`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()

        loadSelectedMedia(suite, state)

        suite.player.seekTo(1000)
        advanceUntilIdle()
        suite.player.pause()
        advanceUntilIdle()

        suite.player.seekTo(1001) // still paused: no save evaluation
        advanceUntilIdle()

        assertSingleSavedHistoryList(1000)

        testScope.cancel()
    }

    @Test
    fun `pausing twice overrides history`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()

        loadSelectedMedia(suite, state)

        suite.player.seekTo(1000)
        advanceUntilIdle()
        suite.player.pause()
        advanceUntilIdle()

        suite.player.play()
        advanceUntilIdle()

        suite.player.seekTo(1001)
        suite.player.pause()
        advanceUntilIdle()

        assertSingleSavedHistoryList(1001)

        testScope.cancel()
    }

    @Test
    fun `removes saved when closing`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()

        loadSelectedMedia(suite, state)

        suite.player.seekTo(1000)
        advanceUntilIdle()
        suite.player.pause()
        advanceUntilIdle()
        assertSingleSavedHistoryList(1000)

        state.onClose()
        advanceUntilIdle()
        assertSingleSavedHistoryList(1000)

        testScope.cancel()
    }

    @Test
    fun `marks finished when pausing close to the end`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()

        loadSelectedMedia(suite, state)

        suite.player.seekTo(1000)
        advanceUntilIdle()
        suite.player.pause()
        advanceUntilIdle()
        assertSingleSavedHistoryList(1000)

        suite.player.play()
        advanceUntilIdle()

        suite.player.seekTo(100_000 - 1)
        advanceUntilIdle()
        suite.player.pause()
        advanceUntilIdle()
        assertSingleFinishedHistory(100_000 - 1)

        testScope.cancel()
    }

    @Test
    fun `does not mark finished if paused and skip close to the end`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()

        loadSelectedMedia(suite, state)

        suite.player.seekTo(1000)
        advanceUntilIdle()
        suite.player.pause()
        advanceUntilIdle()
        assertSingleSavedHistoryList(1000)

        // Did not return to playing.

        suite.player.seekTo(100_000 - 1)
        advanceUntilIdle()
        // current algorithm does not save the history in this case
        assertSingleSavedHistoryList(1000)

        testScope.cancel()
    }

    ///////////////////////////////////////////////////////////////////////////
    // Player error cases
    ///////////////////////////////////////////////////////////////////////////

    @Test
    fun `player error does not remove history`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()

        loadSelectedMedia(suite, state)

        suite.player.seekTo(1000)
        advanceUntilIdle()
        suite.player.pause()
        advanceUntilIdle()
        assertSavedHistory(1000)

        assertEquals(
            100_000,
            suite.player.mediaProperties.value!!.durationMillis,
        )
        suite.player.injectError(PlaybackException(PlaybackErrorCode.INTERNAL, "test error"))
        advanceUntilIdle()
        assertSingleSavedHistoryList(1000)

        testScope.cancel()
    }

    @Test
    fun `player finished when duration is zero does not remove history`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()

        loadSelectedMedia(suite, state)

        suite.player.seekTo(1000)
        advanceUntilIdle()
        suite.player.pause()
        advanceUntilIdle()
        assertSavedHistory(1000)

        suite.setMediaDuration(0)
        runCurrent()
        suite.player.injectEnded()
        advanceUntilIdle()
        assertSingleSavedHistoryList(1000)

        testScope.cancel()
    }

    @Test
    fun `player finished when duration is unknown does not remove history`() = runTest {
        // v1 used duration = -1; v2 models an unknown duration as null.
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()

        loadSelectedMedia(suite, state)

        suite.player.seekTo(1000)
        advanceUntilIdle()
        suite.player.pause()
        advanceUntilIdle()
        assertSavedHistory(1000)

        suite.setMediaDuration(null)
        runCurrent()
        suite.player.injectEnded()
        advanceUntilIdle()
        assertSingleSavedHistoryList(1000)

        testScope.cancel()
    }

    ///////////////////////////////////////////////////////////////////////////
    // Load
    ///////////////////////////////////////////////////////////////////////////

    @Test
    fun `selected media opens at saved history`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()
        repository.saveOrUpdate(episodeId = initialEpisodeId, 500)

        loadSelectedMedia(suite, state, advanceUntilSettled = false)

        // 打开时就在记忆的进度处, 不是起播后再跳转
        assertEquals(500, suite.player.currentPositionMillis.value)
        assertTrue(suite.player.state.value.isPlaying)

        testScope.cancel()
    }

    @Test
    fun `selected media opens at saved history when duration is unknown`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()
        repository.saveOrUpdate(episodeId = initialEpisodeId, 500)

        loadSelectedMedia(suite, state, durationMillis = null, advanceUntilSettled = false)

        assertEquals(500, suite.player.currentPositionMillis.value)

        testScope.cancel()
    }

    @Test
    fun `does not seek to saved history after playback starts`() = runTest {
        val (testScope, suite, _) = createCase()
        advanceUntilIdle()
        repository.saveOrUpdate(episodeId = initialEpisodeId, 500)

        // 绕过 fetch-select 管线, 在开头打开: 起播位置由加载方决定, 这个扩展不跳转
        suite.player.loadMedia(durationMs = 100_000L, playWhenReady = true, uri = "file://test")
        runCurrent()
        assertTrue(suite.player.state.value.isPlaying)
        advanceTimeBy(1_000)
        runCurrent()

        assertEquals(0, suite.player.currentPositionMillis.value)
        testScope.cancel()
    }

    @Test
    fun `keeps position when player reopens the same media data`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()
        repository.saveOrUpdate(episodeId = initialEpisodeId, 500)

        loadSelectedMedia(suite, state)
        assertEquals(500, suite.player.currentPositionMillis.value)
        val mediaData = assertNotNull(suite.player.mediaData.value)

        // Android 上视频输出超时: 播放器出错, 随后在出错位置重新打开同一个 MediaData
        suite.player.injectError(PlaybackException(PlaybackErrorCode.INTERNAL, "Detaching surface timed out"))
        runCurrent()
        val open = TestMediampPlayer.OpenBehavior.Hold()
        suite.player.openBehavior = open
        testScope.launch {
            suite.player.setMediaData(mediaData, playWhenReady = true, startPositionMillis = 30_000L)
        }
        runCurrent()
        open.release()
        advanceUntilIdle()

        assertEquals(30_000, suite.player.currentPositionMillis.value)
        testScope.cancel()
    }

    @Test
    fun `loads saved history on switch episode`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()
        repository.saveOrUpdate(episodeId = 1000, 500)
        loadSelectedMedia(suite, state, mediaIndex = 0)

        suite.player.seekTo(100_000)
        advanceUntilIdle()

        state.switchEpisode(1000)
        advanceUntilIdle()

        assertEquals(0, suite.player.currentPositionMillis.value) // Not yet loaded.

        // Simulate a new video loaded
        loadSelectedMedia(suite, state, mediaIndex = 1)
        assertEquals(500, suite.player.currentPositionMillis.value) // Opened at the saved position of episode 1000

        testScope.cancel()
    }

    ///////////////////////////////////////////////////////////////////////////
    // Switching media within the episode
    ///////////////////////////////////////////////////////////////////////////

    @Test
    fun `switching media continues from the current position`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()
        repository.saveOrUpdate(episodeId = initialEpisodeId, 500)

        val source = suite.mediaSelectorTestBuilder.delayedMediaSource("switch")
        source.complete(TestMediaList.take(2))
        val selector = state.mediaSelectorFlow.filterNotNull().first()
        selector.select(TestMediaList[0])
        advanceUntilIdle()
        assertEquals(500, suite.player.currentPositionMillis.value)
        val firstData = suite.player.mediaData.value

        suite.player.seekTo(3000)
        advanceUntilIdle()
        selector.select(TestMediaList[1])
        advanceUntilIdle()

        assertNotSame(firstData, suite.player.mediaData.value)
        assertEquals(3000, suite.player.currentPositionMillis.value)
        assertSingleSavedHistoryList(3000)

        testScope.cancel()
    }

    @Test
    fun `switching media waits for the progress to be saved before reading it`() = runTest {
        // 保存要写数据库, 比读取慢: 新资源仍应从换源时的位置开始, 而不是更早保存的进度
        val slowRepository = object : EpisodePlayHistoryRepository by repository {
            override suspend fun saveOrUpdate(
                episodeId: Int,
                positionMillis: Long,
                subjectId: Int?,
                episodeSort: Float?,
                subjectName: String?,
                subjectImageUrl: String?,
                episodeName: String?,
                durationMillis: Long?,
            ) {
                delay(1_000)
                repository.saveOrUpdate(
                    episodeId, positionMillis, subjectId, episodeSort,
                    subjectName, subjectImageUrl, episodeName, durationMillis,
                )
            }
        }
        val (testScope, suite, state) = createCase(playHistoryRepository = slowRepository)
        advanceUntilIdle()
        repository.saveOrUpdate(episodeId = initialEpisodeId, 500)

        val source = suite.mediaSelectorTestBuilder.delayedMediaSource("switch")
        source.complete(TestMediaList.take(2))
        val selector = state.mediaSelectorFlow.filterNotNull().first()
        selector.select(TestMediaList[0])
        advanceUntilIdle()

        suite.player.seekTo(3000)
        advanceUntilIdle()
        selector.select(TestMediaList[1])
        advanceUntilIdle()

        assertEquals(3000, suite.player.currentPositionMillis.value)

        testScope.cancel()
    }

    @Test
    fun `switching media after the episode ended starts from the beginning`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()

        val source = suite.mediaSelectorTestBuilder.delayedMediaSource("switch")
        source.complete(TestMediaList.take(2))
        val selector = state.mediaSelectorFlow.filterNotNull().first()
        selector.select(TestMediaList[0])
        advanceUntilIdle()

        suite.player.seekTo(100_000 - 1)
        advanceUntilIdle()
        suite.player.injectEnded()
        advanceUntilIdle()
        assertSingleFinishedHistory(100_000)

        selector.select(TestMediaList[1])
        advanceUntilIdle()

        // 看完的记录不会被恢复
        assertEquals(0, suite.player.currentPositionMillis.value)

        testScope.cancel()
    }

    @Test
    fun `marks finished on switch episode`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()
        repository.saveOrUpdate(episodeId = initialEpisodeId, 500)
        loadSelectedMedia(suite, state)

        suite.player.seekTo(100_000)
        suite.player.injectEnded()
        advanceUntilIdle()

        state.switchEpisode(1000)
        advanceUntilIdle()

        assertSingleFinishedHistory(100_000)
        testScope.cancel()
    }

    @Test
    fun `clamps position to duration and marks finished when player position greater than video duration`() = runTest {
        // https://github.com/open-ani/animeko/issues/1506
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()
        repository.saveOrUpdate(episodeId = initialEpisodeId, 500)
        loadSelectedMedia(suite, state)

        // seekTo clamps to the duration in v2; report the out-of-range position as a native fact.
        suite.player.injectPosition(100_001)
        runCurrent()
        suite.player.pause() // save evaluation with position > duration -> clamped to duration
        advanceUntilIdle()

        state.switchEpisode(1000)
        advanceUntilIdle()

        assertSingleFinishedHistory(100_000)
        testScope.cancel()
    }

    ///////////////////////////////////////////////////////////////////////////
    // Edge cases when switching episode
    ///////////////////////////////////////////////////////////////////////////


    @Test
    fun `switch episode`() = runTest {
        val (testScope, suite, state) = createCase()
        advanceUntilIdle()

        loadSelectedMedia(suite, state)

        suite.player.seekTo(3000)
        advanceUntilIdle()

        state.switchEpisode(1000)
        advanceUntilIdle()

        // Should not save for new episode 1000

        assertSingleSavedHistoryList(3000)

        testScope.cancel()
    }
}
