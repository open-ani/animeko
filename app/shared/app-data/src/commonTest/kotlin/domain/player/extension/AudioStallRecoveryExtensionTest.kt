/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.player.extension

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import me.him188.ani.app.domain.episode.EpisodeFetchSelectPlayState
import me.him188.ani.app.domain.episode.EpisodePlayerTestSuite
import me.him188.ani.app.videoplayer.AudioStallRecoveryControl
import me.him188.ani.app.videoplayer.RoutedMediampPlayer
import me.him188.ani.utils.coroutines.childScope
import org.openani.mediamp.MediampPlayer
import org.openani.mediamp.source.UriMediaData
import org.openani.mediamp.test.TestMediampPlayer
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class AudioStallRecoveryExtensionTest : AbstractPlayerExtensionTest() {

    private class TrackingDispatcher(private val delegate: CoroutineDispatcher) : CoroutineDispatcher() {
        var inIo = false
        var callsOffIo = 0

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            delegate.dispatch(context) {
                val prev = inIo
                inIo = true
                try {
                    block.run()
                } finally {
                    inIo = prev
                }
            }
        }
    }

    private class FakeAudioControl(
        private val ioTracker: TrackingDispatcher,
        var active: Boolean = true,
        var aid: String = "auto",
    ) : AudioStallRecoveryControl {
        var activeChecks = 0
        var reloadCount = 0
        var disableCount = 0
        var onDisableAudio: (() -> Unit)? = null
        val restoredTracks = mutableListOf<String>()

        private fun checkIo() {
            if (!ioTracker.inIo) ioTracker.callsOffIo++
        }

        override fun isAudioPlaybackActive(): Boolean {
            checkIo()
            activeChecks++
            return active && aid != "no"
        }

        override fun reloadAudioOutput(): Boolean {
            checkIo()
            reloadCount++
            return true
        }

        override fun disableAudio(): String {
            checkIo()
            disableCount++
            val prev = aid.takeIf { it != "no" } ?: "auto"
            aid = "no"
            onDisableAudio?.invoke()
            return prev
        }

        override fun restoreAudio(previousTrack: String): Boolean {
            checkIo()
            aid = previousTrack
            restoredTracks += previousTrack
            return true
        }

        override fun isAudioDisabled(): Boolean {
            checkIo()
            return aid == "no"
        }
    }

    private data class Harness(
        val scope: CoroutineScope,
        val suite: EpisodePlayerTestSuite,
        val state: EpisodeFetchSelectPlayState,
        val control: FakeAudioControl,
        val ioTracker: TrackingDispatcher,
        val hint: MutableStateFlow<Boolean>,
        val routedPlayer: RoutedMediampPlayer?,
    ) {
        val player: TestMediampPlayer get() = suite.player

        fun close() {
            assertEquals(0, ioTracker.callsOffIo, "mpv control must never be called outside ioDispatcher")
            scope.cancel()
        }
    }

    private suspend fun TestScope.createHarness(
        startPositionMillis: Long = 10_000L,
        pollDelay: () -> Duration = { 1.seconds },
        wrapRouted: Boolean = false,
    ): Harness {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val ioTracker = TrackingDispatcher(dispatcher)
        val control = FakeAudioControl(ioTracker)
        Dispatchers.setMain(dispatcher)
        val testScope = childScope()
        val suite = EpisodePlayerTestSuite(this, testScope)
        val routed = if (wrapRouted) RoutedMediampPlayer(suite.player) else null
        val exposedPlayer: MediampPlayer = routed ?: suite.player
        val hint = MutableStateFlow(false)
        val state = EpisodeFetchSelectPlayState(
            subjectId = subjectId,
            initialEpisodeId = initialEpisodeId,
            player = exposedPlayer,
            backgroundScope = testScope,
            extensions = listOf(
                EpisodePlayerExtensionFactory { ctx, _ ->
                    AudioStallRecoveryExtension(
                        context = ctx,
                        control = control,
                        showMutedHint = hint,
                        ioDispatcher = ioTracker,
                        awaitNextPoll = { delay(pollDelay()) },
                        stallPolls = 5,
                        recoveryConfirmPolls = 10,
                    )
                },
            ),
            koin = suite.koin,
            mainDispatcher = dispatcher,
        )
        state.onUIReady()
        runCurrent()
        suite.player.loadMedia(durationMs = 120_000L, playWhenReady = true, startPositionMillis = startPositionMillis)
        runCurrent()
        return Harness(testScope, suite, state, control, ioTracker, hint, routed)
    }

    private fun TestScope.advancePlayingSeconds(player: TestMediampPlayer, seconds: Int, startPosMillis: Long): Long {
        var pos = startPosMillis
        repeat(seconds) {
            pos += 1_000L
            player.injectPosition(pos)
            advanceTimeBy(1.seconds)
            runCurrent()
        }
        return pos
    }

    @Test
    fun `stall triggers ao-reload and recovers when playback advances`() = runTest {
        val h = createHarness()
        try {
            val pos = advancePlayingSeconds(h.player, 2, 10_000L)
            advanceTimeBy(5.seconds)
            runCurrent()
            assertEquals(1, h.control.reloadCount)
            assertEquals(0, h.control.disableCount)
            assertFalse(h.hint.value)

            advancePlayingSeconds(h.player, 10, pos)
            assertEquals(1, h.control.reloadCount)
            assertEquals(0, h.control.disableCount)
            assertFalse(h.hint.value)
        } finally {
            h.close()
        }
    }

    @Test
    fun `stall after ao-reload with brief buffer jump mutes and shows hint`() = runTest {
        val h = createHarness()
        try {
            advanceTimeBy(5.seconds)
            runCurrent()
            assertEquals(1, h.control.reloadCount)
            assertEquals(0, h.control.disableCount)

            // Dead device advances ~1s into initial buffer after ao-reload, then freezes again
            h.player.injectPosition(11_000L)
            advanceTimeBy(1.seconds)
            runCurrent()
            assertEquals(0, h.control.disableCount)

            advanceTimeBy(5.seconds)
            runCurrent()
            assertEquals(1, h.control.reloadCount)
            assertEquals(1, h.control.disableCount)
            assertEquals("no", h.control.aid)
            assertTrue(h.hint.value)
        } finally {
            h.close()
        }
    }

    @Test
    fun `recovered for less than 10s then stalls again mutes without second reload`() = runTest {
        val h = createHarness()
        try {
            advanceTimeBy(5.seconds)
            runCurrent()
            assertEquals(1, h.control.reloadCount)

            // Advances 9s (< 10s required) then freezes again -> goes straight to mute, no second reload
            advancePlayingSeconds(h.player, 9, 10_000L)
            assertEquals(0, h.control.disableCount)

            advanceTimeBy(5.seconds)
            runCurrent()
            assertEquals(1, h.control.reloadCount)
            assertEquals(1, h.control.disableCount)
            assertTrue(h.hint.value)
        } finally {
            h.close()
        }
    }

    @Test
    fun `second stall after 10s healthy playback reloads again and mutes when dead`() = runTest {
        val h = createHarness()
        try {
            advanceTimeBy(5.seconds)
            runCurrent()
            assertEquals(1, h.control.reloadCount)

            // Advances 10s -> considered healthy again
            advancePlayingSeconds(h.player, 10, 10_000L)
            assertEquals(0, h.control.disableCount)

            // Second stall later in same video -> starts again with ao-reload, then mutes
            advanceTimeBy(5.seconds)
            runCurrent()
            assertEquals(2, h.control.reloadCount)
            assertEquals(0, h.control.disableCount)

            advanceTimeBy(5.seconds)
            runCurrent()
            assertEquals(2, h.control.reloadCount)
            assertEquals(1, h.control.disableCount)
            assertTrue(h.hint.value)
        } finally {
            h.close()
        }
    }

    @Test
    fun `computer sleep time jump in single poll does nothing`() = runTest {
        var nextDelay = 60.seconds
        val h = createHarness(pollDelay = { nextDelay })
        try {
            // 60s wall-clock sleep across a single poll must count as only 1 poll, not a 5s stall
            advanceTimeBy(60.seconds)
            runCurrent()
            assertEquals(0, h.control.reloadCount)
            assertEquals(0, h.control.disableCount)

            // Playback resumes normally after wake
            nextDelay = 1.seconds
            h.player.injectPosition(11_000L)
            advanceTimeBy(1.seconds)
            runCurrent()
            assertEquals(0, h.control.reloadCount)
        } finally {
            h.close()
        }
    }

    @Test
    fun `buffering paused seeking ended slow open slow BT data and casting do nothing`() = runTest {
        val h = createHarness(wrapRouted = true)
        try {
            // Network buffering / linear BT underrun (paused-for-cache=yes -> isBuffering=true)
            h.player.injectStall(true)
            runCurrent()
            val checksWhileBuffering = h.control.activeChecks
            advanceTimeBy(10.seconds)
            runCurrent()
            assertEquals(checksWhileBuffering, h.control.activeChecks, "must not poll while buffering")
            assertEquals(0, h.control.reloadCount)
            h.player.injectStall(false)
            runCurrent()

            // User paused (must not poll while paused)
            h.player.pause()
            runCurrent()
            val checksWhilePaused = h.control.activeChecks
            advanceTimeBy(10.seconds)
            runCurrent()
            assertEquals(checksWhilePaused, h.control.activeChecks, "must not poll while paused")
            assertEquals(0, h.control.reloadCount)
            h.player.play()
            runCurrent()

            // Slow BT seek into undownloaded piece (isPlaying stays true, mpv seeking=yes & core-idle=yes -> active=false)
            h.control.active = false
            advanceTimeBy(10.seconds)
            runCurrent()
            assertEquals(0, h.control.reloadCount)
            h.control.active = true

            // Casting (must not poll local mpv while casting)
            val remotePlayer = TestMediampPlayer(StandardTestDispatcher(testScheduler))
            h.routedPlayer!!.routeTo(remotePlayer)
            remotePlayer.loadMedia(durationMs = 120_000L, playWhenReady = true)
            runCurrent()
            val checksWhileCasting = h.control.activeChecks
            advanceTimeBy(10.seconds)
            runCurrent()
            assertEquals(checksWhileCasting, h.control.activeChecks, "must not poll while casting")
            assertEquals(0, h.control.reloadCount)
            h.routedPlayer.routeTo(null)
            h.player.loadMedia(durationMs = 120_000L, playWhenReady = true, startPositionMillis = 10_000L)
            runCurrent()

            // Ended (EOF)
            h.player.injectEnded()
            advanceTimeBy(10.seconds)
            runCurrent()
            assertEquals(0, h.control.reloadCount)

            // Slow open (MediaStatus.Opening)
            h.player.openBehavior = TestMediampPlayer.OpenBehavior.Hold()
            val openJob = launch { h.player.setMediaData(UriMediaData("http://slow.example/video.mp4"), playWhenReady = true) }
            advanceTimeBy(10.seconds)
            runCurrent()
            assertEquals(0, h.control.reloadCount)
            assertEquals(0, h.control.disableCount)
            assertFalse(h.hint.value)
            openJob.cancel()
        } finally {
            h.close()
        }
    }

    @Test
    fun `pause and play while muted restores aid and mutes directly if still dead`() = runTest {
        val h = createHarness(startPositionMillis = 5_000L)
        try {
            h.control.aid = "2"
            advanceTimeBy(10.seconds) // 5 polls reload + 5 polls mute
            runCurrent()
            assertEquals(1, h.control.reloadCount)
            assertEquals(1, h.control.disableCount)
            assertEquals("no", h.control.aid)
            assertTrue(h.hint.value)

            // Pause then play while muted -> restores saved aid and clears hint
            h.player.pause()
            runCurrent()
            h.player.play()
            runCurrent()
            assertEquals("2", h.control.aid)
            assertEquals(listOf("2"), h.control.restoredTracks)
            assertFalse(h.hint.value)

            // Still dead after restore -> mutes directly after 5 polls without another ao-reload
            advanceTimeBy(5.seconds)
            runCurrent()
            assertEquals(1, h.control.reloadCount)
            assertEquals(2, h.control.disableCount)
            assertEquals("no", h.control.aid)
            assertTrue(h.hint.value)
        } finally {
            h.close()
        }
    }

    @Test
    fun `state change while disableAudio is running still restores audio after pause and play`() = runTest {
        val h = createHarness(startPositionMillis = 5_000L)
        try {
            h.control.aid = "2"
            // User pauses right while disableAudio() is running, cancelling the collectLatest block
            h.control.onDisableAudio = { h.player.pause() }
            advanceTimeBy(10.seconds) // 5 polls reload + 5 polls mute
            runCurrent()
            assertEquals(1, h.control.disableCount)
            assertEquals("no", h.control.aid)
            assertFalse(h.player.state.value.playWhenReady)
            assertTrue(h.hint.value)

            // Resuming playback must restore the saved track instead of leaving sound off permanently
            h.player.play()
            runCurrent()
            assertEquals("2", h.control.aid)
            assertEquals(listOf("2"), h.control.restoredTracks)
            assertFalse(h.hint.value)
        } finally {
            h.close()
        }
    }

    @Test
    fun `next video restores aid and clears hint`() = runTest {
        val h = createHarness(startPositionMillis = 5_000L)
        try {
            h.control.aid = "2"
            advanceTimeBy(10.seconds)
            runCurrent()
            assertTrue(h.hint.value)
            assertEquals("no", h.control.aid)

            h.player.loadMedia(durationMs = 120_000L, playWhenReady = true, uri = "file://next.mp4")
            runCurrent()
            assertFalse(h.hint.value)
            assertEquals("2", h.control.aid)
            assertEquals(listOf("2"), h.control.restoredTracks)
        } finally {
            h.close()
        }
    }

    @Test
    fun `track chosen by hand while muted is kept across polls and next video`() = runTest {
        val h = createHarness(startPositionMillis = 5_000L)
        try {
            h.control.aid = "1"
            advanceTimeBy(10.seconds)
            runCurrent()
            assertTrue(h.hint.value)
            assertEquals("no", h.control.aid)

            // User picks track 3 by hand, then immediately loads next video before next poll
            h.control.aid = "3"
            h.player.loadMedia(durationMs = 120_000L, playWhenReady = true, uri = "file://next.mp4")
            runCurrent()
            assertFalse(h.hint.value)
            assertEquals("3", h.control.aid)
            assertTrue(h.control.restoredTracks.isEmpty())
        } finally {
            h.close()
        }
    }
}
