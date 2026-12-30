/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.player

import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.him188.ani.app.domain.cast.CastDeviceUnreachableException
import me.him188.ani.app.domain.media.TestMediaList
import me.him188.ani.app.domain.media.selector.PlaybackSourceMemory
import me.him188.ani.app.platform.NetworkEnvironment
import me.him188.ani.datasources.api.WebMediaRoute
import me.him188.ani.datasources.api.source.MediaSourceKind
import org.openani.mediamp.PlaybackErrorCode
import org.openani.mediamp.PlaybackException
import org.openani.mediamp.source.UriMediaData
import org.openani.mediamp.test.TestMediampPlayer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaybackSourceObserverTest {
    private val media = TestMediaList[0].copy(
        kind = MediaSourceKind.WEB,
        properties = TestMediaList[0].properties.copy(
            webRoute = WebMediaRoute("https://site/subject/1", "line-1", "config-1"),
        ),
    )

    @Test
    fun `ready and paused time are not success but real progress is remembered and later errors revoke it`() = runTest {
        val memory = PlaybackSourceMemory().apply {
            updateEnvironment(NetworkEnvironment("wifi", true))
        }
        val observer = PlaybackSourceObserver(memory, testScheduler.timeSource)
        val attempt = memory.beginAttempt(1, media)
        val player = TestMediampPlayer(StandardTestDispatcher(testScheduler))
        player.setMediaData(UriMediaData("https://site/video"), playWhenReady = true)
        val job = backgroundScope.launch { observer.observe(player, attempt) }
        runCurrent()
        advanceTimeBy(20_000)
        runCurrent()
        assertNull(memory.snapshot().recentSuccess)

        player.pause()
        runCurrent()
        advanceTimeBy(20_000)
        player.seekTo(100_000)
        runCurrent()
        assertNull(memory.snapshot().recentSuccess)

        player.play()
        runCurrent()
        for (second in 1..5) {
            advanceTimeBy(1_000)
            player.injectPosition(100_000L + second * 1_000)
            runCurrent()
            if (second < 5) assertNull(memory.snapshot().recentSuccess)
        }
        assertTrue(memory.snapshot().isRecentSuccess(media))
        player.injectError(PlaybackException(PlaybackErrorCode.IO, "test"))
        runCurrent()
        assertTrue(job.isCompleted)
        assertNull(memory.snapshot().recentSuccess)
        assertEquals(PlaybackSourceMemory.FailureReason.PLAYBACK, memory.snapshot().failures.values.single().reason)
        player.close()
    }

    @Test
    fun `unknown network defers load and playback failures until another route succeeds in the same episode`() = runTest {
        val memory = PlaybackSourceMemory()
        val observer = PlaybackSourceObserver(memory, testScheduler.timeSource)
        val failedRoute = media
        val workingRoute = media.copy(
            mediaId = "web-b-1",
            mediaSourceId = "web-b",
            properties = media.properties.copy(
                webRoute = WebMediaRoute("https://site/subject/1", "line-2", "config-1"),
            ),
        )

        val failedAttempt = memory.beginAttempt(1, failedRoute)
        observer.onLoadFailed(failedAttempt, VideoLoadingState.NetworkError)
        memory.finishAttempt(failedAttempt)
        assertTrue(memory.snapshot().failures.isEmpty())

        // 同集另一条线路真实播放 5 秒，证明网络正常，挂起的失败升级为跨集失败。
        val workingAttempt = memory.beginAttempt(1, workingRoute)
        val player = TestMediampPlayer(StandardTestDispatcher(testScheduler))
        player.setMediaData(UriMediaData("https://site/video-b"), playWhenReady = true)
        val job = backgroundScope.launch { observer.observe(player, workingAttempt) }
        runCurrent()
        for (second in 1..5) {
            advanceTimeBy(1_000)
            player.injectPosition(second * 1_000L)
            runCurrent()
        }
        assertTrue(memory.snapshot().isRecentSuccess(workingRoute))
        assertEquals(1, memory.snapshot().failures.size)
        assertEquals(PlaybackSourceMemory.FailureReason.RESOLUTION, memory.snapshot().failures.values.single().reason)
        job.cancel()
        player.close()
    }

    @Test
    fun `cancelled unsupported decoding cast unreachable internal and offline failures do not poison a route`() {
        val memory = PlaybackSourceMemory().apply {
            updateEnvironment(NetworkEnvironment("wifi", true))
        }
        val observer = PlaybackSourceObserver(memory)
        val attempt = memory.beginAttempt(1, media)
        val castFailure = PlaybackException(PlaybackErrorCode.IO, "cast unreachable", cause = CastDeviceUnreachableException("tv"))
        listOf(
            VideoLoadingState.Cancelled,
            VideoLoadingState.WebEngineUnavailable,
            VideoLoadingState.UnsupportedMedia,
            VideoLoadingState.CastDeviceUnreachable,
            VideoLoadingState.UnknownError(PlaybackException(PlaybackErrorCode.DECODING, "test")),
            VideoLoadingState.UnknownError(PlaybackException(PlaybackErrorCode.UNSUPPORTED_FORMAT, "test")),
            VideoLoadingState.UnknownError(PlaybackException(PlaybackErrorCode.INTERNAL, "test")),
            VideoLoadingState.UnknownError(castFailure),
        ).forEach { observer.onLoadFailed(attempt, it) }
        assertTrue(memory.snapshot().failures.isEmpty())

        memory.updateEnvironment(NetworkEnvironment(null, false))
        observer.onLoadFailed(attempt, VideoLoadingState.ResolutionTimedOut)
        observer.onLoadFailed(attempt, VideoLoadingState.OpenTimedOut())
        observer.onLoadFailed(attempt, VideoLoadingState.NetworkError)
        assertTrue(memory.snapshot().failures.isEmpty())

        memory.updateEnvironment(NetworkEnvironment("wifi", true))
        observer.onLoadFailed(attempt, VideoLoadingState.OpenTimedOut())
        assertEquals(PlaybackSourceMemory.FailureReason.PLAYBACK, memory.snapshot().failures.values.single().reason)
    }

    @Test
    fun `player cast unreachable and internal errors stop observation without recording route failure`() = runTest {
        val memory = PlaybackSourceMemory().apply {
            updateEnvironment(NetworkEnvironment("wifi", true))
        }
        val observer = PlaybackSourceObserver(memory, testScheduler.timeSource)
        for (error in listOf(
            PlaybackException(PlaybackErrorCode.IO, "cast gone", cause = CastDeviceUnreachableException("tv")),
            PlaybackException(PlaybackErrorCode.INTERNAL, "player fault"),
        )) {
            val player = TestMediampPlayer(StandardTestDispatcher(testScheduler))
            player.setMediaData(UriMediaData("https://site/video"), playWhenReady = true)
            val attempt = memory.beginAttempt(1, media)
            val job = backgroundScope.launch { observer.observe(player, attempt) }
            runCurrent()

            player.injectError(error)
            runCurrent()

            assertTrue(job.isCompleted)
            assertTrue(memory.snapshot().failures.isEmpty())
            player.close()
        }
    }
}
