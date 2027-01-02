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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * 多个 HTTP / HLS 下载任务同时进行时的调度方式.
 */
@Serializable
enum class DownloadQueueMode {
    /**
     * 按 host 从初始窗口开始, 测速确认不影响排在前面的任务时再同时下载后面的任务.
     */
    SMART,

    /**
     * 跨所有 host 按队列顺序一次只下载一个任务, 不测速.
     */
    SEQUENTIAL,

    /**
     * 所有任务同时下载, 不排队也不测速; 每个任务仍受 [SegmentSchedulerOptions.maxRequestsPerDownload] 限制.
     */
    UNLIMITED,
}

/**
 * [SegmentRequestScheduler] 的参数.
 *
 * @property maxRequestsPerDownload 一个任务同时下载的分片数.
 * @property sampleInterval 测一次各任务速度的间隔. 每次最多调整一次同时下载的任务数.
 * @property slowdownTolerance 放进新任务后, 前面的任务合计速度下降超过这个比例, 就认为新任务在和它们抢带宽.
 * @property probeCooldownSamples 放进新任务失败后, 隔多少次测速再试. 连续失败时间隔加倍, 最多 [maxProbeCooldownSamples].
 * @property initialWindow 一个 host 一开始同时下载的任务数.
 */
data class SegmentSchedulerOptions(
    val maxRequestsPerDownload: Int = 3,
    val sampleInterval: Duration = 5.seconds,
    val slowdownTolerance: Double = 0.25,
    val probeCooldownSamples: Int = 6,
    val maxProbeCooldownSamples: Int = 60,
    val initialWindow: Int = 1,
) {
    init {
        require(maxRequestsPerDownload > 0) { "maxRequestsPerDownload must be positive, but was $maxRequestsPerDownload" }
        require(sampleInterval.isPositive()) { "sampleInterval must be positive, but was $sampleInterval" }
        require(slowdownTolerance in 0.0..1.0) { "slowdownTolerance must be in 0..1, but was $slowdownTolerance" }
        require(probeCooldownSamples > 0 && maxProbeCooldownSamples >= probeCooldownSamples) {
            "Invalid probe cooldown: $probeCooldownSamples..$maxProbeCooldownSamples"
        }
        require(initialWindow > 0) { "initialWindow must be positive, but was $initialWindow" }
    }
}

/**
 * 分片请求的连接调度. 任务按优先级排队, 数值小的在前, 优先级相同时先到的在前; 没有设置优先级的任务排在最后.
 *
 * 调度行为由 [DownloadQueueMode] 决定, 可通过 [setMode] 在运行时切换, 立即生效且不打断已经开始的请求:
 * - [DownloadQueueMode.SMART]: 同一 host 上同时下载的任务数 (窗口) 按测得的速度调整, 只有排在前面的任务不因此变慢,
 *   才放下一个任务进来. 瓶颈在用户的带宽时, 新任务只会分走前面任务的速度, 窗口保持不变, 任务一个一个下完;
 *   源站按文件或按连接限速时, 新任务不影响前面的任务, 窗口一直扩大到所有任务同时下载.
 *   - 每个任务最多同时下载 [SegmentSchedulerOptions.maxRequestsPerDownload] 个分片.
 *   - 有任务在排队时, 每隔 [SegmentSchedulerOptions.sampleInterval] 测一次速度: 记下窗口内各任务的速度, 扩大窗口;
 *     下一次测速时, 原来那些任务中还在下载的合计速度下降超过 [SegmentSchedulerOptions.slowdownTolerance] 就缩回去,
 *     过一阵再试, 否则保留. 第一次缩回之前每次扩大一倍, 之后每次只加一个. 原来那些任务都已下完时无法判断, 缩回去重新试.
 *     缩回后, 离开窗口的任务还在下载的分片会拖慢窗口内的任务; 等它们下完后测一次速度, 才再扩大窗口.
 *     扩大前的速度只用整段测速时间都在窗口内的任务: 中途进入窗口 (前面的任务下完后顶上) 的任务下一次才算.
 *   - 窗口按优先级取最前面的任务. 窗口内的任务在重试退避或合并时不占位置, 后面的任务顶上; 优先级变化后立即重新取.
 *     离开窗口的任务已经开始的请求不会被打断, 只是不再分到新的名额.
 * - [DownloadQueueMode.SEQUENTIAL]: 跨所有 host 按队列顺序一次只下载一个任务, 不测速;
 *   排在最前的任务在重试退避、合并、暂停或失败时不占位置, 后面的任务立即顶上.
 * - [DownloadQueueMode.UNLIMITED]: 所有任务同时下载, 不排队也不测速, [queuePositions] 保持为空;
 *   每个任务仍最多同时下载 [SegmentSchedulerOptions.maxRequestsPerDownload] 个分片.
 *
 * 任务要把多于 [SegmentSchedulerOptions.maxRequestsPerDownload] 个分片同时放进来等待: 一个分片结束、释放名额的那一刻,
 * 同一任务的下一个分片必须已经在等待, 名额才会留在这个任务里. 下载的字节数由 [addReceivedBytes] 报告.
 */
internal class SegmentRequestScheduler(
    private val scope: CoroutineScope,
    private val options: SegmentSchedulerOptions = SegmentSchedulerOptions(),
    initialMode: DownloadQueueMode = DownloadQueueMode.SMART,
) {
    private class Waiter(val downloadId: DownloadId, val sequence: Long) {
        val granted = CompletableDeferred<Unit>()
    }

    /**
     * 扩大窗口时记下的状态. [baseline] 是扩大前窗口内各任务在上一个测速间隔内下载的字节数.
     */
    private class Probe(val previousWindow: Int, val baseline: Map<DownloadId, Long>)

    private inner class HostState {
        /**
         * 各任务在这个 host 上正在下载的分片数.
         */
        val active = HashMap<DownloadId, Int>()
        val waiters = ArrayList<Waiter>()

        /**
         * 任务第一次在这个 host 上请求的顺序, 优先级相同时先到的在前.
         */
        val arrival = HashMap<DownloadId, Long>()

        var window = options.initialWindow
        var growth = 1
        var slowStart = true
        var probe: Probe? = null

        /**
         * 还要等几次测速才能再扩大窗口.
         */
        var cooldown = 0
        var nextCooldown = options.probeCooldownSamples

        /**
         * 上次测速时, 窗口外的任务还有分片在下载. 它们会拖慢窗口内的任务, 这段时间测的速度不能当作扩大窗口前的速度.
         */
        var outsideActiveAtLastSample = false

        /**
         * 上次测速时窗口内的任务. 之后才进入窗口的任务只下载了这段时间的一部分, 测得的字节数不能当作它的速度.
         */
        var windowAtLastSample: Set<DownloadId> = emptySet()

        fun currentWindow() = candidates().take(window)

        val isIdle get() = active.isEmpty() && waiters.isEmpty()

        /**
         * 有分片正在下载或在等待名额的任务, 按排队顺序.
         */
        fun candidates(): List<DownloadId> {
            val ids = HashSet<DownloadId>(active.keys)
            waiters.mapTo(ids) { it.downloadId }
            return ids.sortedWith(compareBy<DownloadId> { priorityOf(it) }.thenBy { arrival[it] })
        }

        fun needsSampling() = probe != null || candidates().size > window

        fun resetSmartState() {
            window = options.initialWindow
            growth = 1
            slowStart = true
            probe = null
            cooldown = 0
            nextCooldown = options.probeCooldownSamples
            outsideActiveAtLastSample = false
            windowAtLastSample = emptySet()
        }
    }

    private val mutex = Mutex()
    private val hosts = HashMap<String, HostState>()

    @Volatile
    private var mode: DownloadQueueMode = initialMode

    /**
     * 各任务在所有 host 上正在下载的分片数.
     */
    private val activePerDownload = HashMap<DownloadId, Int>()
    private val priorities = HashMap<DownloadId, Long>()
    private var nextSequence = 0L

    /**
     * 各任务自上次测速以来下载的字节数.
     */
    private val receivedBytes = MutableStateFlow<Map<DownloadId, Long>>(emptyMap())
    private var sampler: Job? = null

    private val _queuePositions = MutableStateFlow<Map<DownloadId, Int>>(emptyMap())

    /**
     * 正在排队的任务: 不在允许下载的窗口内, 有分片在等待名额, 并且没有分片正在下载.
     *
     * - [DownloadQueueMode.SMART]: 值为它在所等待的 host 上的排队位置, 从 1 开始; 同时在多个 host 上等待时取最靠前的位置.
     * - [DownloadQueueMode.SEQUENTIAL]: 值为它跨所有 host 的排队位置, 从 1 开始.
     * - [DownloadQueueMode.UNLIMITED]: 始终为空.
     */
    val queuePositions: StateFlow<Map<DownloadId, Int>> = _queuePositions.asStateFlow()

    /**
     * 切换调度模式, 立即生效且不打断已经开始的分片请求. 切回 [DownloadQueueMode.SMART] 时各 host 从初始窗口重新开始测速.
     */
    suspend fun setMode(mode: DownloadQueueMode) {
        mutex.withLock {
            if (this.mode == mode) return
            this.mode = mode
            stopSamplerLocked()
            if (mode == DownloadQueueMode.SMART) {
                hosts.values.forEach { it.resetSmartState() }
            }
            dispatchLocked()
        }
    }

    suspend fun setPriority(downloadId: DownloadId, priority: Long) {
        mutex.withLock {
            if (priorities[downloadId] == priority) return
            priorities[downloadId] = priority
            dispatchLocked()
        }
    }

    suspend fun removePriority(downloadId: DownloadId) {
        mutex.withLock {
            priorities.remove(downloadId) ?: return
            dispatchLocked()
        }
    }

    /**
     * 报告 [downloadId] 又下载了 [bytes] 字节, 用于 [DownloadQueueMode.SMART] 测速.
     */
    fun addReceivedBytes(downloadId: DownloadId, bytes: Long) {
        if (bytes <= 0 || mode != DownloadQueueMode.SMART) return
        receivedBytes.update { it + (downloadId to (it[downloadId] ?: 0L) + bytes) }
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
            val sequence = nextSequence++
            Waiter(downloadId, sequence).also {
                val state = hosts.getOrPut(host) { HostState() }
                state.arrival.getOrPut(downloadId) { sequence }
                state.waiters.add(it)
                dispatchLocked()
            }
        }
        try {
            waiter.granted.await()
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                mutex.withLock {
                    val state = hosts[host]
                    if (state != null && state.waiters.remove(waiter)) {
                        // 任务不再排队时, 后面的任务可能因此进入窗口.
                        dispatchLocked()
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
        state.active.decrement(downloadId, count)
        activePerDownload.decrement(downloadId, activePerDownload.getValue(downloadId))
        dispatchLocked()
    }

    private fun stopSamplerLocked() {
        sampler?.cancel()
        sampler = null
        receivedBytes.value = emptyMap()
    }

    /**
     * 跨所有 host 正在下载或等待名额的任务, 按队列顺序排列.
     */
    private fun globalCandidates(): List<DownloadId> {
        val ids = HashSet<DownloadId>()
        for (state in hosts.values) {
            ids.addAll(state.active.keys)
            state.waiters.mapTo(ids) { it.downloadId }
        }
        return ids.sortedWith(compareBy<DownloadId> { priorityOf(it) }.thenBy { arrivalOf(it) })
    }

    private fun arrivalOf(downloadId: DownloadId): Long =
        hosts.values.minOfOrNull { it.arrival[downloadId] ?: Long.MAX_VALUE } ?: Long.MAX_VALUE

    /**
     * 把名额交给允许下载且还没用满名额的任务, 然后更新排队位置, 需要时开始测速.
     */
    private fun dispatchLocked() {
        val currentMode = mode
        val sequentialLeader = if (currentMode == DownloadQueueMode.SEQUENTIAL) {
            globalCandidates().firstOrNull()
        } else {
            null
        }
        for (state in hosts.values) {
            val inWindow = if (currentMode == DownloadQueueMode.SMART) {
                state.currentWindow().toHashSet()
            } else {
                null
            }
            while (true) {
                val next = state.waiters
                    .filter { waiter ->
                        val allowed = when (currentMode) {
                            DownloadQueueMode.SMART -> waiter.downloadId in inWindow!!
                            DownloadQueueMode.SEQUENTIAL -> waiter.downloadId == sequentialLeader
                            DownloadQueueMode.UNLIMITED -> true
                        }
                        allowed && (activePerDownload[waiter.downloadId] ?: 0) < options.maxRequestsPerDownload
                    }
                    .minWithOrNull(waiterOrder)
                    ?: break
                state.waiters.remove(next)
                state.active.increment(next.downloadId)
                activePerDownload.increment(next.downloadId)
                next.granted.complete(Unit)
            }
        }
        // 空闲的 host 连同调整过的窗口一起丢弃, 下一批任务重新从 initialWindow 开始.
        hosts.values.removeAll { it.isIdle }
        updateQueuePositionsLocked()
        if (currentMode == DownloadQueueMode.SMART && sampler == null && hosts.values.any { it.needsSampling() }) {
            receivedBytes.value = emptyMap()
            hosts.values.forEach { state ->
                state.outsideActiveAtLastSample = state.candidates().drop(state.window).any { it in state.active }
                state.windowAtLastSample = state.currentWindow().toSet()
            }
            sampler = scope.launch {
                val job = coroutineContext[Job]
                while (true) {
                    delay(options.sampleInterval)
                    val keepSampling = mutex.withLock {
                        if (sampler !== job || mode != DownloadQueueMode.SMART) {
                            false
                        } else {
                            sampleLocked().also { if (!it) sampler = null }
                        }
                    }
                    if (!keepSampling) break
                }
            }
        }
    }

    /**
     * 一次测速: 判断上次扩大窗口的结果, 需要时再次扩大. 返回是否还要继续测速.
     */
    private fun sampleLocked(): Boolean {
        if (mode != DownloadQueueMode.SMART) return false
        val bytes = receivedBytes.getAndUpdate { emptyMap() }
        for (state in hosts.values) {
            val candidates = state.candidates()
            val measuredCleanly = !state.outsideActiveAtLastSample
            val probe = state.probe
            if (probe != null) {
                state.probe = null
                // 只比较两次测速时都还在下载的任务. 下完的任务不算变慢.
                val earlier = probe.baseline.keys.filter { it in candidates }
                val before = earlier.sumOf { probe.baseline.getValue(it) }
                val after = earlier.sumOf { bytes[it] ?: 0L }
                if (earlier.isEmpty()) {
                    // 测过的任务都下完了, 无法判断. 退回去, 用退回后的窗口测一次速度再试.
                    state.window = probe.previousWindow
                    state.cooldown = 1
                } else if (before > 0 && after < before * (1 - options.slowdownTolerance)) {
                    // 放进来的任务在和前面的任务抢带宽, 退回去.
                    state.window = probe.previousWindow
                    state.slowStart = false
                    state.cooldown = state.nextCooldown
                    state.nextCooldown = (state.nextCooldown * 2).coerceAtMost(options.maxProbeCooldownSamples)
                } else {
                    if (state.slowStart) state.growth *= 2
                    state.nextCooldown = options.probeCooldownSamples
                }
            } else if (state.cooldown > 0) {
                state.cooldown--
            }

            // 只用整段时间都在窗口内的任务的速度.
            val measured = candidates.take(state.window).filter { it in state.windowAtLastSample }
            if (state.probe == null && state.cooldown == 0 && measuredCleanly && measured.isNotEmpty() &&
                candidates.size > state.window
            ) {
                state.probe = Probe(state.window, measured.associateWith { bytes[it] ?: 0L })
                state.window += if (state.slowStart) state.growth else 1
            }
        }
        dispatchLocked()
        for (state in hosts.values) {
            // 窗口外的任务拿不到新名额, 这时没有分片在下载, 到下次测速前也不会有.
            state.outsideActiveAtLastSample = state.candidates().drop(state.window).any { it in state.active }
            state.windowAtLastSample = state.currentWindow().toSet()
        }
        return hosts.values.any { it.needsSampling() }
    }

    private fun HashMap<DownloadId, Int>.increment(downloadId: DownloadId) {
        put(downloadId, (get(downloadId) ?: 0) + 1)
    }

    private fun HashMap<DownloadId, Int>.decrement(downloadId: DownloadId, count: Int) {
        if (count == 1) remove(downloadId) else put(downloadId, count - 1)
    }

    private fun priorityOf(downloadId: DownloadId): Long = priorities[downloadId] ?: Long.MAX_VALUE

    private val waiterOrder: Comparator<Waiter> =
        compareBy<Waiter> { priorityOf(it.downloadId) }.thenBy { it.sequence }

    private fun updateQueuePositionsLocked() {
        val positions = HashMap<DownloadId, Int>()
        when (mode) {
            DownloadQueueMode.UNLIMITED -> Unit

            DownloadQueueMode.SEQUENTIAL -> {
                val waiting = HashSet<DownloadId>()
                for (state in hosts.values) {
                    state.waiters.mapTo(waiting) { it.downloadId }
                }
                globalCandidates()
                    .drop(1)
                    .filter { it in waiting && it !in activePerDownload }
                    .forEachIndexed { index, downloadId ->
                        positions[downloadId] = index + 1
                    }
            }

            DownloadQueueMode.SMART -> {
                for (state in hosts.values) {
                    val waiting = state.waiters.mapTo(HashSet()) { it.downloadId }
                    state.candidates()
                        .drop(state.window)
                        .filter { it in waiting && it !in activePerDownload }
                        .forEachIndexed { index, downloadId ->
                            val position = index + 1
                            val existing = positions[downloadId]
                            if (existing == null || position < existing) positions[downloadId] = position
                        }
                }
            }
        }
        if (positions != _queuePositions.value) _queuePositions.value = positions
    }
}
