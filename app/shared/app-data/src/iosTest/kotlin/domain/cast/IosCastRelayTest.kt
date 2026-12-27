/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import me.him188.ani.app.domain.foundation.DefaultHttpClientProvider
import me.him188.ani.app.domain.media.hls.PlatformHlsPlaybackPreparer
import me.him188.ani.app.domain.media.hls.rawHttpGet
import me.him188.ani.app.domain.media.player.data.AniSystemFileMediaData
import me.him188.ani.app.domain.settings.NoProxyProvider
import org.openani.mediamp.source.MediaExtraFiles
import org.openani.mediamp.source.SystemFileMediaData
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 在 iOS 上 (Kotlin/Native 的 socket 与文件读取) 验证转发本地文件给投屏设备的 HTTP 服务.
 *
 * 转发的判定与协议细节由桌面端的 `CastMediaPublisherTest` 覆盖; 这里只关注数据是否完整地到达对端.
 */
class IosCastRelayTest {
    private fun withRelayedFile(bytes: ByteArray, block: suspend (uri: String) -> Unit) = runBlocking {
        val file = Path(SystemTemporaryDirectory, "cast-relay-${Random.nextInt(0, Int.MAX_VALUE)}.mkv")
        SystemFileSystem.sink(file).buffered().use { it.write(bytes) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = DefaultHttpClientProvider(NoProxyProvider, scope)
        try {
            withTimeout(60_000) {
                val publisher = CastMediaPublisher(provider, PlatformHlsPlaybackPreparer(provider))
                val media = publisher.publish(
                    AniSystemFileMediaData(SystemFileMediaData(file, MediaExtraFiles.EMPTY)),
                    localAddress = "127.0.0.1",
                    options = CastMediaOptions(),
                )
                try {
                    assertTrue(media.isRelayed)
                    block(media.uri)
                } finally {
                    media.close()
                }
            }
        } finally {
            provider.forceReleaseAll()
            scope.cancel()
            SystemFileSystem.delete(file, mustExist = false)
        }
    }

    @Test
    fun `relays a whole local file`() {
        val bytes = Random(11).nextBytes(3_000_000)
        withRelayedFile(bytes) { uri ->
            val response = assertNotNull(rawHttpGet(uri))

            assertEquals(200, response.status)
            assertEquals(bytes.size.toString(), response.headers["content-length"])
            assertEquals(bytes.size, response.body.size)
            assertContentEquals(bytes, response.body)
        }
    }

    @Test
    fun `relays byte ranges of a local file`() {
        val bytes = Random(12).nextBytes(1_000_000)
        withRelayedFile(bytes) { uri ->
            val tail = assertNotNull(rawHttpGet(uri, mapOf("Range" to "bytes=990000-")))
            assertEquals(206, tail.status)
            assertEquals("bytes 990000-999999/1000000", tail.headers["content-range"])
            assertContentEquals(bytes.copyOfRange(990_000, 1_000_000), tail.body)

            val middle = assertNotNull(rawHttpGet(uri, mapOf("Range" to "bytes=1000-1999")))
            assertEquals(206, middle.status)
            assertContentEquals(bytes.copyOfRange(1000, 2000), middle.body)
        }
    }

    @Test
    fun `serves concurrent connections like a player reading the start and the index at the end`() {
        val bytes = Random(13).nextBytes(2_000_000)
        withRelayedFile(bytes) { uri ->
            val responses = coroutineScope {
                listOf("bytes=0-", "bytes=1900000-", "bytes=500000-1499999").map { range ->
                    async(Dispatchers.Default) { assertNotNull(rawHttpGet(uri, mapOf("Range" to range))) }
                }.awaitAll()
            }

            assertContentEquals(bytes, responses[0].body)
            assertContentEquals(bytes.copyOfRange(1_900_000, 2_000_000), responses[1].body)
            assertContentEquals(bytes.copyOfRange(500_000, 1_500_000), responses[2].body)
        }
    }
}
