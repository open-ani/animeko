/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.openani.mediamp.MediaLoadCancellationException
import org.openani.mediamp.MediaStatus
import org.openani.mediamp.PlaybackEvent
import org.openani.mediamp.PlayerState
import org.openani.mediamp.source.UriMediaData
import org.openani.mediamp.test.TestMediampPlayer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RoutedMediampPlayerTest {
    private class Fixture(scope: TestScope) {
        private val dispatcher = StandardTestDispatcher(scope.testScheduler)
        val local = TestMediampPlayer(scope.backgroundScope.coroutineContext + dispatcher)
        val remote = TestMediampPlayer(scope.backgroundScope.coroutineContext + dispatcher)
        val player = RoutedMediampPlayer(local)
    }

    private fun runRoutedTest(block: suspend Fixture.(TestScope) -> Unit) = runTest {
        Fixture(this).block(this)
    }

    private fun media(name: String) = UriMediaData("http://example.com/$name.mp4")

    @Test
    fun `plays on the local player by default`() = runRoutedTest {
        player.setMediaData(media("a"), playWhenReady = true)

        assertEquals(MediaStatus.Ready, local.state.value.mediaStatus)
        assertEquals(local.state.value, player.state.value)
        assertSame(local.mediaData.value, player.mediaData.value)
        assertNull(player.remote.value)
        assertSame(local.impl, player.impl)
        assertSame(local.features, player.features)
        assertSame(local, player.localBackend())
        assertSame(local, local.localBackend())
    }

    @Test
    fun `routing to a remote stops local playback and sends commands to the remote`() = runRoutedTest { scope ->
        player.setMediaData(media("a"), playWhenReady = true)

        player.routeTo(remote)
        scope.runCurrent()
        assertEquals(MediaStatus.Idle, local.state.value.mediaStatus)
        assertSame(remote, player.remote.value)
        assertEquals(MediaStatus.Idle, player.state.value.mediaStatus)

        player.setMediaData(media("a"), playWhenReady = true, startPositionMillis = 30_000)
        assertEquals(MediaStatus.Ready, remote.state.value.mediaStatus)
        assertEquals(MediaStatus.Idle, local.state.value.mediaStatus)
        assertEquals(30_000, player.currentPositionMillis.value)

        player.pause()
        // 命令之后立即读到新状态, 不需要等待
        assertFalse(player.state.value.playWhenReady)
        assertFalse(remote.state.value.playWhenReady)
        assertEquals(0, local.pauseCallCount)

        player.seekTo(60_000)
        assertEquals(60_000, remote.currentPositionMillis.value)

        // 画面相关的仍然来自本机播放器
        assertSame(local.impl, player.impl)
        assertSame(local, player.localBackend())
    }

    @Test
    fun `routing back to local stops and closes the remote`() = runRoutedTest { scope ->
        player.routeTo(remote)
        player.setMediaData(media("a"), playWhenReady = true)

        player.routeTo(null)
        scope.runCurrent()

        assertNull(player.remote.value)
        assertEquals(MediaStatus.Released, remote.state.value.mediaStatus)
        assertEquals(MediaStatus.Idle, player.state.value.mediaStatus)

        player.setMediaData(media("a"), playWhenReady = true)
        assertTrue(local.state.value.isPlaying)
    }

    @Test
    fun `routing to the current route does nothing`() = runRoutedTest {
        player.setMediaData(media("a"), playWhenReady = true)
        player.routeTo(null)
        assertTrue(local.state.value.isPlaying)

        player.routeTo(remote)
        player.setMediaData(media("a"), playWhenReady = true)
        player.routeTo(remote)
        assertTrue(remote.state.value.isPlaying)
    }

    @Test
    fun `routing away aborts an open in flight`() = runRoutedTest { scope ->
        val hold = TestMediampPlayer.OpenBehavior.Hold()
        local.openBehavior = hold
        var failure: Throwable? = null
        val job = scope.backgroundScope.launch {
            try {
                player.setMediaData(media("a"), playWhenReady = true)
            } catch (e: Throwable) {
                failure = e
            }
        }
        scope.runCurrent()
        assertEquals(MediaStatus.Opening, player.state.value.mediaStatus)

        player.routeTo(remote)
        scope.runCurrent()

        assertTrue(job.isCompleted)
        assertIs<MediaLoadCancellationException>(failure)
        assertEquals(MediaStatus.Idle, local.state.value.mediaStatus)
    }

    @Test
    fun `state collectors follow the route`() = runRoutedTest { scope ->
        val states = ArrayList<PlayerState>()
        val positions = ArrayList<Long>()
        scope.backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { player.state.collect { states += it } }
        scope.backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            player.currentPositionMillis.collect { positions += it }
        }

        player.setMediaData(media("a"), playWhenReady = true)
        local.injectPosition(5_000)
        scope.runCurrent()
        assertTrue(states.last().isPlaying)
        assertEquals(5_000, positions.last())

        player.routeTo(remote)
        scope.runCurrent()
        assertEquals(MediaStatus.Idle, states.last().mediaStatus)
        assertEquals(0, positions.last())

        player.setMediaData(media("a"), playWhenReady = true, startPositionMillis = 5_000)
        remote.injectPosition(9_000)
        scope.runCurrent()
        assertTrue(states.last().isPlaying)
        assertEquals(9_000, positions.last())

        // 原路由的播放器之后的变化不再送达
        val count = positions.size
        local.setMediaData(media("b"), playWhenReady = true)
        local.injectPosition(1_000)
        scope.runCurrent()
        assertEquals(count, positions.size)

        // 相邻的值不重复
        assertEquals(states.size, states.zipWithNext().count { (a, b) -> a != b } + 1)
    }

    @Test
    fun `events come from the current route`() = runRoutedTest { scope ->
        val events = ArrayList<PlaybackEvent>()
        scope.backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { player.events.collect { events += it } }

        player.setMediaData(media("a"), playWhenReady = true)
        local.injectEnded()
        scope.runCurrent()
        assertEquals(1, events.count { it is PlaybackEvent.MediaEnded })

        player.routeTo(remote)
        player.setMediaData(media("a"), playWhenReady = true)
        remote.injectEnded()
        scope.runCurrent()
        assertEquals(2, events.count { it is PlaybackEvent.MediaEnded })

        // 已离开的路由不再产生事件
        local.setMediaData(media("b"), playWhenReady = true)
        local.injectEnded()
        scope.runCurrent()
        assertEquals(2, events.count { it is PlaybackEvent.MediaEnded })
    }

    @Test
    fun `terminal flow operators work on routed flows`() = runRoutedTest { scope ->
        player.setMediaData(media("a"), playWhenReady = true)

        // first() 靠在收集器里抛出异常来结束收集
        assertEquals(MediaStatus.Ready, player.state.first().mediaStatus)
        assertTrue(player.state.first { it.isPlaying }.isPlaying)

        val taken = scope.backgroundScope.launch {
            assertEquals(listOf(0L, 7_000L), player.currentPositionMillis.take(2).toList())
        }
        scope.runCurrent()
        local.injectPosition(7_000)
        scope.runCurrent()
        assertTrue(taken.isCompleted)
        assertFalse(taken.isCancelled)
    }

    @Test
    fun `close closes both players`() = runRoutedTest { scope ->
        player.routeTo(remote)
        player.setMediaData(media("a"), playWhenReady = true)

        player.close()
        scope.runCurrent()

        assertEquals(MediaStatus.Released, remote.state.value.mediaStatus)
        assertEquals(MediaStatus.Released, local.state.value.mediaStatus)
    }
}
