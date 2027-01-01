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
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SegmentRequestSchedulerTest {
    private val a = DownloadId("a")
    private val b = DownloadId("b")
    private val c = DownloadId("c")

    /**
     * 记录分片拿到名额的顺序; 每个分片持有名额直到 [finish].
     */
    private class Recorder(private val scope: CoroutineScope, private val scheduler: SegmentRequestScheduler) {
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

    private fun TestScope.recorder(maxRequestsPerHost: Int) =
        SegmentRequestScheduler(maxRequestsPerHost).let { it to Recorder(backgroundScope, it) }

    @Test
    fun `freed slots go to the download with the smallest priority`() = runTest {
        val (scheduler, recorder) = recorder(maxRequestsPerHost = 1)
        scheduler.setPriority(a, 1)
        scheduler.setPriority(b, 2)
        recorder.request(b, 1)
        runCurrent()
        recorder.request(b, 2)
        recorder.request(a, 1)
        runCurrent()
        assertEquals(listOf("b1"), recorder.started)

        recorder.finish("b1")
        runCurrent()
        assertEquals(listOf("b1", "a1"), recorder.started)
    }

    @Test
    fun `equal priorities are served in arrival order`() = runTest {
        val (scheduler, recorder) = recorder(maxRequestsPerHost = 1)
        scheduler.setPriority(a, 1)
        scheduler.setPriority(b, 1)
        recorder.request(a, 1)
        runCurrent()
        recorder.request(b, 1)
        runCurrent()
        recorder.request(a, 2)
        runCurrent()

        recorder.finish("a1")
        runCurrent()
        recorder.finish("b1")
        runCurrent()
        assertEquals(listOf("a1", "b1", "a2"), recorder.started)
    }

    @Test
    fun `the first download keeps every slot while it has waiting segments`() = runTest {
        val (scheduler, recorder) = recorder(maxRequestsPerHost = 2)
        scheduler.setPriority(a, 1)
        scheduler.setPriority(b, 2)
        (1..4).forEach { recorder.request(a, it) }
        (1..2).forEach { recorder.request(b, it) }
        runCurrent()
        assertEquals(listOf("a1", "a2"), recorder.started)

        recorder.finish("a1")
        runCurrent()
        recorder.finish("a2")
        runCurrent()
        assertEquals(listOf("a1", "a2", "a3", "a4"), recorder.started)

        // a 没有等待的分片了, 空出的名额给 b.
        recorder.finish("a3")
        runCurrent()
        assertEquals(listOf("a1", "a2", "a3", "a4", "b1"), recorder.started)
    }

    @Test
    fun `downloads without a priority come last`() = runTest {
        val (scheduler, recorder) = recorder(maxRequestsPerHost = 1)
        scheduler.setPriority(b, Long.MAX_VALUE - 1)
        recorder.request(c, 0)
        runCurrent()
        recorder.request(a, 1)
        recorder.request(b, 1)
        runCurrent()

        recorder.finish("c0")
        runCurrent()
        assertEquals(listOf("c0", "b1"), recorder.started)
    }

    @Test
    fun `hosts have separate slots`() = runTest {
        val (scheduler, recorder) = recorder(maxRequestsPerHost = 1)
        scheduler.setPriority(a, 1)
        scheduler.setPriority(b, 2)
        recorder.request(a, 1, host = "x")
        recorder.request(a, 2, host = "x")
        recorder.request(b, 1, host = "y")
        runCurrent()
        assertEquals(listOf("a1", "b1"), recorder.started)
    }

    @Test
    fun `a cancelled waiter gives up its place`() = runTest {
        val (scheduler, recorder) = recorder(maxRequestsPerHost = 1)
        scheduler.setPriority(a, 1)
        scheduler.setPriority(b, 2)
        recorder.request(b, 1)
        runCurrent()
        val waiting = recorder.request(a, 1)
        recorder.request(b, 2)
        runCurrent()

        waiting.cancel()
        runCurrent()
        recorder.finish("b1")
        runCurrent()
        assertEquals(listOf("b1", "b2"), recorder.started)
    }

    @Test
    fun `a slot granted to a cancelled waiter passes to the next one`() = runTest {
        val scheduler = SegmentRequestScheduler(maxRequestsPerHost = 1)
        scheduler.setPriority(a, 1)
        scheduler.setPriority(b, 2)
        val started = mutableListOf<String>()
        lateinit var waitingA: Job
        scheduler.withSlot("h", b) {
            waitingA = backgroundScope.launch { scheduler.withSlot("h", a) { started += "a" } }
            backgroundScope.launch { scheduler.withSlot("h", b) { started += "b" } }
            runCurrent()
        }
        // 名额已经交给 a, a 恢复执行之前被取消.
        waitingA.cancel()
        runCurrent()
        assertEquals(listOf("b"), started)
    }

    @Test
    fun `queue positions count downloads without a running segment`() = runTest {
        val (scheduler, recorder) = recorder(maxRequestsPerHost = 1)
        scheduler.setPriority(a, 1)
        scheduler.setPriority(b, 2)
        scheduler.setPriority(c, 3)
        recorder.request(a, 1)
        runCurrent()
        recorder.request(a, 2)
        recorder.request(c, 1)
        recorder.request(b, 1)
        runCurrent()
        // a 正在下载, 它等待的分片不算排队.
        assertEquals(mapOf(b to 1, c to 2), scheduler.queuePositions.value)

        scheduler.setPriority(c, 0)
        assertEquals(mapOf(c to 1, b to 2), scheduler.queuePositions.value)

        recorder.finish("a1")
        runCurrent()
        // 名额给了 c, a 没有分片在下载了, 也在排队.
        assertEquals("c1", recorder.started.last())
        assertEquals(mapOf(a to 1, b to 2), scheduler.queuePositions.value)
    }
}
