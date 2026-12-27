/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.network.danmaku

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import me.him188.ani.client.apis.DanmakuAniApi
import me.him188.ani.danmaku.api.DanmakuContent
import me.him188.ani.danmaku.api.DanmakuLocation
import me.him188.ani.danmaku.api.DanmakuServiceId
import me.him188.ani.danmaku.api.provider.DanmakuFetchRequest
import me.him188.ani.datasources.api.EpisodeSort
import me.him188.ani.datasources.api.PackedDate
import kotlin.time.Duration.Companion.minutes
import me.him188.ani.danmaku.dandanplay.DandanplayPoolResult
import me.him188.ani.utils.ktor.ApiInvoker

class DanmakuApiTest {
    private val content = DanmakuContent(1234, 0xFFFFFF, "hello", DanmakuLocation.TOP)
    private val item =
        """{"id":"real-id","playTime":1234,"color":16777215,"text":"hello","location":"TOP","origin":"ANIMEKO","senderId":"user"}"""
    private val fetchRequest = DanmakuFetchRequest(
        1, "name", listOf("name"), PackedDate.Invalid,
        2, EpisodeSort(1), null, "episode",
        filename = null, fileHash = null, fileSize = null, videoDuration = 24.minutes,
    )

    private fun TestScope.api(handler: suspend (HttpRequestData) -> Pair<HttpStatusCode, String>): ApiInvoker<DanmakuAniApi> {
        val client = DanmakuAniApi(
            baseUrl = "http://test",
            httpClientEngine = MockEngine(
                MockEngineConfig().apply {
                    dispatcher = UnconfinedTestDispatcher(testScheduler)
                    addHandler { request ->
                        val (status, body) = handler(request)
                        respond(body, status, headersOf("Content-Type", "application/json"))
                    }
                },
            ),
            httpClientConfig = { it.expectSuccess = true },
        )
        return object : ApiInvoker<DanmakuAniApi> {
            override suspend fun <R> invoke(action: suspend DanmakuAniApi.() -> R): R = action(client)
        }
    }

    @Test
    fun `v2 send returns actual server id and content`() = runTest {
        val sender = AniDanmakuSender(
            api {
                assertEquals("/v2/danmaku/episodes/1/ani", it.url.encodedPath)
                HttpStatusCode.OK to item
            },
        )
        val result = sender.send(1, content)
        assertEquals("real-id", result.id)
        assertEquals("user", result.senderId)
        assertEquals(content, result.content)
        assertNull(result.quality)
    }

    @Test
    fun `v2 missing falls back to v1 once`() = runTest {
        val paths = mutableListOf<String>()
        val sender = AniDanmakuSender(
            api {
                paths += it.url.encodedPath
                if (paths.size == 1) HttpStatusCode.NotFound to "" else HttpStatusCode.OK to ""
            },
            flowOf("self"),
        )
        assertEquals(content, sender.send(1, content).content)
        assertEquals(listOf("/v2/danmaku/episodes/1/ani", "/v1/danmaku/1"), paths)
    }

    @Test
    fun `sending to a missing episode does not retry the post on v1`() = runTest {
        val paths = mutableListOf<String>()
        val sender = AniDanmakuSender(api {
            paths += it.url.encodedPath
            HttpStatusCode.NotFound to "Episode not found"
        })

        assertFailsWith<RequestFailedException> { sender.send(1, content) }
        assertEquals(listOf("/v2/danmaku/episodes/1/ani"), paths)
    }

    @Test
    fun `rejections map to typed errors without retry`() = runTest {
        for ((code, type) in listOf(
            400 to DanmakuRejectedException::class,
            441 to DanmakuRejectedException::class,
            401 to AuthorizationFailureException::class,
            403 to DanmakuSuspendedException::class,
            429 to DanmakuRateLimitedException::class,
        )) {
            var calls = 0
            val body = when (code) {
                400 -> "Danmaku content is not allowed"
                403 -> "HTTP 403: User is suspended until 2030-01-01T00:00:00Z"
                else -> "{}"
            }
            val sender = AniDanmakuSender(api { calls++; HttpStatusCode.fromValue(code) to body })
            val error = assertFailsWith<SendDanmakuException> { sender.send(1, content) }
            assertEquals(type, error::class)
            assertEquals(1, calls)
        }
    }

    @Test
    fun `Ani reading uses v2 and only missing endpoint falls back`() = runTest {
        val provider = AniDanmakuProvider(
            api {
                assertEquals("/v2/danmaku/episodes/2/ani", it.url.encodedPath)
                HttpStatusCode.OK to """{"status":"READY","items":[$item]}"""
            },
        )
        assertEquals("real-id", provider.fetchAutomatic(fetchRequest).single().list.single().id)
        val paths = mutableListOf<String>()
        val legacy = AniDanmakuProvider(
            api {
                paths += it.url.encodedPath
                if (paths.size == 1) HttpStatusCode.NotFound to ""
                else HttpStatusCode.OK to """{"danmakuList":[{"id":"legacy-id","senderId":"self","danmakuInfo":{"playTime":1234,"color":16777215,"text":"hello","location":"TOP"}}]}"""
            },
        )
        val legacyItem = legacy.fetchAutomatic(fetchRequest).single().list.single()
        assertEquals("legacy-id", legacyItem.id)
        assertNull(legacyItem.quality)
        assertEquals(listOf("/v2/danmaku/episodes/2/ani", "/v1/danmaku/2"), paths)
    }

    @Test
    fun `Ani and both Dandanplay endpoints preserve nullable and unknown scores`() = runTest {
        val scores = listOf(null, 0, 1, 2, 7)
        val items = scores.mapIndexed { index, score ->
            item.replace("real-id", "$index").replace("}", ""","quality":$score}""")
        } + item
        val client = api { request ->
            val entries = items.joinToString(",")
            HttpStatusCode.OK to if (request.url.encodedPath.endsWith("/ani")) {
                """{"status":"READY","items":[$entries]}"""
            } else {
                """{"status":"READY","dandanplayEpisodeId":99,"items":[${entries.replace("ANIMEKO", "DANDANPLAY")}]}"""
            }
        }
        val expected = scores + listOf(null)
        val ani = AniDanmakuProvider(client).fetchAutomatic(fetchRequest).single()
        assertEquals(expected, ani.list.map { it.quality })
        val source = AniDandanplayPoolSource(client, { true })
        for (pool in listOf(source.byEpisode(2), source.byDandanplayEpisode(99))) {
            val ready = assertIs<DandanplayPoolResult.Ready>(pool)
            assertEquals(expected, ready.items.map { it.quality })
        }
    }

    @Test
    fun `send validation blocks blank and overlong text before requesting`() = runTest {
        val sender = AniDanmakuSender(api { error("must not request") })
        for (text in listOf("   ", "😀".repeat(101))) {
            assertFailsWith<DanmakuRejectedException> { sender.send(1, content.copy(text = text)) }
        }
    }

    @Test
    fun `send network failure does not retry through v1 and cancellation propagates`() = runTest {
        var calls = 0
        val sender = AniDanmakuSender(api { calls++; throw IllegalStateException("offline") })
        assertFailsWith<NetworkErrorException> { sender.send(1, content) }
        assertEquals(1, calls)
        val cancelled = AniDanmakuSender(api { throw CancellationException("cancel") })
        assertFailsWith<CancellationException> { cancelled.send(1, content) }
    }

    @Test
    fun `pool disabled makes no request`() = runTest {
        val source = AniDandanplayPoolSource(api { error("must not request") }, { false })
        assertNull(source.byEpisode(1))
        assertNull(source.byDandanplayEpisode(2))
    }

    @Test
    fun `pending retries and ready retains explicit origin`() = runTest {
        var calls = 0
        val source = AniDandanplayPoolSource(
            api {
                calls++
                HttpStatusCode.OK to if (calls == 1) {
                    """{"status":"PENDING","items":[],"retryAfterSeconds":2}"""
                } else {
                    """{"status":"READY","dandanplayEpisodeId":99,"items":[${item.replace("ANIMEKO", "BAHA")}]}"""
                }
            },
            { true },
        )
        val reported = mutableListOf<Long>()
        val result = assertIs<DandanplayPoolResult.Ready>(source.byEpisode(1) { reported += it })
        assertEquals(emptyList(), reported)
        assertEquals(2, calls)
        assertEquals(2000, testScheduler.currentTime)
        assertEquals(DanmakuServiceId.Baha, result.items.single().serviceId)
        assertEquals("dandanplay:99:BAHA:real-id", result.items.single().id)
    }

    @Test
    fun `matched episode is available during pending and unavailable responses`() = runTest {
        for (status in listOf("PENDING", "UNAVAILABLE")) {
            val reported = mutableListOf<Long>()
            var calls = 0
            val source = AniDandanplayPoolSource(
                api {
                    calls++
                    if (calls > 1) {
                        assertEquals(listOf(99L), reported)
                        HttpStatusCode.TooManyRequests to ""
                    } else {
                        HttpStatusCode.OK to """{"status":"$status","dandanplayEpisodeId":99,"items":[]}"""
                    }
                }, { true },
            )
            assertNull(source.byEpisode(1) { reported.add(it) })
            assertEquals(listOf(99L), reported)
        }
    }

    @Test
    fun `pending and slow requests respect total deadline`() = runTest {
        val pending = AniDandanplayPoolSource(
            api {
                HttpStatusCode.OK to """{"status":"PENDING","items":[],"retryAfterSeconds":5}"""
            },
            { true },
        )
        assertNull(pending.byEpisode(1))
        assertEquals(30000, testScheduler.currentTime)
        val slow = AniDandanplayPoolSource(api { delay(60000); error("timeout") }, { true })
        assertNull(slow.byEpisode(1))
        assertEquals(60000, testScheduler.currentTime)
    }

    @Test
    fun `pool statuses and failures permit fallback`() = runTest {
        for (status in listOf("UNMATCHED", "UNAVAILABLE")) {
            val source = AniDandanplayPoolSource(
                api {
                    HttpStatusCode.OK to """{"status":"$status","items":[]}"""
                },
                { true },
            )
            if (status == "UNMATCHED") assertIs<DandanplayPoolResult.Unmatched>(source.byEpisode(1))
            else assertNull(source.byEpisode(1))
        }
        val limited = AniDandanplayPoolSource(api { HttpStatusCode.TooManyRequests to "" }, { true })
        assertNull(limited.byEpisode(1))
    }

    @Test
    fun `empty ready is a successful result and cancellation propagates`() = runTest {
        val source = AniDandanplayPoolSource(
            api {
                HttpStatusCode.OK to """{"status":"READY","items":[]}"""
            },
            { true },
        )
        assertEquals(emptyList(), assertIs<DandanplayPoolResult.Ready>(source.byDandanplayEpisode(99)).items)
        val cancelled = AniDandanplayPoolSource(api { throw CancellationException("cancel") }, { true })
        assertFailsWith<CancellationException> { cancelled.byEpisode(1) }
    }
}
