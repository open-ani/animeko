/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.utils.httpdownloader

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 分片请求的连接调度. 同一 host 最多 [maxRequestsPerHost] 个分片同时下载, 空出的名额交给优先级数值最小的任务,
 * 优先级相同时先到先得. 没有设置优先级的任务排在最后.
 *
 * 排在前面的任务只要还有分片在等待, 就用满一个 host 的全部名额. 它等待的分片不够时 (快下完了, 分片在重试退避,
 * 或者分片已经全部下完在合并), 多出的名额给后面的任务, 连接不会闲置.
 * 优先级只决定下一个空出的名额给谁, 已经开始的请求不会被打断.
 *
 * 任务要把多于 [maxRequestsPerHost] 个分片同时放进来等待: 一个分片结束、释放名额的那一刻,
 * 同一任务的下一个分片必须已经在等待, 名额才会留在这个任务里.
 */
internal class SegmentRequestScheduler(
    private val maxRequestsPerHost: Int,
) {
    init {
        require(maxRequestsPerHost > 0) { "maxRequestsPerHost must be positive, but was $maxRequestsPerHost" }
    }

    private class Waiter(val downloadId: DownloadId, val sequence: Long) {
        val granted = CompletableDeferred<Unit>()
    }

    private class HostState {
        /**
         * 各任务正在下载的分片数.
         */
        val active = HashMap<DownloadId, Int>()
        var activeCount = 0
        val waiters = ArrayList<Waiter>()
    }

    private val mutex = Mutex()
    private val hosts = HashMap<String, HostState>()
    private val priorities = HashMap<DownloadId, Long>()
    private var nextSequence = 0L

    private val _queuePositions = MutableStateFlow<Map<DownloadId, Int>>(emptyMap())

    /**
     * 正在排队的任务: 有分片在等待名额, 并且没有分片正在下载. 值为它在所等待的 host 上的排队位置, 从 1 开始;
     * 同时在多个 host 上等待时取最靠前的位置.
     */
    val queuePositions: StateFlow<Map<DownloadId, Int>> = _queuePositions.asStateFlow()

    suspend fun setPriority(downloadId: DownloadId, priority: Long) {
        mutex.withLock {
            if (priorities[downloadId] == priority) return
            priorities[downloadId] = priority
            updateQueuePositionsLocked()
        }
    }

    suspend fun removePriority(downloadId: DownloadId) {
        mutex.withLock {
            priorities.remove(downloadId) ?: return
            updateQueuePositionsLocked()
        }
    }

    /**
     * 等到 [host] 上有名额后执行 [block], 结束 (包括失败和取消) 时释放名额.
     */
    suspend fun <R> withSlot(host: String, downloadId: DownloadId, block: suspend () -> R): R {
        acquire(host, downloadId)
        try {
            return block()
        } finally {
            withContext(NonCancellable) {
                mutex.withLock { releaseLocked(host, downloadId) }
            }
        }
    }

    private suspend fun acquire(host: String, downloadId: DownloadId) {
        val waiter = mutex.withLock {
            val state = hosts.getOrPut(host) { HostState() }
            // 有名额时一定没有等待者: 名额释放时直接交给等待者.
            if (state.activeCount < maxRequestsPerHost) {
                state.grant(downloadId)
                updateQueuePositionsLocked()
                return
            }
            Waiter(downloadId, nextSequence++).also {
                state.waiters.add(it)
                updateQueuePositionsLocked()
            }
        }
        try {
            waiter.granted.await()
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                mutex.withLock {
                    val state = hosts[host]
                    if (state != null && state.waiters.remove(waiter)) {
                        state.removeIfIdle(host)
                        updateQueuePositionsLocked()
                    } else {
                        // 取消时名额已经给了这个等待者, 转交给下一个.
                        releaseLocked(host, downloadId)
                    }
                }
            }
            throw e
        }
    }

    private fun releaseLocked(host: String, downloadId: DownloadId) {
        val state = hosts[host] ?: return
        val count = state.active[downloadId] ?: return
        if (count == 1) state.active.remove(downloadId) else state.active[downloadId] = count - 1
        state.activeCount--

        val next = state.waiters.minWithOrNull(waiterOrder)
        if (next != null) {
            state.waiters.remove(next)
            state.grant(next.downloadId)
            next.granted.complete(Unit)
        }
        state.removeIfIdle(host)
        updateQueuePositionsLocked()
    }

    private fun HostState.grant(downloadId: DownloadId) {
        active[downloadId] = (active[downloadId] ?: 0) + 1
        activeCount++
    }

    private fun HostState.removeIfIdle(host: String) {
        if (activeCount == 0 && waiters.isEmpty()) hosts.remove(host)
    }

    private fun priorityOf(downloadId: DownloadId): Long = priorities[downloadId] ?: Long.MAX_VALUE

    private val waiterOrder: Comparator<Waiter> =
        compareBy<Waiter> { priorityOf(it.downloadId) }.thenBy { it.sequence }

    private fun updateQueuePositionsLocked() {
        val downloading = hosts.values.flatMapTo(HashSet()) { it.active.keys }
        val positions = HashMap<DownloadId, Int>()
        for (state in hosts.values) {
            // 每个任务以它最早的等待者排序.
            val firstWaiters = HashMap<DownloadId, Waiter>()
            for (waiter in state.waiters) {
                if (waiter.downloadId in downloading) continue
                val existing = firstWaiters[waiter.downloadId]
                if (existing == null || waiter.sequence < existing.sequence) firstWaiters[waiter.downloadId] = waiter
            }
            firstWaiters.values.sortedWith(waiterOrder).forEachIndexed { index, waiter ->
                val position = index + 1
                val existing = positions[waiter.downloadId]
                if (existing == null || position < existing) positions[waiter.downloadId] = position
            }
        }
        if (positions != _queuePositions.value) _queuePositions.value = positions
    }
}
