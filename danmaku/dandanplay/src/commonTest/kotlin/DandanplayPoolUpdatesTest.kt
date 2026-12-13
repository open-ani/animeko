/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.danmaku.dandanplay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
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

class DandanplayPoolUpdatesTest {
    private val cache = snapshot(DanmakuProviderId.Local, 99)
    private val ready = snapshot(DanmakuProviderId.Dandanplay, 99)
    private val direct = snapshot(DanmakuProviderId.Dandanplay, null)

    private fun snapshot(provider: DanmakuProviderId, filteredEpisodeId: Long?) = listOf(
        DanmakuFetchResult(
            provider, DanmakuMatchInfo(DanmakuServiceId.Dandanplay, if (filteredEpisodeId == null) 1 else 0, DanmakuMatchMethod.ExactId(1, 1)),
            if (filteredEpisodeId == null) listOf(
                DanmakuInfo("direct", DanmakuServiceId.Dandanplay, "", DanmakuContent(0, 0, "direct", DanmakuLocation.NORMAL))
            ) else emptyList(),
            filteredEpisodeId,
        ),
    )

    @Test
    fun `empty filtered cache is emitted immediately refreshed and prevents direct requests`() = runTest {
        val times = mutableListOf<Long>()
        var calls = 0
        val values = dandanplayPoolUpdates(
            { cache }, { delay(4000); ready }, fetchDirect = { calls++; direct },
        ).onEach { times += testScheduler.currentTime }.toList()
        assertEquals(listOf(cache, ready), values)
        assertEquals(listOf(0L, 4000L), times)
        assertEquals(0, calls)
    }

    @Test
    fun `pool failure uses cached result even when cache read finishes later`() = runTest {
        var calls = 0
        val values = dandanplayPoolUpdates(
            { delay(3000); cache }, { null }, fetchDirect = { calls++; direct },
        ).toList()
        assertEquals(listOf(cache), values)
        assertEquals(0, calls)
    }

    @Test
    fun `pool failure starts direct immediately without a cache`() = runTest {
        val values = dandanplayPoolUpdates(
            { null }, { delay(100); null }, fetchDirect = { direct },
        ).toList()
        assertEquals(listOf(direct), values)
        assertEquals(100L, testScheduler.currentTime)
    }

    @Test
    fun `direct starts at two seconds and late empty pool replaces it`() = runTest {
        val times = mutableListOf<Long>()
        val values = dandanplayPoolUpdates(
            { delay(1500); null }, { delay(4000); ready }, fetchDirect = { direct },
        ).onEach { times += testScheduler.currentTime }.toList()
        assertEquals(listOf(direct.single().matchInfo, ready.single().matchInfo), values.map { it.single().matchInfo })
        assertEquals(direct.single().matchInfo, values.last().single().continuesFrom)
        assertEquals(listOf(2000L, 4000L), times)
    }

    @Test
    fun `pool ready during an active direct request cancels it`() = runTest {
        var cancelledAt: Long? = null
        val values = dandanplayPoolUpdates({ null }, { delay(2500); ready }) {
            try {
                awaitCancellation()
            } finally {
                cancelledAt = testScheduler.currentTime
            }
        }.toList()
        assertEquals(listOf(ready), values)
        assertEquals(2500L, cancelledAt)
    }

    @Test
    fun `failed direct request leaves pending pool active`() = runTest {
        val values = dandanplayPoolUpdates(
            { null }, { delay(2500); ready }, fetchDirect = { error("offline") },
        ).toList()
        assertEquals(listOf(ready), values)
    }

    @Test
    fun `fast pool does not wait for a slow cache`() = runTest {
        var calls = 0
        val values = dandanplayPoolUpdates(
            { awaitCancellation() }, { delay(100); ready }, fetchDirect = { calls++; direct },
        ).toList()
        assertEquals(listOf(ready), values)
        assertEquals(100L, testScheduler.currentTime)
        assertEquals(0, calls)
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
            }) {
                directStarted.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    directCancelled = true
                }
            }.toList()
        }
        directStarted.await()
        load.cancelAndJoin()
        assertTrue(poolCancelled)
        assertTrue(directCancelled)
    }
}
