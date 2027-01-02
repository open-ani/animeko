/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.utils.httpdownloader

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class SegmentRequestSchedulerTest {
    private val a = DownloadId("a")
    private val b = DownloadId("b")
    private val c = DownloadId("c")
    private val d = DownloadId("d")

    /**
     * 记录分片拿到名额的顺序; 每个分片持有名额直到 [finish].
     */
    private class Recorder(private val scope: CoroutineScope, val scheduler: SegmentRequestScheduler) {
        val started = mutableListOf<String>()
        private val gates = mutableMapOf<String, CompletableDeferred<Unit>>()

        fun request(downloadId: DownloadId, segment: Int, host: String = "h"): Job {
            val name = "${downloadId.value}$segment"
            val gate = CompletableDeferred<Unit>().also { gates[name] = it }
            return scope.launch {
                scheduler.withSlot(host, downloadId) {
                    started += name
                    gate.await()
                }
            }
        }

        fun finish(name: String) {
            gates.getValue(name).complete(Unit)
        }
    }

    private fun TestScope.recorder(
        maxRequestsPerDownload: Int = 1,
        initialMode: DownloadQueueMode = DownloadQueueMode.SMART,
    ): Recorder {
        val scheduler = SegmentRequestScheduler(
            backgroundScope,
            SegmentSchedulerOptions(
                maxRequestsPerDownload = maxRequestsPerDownload,
                sampleInterval = 1.seconds,
                probeCooldownSamples = 2,
                maxProbeCooldownSamples = 4,
            ),
            initialMode = initialMode,
        )
        return Recorder(backgroundScope, scheduler)
    }

    /**
     * 报告这一秒内各任务下载的字节数, 然后测速.
     */
    private fun TestScope.sample(vararg bytes: Pair<DownloadId, Long>, scheduler: SegmentRequestScheduler) {
        bytes.forEach { (id, n) -> scheduler.addReceivedBytes(id, n) }
        advanceTimeBy(1.seconds)
        runCurrent()
    }

    @Test
    fun `only the first download runs before the speed is measured`() = runTest {
        val recorder = recorder(maxRequestsPerDownload = 2)
        recorder.scheduler.setPriority(a, 1)
        recorder.scheduler.setPriority(b, 2)
        (1..3).forEach { recorder.request(a, it) }
        (1..3).forEach { recorder.request(b, it) }
        runCurrent()
        assertEquals(listOf("a1", "a2"), recorder.started)
        assertEquals(mapOf(b to 1), recorder.scheduler.queuePositions.value)
    }

    @Test
    fun `the download keeps its slots between segments`() = runTest {
        val recorder = recorder(maxRequestsPerDownload = 2)
        recorder.scheduler.setPriority(a, 1)
        recorder.scheduler.setPriority(b, 2)
        (1..4).forEach { recorder.request(a, it) }
        recorder.request(b, 1)
        runCurrent()
        recorder.finish("a1")
        runCurrent()
        assertEquals(listOf("a1", "a2", "a3"), recorder.started)
    }

    @Test
    fun `a download with a smaller priority takes the window at once`() = runTest {
        val recorder = recorder()
        recorder.scheduler.setPriority(a, 1)
        recorder.scheduler.setPriority(b, 2)
        recorder.request(b, 1)
        runCurrent()
        recorder.request(b, 2)
        recorder.request(a, 1)
        runCurrent()
        // b 已经开始的请求不打断.
        assertEquals(listOf("b1", "a1"), recorder.started)

        // b 不在窗口里了, 不再分到名额.
        recorder.finish("b1")
        runCurrent()
        assertEquals(listOf("b1", "a1"), recorder.started)
        assertEquals(mapOf(b to 1), recorder.scheduler.queuePositions.value)
    }

    @Test
    fun `a download moved to the front takes the window`() = runTest {
        val recorder = recorder()
        recorder.scheduler.setPriority(a, 1)
        recorder.scheduler.setPriority(b, 2)
        recorder.request(a, 1)
        recorder.request(a, 2)
        recorder.request(b, 1)
        runCurrent()
        assertEquals(listOf("a1"), recorder.started)

        recorder.scheduler.setPriority(b, 0)
        runCurrent()
        recorder.finish("a1")
        runCurrent()
        assertEquals(listOf("a1", "b1"), recorder.started)
        assertEquals(mapOf(a to 1), recorder.scheduler.queuePositions.value)
    }

    @Test
    fun `equal priorities are served in arrival order`() = runTest {
        val recorder = recorder()
        recorder.scheduler.setPriority(a, 1)
        recorder.scheduler.setPriority(b, 1)
        recorder.request(b, 1)
        runCurrent()
        recorder.request(a, 1)
        runCurrent()
        assertEquals(listOf("b1"), recorder.started)
        assertEquals(mapOf(a to 1), recorder.scheduler.queuePositions.value)
    }

    @Test
    fun `downloads without a priority come last`() = runTest {
        val recorder = recorder()
        recorder.scheduler.setPriority(c, 0)
        recorder.scheduler.setPriority(b, Long.MAX_VALUE - 1)
        recorder.request(c, 1)
        runCurrent()
        recorder.request(a, 1)
        recorder.request(b, 1)
        runCurrent()
        recorder.finish("c1")
        runCurrent()
        assertEquals(listOf("c1", "b1"), recorder.started)
    }

    @Test
    fun `a download with nothing to request gives its place to the next one`() = runTest {
        val recorder = recorder()
        recorder.scheduler.setPriority(a, 1)
        recorder.scheduler.setPriority(b, 2)
        recorder.request(a, 1)
        recorder.request(b, 1)
        runCurrent()
        // a 的分片在重试退避, 暂时没有请求.
        recorder.finish("a1")
        runCurrent()
        assertEquals(listOf("a1", "b1"), recorder.started)

        // a 回来后重新排在最前.
        recorder.request(a, 2)
        recorder.request(b, 2)
        runCurrent()
        recorder.finish("b1")
        runCurrent()
        assertEquals(listOf("a1", "b1", "a2"), recorder.started)
    }

    @Test
    fun `hosts have separate windows`() = runTest {
        val recorder = recorder()
        recorder.scheduler.setPriority(a, 1)
        recorder.scheduler.setPriority(b, 2)
        recorder.request(a, 1, host = "x")
        recorder.request(a, 2, host = "x")
        recorder.request(b, 1, host = "y")
        runCurrent()
        assertEquals(listOf("a1", "b1"), recorder.started)
    }

    @Test
    fun `the window grows while the earlier downloads keep their speed`() = runTest {
        val recorder = recorder()
        val scheduler = recorder.scheduler
        listOf(a, b, c, d).forEachIndexed { index, id ->
            scheduler.setPriority(id, index.toLong())
            recorder.request(id, 1)
        }
        runCurrent()
        assertEquals(listOf("a1"), recorder.started)

        sample(a to 100, scheduler = scheduler)
        assertEquals(listOf("a1", "b1"), recorder.started)

        // a 没有变慢: 保留 b, 窗口再扩大一倍.
        sample(a to 100, b to 50, scheduler = scheduler)
        assertEquals(listOf("a1", "b1", "c1", "d1"), recorder.started)
        assertEquals(emptyMap(), scheduler.queuePositions.value)
    }

    @Test
    fun `the window shrinks back when an earlier download slows down`() = runTest {
        val recorder = recorder()
        val scheduler = recorder.scheduler
        scheduler.setPriority(a, 1)
        scheduler.setPriority(b, 2)
        (1..3).forEach { recorder.request(a, it) }
        (1..3).forEach { recorder.request(b, it) }
        runCurrent()

        sample(a to 100, scheduler = scheduler)
        assertEquals(listOf("a1", "b1"), recorder.started)

        // b 分走了 a 的速度: 退回去. b 已经开始的请求不打断, 之后不再分到名额.
        sample(a to 60, b to 40, scheduler = scheduler)
        recorder.finish("b1")
        runCurrent()
        assertEquals(listOf("a1", "b1"), recorder.started)
        assertEquals(mapOf(b to 1), scheduler.queuePositions.value)

        // 隔两次测速再试.
        sample(a to 100, scheduler = scheduler)
        assertEquals(listOf("a1", "b1"), recorder.started)
        sample(a to 100, scheduler = scheduler)
        assertEquals(listOf("a1", "b1", "b2"), recorder.started)
    }

    @Test
    fun `the window grows again only after the downloads that left it stop downloading`() = runTest {
        val recorder = recorder()
        val scheduler = recorder.scheduler
        scheduler.setPriority(a, 1)
        scheduler.setPriority(b, 2)
        (1..3).forEach { recorder.request(a, it) }
        (1..3).forEach { recorder.request(b, it) }
        runCurrent()
        sample(a to 100, scheduler = scheduler) // 放进 b
        sample(a to 60, b to 40, scheduler = scheduler) // 退回
        sample(a to 60, b to 40, scheduler = scheduler)
        sample(a to 60, b to 40, scheduler = scheduler) // 冷却结束, 但 b1 还在下载
        assertEquals(listOf("a1", "b1"), recorder.started)

        recorder.finish("b1")
        runCurrent()
        sample(a to 60, scheduler = scheduler) // 这段时间的前半段 b1 还在下载
        assertEquals(listOf("a1", "b1"), recorder.started)
        sample(a to 100, scheduler = scheduler)
        assertEquals(listOf("a1", "b1", "b2"), recorder.started)
    }

    @Test
    fun `a download that joined the window during a sample is measured for a whole sample first`() = runTest {
        val recorder = recorder()
        val scheduler = recorder.scheduler
        listOf(a, b, c).forEachIndexed { index, id ->
            scheduler.setPriority(id, index.toLong())
            recorder.request(id, 1)
        }
        runCurrent()
        // a 在测速间隔中途下完, b 顶上, 只下载了半段时间.
        recorder.finish("a1")
        runCurrent()
        sample(a to 50, b to 30, scheduler = scheduler)
        assertEquals(listOf("a1", "b1"), recorder.started)

        sample(b to 60, scheduler = scheduler)
        assertEquals(listOf("a1", "b1", "c1"), recorder.started)
        // 和整段时间的速度比, b 变慢了.
        sample(b to 30, c to 30, scheduler = scheduler)
        assertEquals(mapOf(), scheduler.queuePositions.value)
        recorder.finish("c1")
        recorder.request(c, 2)
        runCurrent()
        assertEquals(mapOf(c to 1), scheduler.queuePositions.value)
    }

    @Test
    fun `after the window shrinks back it grows one download at a time`() = runTest {
        val recorder = recorder()
        val scheduler = recorder.scheduler
        listOf(a, b, c, d).forEachIndexed { index, id ->
            scheduler.setPriority(id, index.toLong())
            (1..2).forEach { recorder.request(id, it) }
        }
        runCurrent()
        sample(a to 100, scheduler = scheduler) // 放进 b
        sample(a to 100, b to 100, scheduler = scheduler) // 保留 b, 放进 c 与 d
        sample(a to 50, b to 50, c to 50, d to 50, scheduler = scheduler) // a 与 b 变慢, 退回 2 个
        recorder.finish("c1")
        recorder.finish("d1")
        runCurrent()
        assertEquals(mapOf(c to 1, d to 2), scheduler.queuePositions.value)

        sample(a to 100, b to 100, scheduler = scheduler)
        sample(a to 100, b to 100, scheduler = scheduler) // 冷却结束, 只放进 c
        assertEquals(listOf("a1", "b1", "c1", "d1", "c2"), recorder.started)
        assertEquals(mapOf(d to 1), scheduler.queuePositions.value)
    }

    @Test
    fun `a download that receives nothing lets the next one in`() = runTest {
        val recorder = recorder()
        val scheduler = recorder.scheduler
        listOf(a, b, c).forEachIndexed { index, id ->
            scheduler.setPriority(id, index.toLong())
            recorder.request(id, 1)
        }
        runCurrent()
        sample(scheduler = scheduler)
        sample(scheduler = scheduler)
        assertEquals(listOf("a1", "b1", "c1"), recorder.started)
    }

    @Test
    fun `only downloads measured both times are compared`() = runTest {
        val recorder = recorder()
        val scheduler = recorder.scheduler
        listOf(a, b, c, d).forEachIndexed { index, id ->
            scheduler.setPriority(id, index.toLong())
            recorder.request(id, 1)
        }
        runCurrent()
        sample(a to 100, scheduler = scheduler) // 放进 b
        sample(a to 100, b to 100, scheduler = scheduler) // 保留 b, 放进 c 与 d
        // a 下完了; b 没有变慢, 不算 a 的速度.
        recorder.finish("a1")
        runCurrent()
        sample(b to 100, c to 100, d to 100, scheduler = scheduler)
        assertEquals(emptyMap(), scheduler.queuePositions.value)
        recorder.request(a, 2)
        runCurrent()
        assertEquals(listOf("a1", "b1", "c1", "d1", "a2"), recorder.started)
    }

    @Test
    fun `a probe whose measured downloads all finished is tried again`() = runTest {
        val recorder = recorder()
        val scheduler = recorder.scheduler
        listOf(a, b, c, d).forEachIndexed { index, id ->
            scheduler.setPriority(id, index.toLong())
            (1..2).forEach { recorder.request(id, it) }
        }
        runCurrent()
        sample(a to 100, scheduler = scheduler) // 放进 b
        // a 下完, c 顶上它的位置.
        recorder.finish("a1")
        recorder.finish("a2")
        runCurrent()
        assertEquals(listOf("a1", "b1", "a2", "c1"), recorder.started)

        // 放进 b 之前只测了 a, 无法判断: 退回一个, 测一次速度后重新试.
        sample(b to 100, c to 100, scheduler = scheduler)
        recorder.finish("c1")
        runCurrent()
        assertEquals(mapOf(c to 1, d to 2), scheduler.queuePositions.value)
        // 退回时 c1 还在下载, 这一次测的速度不算.
        sample(b to 100, scheduler = scheduler)
        assertEquals(listOf("a1", "b1", "a2", "c1"), recorder.started)
        sample(b to 100, scheduler = scheduler)
        assertEquals(listOf("a1", "b1", "a2", "c1", "c2"), recorder.started)
    }

    @Test
    fun `a cancelled waiter gives up its place`() = runTest {
        val recorder = recorder()
        recorder.scheduler.setPriority(a, 1)
        recorder.scheduler.setPriority(b, 2)
        recorder.request(a, 1)
        runCurrent()
        val waiting = recorder.request(a, 2)
        recorder.request(b, 1)
        runCurrent()
        waiting.cancel()
        runCurrent()
        // a 没有等待的分片了, 下完 a1 后 b 进入窗口.
        recorder.finish("a1")
        runCurrent()
        assertEquals(listOf("a1", "b1"), recorder.started)
    }

    @Test
    fun `a slot granted to a cancelled waiter passes to the next one`() = runTest {
        val scheduler = SegmentRequestScheduler(backgroundScope, SegmentSchedulerOptions(maxRequestsPerDownload = 1))
        scheduler.setPriority(a, 1)
        val started = mutableListOf<String>()
        lateinit var waiting: Job
        scheduler.withSlot("h", a) {
            waiting = backgroundScope.launch { scheduler.withSlot("h", a) { started += "a2" } }
            backgroundScope.launch { scheduler.withSlot("h", a) { started += "a3" } }
            runCurrent()
        }
        // 名额已经交给 a2, a2 恢复执行之前被取消.
        waiting.cancel()
        runCurrent()
        assertEquals(listOf("a3"), started)
    }

    @Test
    fun `queue positions count downloads outside the window without a running segment`() = runTest {
        val recorder = recorder()
        val scheduler = recorder.scheduler
        scheduler.setPriority(a, 1)
        scheduler.setPriority(b, 2)
        scheduler.setPriority(c, 3)
        recorder.request(a, 1)
        recorder.request(a, 2)
        recorder.request(c, 1)
        recorder.request(b, 1)
        runCurrent()
        // a 正在下载, 它等待的分片不算排队.
        assertEquals(mapOf(b to 1, c to 2), scheduler.queuePositions.value)

        scheduler.setPriority(c, 0)
        runCurrent()
        // c 进入窗口; a 还有分片在下载, 不算排队.
        assertEquals(mapOf(b to 1), scheduler.queuePositions.value)

        recorder.finish("a1")
        runCurrent()
        assertEquals(mapOf(a to 1, b to 2), scheduler.queuePositions.value)
    }

    @Test
    fun `sequential mode runs one download at a time across hosts without speed probing`() = runTest {
        val recorder = recorder(maxRequestsPerDownload = 2, initialMode = DownloadQueueMode.SEQUENTIAL)
        val scheduler = recorder.scheduler
        scheduler.setPriority(a, 1)
        scheduler.setPriority(b, 2)
        scheduler.setPriority(c, 3)
        (1..3).forEach { recorder.request(a, it, host = "x") }
        (1..3).forEach { recorder.request(b, it, host = "y") }
        (1..3).forEach { recorder.request(c, it, host = "x") }
        runCurrent()

        assertEquals(listOf("a1", "a2"), recorder.started)
        assertEquals(mapOf(b to 1, c to 2), scheduler.queuePositions.value)

        // 严格按顺序模式不测速, 时间推进也不会放进后面的任务.
        repeat(5) { sample(a to 100, scheduler = scheduler) }
        assertEquals(listOf("a1", "a2"), recorder.started)
        assertEquals(mapOf(b to 1, c to 2), scheduler.queuePositions.value)

        recorder.finish("a1")
        runCurrent()
        assertEquals(listOf("a1", "a2", "a3"), recorder.started)

        recorder.finish("a2")
        recorder.finish("a3")
        runCurrent()
        assertEquals(listOf("a1", "a2", "a3", "b1", "b2"), recorder.started)
        assertEquals(mapOf(c to 1), scheduler.queuePositions.value)

        recorder.finish("b1")
        recorder.finish("b2")
        runCurrent()
        assertEquals(listOf("a1", "a2", "a3", "b1", "b2", "b3"), recorder.started)

        recorder.finish("b3")
        runCurrent()
        assertEquals(listOf("a1", "a2", "a3", "b1", "b2", "b3", "c1", "c2"), recorder.started)
        assertEquals(emptyMap(), scheduler.queuePositions.value)
    }

    @Test
    fun `sequential mode lets the next download run while the first is waiting to retry`() = runTest {
        val recorder = recorder(initialMode = DownloadQueueMode.SEQUENTIAL)
        val scheduler = recorder.scheduler
        scheduler.setPriority(a, 1)
        scheduler.setPriority(b, 2)
        recorder.request(a, 1, host = "x")
        recorder.request(b, 1, host = "y")
        runCurrent()
        assertEquals(listOf("a1"), recorder.started)
        assertEquals(mapOf(b to 1), scheduler.queuePositions.value)

        // a 进入重试退避, 暂时没有正在下载或等待的分片, 跨 host 的 b 立即顶上.
        recorder.finish("a1")
        runCurrent()
        assertEquals(listOf("a1", "b1"), recorder.started)
        assertEquals(emptyMap(), scheduler.queuePositions.value)

        // a 重试回来后排回第一, 不打断 b1, 但 b2 不再拿到名额.
        recorder.request(a, 2, host = "x")
        recorder.request(b, 2, host = "y")
        runCurrent()
        assertEquals(listOf("a1", "b1", "a2"), recorder.started)
        assertEquals(emptyMap(), scheduler.queuePositions.value)

        recorder.finish("b1")
        runCurrent()
        assertEquals(listOf("a1", "b1", "a2"), recorder.started)
        assertEquals(mapOf(b to 1), scheduler.queuePositions.value)
    }

    @Test
    fun `priority changes take effect immediately in sequential mode across hosts`() = runTest {
        val recorder = recorder(initialMode = DownloadQueueMode.SEQUENTIAL)
        val scheduler = recorder.scheduler
        scheduler.setPriority(a, 1)
        scheduler.setPriority(b, 2)
        scheduler.setPriority(c, 3)
        recorder.request(a, 1, host = "x")
        recorder.request(a, 2, host = "x")
        recorder.request(b, 1, host = "y")
        recorder.request(c, 1, host = "z")
        runCurrent()
        assertEquals(listOf("a1"), recorder.started)
        assertEquals(mapOf(b to 1, c to 2), scheduler.queuePositions.value)

        scheduler.setPriority(c, 0)
        runCurrent()
        assertEquals(listOf("a1", "c1"), recorder.started)
        // a 仍有 a1 在下载, 不计入排队位置.
        assertEquals(mapOf(b to 1), scheduler.queuePositions.value)

        recorder.finish("a1")
        runCurrent()
        assertEquals(listOf("a1", "c1"), recorder.started)
        assertEquals(mapOf(a to 1, b to 2), scheduler.queuePositions.value)
    }

    @Test
    fun `unlimited mode runs all downloads at once within per-download slot limit`() = runTest {
        val recorder = recorder(maxRequestsPerDownload = 3, initialMode = DownloadQueueMode.UNLIMITED)
        val scheduler = recorder.scheduler
        scheduler.setPriority(a, 1)
        scheduler.setPriority(b, 2)
        scheduler.setPriority(c, 3)
        (1..4).forEach { recorder.request(a, it, host = "x") }
        (1..4).forEach { recorder.request(b, it, host = "x") }
        (1..4).forEach { recorder.request(c, it, host = "y") }
        runCurrent()

        assertEquals(
            setOf("a1", "a2", "a3", "b1", "b2", "b3", "c1", "c2", "c3"),
            recorder.started.toSet(),
        )
        assertEquals(9, recorder.started.size)
        assertEquals(emptyMap(), scheduler.queuePositions.value)

        recorder.finish("b1")
        runCurrent()
        assertEquals("b4", recorder.started.last())
        assertEquals(emptyMap(), scheduler.queuePositions.value)
    }

    @Test
    fun `switching from smart to unlimited releases all waiting downloads immediately`() = runTest {
        val recorder = recorder(initialMode = DownloadQueueMode.SMART)
        val scheduler = recorder.scheduler
        scheduler.setPriority(a, 1)
        scheduler.setPriority(b, 2)
        scheduler.setPriority(c, 3)
        recorder.request(a, 1, host = "x")
        recorder.request(a, 2, host = "x")
        recorder.request(b, 1, host = "x")
        recorder.request(c, 1, host = "x")
        runCurrent()
        assertEquals(listOf("a1"), recorder.started)
        assertEquals(mapOf(b to 1, c to 2), scheduler.queuePositions.value)

        scheduler.setMode(DownloadQueueMode.UNLIMITED)
        runCurrent()
        assertEquals(setOf("a1", "b1", "c1"), recorder.started.toSet())
        assertEquals(3, recorder.started.size)
        assertEquals(emptyMap(), scheduler.queuePositions.value)
    }

    @Test
    fun `switching from smart to sequential stops granting new slots to non-first downloads`() = runTest {
        val recorder = recorder(initialMode = DownloadQueueMode.SMART)
        val scheduler = recorder.scheduler
        scheduler.setPriority(a, 1)
        scheduler.setPriority(b, 2)
        scheduler.setPriority(c, 3)
        scheduler.setPriority(d, 4)
        (1..2).forEach { recorder.request(a, it, host = "x") }
        (1..2).forEach { recorder.request(b, it, host = "x") }
        (1..2).forEach { recorder.request(c, it, host = "y") }
        recorder.request(d, 1, host = "x")
        runCurrent()
        // SMART 下 host x 扩大到 2, host y 独立跑 c.
        sample(a to 100, c to 100, scheduler = scheduler)
        assertEquals(setOf("a1", "c1", "b1"), recorder.started.toSet())

        scheduler.setMode(DownloadQueueMode.SEQUENTIAL)
        runCurrent()
        // 已经开始的 b1 和 c1 不被打断, 只有还没开始下载的 d 处于排队中.
        assertEquals(mapOf(d to 1), scheduler.queuePositions.value)

        recorder.finish("b1")
        recorder.finish("c1")
        runCurrent()
        assertEquals(3, recorder.started.size)
        assertEquals(mapOf(b to 1, c to 2, d to 3), scheduler.queuePositions.value)

        // 切换到 SEQUENTIAL 后测速已停止.
        repeat(3) { sample(a to 100, scheduler = scheduler) }
        assertEquals(3, recorder.started.size)

        recorder.finish("a1")
        runCurrent()
        assertEquals("a2", recorder.started.last())
    }

    @Test
    fun `switching from sequential to unlimited releases all waiting downloads across hosts`() = runTest {
        val recorder = recorder(initialMode = DownloadQueueMode.SEQUENTIAL)
        val scheduler = recorder.scheduler
        scheduler.setPriority(a, 1)
        scheduler.setPriority(b, 2)
        scheduler.setPriority(c, 3)
        recorder.request(a, 1, host = "x")
        recorder.request(b, 1, host = "y")
        recorder.request(c, 1, host = "x")
        runCurrent()
        assertEquals(listOf("a1"), recorder.started)
        assertEquals(mapOf(b to 1, c to 2), scheduler.queuePositions.value)

        scheduler.setMode(DownloadQueueMode.UNLIMITED)
        runCurrent()
        assertEquals(setOf("a1", "b1", "c1"), recorder.started.toSet())
        assertEquals(3, recorder.started.size)
        assertEquals(emptyMap(), scheduler.queuePositions.value)
    }

    @Test
    fun `switching from sequential to smart resets window and probe state`() = runTest {
        val recorder = recorder(initialMode = DownloadQueueMode.SMART)
        val scheduler = recorder.scheduler
        val e = DownloadId("e")
        listOf(a, b, c, d, e).forEachIndexed { index, id ->
            scheduler.setPriority(id, index.toLong())
        }
        listOf(a, b, c, d).forEach { id ->
            (1..3).forEach { recorder.request(id, it, host = "x") }
        }
        runCurrent()

        // 在 SMART 下先扩窗再退回, 产生 slowStart=false 和 cooldown=2 的状态.
        sample(a to 100, scheduler = scheduler)
        sample(a to 50, b to 50, scheduler = scheduler)
        recorder.finish("b1")
        runCurrent()

        // 切到 SEQUENTIAL 并加入另一个 host 的任务 e, 期间报告的字节数不应带入之后.
        scheduler.setMode(DownloadQueueMode.SEQUENTIAL)
        recorder.request(e, 1, host = "y")
        runCurrent()
        scheduler.addReceivedBytes(a, 9999)
        assertEquals(mapOf(b to 1, c to 2, d to 3, e to 4), scheduler.queuePositions.value)

        // 切回 SMART: 另一 host 的 e 立即开始; host x 从初始窗口 1 重新以干净状态测速 (无旧冷却、慢启动重开).
        scheduler.setMode(DownloadQueueMode.SMART)
        runCurrent()
        assertEquals(listOf("a1", "b1", "e1"), recorder.started)
        assertEquals(mapOf(b to 1, c to 2, d to 3), scheduler.queuePositions.value)

        // 1 个间隔后立即试探 b2 (不受先前 cooldown=2 影响).
        sample(a to 100, scheduler = scheduler)
        assertEquals(listOf("a1", "b1", "e1", "b2"), recorder.started)

        // a 速度未下降, 慢启动加倍同时放进 c1 和 d1 (不受先前 slowStart=false 影响).
        sample(a to 100, b to 100, scheduler = scheduler)
        assertEquals(listOf("a1", "b1", "e1", "b2", "c1", "d1"), recorder.started)
        assertEquals(emptyMap(), scheduler.queuePositions.value)
    }

    @Test
    fun `switching from unlimited to sequential keeps active requests and queues subsequent slots`() = runTest {
        val recorder = recorder(initialMode = DownloadQueueMode.UNLIMITED)
        val scheduler = recorder.scheduler
        scheduler.setPriority(a, 1)
        scheduler.setPriority(b, 2)
        scheduler.setPriority(c, 3)
        (1..2).forEach { recorder.request(a, it, host = "x") }
        (1..2).forEach { recorder.request(b, it, host = "y") }
        (1..2).forEach { recorder.request(c, it, host = "x") }
        runCurrent()
        assertEquals(listOf("a1", "b1", "c1"), recorder.started)

        scheduler.setMode(DownloadQueueMode.SEQUENTIAL)
        runCurrent()
        assertEquals(emptyMap(), scheduler.queuePositions.value)

        recorder.finish("b1")
        runCurrent()
        assertEquals(listOf("a1", "b1", "c1"), recorder.started)
        assertEquals(mapOf(b to 1), scheduler.queuePositions.value)

        recorder.finish("c1")
        runCurrent()
        assertEquals(listOf("a1", "b1", "c1"), recorder.started)
        assertEquals(mapOf(b to 1, c to 2), scheduler.queuePositions.value)

        recorder.finish("a1")
        runCurrent()
        assertEquals(listOf("a1", "b1", "c1", "a2"), recorder.started)
    }

    @Test
    fun `switching from unlimited to smart starts from initial window with clean probe state`() = runTest {
        val recorder = recorder(initialMode = DownloadQueueMode.UNLIMITED)
        val scheduler = recorder.scheduler
        scheduler.setPriority(a, 1)
        scheduler.setPriority(b, 2)
        scheduler.setPriority(c, 3)
        (1..3).forEach { recorder.request(a, it, host = "x") }
        (1..3).forEach { recorder.request(b, it, host = "x") }
        (1..3).forEach { recorder.request(c, it, host = "x") }
        runCurrent()
        assertEquals(listOf("a1", "b1", "c1"), recorder.started)

        // UNLIMITED 期间报告的字节数不得残留.
        scheduler.addReceivedBytes(a, 5000)

        scheduler.setMode(DownloadQueueMode.SMART)
        runCurrent()
        // b1 和 c1 仍在窗口外下载, 第一个间隔不算干净测速.
        sample(a to 50, b to 50, c to 50, scheduler = scheduler)
        assertEquals(listOf("a1", "b1", "c1"), recorder.started)

        recorder.finish("b1")
        recorder.finish("c1")
        runCurrent()
        assertEquals(listOf("a1", "b1", "c1"), recorder.started)
        assertEquals(mapOf(b to 1, c to 2), scheduler.queuePositions.value)

        // 这一间隔的前半段 b1/c1 仍在下载, 跳过; 下一个干净间隔再扩窗.
        sample(a to 50, scheduler = scheduler)
        assertEquals(listOf("a1", "b1", "c1"), recorder.started)

        sample(a to 100, scheduler = scheduler)
        assertEquals(listOf("a1", "b1", "c1", "b2"), recorder.started)
        assertEquals(mapOf(c to 1), scheduler.queuePositions.value)

        // 放入 b2 后 a 变慢, 退回窗口 1.
        sample(a to 50, b to 50, scheduler = scheduler)
        recorder.finish("b2")
        runCurrent()
        assertEquals(listOf("a1", "b1", "c1", "b2"), recorder.started)
        assertEquals(mapOf(b to 1, c to 2), scheduler.queuePositions.value)
    }

    @Test
    fun `switching smart to unlimited and back clears an in-progress probe`() = runTest {
        val recorder = recorder(initialMode = DownloadQueueMode.SMART)
        val scheduler = recorder.scheduler
        listOf(a, b, c).forEachIndexed { index, id ->
            scheduler.setPriority(id, index.toLong())
            (1..2).forEach { recorder.request(id, it, host = "x") }
        }
        runCurrent()
        // 进入试探态: baseline={a: 100}, window=2.
        sample(a to 100, scheduler = scheduler)
        assertEquals(listOf("a1", "b1"), recorder.started)

        scheduler.setMode(DownloadQueueMode.UNLIMITED)
        runCurrent()
        assertEquals(listOf("a1", "b1", "c1"), recorder.started)

        // 结束 b1 和 c1 后切回 SMART, 不应保留先前 window=2 或未完成的 probe.
        recorder.finish("b1")
        recorder.finish("c1")
        runCurrent()
        // b2/c2 已在 UNLIMITED 中启动, 再结束它们并等待新分片.
        recorder.request(b, 3, host = "x")
        recorder.request(c, 3, host = "x")
        recorder.finish("b2")
        recorder.finish("c2")
        runCurrent()
        assertEquals(listOf("a1", "b1", "c1", "b2", "c2", "b3", "c3"), recorder.started)

        recorder.request(b, 4, host = "x")
        recorder.request(c, 4, host = "x")
        scheduler.setMode(DownloadQueueMode.SMART)
        recorder.finish("b3")
        recorder.finish("c3")
        runCurrent()
        assertEquals(mapOf(b to 1, c to 2), scheduler.queuePositions.value)

        // a 报告 10 (若残留旧 baseline=100 会误判为降速并退回), 干净重测后应正常扩窗放进 b4.
        sample(a to 10, scheduler = scheduler) // b3/c3 结束前的脏间隔
        sample(a to 10, scheduler = scheduler) // 干净基线 10 -> 扩窗
        assertEquals("b4", recorder.started.last())
    }

    @Test
    fun `cancelling active and granted waiters in sequential and unlimited modes leaks no slots`() = runTest {
        val sequential = SegmentRequestScheduler(
            backgroundScope,
            SegmentSchedulerOptions(maxRequestsPerDownload = 1),
            initialMode = DownloadQueueMode.SEQUENTIAL,
        )
        sequential.setPriority(a, 1)
        sequential.setPriority(b, 2)
        val started = mutableListOf<String>()
        lateinit var a2: Job
        sequential.withSlot("x", a) {
            a2 = backgroundScope.launch { sequential.withSlot("x", a) { started += "a2" } }
            backgroundScope.launch { sequential.withSlot("y", b) { started += "b1" } }
            runCurrent()
        }
        // a1 释放名额时已交给 a2, a2 在恢复前被取消, 名额应立即转交给另一 host 的 b1.
        a2.cancel()
        runCurrent()
        assertEquals(listOf("b1"), started)
        assertEquals(emptyMap(), sequential.queuePositions.value)

        // 取消正在下载中的任务及其等待分片后, 下一任务立即顶上且不泄漏名额.
        val activeRecorder = recorder(initialMode = DownloadQueueMode.SEQUENTIAL)
        activeRecorder.scheduler.setPriority(a, 1)
        activeRecorder.scheduler.setPriority(b, 2)
        val a1Job = activeRecorder.request(a, 1, host = "x")
        val a2Job = activeRecorder.request(a, 2, host = "x")
        activeRecorder.request(b, 1, host = "y")
        runCurrent()
        assertEquals(listOf("a1"), activeRecorder.started)
        a2Job.cancel()
        a1Job.cancel()
        runCurrent()
        assertEquals(listOf("a1", "b1"), activeRecorder.started)
        assertEquals(emptyMap(), activeRecorder.scheduler.queuePositions.value)

        // UNLIMITED 下同理不泄漏单任务并发名额.
        val unlimited = SegmentRequestScheduler(
            backgroundScope,
            SegmentSchedulerOptions(maxRequestsPerDownload = 1),
            initialMode = DownloadQueueMode.UNLIMITED,
        )
        val unlimitedStarted = mutableListOf<String>()
        lateinit var u2: Job
        unlimited.withSlot("x", a) {
            u2 = backgroundScope.launch { unlimited.withSlot("x", a) { unlimitedStarted += "a2" } }
            backgroundScope.launch { unlimited.withSlot("x", a) { unlimitedStarted += "a3" } }
            runCurrent()
        }
        u2.cancel()
        runCurrent()
        assertEquals(listOf("a3"), unlimitedStarted)
    }
}
