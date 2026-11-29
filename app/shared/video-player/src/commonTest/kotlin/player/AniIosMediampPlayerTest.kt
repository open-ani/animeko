/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

@file:OptIn(ExperimentalCoroutinesApi::class, InternalMediampApi::class)

package me.him188.ani.app.videoplayer.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.assertIs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import me.him188.ani.app.platform.IOS_ORIGINAL_FILE_PLAYBACK_OPTION
import me.him188.ani.app.platform.VlcPlayback
import me.him188.ani.app.platform.VlcPlaybackSnapshot
import me.him188.ani.app.videoplayer.ui.gesture.GestureIndicatorState
import me.him188.ani.app.videoplayer.ui.gesture.PlayerFastSkipState
import me.him188.ani.app.videoplayer.ui.gesture.SkipDirection
import org.openani.mediamp.InternalMediampApi
import org.openani.mediamp.MediampPlayer
import org.openani.mediamp.MediaStatus
import org.openani.mediamp.PlaybackException
import org.openani.mediamp.features.PlaybackSpeed
import org.openani.mediamp.source.UriMediaData

class AniIosMediampPlayerTest {
    @Test
    fun `native playback wins over a stale stopped snapshot during opening`() = playerTest { players ->
        val native = FakeVlcPlayback().apply { readyOnOpen = false }
        val player = AniVlcMediampPlayer(native, backgroundScope.coroutineContext)
        players += player
        val opening = async { player.setMediaData(UriMediaData("https://emby.test/video.mkv"), true, 0) }
        runCurrent()
        native.observed = native.observed.copy(status = 3, nativePlaying = true)
        advanceTimeBy(250)
        runCurrent()
        assertTrue(opening.isCompleted)
        assertTrue(player.state.value.isPlaying)
        native.observed = native.observed.copy(nativePlaying = false)
        advanceTimeBy(250)
        runCurrent()
        assertEquals(MediaStatus.Ended, player.state.value.mediaStatus)
    }

    @Test
    fun `late episode resume opens the full timeline paused before seeking`() = playerTest { players ->
        val native = FakeVlcPlayback().apply {
            applyStartPosition = false
            trimDurationAtStart = true
            completePausedSeek = false
            observed = observed.copy(durationMillis = 1_314_772)
        }
        val player = AniVlcMediampPlayer(native, backgroundScope.coroutineContext)
        players += player
        val opening = async { player.setMediaData(UriMediaData("https://emby.test/episode7.mkv"), true, 1_206_860) }
        runCurrent()
        assertEquals(0, native.openStartPosition)
        assertFalse(native.openPlayWhenReady)
        assertFalse(opening.isCompleted)
        assertEquals(1_206_860, native.seekTarget)
        native.observed = native.observed.copy(positionMillis = 1_206_860)
        native.seekCompletion!!()
        runCurrent()
        assertTrue(opening.isCompleted)
        assertEquals(1_314_772, player.mediaProperties.value?.durationMillis)
        assertTrue(player.state.value.playWhenReady)
    }

    @Test
    fun `cancelled resume seek cannot start audio or complete the replaced input`() = playerTest { players ->
        val native = FakeVlcPlayback().apply { completePausedSeek = false }
        val player = AniVlcMediampPlayer(native, backgroundScope.coroutineContext)
        players += player
        val opening = async { player.setMediaData(UriMediaData("https://emby.test/first.mkv"), true, 600_000) }
        runCurrent()
        assertFalse(native.openPlayWhenReady)
        val oldCompletion = native.seekCompletion!!
        opening.cancelAndJoin()
        runCurrent()
        assertTrue(native.stops > 0)
        oldCompletion()
        runCurrent()
        assertEquals(0, native.plays)
        player.setMediaData(UriMediaData("https://emby.test/second.mkv"), true, 0)
        assertEquals(0, player.currentPositionMillis.value)
        assertTrue(player.state.value.isPlaying)
    }

    @Test
    fun `refused resume seek reports an error before playing from the wrong position`() = playerTest { players ->
        val native = FakeVlcPlayback().apply { completePausedSeek = false }
        val player = AniVlcMediampPlayer(native, backgroundScope.coroutineContext)
        players += player
        val opening = async { runCatching { player.setMediaData(UriMediaData("https://emby.test/video.mkv"), true, 600_000) } }
        runCurrent()
        native.seekCompletion!!()
        runCurrent()
        assertIs<PlaybackException>(opening.await().exceptionOrNull())
        assertIs<MediaStatus.Error>(player.state.value.mediaStatus)
        assertEquals(0, native.plays)
    }

    @Test
    fun `unchanged speed and resumed playback do not repeat native rate commands`() = playerTest { players ->
        val native = FakeVlcPlayback()
        val player = AniVlcMediampPlayer(native, backgroundScope.coroutineContext)
        players += player
        player.setMediaData(UriMediaData("https://emby.test/video.mkv"), true, 0)
        val speed = player.features[PlaybackSpeed]!!
        speed.set(1f)
        speed.set(1f)
        assertEquals(emptyList(), native.rates)
        speed.set(1.3f)
        speed.set(1.3f)
        assertEquals(listOf(1.3f), native.rates)
        player.pause()
        runCurrent()
        player.play()
        runCurrent()
        assertTrue(player.state.value.isPlaying)
        assertEquals(listOf(1.3f), native.rates)
        val skip = PlayerFastSkipState(speed, GestureIndicatorState(), 2.5f).fastSkipState
        val ticket = skip.startSkipping(SkipDirection.FORWARD)
        skip.stopSkipping(ticket)
        assertEquals(listOf(1.3f, 2.5f, 1.3f), native.rates)
    }

    @Test
    fun `long press restores native speed immediately while playback is buffering`() = playerTest { players ->
        val native = FakeVlcPlayback()
        val player = AniVlcMediampPlayer(native, backgroundScope.coroutineContext)
        players += player
        player.setMediaData(UriMediaData("https://emby.test/video.mkv"), true, 0)
        val speed = player.features[PlaybackSpeed]!!
        speed.set(1.3f)
        native.observed = native.observed.copy(buffering = true)
        advanceTimeBy(250)
        runCurrent()
        assertTrue(player.state.value.isBuffering)
        val skip = PlayerFastSkipState(speed, GestureIndicatorState(), 2.5f).fastSkipState
        val ticket = skip.startSkipping(SkipDirection.FORWARD)
        assertEquals(2.5f, native.rates.last())
        skip.stopSkipping(ticket)
        assertEquals(listOf(1.3f, 2.5f, 1.3f), native.rates)
        assertTrue(player.state.value.playWhenReady)
        native.observed = native.observed.copy(buffering = false)
        advanceTimeBy(250)
        runCurrent()
        assertEquals(listOf(1.3f, 2.5f, 1.3f), native.rates)
        assertTrue(player.state.value.isPlaying)
    }

    @Test
    fun `resuming buffered playback applies the stored speed without waiting for progress`() = playerTest { players ->
        val native = FakeVlcPlayback()
        val player = AniVlcMediampPlayer(native, backgroundScope.coroutineContext)
        players += player
        player.setMediaData(UriMediaData("https://emby.test/video.mkv"), true, 0)
        native.observed = native.observed.copy(buffering = true)
        advanceTimeBy(250)
        runCurrent()
        player.pause()
        runCurrent()
        player.features[PlaybackSpeed]!!.set(2.5f)
        assertTrue(native.rates.isEmpty())
        assertFalse(player.state.value.playWhenReady)
        player.play()
        runCurrent()
        assertEquals(listOf(2.5f), native.rates)
        assertTrue(player.state.value.isBuffering)
        assertTrue(player.state.value.playWhenReady)
    }

    @Test
    fun `opening waits for the native resume position and retains real buffering`() = playerTest { players ->
        val native = FakeVlcPlayback().apply {
            applyStartPosition = false
            completePausedSeek = false
        }
        val player = AniVlcMediampPlayer(native, backgroundScope.coroutineContext)
        players += player
        val opening = async { player.setMediaData(UriMediaData("https://emby.test/video.mkv"), true, 600_000) }
        runCurrent()
        assertFalse(opening.isCompleted)
        assertEquals(600_000, native.seekTarget)
        native.observed = native.observed.copy(positionMillis = 600_100)
        native.seekCompletion!!()
        runCurrent()
        assertTrue(opening.isCompleted)
        native.observed = native.observed.copy(status = 2, nativePlaying = true, buffering = true)
        advanceTimeBy(250)
        runCurrent()
        assertTrue(player.state.value.isBuffering)
        native.observed = native.observed.copy(buffering = false)
        advanceTimeBy(250)
        runCurrent()
        assertTrue(player.state.value.isPlaying)
    }

    @Test
    fun `rate deduplication resets when another input starts at native default speed`() = playerTest { players ->
        val native = FakeVlcPlayback()
        val player = AniVlcMediampPlayer(native, backgroundScope.coroutineContext)
        players += player
        player.setMediaData(UriMediaData("https://emby.test/first.mkv"), true, 0)
        player.features[PlaybackSpeed]!!.set(1.3f)
        player.setMediaData(UriMediaData("https://emby.test/second.mkv"), true, 0)
        assertEquals(listOf(1.3f, 1.3f), native.rates)
        assertTrue(player.state.value.isPlaying)
    }

    @Test
    fun `native playback accepts late duration updates and reports opening timeouts as errors`() = playerTest { players ->
        val native = FakeVlcPlayback().apply {
            readyOnOpen = false
            observed = observed.copy(durationMillis = 0)
        }
        val player = AniVlcMediampPlayer(native, backgroundScope.coroutineContext)
        players += player
        val data = UriMediaData("https://emby.test/video.mkv")
        val opening = async { player.setMediaData(data, true, 0) }
        runCurrent()
        native.observed = native.observed.copy(nativePlaying = true)
        advanceTimeBy(250)
        runCurrent()
        assertTrue(opening.isCompleted)
        assertEquals(null, player.mediaProperties.value?.durationMillis)
        native.observed = native.observed.copy(durationMillis = 1_314_830, positionMillis = 1_000)
        advanceTimeBy(250)
        runCurrent()
        assertEquals(1_314_830, player.mediaProperties.value?.durationMillis)
        player.stopPlayback()
        native.observed = native.observed.copy(nativePlaying = false)
        val failed = async { runCatching { player.setMediaData(UriMediaData("https://emby.test/timeout.mkv"), true, 0) } }
        runCurrent()
        advanceTimeBy(60_001)
        runCurrent()
        assertIs<PlaybackException>(failed.await().exceptionOrNull())
        assertIs<MediaStatus.Error>(player.state.value.mediaStatus)
        assertTrue(native.stops > 0)
    }

    @Test
    fun `native playback completes opening when the cached state is still opening`() = playerTest { players ->
        val native = FakeVlcPlayback().apply {
            readyOnOpen = false
            observed = observed.copy(durationMillis = 0)
        }
        val player = AniVlcMediampPlayer(native, backgroundScope.coroutineContext)
        players += player
        val opening = async { player.setMediaData(UriMediaData("https://emby.test/video.mkv"), true, 669_877) }
        runCurrent()
        native.observed = native.observed.copy(status = 1, nativePlaying = true, buffering = true, durationMillis = 1_314_830, positionMillis = 670_000)
        advanceTimeBy(250)
        runCurrent()
        assertTrue(opening.isCompleted, "Native playback must complete preparation even if the cached state lags")
        assertTrue(player.state.value.isPlaying)
        assertEquals(1_314_830, player.mediaProperties.value?.durationMillis)
        native.observed = native.observed.copy(positionMillis = 673_000)
        advanceTimeBy(250)
        runCurrent()
        assertEquals(673_000, player.currentPositionMillis.value)
        player.features[PlaybackSpeed]!!.set(2.5f)
        assertEquals(2.5f, native.rates.last())
        player.seekTo(900_000)
        native.observed = native.observed.copy(positionMillis = 900_100)
        native.seekCompletion!!()
        runCurrent()
        assertEquals(900_100, player.currentPositionMillis.value)
    }

    @Test
    fun `asynchronous original playback publishes ready duration and progressing position to collectors`() = playerTest { players ->
        val web = AniVlcMediampPlayer(FakeVlcPlayback(), backgroundScope.coroutineContext)
        val native = FakeVlcPlayback().apply {
            readyOnOpen = false
            observed = observed.copy(durationMillis = 0)
        }
        val file = AniVlcMediampPlayer(native, backgroundScope.coroutineContext)
        val router = AniIosMediampPlayer(web, { file }, backgroundScope.coroutineContext)
        players += router
        var playing = false
        var duration: Long? = null
        var position = 0L
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { router.state.collect { playing = it.isPlaying } }
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { router.mediaProperties.collect { duration = it?.durationMillis } }
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { router.currentPositionMillis.collect { position = it } }
        val opening = async { router.setMediaData(UriMediaData("https://emby.test/video.mkv", options = listOf(IOS_ORIGINAL_FILE_PLAYBACK_OPTION)), true, 669_877) }
        runCurrent()
        assertFalse(opening.isCompleted)
        native.observed = native.observed.copy(status = 2, durationMillis = 1_314_830, positionMillis = 670_000)
        advanceTimeBy(250)
        runCurrent()
        assertTrue(opening.isCompleted)
        assertTrue(playing)
        assertEquals(1_314_830, duration)
        native.observed = native.observed.copy(positionMillis = 673_000)
        advanceTimeBy(250)
        runCurrent()
        assertEquals(673_000, position)
        router.features[PlaybackSpeed]!!.set(2.5f)
        assertEquals(2.5f, native.rates.last())
    }

    @Test
    fun `ordinary web videos retain the default player without creating VLC`() = playerTest { players ->
        val webNative = FakeVlcPlayback()
        val web = AniVlcMediampPlayer(webNative, backgroundScope.coroutineContext)
        var vlcCreations = 0
        val router = AniIosMediampPlayer(web, { vlcCreations++; error("Unexpected VLC creation") }, backgroundScope.coroutineContext)
        players += router
        val data = UriMediaData("https://web.test/video.mkv")
        router.setMediaData(data, true, 733_000)
        assertSame(web, router.currentPlayer.value)
        assertSame(data, router.mediaData.value)
        assertEquals(733_000, router.currentPositionMillis.value)
        assertTrue(router.state.value.isPlaying)
        assertEquals(0, vlcCreations)
    }

    @Test
    fun `original file playback switches back to the web backend and preserves speed`() = playerTest { players ->
        val webNative = FakeVlcPlayback()
        val fileNative = FakeVlcPlayback()
        val web = AniVlcMediampPlayer(webNative, backgroundScope.coroutineContext)
        val file = AniVlcMediampPlayer(fileNative, backgroundScope.coroutineContext)
        val router = AniIosMediampPlayer(web, { file }, backgroundScope.coroutineContext)
        players += router
        router.setMediaData(UriMediaData("https://emby.test/video.mkv", options = listOf(IOS_ORIGINAL_FILE_PLAYBACK_OPTION)), true, 600_000)
        assertSame(file, router.currentPlayer.value)
        val speed = router.features[PlaybackSpeed]!!
        speed.set(1.3f)
        val skip = PlayerFastSkipState(speed, GestureIndicatorState(), 2.5f).fastSkipState
        val ticket = skip.startSkipping(SkipDirection.FORWARD)
        assertEquals(2.5f, fileNative.rates.last())
        skip.stopSkipping(ticket)
        assertEquals(1.3f, fileNative.rates.last())
        router.setMediaData(UriMediaData("https://web.test/video.mp4"), true, 0)
        assertSame(web, router.currentPlayer.value)
        assertEquals(0, router.currentPositionMillis.value)
        assertEquals(1.3f, webNative.rates.last())
        assertTrue(fileNative.stops > 0)
    }

    @Test
    fun `buffering at high speed retains play intent and completes the actual seek`() = playerTest { players ->
        val native = FakeVlcPlayback()
        val player = AniVlcMediampPlayer(native, backgroundScope.coroutineContext)
        players += player
        player.setMediaData(UriMediaData("https://emby.test/video.mkv"), true, 0)
        player.features[PlaybackSpeed]!!.set(2.5f)
        native.observed = native.observed.copy(buffering = true)
        advanceTimeBy(250)
        runCurrent()
        assertTrue(player.state.value.isBuffering)
        assertTrue(player.state.value.playWhenReady)
        player.seekTo(600_000)
        native.observed = native.observed.copy(positionMillis = 600_100, buffering = false)
        native.seekCompletion!!()
        runCurrent()
        assertEquals(600_100, player.currentPositionMillis.value)
        assertTrue(player.state.value.isPlaying)
        assertEquals(2.5f, native.rates.last())
    }

    @Test
    fun `cancelled opening stops the native load and permits another file`() = playerTest { players ->
        val native = FakeVlcPlayback().apply { readyOnOpen = false }
        val player = AniVlcMediampPlayer(native, backgroundScope.coroutineContext)
        players += player
        val opening = async { player.setMediaData(UriMediaData("https://emby.test/slow.mkv"), true, 0) }
        runCurrent()
        opening.cancelAndJoin()
        runCurrent()
        assertTrue(native.stops > 0)
        native.readyOnOpen = true
        val next = UriMediaData("https://emby.test/next.mkv")
        player.setMediaData(next, true, 0)
        assertSame(next, player.mediaData.value)
        assertTrue(player.state.value.isPlaying)
    }

    @Test
    fun `seek completion from a replaced file cannot change the web position`() = playerTest { players ->
        val web = AniVlcMediampPlayer(FakeVlcPlayback(), backgroundScope.coroutineContext)
        val fileNative = FakeVlcPlayback()
        val file = AniVlcMediampPlayer(fileNative, backgroundScope.coroutineContext)
        val router = AniIosMediampPlayer(web, { file }, backgroundScope.coroutineContext)
        players += router
        router.setMediaData(UriMediaData("https://emby.test/video.mkv", options = listOf(IOS_ORIGINAL_FILE_PLAYBACK_OPTION)), true, 0)
        router.seekTo(600_000)
        val oldCompletion = fileNative.seekCompletion!!
        router.setMediaData(UriMediaData("https://web.test/video.mp4"), true, 12_000)
        oldCompletion()
        runCurrent()
        assertSame(web, router.currentPlayer.value)
        assertEquals(12_000, router.currentPositionMillis.value)
        assertTrue(router.state.value.isPlaying)
    }

    @Test
    fun `changing speed while paused does not resume native playback`() = playerTest { players ->
        val native = FakeVlcPlayback()
        val player = AniVlcMediampPlayer(native, backgroundScope.coroutineContext)
        players += player
        player.setMediaData(UriMediaData("https://emby.test/video.mkv"), false, 0)
        val calls = native.rates.size
        player.features[PlaybackSpeed]!!.set(2.5f)
        assertEquals(calls, native.rates.size)
        assertFalse(player.state.value.playWhenReady)
        player.play()
        runCurrent()
        assertEquals(2.5f, native.rates.last())
        assertTrue(player.state.value.isPlaying)
    }

    private fun playerTest(block: suspend TestScope.(MutableList<MediampPlayer>) -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val players = mutableListOf<MediampPlayer>()
        try {
            block(players)
        } finally {
            players.forEach { it.close() }
            runCurrent()
            Dispatchers.resetMain()
        }
    }
}

private class FakeVlcPlayback : VlcPlayback {
    var readyOnOpen = true
    var applyStartPosition = true
    var trimDurationAtStart = false
    var openStartPosition: Long? = null
    var openPlayWhenReady = false
    var completePausedSeek = true
    var stops = 0
    var plays = 0
    val rates = mutableListOf<Float>()
    var seekCompletion: (() -> Unit)? = null
    var seekTarget: Long? = null
    var observed = VlcPlaybackSnapshot(0, false, false, 0, 1_200_000, 1f, 1920, 1080, 0, 0, 0, 0, 0, emptyList(), emptyList(), -1, -1)
    override fun open(uri: String, headers: Map<String, String>, startPositionMillis: Long, playWhenReady: Boolean) {
        openStartPosition = startPositionMillis
        openPlayWhenReady = playWhenReady
        observed = observed.copy(
            status = if (readyOnOpen) 2 else 1,
            positionMillis = if (applyStartPosition) startPositionMillis else 0,
            playWhenReady = playWhenReady,
            rate = 1f,
            durationMillis = if (trimDurationAtStart) observed.durationMillis - startPositionMillis else observed.durationMillis,
        )
    }
    override fun snapshot() = observed
    override fun play() { plays++; observed = observed.copy(playWhenReady = true) }
    override fun pause() { observed = observed.copy(playWhenReady = false) }
    override fun stop() { stops++; observed = observed.copy(status = 0, playWhenReady = false) }
    override fun close() = stop()
    override fun seekTo(positionMillis: Long, completion: () -> Unit) {
        seekTarget = positionMillis
        seekCompletion = completion
        if (completePausedSeek && !observed.playWhenReady) {
            observed = observed.copy(positionMillis = positionMillis)
            completion()
        }
    }
    override fun setRate(rate: Float) { rates += rate; observed = observed.copy(rate = rate) }
    override fun setVolume(volume: Float, muted: Boolean) {}
    override fun setAspectRatio(mode: Int) {}
    override fun selectAudioTrack(id: Int) {}
    override fun selectSubtitleTrack(id: Int) {}
    override fun setSubtitleDelay(delayMillis: Long) {}
    override fun addSubtitle(uri: String) = true
}
