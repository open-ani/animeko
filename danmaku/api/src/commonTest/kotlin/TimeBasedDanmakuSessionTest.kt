/*
 * Copyright (C) 2024-2025 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.danmaku.api

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import me.him188.ani.danmaku.api.provider.DanmakuMatchInfo
import me.him188.ani.danmaku.api.provider.DanmakuMatchMethod
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds

/**
 * @see DanmakuSessionAlgorithmTest
 */
internal class TimeBasedDanmakuSessionTest {
    suspend fun create(
        sequence: List<DanmakuInfo>,
    ): DanmakuCollection = TimeBasedDanmakuSession.create(
        flowOf(sequence),
        coroutineContext = currentCoroutineContext()[ContinuationInterceptor] ?: EmptyCoroutineContext,
    )

    @Test
    fun empty() = runTest {
        create(emptyList())
    }

    @Test
    fun `before all`() = runTest {
        val instance = create(
            listOf(
                dummyDanmaku(1.0),
                dummyDanmaku(2.0),
            ),
        )
        val list = instance.at(
            flowOf(0.seconds),
            { 1f },
            danmakuRegexFilterList = flowOf(emptyList()),
        ).events.toList()
        assertEquals(0, list.size)
    }

    /**
     * 弹幕列表迟于播放进度到达时 (每次 DanmakuSession 重建都会如此), 应当重新装填屏幕,
     * 而不是把当前时间之前的所有弹幕逐条当作新弹幕发出.
     */
    @Test
    fun `list arriving after progress repopulates`() = runTest {
        val listFlow = MutableSharedFlow<List<DanmakuInfo>>(replay = 1)
        listFlow.emit(emptyList())
        val session = TimeBasedDanmakuSession.create(
            listFlow,
            coroutineContext = currentCoroutineContext()[ContinuationInterceptor] ?: EmptyCoroutineContext,
        ).at(
            MutableStateFlow(60.seconds),
            { 1f },
            danmakuRegexFilterList = MutableStateFlow(emptyList()),
        )

        val events = mutableListOf<DanmakuEvent>()
        val job = launch { session.events.collect { events.add(it) } }

        // 列表还没到, 先清空屏幕
        advanceTimeBy(100)
        assertEquals(emptyList(), assertIs<DanmakuEvent.Repopulate>(events.last()).list)
        events.clear()

        listFlow.emit((1..50).map { dummyDanmaku(it.toDouble()) })
        advanceTimeBy(100)

        // 只装填 repopulateDistance (20s) 以内的弹幕, 而不是 50 条 Add
        assertEquals(
            (41..50).map { it * 1000L },
            assertIs<DanmakuEvent.Repopulate>(events.single()).list.map { it.playTimeMillis },
        )
        job.cancel()
    }

    @Test
    fun `pool handoff keeps scrolling direct comments and seeks use the filtered list`() = runTest {
        val source = DanmakuServiceId("dummy")
        val directId = matchInfo()
        val poolId = matchInfo()
        val current = MutableStateFlow(DanmakuTimeline(
            listOf(dummyDanmaku(8.0, "direct"), dummyDanmaku(11.0, "direct later")),
            directId, services = setOf(source),
        ))
        val progress = MutableStateFlow(10.seconds)
        val session = TimeBasedDanmakuSession.createWithUpdates(current).at(progress, { 1f }, MutableStateFlow(emptyList()))
        val events = mutableListOf<DanmakuEvent>()
        val job = launch { session.events.collect { events += it } }
        advanceTimeBy(100)
        assertEquals(listOf("direct"), assertIs<DanmakuEvent.Repopulate>(events.last()).list.map { it.id })
        events.clear()

        val pool = DanmakuTimeline(
            listOf(dummyDanmaku(8.0, "pool"), dummyDanmaku(11.0, "pool later")),
            poolId, directId, setOf(source),
        )
        current.value = pool
        advanceTimeBy(100)
        assertEquals(emptyList(), events)

        val ani = dummyDanmaku(9.0, "ani").copy(serviceId = DanmakuServiceId.Animeko)
        current.value = pool.copy(items = pool.items + ani)
        advanceTimeBy(100)
        assertEquals(listOf("direct", "ani"), assertIs<DanmakuEvent.Repopulate>(events.single()).list.map { it.id })
        events.clear()
        progress.value = 11.seconds
        advanceTimeBy(100)
        assertEquals("pool later", assertIs<DanmakuEvent.Add>(events.single()).danmaku.id)

        progress.value = 8.seconds
        advanceTimeBy(100)
        assertEquals(listOf("pool"), assertIs<DanmakuEvent.Repopulate>(events.last()).list.map { it.id })
        job.cancel()
    }

    @Test
    fun `empty handoff drains current comments and explicit changes repopulate from empty pool`() = runTest {
        val source = DanmakuServiceId("dummy")
        val direct = DanmakuTimeline(listOf(dummyDanmaku(8.0)), matchInfo(), services = setOf(source))
        val updates = MutableStateFlow(direct)
        val session = TimeBasedDanmakuSession.createWithUpdates(updates).at(
            MutableStateFlow(10.seconds), { 1f }, MutableStateFlow(emptyList()),
        )
        val events = mutableListOf<DanmakuEvent>()
        val job = launch { session.events.collect { events += it } }
        advanceTimeBy(100)
        events.clear()
        updates.value = DanmakuTimeline(emptyList(), matchInfo(), direct.sourceRevision, setOf(source))
        advanceTimeBy(100)
        assertEquals(emptyList(), events)
        session.requestRepopulate()
        advanceTimeBy(100)
        assertEquals(emptyList(), assertIs<DanmakuEvent.Repopulate>(events.single()).list)
        events.clear()

        updates.value = direct
        advanceTimeBy(100)
        events.clear()
        updates.value = DanmakuTimeline(listOf(dummyDanmaku(8.0, "manual")), matchInfo(), matchInfo(), setOf(source))
        advanceTimeBy(100)
        assertEquals(listOf("manual"), assertIs<DanmakuEvent.Repopulate>(events.single()).list.map { it.id })
        job.cancel()
    }

    @Test
    fun `regex refresh during handoff applies to canonical pool history`() = runTest {
        val source = DanmakuServiceId("dummy")
        val direct = DanmakuTimeline(listOf(dummyDanmaku(9.0, "direct")), matchInfo(), services = setOf(source))
        val updates = MutableStateFlow(direct)
        val filters = MutableStateFlow(emptyList<String>())
        val session = TimeBasedDanmakuSession.createWithUpdates(updates).at(MutableStateFlow(10.seconds), { 1f }, filters)
        val events = mutableListOf<DanmakuEvent>()
        val job = launch { session.events.collect { events += it } }
        advanceTimeBy(100)
        events.clear()

        updates.value = DanmakuTimeline(
            listOf(dummyDanmaku(9.0, "pool")), matchInfo(), direct.sourceRevision, setOf(source),
        )
        advanceTimeBy(100)
        assertEquals(emptyList(), events)
        filters.value = listOf("^direct$")
        advanceTimeBy(100)
        assertEquals(listOf("pool"), assertIs<DanmakuEvent.Repopulate>(events.single()).list.map { it.id })
        job.cancel()
    }

    @Test
    fun `source settings retire handoff history with an incremental refresh`() = runTest {
        val source = DanmakuServiceId("dummy")
        val direct = DanmakuTimeline(listOf(dummyDanmaku(8.0, "direct")), matchInfo(), services = setOf(source))
        val updates = MutableStateFlow(direct)
        val session = TimeBasedDanmakuSession.createWithUpdates(updates).at(
            MutableStateFlow(10.seconds), { 1f }, MutableStateFlow(emptyList()),
        )
        val events = mutableListOf<DanmakuEvent>()
        backgroundScope.launch { session.events.collect { events += it } }
        advanceTimeBy(100)
        events.clear()
        val pool = DanmakuTimeline(
            listOf(dummyDanmaku(9.0, "pool")), matchInfo(), direct.sourceRevision, setOf(source),
        )
        updates.value = pool
        advanceTimeBy(100)
        assertEquals(emptyList(), events)

        val shifted = listOf(dummyDanmaku(9.5, "pool"))
        updates.value = pool.copy(items = shifted, handoffKey = 500L)
        advanceTimeBy(100)
        assertEquals(DanmakuEvent.Repopulate(shifted, 10_000), events.single())
    }

    @Test
    fun `initial and repeated display selections do not force replacement`() = runTest {
        val items = listOf(dummyDanmaku(9.0))
        val updates = MutableStateFlow(DanmakuTimeline(items, displayRevision = 2))
        val session = TimeBasedDanmakuSession.createWithUpdates(updates).at(
            MutableStateFlow(10.seconds), { 1f }, MutableStateFlow(emptyList()),
        )
        repeat(2) {
            val frame = session.events.filterIsInstance<DanmakuEvent.Repopulate>().first { it.list.isNotEmpty() }
            assertEquals(DanmakuEvent.Repopulate(items, 10_000), frame)
        }
    }

    @Test
    fun `a different display selection while unsubscribed replaces the previous window`() = runTest {
        val keep = dummyDanmaku(9.0)
        val updates = MutableStateFlow(DanmakuTimeline(listOf(dummyDanmaku(8.0), keep), displayRevision = 1))
        val session = TimeBasedDanmakuSession.createWithUpdates(updates).at(
            MutableStateFlow(10.seconds), { 1f }, MutableStateFlow(listOf("no match")),
        )
        val frames = session.events.filterIsInstance<DanmakuEvent.Repopulate>()
        frames.first { it.list.size == 2 }
        updates.value = DanmakuTimeline(listOf(keep), displayRevision = 0)
        assertEquals(
            DanmakuEvent.Repopulate(listOf(keep), 10_000, replaceExisting = true),
            frames.first { it.list.isNotEmpty() },
        )
    }

    @Test
    fun `display change replaces retained direct comments even while paused`() = runTest {
        val source = DanmakuServiceId("dummy")
        val direct = DanmakuTimeline(listOf(dummyDanmaku(8.0, "direct")), matchInfo(), services = setOf(source))
        val updates = MutableStateFlow(direct)
        val session = TimeBasedDanmakuSession.createWithUpdates(updates).at(
            MutableStateFlow(10.seconds), { 1f }, MutableStateFlow(emptyList()),
        )
        val events = mutableListOf<DanmakuEvent>()
        backgroundScope.launch { session.events.collect { events += it } }
        advanceTimeBy(100)
        events.clear()
        val pool = DanmakuTimeline(
            listOf(dummyDanmaku(9.0, "pool")), matchInfo(), direct.sourceRevision, setOf(source),
        )
        updates.value = pool
        advanceTimeBy(100)
        assertEquals(emptyList(), events)

        updates.value = pool.copy(displayRevision = 1)
        advanceTimeBy(100)
        assertEquals(DanmakuEvent.Repopulate(pool.items, 10_000, replaceExisting = true), events.single())
        events.clear()
        updates.value = pool.copy(items = emptyList(), displayRevision = 2)
        advanceTimeBy(100)
        assertEquals(DanmakuEvent.Repopulate(emptyList(), 10_000, replaceExisting = true), events.single())
        events.clear()
        session.requestRepopulate()
        advanceTimeBy(100)
        assertEquals(DanmakuEvent.Repopulate(emptyList(), 10_000), events.single())
    }

    @Test
    fun `test filter`() = runTest {
        val danmakuList = listOf(
            dummyDanmaku(1.0, "1"),
            dummyDanmaku(2.0, "2"),
            dummyDanmaku(3.0, "3"),
        )
        val filteredList = TimeBasedDanmakuSession.filterList(danmakuList, listOf(".*"))
        assertEquals(emptyList(), filteredList)
    }

    private fun matchInfo() = DanmakuMatchInfo(DanmakuServiceId("dummy"), 1, DanmakuMatchMethod.ExactId(1, 1))

    private fun dummyDanmaku(timeSecs: Double, text: String = "$timeSecs") =
        dummyDanmaku((timeSecs * 1000).toLong(), text)

    private fun dummyDanmaku(timeMillis: Long, text: String = "$timeMillis") =
        DanmakuInfo(text, DanmakuServiceId("dummy"), text, DanmakuContent(timeMillis, 0, text, DanmakuLocation.NORMAL))
}
