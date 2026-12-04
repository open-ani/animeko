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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import me.him188.ani.app.platform.IOS_ORIGINAL_FILE_PLAYBACK_OPTION
import me.him188.ani.app.platform.MpvPlayback
import me.him188.ani.app.platform.MpvPlaybackSnapshot
import me.him188.ani.app.videoplayer.ui.gesture.GestureIndicatorState
import me.him188.ani.app.videoplayer.ui.gesture.PlayerFastSkipState
import me.him188.ani.app.videoplayer.ui.gesture.SkipDirection
import org.openani.mediamp.InternalMediampApi
import org.openani.mediamp.MediampPlayer
import org.openani.mediamp.features.PlaybackSpeed
import org.openani.mediamp.source.UriMediaData

class AniIosMediampPlayerTest {
    @Test
    fun `ordinary web videos retain the default player without creating mpv`() = playerTest { players ->
        val webNative = FakeMpvPlayback()
        val web = AniMpvMediampPlayer(webNative, backgroundScope.coroutineContext)
        var mpvCreations = 0
        val router = AniIosMediampPlayer(web, { mpvCreations++; error("Unexpected mpv creation") }, backgroundScope.coroutineContext)
        players += router
        val data = UriMediaData("https://web.test/video.mkv")
        router.setMediaData(data, true, 733_000)
        assertSame(web, router.currentPlayer.value)
        assertSame(data, router.mediaData.value)
        assertEquals(733_000, router.currentPositionMillis.value)
        assertTrue(router.state.value.isPlaying)
        assertEquals(0, mpvCreations)
    }

    @Test
    fun `original file playback switches back to the web backend and preserves speed`() = playerTest { players ->
        val webNative = FakeMpvPlayback()
        val fileNative = FakeMpvPlayback()
        val web = AniMpvMediampPlayer(webNative, backgroundScope.coroutineContext)
        val file = AniMpvMediampPlayer(fileNative, backgroundScope.coroutineContext)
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
        val native = FakeMpvPlayback().apply { deferSeeks = true }
        val player = AniMpvMediampPlayer(native, backgroundScope.coroutineContext)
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
        val native = FakeMpvPlayback().apply { readyOnOpen = false }
        val player = AniMpvMediampPlayer(native, backgroundScope.coroutineContext)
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
        val web = AniMpvMediampPlayer(FakeMpvPlayback(), backgroundScope.coroutineContext)
        val fileNative = FakeMpvPlayback().apply { deferSeeks = true }
        val file = AniMpvMediampPlayer(fileNative, backgroundScope.coroutineContext)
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
        val native = FakeMpvPlayback()
        val player = AniMpvMediampPlayer(native, backgroundScope.coroutineContext)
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

    @Test
    fun `resume plays after reaching the saved position`() = playerTest { players ->
        val native = FakeMpvPlayback().apply { deferSeeks = true }
        val player = AniMpvMediampPlayer(native, backgroundScope.coroutineContext)
        players += player
        val opening = async { player.setMediaData(UriMediaData("https://emby.test/video.mkv"), true, 600_000) }
        runCurrent()
        assertFalse(native.observed.playWhenReady)
        assertEquals(600_000L, native.seekPosition)
        native.observed = native.observed.copy(positionMillis = 600_000)
        native.seekCompletion!!.invoke()
        opening.await()
        assertTrue(native.observed.playWhenReady)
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

private class FakeMpvPlayback : MpvPlayback {
    var readyOnOpen = true
    var deferSeeks = false
    var stops = 0
    val rates = mutableListOf<Float>()
    var seekCompletion: (() -> Unit)? = null
    var seekPosition = 0L
    var observed = MpvPlaybackSnapshot(
        status = 0, playWhenReady = false, buffering = false, positionMillis = 0,
        durationMillis = 1_200_000, rate = 1f, videoWidth = 1920, videoHeight = 1080,
        cacheSpeed = 0, droppedVideoFrames = 0, audioTracks = emptyList(), subtitleTracks = emptyList(),
        selectedAudioTrack = -1, selectedSubtitleTrack = -1,
    )
    override fun open(uri: String, headers: Map<String, String>, playWhenReady: Boolean) {
        observed = observed.copy(status = if (readyOnOpen) 2 else 1, positionMillis = 0, playWhenReady = playWhenReady)
    }
    override fun snapshot() = observed
    override fun play() { observed = observed.copy(playWhenReady = true) }
    override fun pause() { observed = observed.copy(playWhenReady = false) }
    override fun stop() { stops++; observed = observed.copy(status = 0, playWhenReady = false) }
    override fun close() = stop()
    override fun seekTo(positionMillis: Long, completion: () -> Unit) {
        seekPosition = positionMillis
        if (deferSeeks) {
            seekCompletion = completion
        } else {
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
