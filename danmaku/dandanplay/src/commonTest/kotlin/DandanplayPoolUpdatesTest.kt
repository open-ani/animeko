/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.danmaku.dandanplay

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import me.him188.ani.danmaku.api.DanmakuContent
import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.DanmakuLocation
import me.him188.ani.danmaku.api.DanmakuServiceId
import me.him188.ani.danmaku.api.provider.DanmakuFetchResult
import me.him188.ani.danmaku.api.provider.DanmakuMatchInfo
import me.him188.ani.danmaku.api.provider.DanmakuMatchMethod
import me.him188.ani.danmaku.api.provider.DanmakuProviderId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DandanplayPoolUpdatesTest {
    private val cache = snapshot(DanmakuProviderId.Local, 99)
    private val ready = snapshot(DanmakuProviderId.Dandanplay, 99)
    private val direct = snapshot(DanmakuProviderId.Dandanplay, null)
    private val ordinary = snapshot(DanmakuProviderId.Local, null)

    private fun snapshot(provider: DanmakuProviderId, filteredEpisodeId: Long?) = listOf(
        DanmakuFetchResult(
            provider, DanmakuMatchInfo(DanmakuServiceId.Dandanplay, if (filteredEpisodeId == null) 1 else 0, DanmakuMatchMethod.ExactId(1, 1)),
            if (filteredEpisodeId == null) listOf(
                DanmakuInfo("direct", DanmakuServiceId.Dandanplay, "", DanmakuContent(0, 0, "direct", DanmakuLocation.NORMAL))
            ) else emptyList(),
            filteredEpisodeId,
            directDandanplayEpisodeId = if (provider == DanmakuProviderId.Dandanplay && filteredEpisodeId == null) 99 else null,
        ),
    )

    @Test
    fun `empty filtered cache is emitted immediately refreshed and prevents direct requests`() = runTest {
        val times = mutableListOf<Long>()
        var calls = 0
        val values = dandanplayPoolUpdates(
            { cache }, { delay(4000); ready }, directUpdates = flow { calls++; emit(direct) },
        ).onEach { times += testScheduler.currentTime }.toList()
        assertEquals(listOf(cache, ready), values)
        assertEquals(listOf(0L, 4000L), times)
        assertEquals(0, calls)
    }

    @Test
    fun `pool failure uses cached result even when cache read finishes later`() = runTest {
        var calls = 0
        val values = dandanplayPoolUpdates(
            { delay(1000); cache }, { null }, directUpdates = flow { calls++; emit(direct) },
        ).toList()
        assertEquals(listOf(cache), values)
        assertEquals(0, calls)
    }

    @Test
    fun `pool failure starts direct immediately without a cache`() = runTest {
        val values = dandanplayPoolUpdates(
            { null }, { delay(100); null }, directUpdates = flowOf(direct),
        ).toList()
        assertEquals(listOf(direct), values)
        assertEquals(100L, testScheduler.currentTime)
    }

    @Test
    fun `direct starts at two seconds and late empty pool replaces it`() = runTest {
        val times = mutableListOf<Long>()
        val values = dandanplayPoolUpdates(
            { delay(1500); null }, { delay(4000); ready }, directUpdates = flowOf(direct),
        ).onEach { times += testScheduler.currentTime }.toList()
        assertEquals(listOf(direct.single().matchInfo, ready.single().matchInfo), values.map { it.single().matchInfo })
        assertEquals(direct.single().matchInfo, values.last().single().continuesFrom)
        assertEquals(listOf(2000L, 4000L), times)
    }

    @Test
    fun `pool ready during an active direct request cancels it`() = runTest {
        var cancelledAt: Long? = null
        val values = dandanplayPoolUpdates({ null }, { delay(2500); ready }, directUpdates = flow {
            try {
                awaitCancellation()
            } finally {
                cancelledAt = testScheduler.currentTime
            }
        }).toList()
        assertEquals(listOf(ready), values)
        assertEquals(2500L, cancelledAt)
    }

    @Test
    fun `failed direct request leaves pending pool active`() = runTest {
        val values = dandanplayPoolUpdates(
            { null }, { delay(2500); ready }, directUpdates = flow { error("offline") },
        ).toList()
        assertEquals(listOf(ready), values)
    }

    @Test
    fun `fast pool does not wait for a slow cache`() = runTest {
        var calls = 0
        val values = dandanplayPoolUpdates(
            { awaitCancellation() }, { delay(100); ready }, directUpdates = flow { calls++; emit(direct) },
        ).toList()
        assertEquals(listOf(ready), values)
        assertEquals(100L, testScheduler.currentTime)
        assertEquals(0, calls)
    }

    @Test
    fun `slow cache miss does not postpone direct even if the pool already failed`() = runTest {
        for (failureDelay in listOf(100L, 6500L)) {
            val start = testScheduler.currentTime
            val times = mutableListOf<Long>()
            val values = dandanplayPoolUpdates(
                cachedResults = { delay(4200); null },
                fetchPool = { delay(failureDelay); null },
                directUpdates = flowOf(direct),
            ).onEach { times += testScheduler.currentTime - start }.toList()
            assertEquals(listOf(direct), values)
            assertEquals(listOf(2000L), times)
        }
    }

    @Test
    fun `late filtered cache cancels direct and still receives the refreshed pool`() = runTest {
        var cancelledAt: Long? = null
        val values = dandanplayPoolUpdates(
            cachedResults = { delay(3000); cache },
            fetchPool = { delay(4000); ready },
            directUpdates = flow {
                try {
                    assertEquals(2000L, testScheduler.currentTime)
                    emit(direct)
                    awaitCancellation()
                } finally {
                    cancelledAt = testScheduler.currentTime
                }
            },
        ).toList()
        assertEquals(3000L, cancelledAt)
        assertEquals(listOf(direct, cache, ready), values)
    }

    @Test
    fun `a corrected server mapping revokes only the wrong filtered cache`() = runTest {
        for (id in listOf(42L, 99L, null)) {
            val serverEpisode = MutableStateFlow(DandanplayMapping())
            var calls = 0
            val values = dandanplayPoolUpdates(
                cachedResults = { cache },
                fetchPool = { delay(2500); serverEpisode.value = DandanplayMapping(id, settled = true); null },
                serverEpisode = serverEpisode,
                directUpdates = flow { calls++; emit(direct) },
            ).toList()
            assertEquals(cache, values.first())
            if (id == 42L) {
                assertEquals(1, calls)
                assertEquals(DanmakuProviderId.Local, values[1].single().providerId)
                assertIs<DanmakuMatchMethod.NoMatch>(values[1].single().matchInfo.method)
                assertEquals(direct, values.last())
            } else {
                assertEquals(0, calls)
                assertEquals(listOf(cache), values)
            }
        }
    }

    @Test
    fun `a stale cache cannot interrupt direct for an already known episode`() = runTest {
        for (cacheDelay in listOf(100L, 3000L)) {
            val serverEpisode = MutableStateFlow(DandanplayMapping(42, settled = true))
            var calls = 0
            val values = dandanplayPoolUpdates(
                cachedResults = { delay(cacheDelay); cache },
                fetchPool = { delay(4000); null },
                serverEpisode = serverEpisode,
                directUpdates = flow { calls++; delay(1500); emit(direct) },
            ).toList()
            assertEquals(1, calls)
            assertEquals(listOf(direct), values)
        }
    }

    @Test
    fun `ordinary cache stays hidden when a filtered pool is ready in time`() = runTest {
        val values = dandanplayPoolUpdates(
            cachedResults = { ordinary },
            fetchPool = { delay(100); ready },
            directUpdates = flowOf(direct),
        ).toList()
        assertEquals(listOf(ready), values)
        assertEquals(100L, testScheduler.currentTime)
    }

    @Test
    fun `ordinary cache covers offline playback only when fallback starts`() = runTest {
        for (failureDelay in listOf(100L, 4000L)) {
            val start = testScheduler.currentTime
            val times = mutableListOf<Long>()
            val values = dandanplayPoolUpdates(
                cachedResults = { ordinary },
                fetchPool = { delay(failureDelay); null },
                directUpdates = flow { error("offline") },
            ).onEach { times += testScheduler.currentTime - start }.toList()
            assertEquals(listOf(ordinary), values)
            assertEquals(listOf(minOf(2000L, failureDelay)), times)
        }
    }

    @Test
    fun `cache read failure permits immediate direct on pool failure`() = runTest {
        val values = dandanplayPoolUpdates(
            cachedResults = { error("unreadable") },
            fetchPool = { delay(100); null },
            directUpdates = flowOf(direct),
        ).toList()
        assertEquals(listOf(direct), values)
        assertEquals(100L, testScheduler.currentTime)
    }

    @Test
    fun `leaving the episode cancels both requests`() = runTest {
        val directStarted = CompletableDeferred<Unit>()
        var poolCancelled = false
        var directCancelled = false
        val load = async {
            dandanplayPoolUpdates({ null }, {
                try {
                    awaitCancellation()
                } finally {
                    poolCancelled = true
                }
            }, directUpdates = flow {
                directStarted.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    directCancelled = true
                }
            }).toList()
        }
        directStarted.await()
        load.cancelAndJoin()
        assertTrue(poolCancelled)
        assertTrue(directCancelled)
    }
}
