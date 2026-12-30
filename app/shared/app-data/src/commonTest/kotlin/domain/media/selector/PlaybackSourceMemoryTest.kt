/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.selector

import me.him188.ani.app.domain.media.TestMediaList
import me.him188.ani.app.platform.NetworkEnvironment
import me.him188.ani.datasources.api.WebMediaRoute
import me.him188.ani.datasources.api.source.MediaSourceKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 运行记录跨集共享，但线路、条目、源实例和解析配置的边界必须保留。 */
class PlaybackSourceMemoryTest {
    private fun media(
        episode: Int = 1,
        source: String = "web-a",
        subject: String = "https://site/subject/1",
        channel: String = "line-1",
        configuration: String = "config-1",
    ) = TestMediaList[0].copy(
        mediaId = "$source-$channel-$episode",
        mediaSourceId = source,
        kind = MediaSourceKind.WEB,
        properties = TestMediaList[0].properties.copy(webRoute = WebMediaRoute(subject, channel, configuration)),
    )

    private fun onlineMemory() = PlaybackSourceMemory().apply {
        updateEnvironment(NetworkEnvironment("wifi-1", isConnected = true, isValidated = true))
    }

    @Test
    fun `failures survive episode changes and do not affect other routes`() {
        val memory = onlineMemory()
        val failed = memory.beginAttempt(1, media())
        memory.recordFailure(failed, PlaybackSourceMemory.FailureReason.RESOLUTION)
        memory.finishAttempt(failed)

        assertFalse(memory.snapshot().allows(media(episode = 2)))
        assertTrue(memory.snapshot().allows(media(channel = "line-2")))
        assertTrue(memory.snapshot().allows(media(subject = "https://site/subject/2")))
        assertTrue(memory.snapshot().allows(media(source = "web-b")))
        assertTrue(memory.snapshot().allows(media(configuration = "config-2")))
    }

    @Test
    fun `retrying the same episode and resource keeps callbacks isolated by attempt identity`() {
        val memory = onlineMemory()
        val resource = media()
        val old = memory.beginAttempt(1, resource)
        val current = memory.beginAttempt(1, resource)

        memory.recordFailure(old, PlaybackSourceMemory.FailureReason.RESOLUTION)
        memory.recordSuccess(old)
        memory.finishAttempt(old)
        assertTrue(memory.snapshot().failures.isEmpty())
        assertNull(memory.snapshot().recentSuccess)

        memory.recordSuccess(current)
        assertTrue(memory.snapshot().isRecentSuccess(resource))
        memory.recordFailure(current, PlaybackSourceMemory.FailureReason.PLAYBACK)
        assertFalse(memory.snapshot().allows(resource))
    }

    @Test
    fun `successful retry restores only that route and records the latest success`() {
        val memory = onlineMemory()
        memory.recordFailure(memory.beginAttempt(1, media(source = "web-a")), PlaybackSourceMemory.FailureReason.PLAYBACK)
        memory.recordFailure(memory.beginAttempt(1, media(source = "web-b")), PlaybackSourceMemory.FailureReason.PLAYBACK)
        val retry = memory.beginAttempt(2, media(source = "web-b"))
        // 点选本身不能恢复自动资格，必须由播放成功的证据调用 recordSuccess。
        assertFalse(memory.snapshot().allows(media(source = "web-b")))
        memory.recordSuccess(retry)
        assertTrue(memory.snapshot().isRecentSuccess(media(episode = 3, source = "web-b")))
        assertTrue(memory.snapshot().allows(media(source = "web-b")))
        assertFalse(memory.snapshot().allows(media(source = "web-a")))
        memory.recordFailure(retry, PlaybackSourceMemory.FailureReason.PLAYBACK)
        assertNull(memory.snapshot().recentSuccess)
    }

    @Test
    fun `leaving a resource does not record failure and stale callbacks cannot change memory`() {
        val memory = onlineMemory()
        val old = memory.beginAttempt(1, media(source = "web-a"))
        val current = memory.beginAttempt(2, media(source = "web-b"))
        memory.recordSuccess(current)
        memory.recordFailure(old, PlaybackSourceMemory.FailureReason.PLAYBACK)
        memory.recordSuccess(old)
        memory.finishAttempt(old)
        assertTrue(memory.snapshot().failures.isEmpty())
        assertTrue(memory.snapshot().isRecentSuccess(media(source = "web-b")))
        memory.finishAttempt(current)
        memory.recordFailure(current, PlaybackSourceMemory.FailureReason.PLAYBACK)
        assertTrue(memory.snapshot().failures.isEmpty())
    }

    @Test
    fun `unknown network defers failures until another route succeeds in the same episode`() {
        val memory = PlaybackSourceMemory()
        val a = media(episode = 1, source = "web-a")
        val b = media(episode = 1, source = "web-b")
        val c = media(episode = 1, source = "web-c")

        memory.recordFailure(memory.beginAttempt(1, a), PlaybackSourceMemory.FailureReason.RESOLUTION)
        memory.recordFailure(memory.beginAttempt(1, b), PlaybackSourceMemory.FailureReason.PLAYBACK)
        assertTrue(memory.snapshot().failures.isEmpty())

        // 同一集后续有线路成功，证明当前网络连通，同集待定失败升级为跨集失败。
        memory.recordSuccess(memory.beginAttempt(1, c))
        assertTrue(memory.snapshot().isRecentSuccess(c))
        assertFalse(memory.snapshot().allows(a))
        assertFalse(memory.snapshot().allows(b))
        assertTrue(memory.snapshot().allows(c))
    }

    @Test
    fun `unknown network discards pending failures when no route succeeds in that episode`() {
        val memory = PlaybackSourceMemory()
        val a = media(episode = 1, source = "web-a")
        val b = media(episode = 1, source = "web-b")
        val c = media(episode = 2, source = "web-c")

        memory.recordFailure(memory.beginAttempt(1, a), PlaybackSourceMemory.FailureReason.RESOLUTION)
        memory.recordFailure(memory.beginAttempt(1, b), PlaybackSourceMemory.FailureReason.PLAYBACK)
        assertTrue(memory.snapshot().failures.isEmpty())

        // 切换到下一集后，上一集未得到成功印证的待定失败不会污染新剧集。
        memory.recordSuccess(memory.beginAttempt(2, c))
        assertTrue(memory.snapshot().failures.isEmpty())
        assertTrue(memory.snapshot().allows(media(episode = 2, source = "web-a")))
        assertTrue(memory.snapshot().allows(media(episode = 2, source = "web-b")))
    }

    @Test
    fun `offline errors do not poison routes`() {
        val memory = PlaybackSourceMemory()
        memory.updateEnvironment(NetworkEnvironment(null, false))
        memory.recordFailure(memory.beginAttempt(1, media()), PlaybackSourceMemory.FailureReason.PLAYBACK)
        assertTrue(memory.snapshot().failures.isEmpty())
    }

    @Test
    fun `connected unvalidated networks are unknown rather than offline`() {
        val memory = PlaybackSourceMemory()
        memory.updateEnvironment(NetworkEnvironment("vpn", isConnected = true, isValidated = false))
        assertNull(memory.snapshot().networkAvailable)
        memory.updateEnvironment(NetworkEnvironment("vpn", isConnected = true, isValidated = true))
        assertEquals(true, memory.snapshot().networkAvailable)
    }

    @Test
    fun `resources without reliable route metadata do not create cross episode records`() {
        val memory = onlineMemory()
        val attempt = memory.beginAttempt(1, TestMediaList[0])
        memory.recordFailure(attempt, PlaybackSourceMemory.FailureReason.PLAYBACK)
        memory.recordSuccess(attempt)
        assertTrue(memory.snapshot().failures.isEmpty())
        assertNull(memory.snapshot().recentSuccess)
    }

    @Test
    fun `clear removes records and ignores previous attempts`() {
        val memory = onlineMemory()
        val attempt = memory.beginAttempt(1, media())
        memory.recordSuccess(attempt)
        memory.clear()
        memory.recordFailure(attempt, PlaybackSourceMemory.FailureReason.PLAYBACK)
        assertTrue(memory.snapshot().failures.isEmpty())
        assertNull(memory.snapshot().recentSuccess)
    }
}
