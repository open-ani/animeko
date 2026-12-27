/*
 * Copyright (C) 2024-2025 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.danmaku.api

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.jvm.JvmField
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

interface DanmakuCollection {
    val totalCount: Flow<Int?> get() = emptyFlow()

    /**
     * 创建一个随视频进度 [progress] 匹配到的弹幕数据流.
     *
     * 每当有一个新的 [Duration] 从 [progress] emit, 本函数返回的 flow 都会 emit 一些新的 [DanmakuInfo] 对象, 表示在该视频进度 [Duration] 匹配到的弹幕列表.
     *
     * 当有新的 [Duration] 从 [progress] emit, 并且上一个时间点匹配到的弹幕列表还没被完全 collect 时, 将会抛弃上一个时间点匹配到的弹幕列表, 并且从新的时间点开始匹配.
     *
     * ### Flow 终止
     *
     * 当 [progress] [完结][Flow.onCompletion] 时, 本函数返回的 flow 也会 [完结][Flow.onCompletion].
     */
    fun at(
        progress: Flow<Duration>,
        playbackSpeed: () -> Float,
        danmakuRegexFilterList: Flow<List<String>>,
    ): DanmakuSession
}

sealed class DanmakuEvent {
    /**
     * 发送一个新弹幕
     */
    class Add(val danmaku: DanmakuInfo) : DanmakuEvent()

    /**
     * 清空屏幕并以这些弹幕填充. 常见于快进/快退时
     *
     * @param list 顺序为由距离当前时间近到远.
     * @param playTimeMillis 当前播放器的时间
     */
    data class Repopulate(
        val list: List<DanmakuInfo>,
        val playTimeMillis: Long,
        val replaceExisting: Boolean = false,
    ) : DanmakuEvent()
}

fun emptyDanmakuCollection(): DanmakuCollection {
    return object : DanmakuCollection {
        override fun at(
            progress: Flow<Duration>,
            playbackSpeed: () -> Float,
            danmakuRegexFilterList: Flow<List<String>>,
        ): DanmakuSession = emptyDanmakuSession()
    }
}

class TimeBasedDanmakuSession private constructor(
    private val listFlow: Flow<DanmakuTimeline>,
    private val flowCoroutineContext: CoroutineContext = EmptyCoroutineContext,
) : DanmakuCollection {
    override val totalCount: Flow<Int?> = listFlow.map { it.items.size }

    companion object {
        fun create(
            listFlow: Flow<List<DanmakuInfo>>,
            coroutineContext: CoroutineContext = EmptyCoroutineContext,
        ): DanmakuCollection {
            return createWithUpdates(listFlow.map { DanmakuTimeline(it) }, coroutineContext)
        }

        fun createWithUpdates(
            updates: Flow<DanmakuTimeline>,
            coroutineContext: CoroutineContext = EmptyCoroutineContext,
        ): DanmakuCollection {
            return TimeBasedDanmakuSession(updates.map { update ->
                update.copy(items = update.items.map { DanmakuSanitizer.sanitize(it) }.sortedBy { it.playTimeMillis })
            }, coroutineContext)
        }


        /**
         * 输入一个[DanmakuInfo] list. 和一个[List<String>]，返回一个过滤后的[DanmakuInfo] list
         */
        fun filterList(
            list: List<DanmakuInfo>,
            danmakuRegexFilterList: List<String>,
        ): List<DanmakuInfo> {
            if (danmakuRegexFilterList.isEmpty()) {
                return list
            }

            // 预编译所有启用的正则表达式 
            val regexFilters = danmakuRegexFilterList
                .map { Regex(it, option = RegexOption.IGNORE_CASE) }

            return list.filter { danmaku ->
                // 所有过滤器都没有匹配到, 才算通过
                regexFilters.none { regex ->
                    regex.find(danmaku.text) != null
                }
            }
        }
    }


    /**
     * 接收一个视频的播放进度[Duration]. 和一个[List<String>]，根据视频进度和过滤后的弹幕列表，通过call [DanmakuSessionAlgorithm] 的 [tick] 函数发送弹幕
     */
    override fun at(
        progress: Flow<Duration>,
        playbackSpeed: () -> Float,
        danmakuRegexFilterList: Flow<List<String>>,
    ): DanmakuSession {
        val repopulations = MutableStateFlow(0L)
        // 同一会话的在屏弹幕可跨订阅保留，只记录成功送入事件流的档位。
        val lastDisplayRevision = MutableStateFlow<Int?>(null)
        return object : DanmakuSession {
            override val events: Flow<DanmakuEvent> = channelFlow {
                val state = DanmakuSessionFlowState(
                    initialList = emptyList(),
                    repopulateThreshold = { 3.seconds.times(playbackSpeed().toDouble()) },
                    repopulateDistance = { 20.seconds },
                    repopulateMaxCount = Int.MAX_VALUE,
                )
                val algorithm = DanmakuSessionAlgorithm(state)
                val timeline = PlayingDanmakuTimeline(lastDisplayRevision.value)
                val filterChannel = danmakuRegexFilterList.produceIn(this)
                val danmakuChannel = listFlow.produceIn(this)
                var current: DanmakuTimeline? = null
                var filters = emptyList<String>()
                var appliedRepopulation = repopulations.value

                // 一个单独协程收集当前进度和过滤配置
                launch(start = CoroutineStart.UNDISPATCHED) {
                    progress.collect {
                        state.curTimeShared = it
                    }
                    // progress finished, no need to calculate
                    this@channelFlow.channel.close()
                }

                val sendItem: (DanmakuEvent) -> Boolean = { event ->
                    val sent = trySend(event).isSuccess
                    if (sent && event is DanmakuEvent.Repopulate) {
                        current?.let { lastDisplayRevision.value = it.displayRevision }
                    }
                    sent
                }

                while (true) {
                    timeline.restoreOnSeek(state)
                    val incoming = danmakuChannel.takeLatest()
                    val newFilters = filterChannel.takeLatest()
                    val filterChanged = newFilters != null && filters != newFilters
                    if (newFilters != null) filters = newFilters
                    if (incoming != null) current = incoming
                    if (filterChanged || incoming != null) {
                        current?.let { timeline.update(it.copy(items = filterList(it.items, filters)), state) }
                    }
                    val repopulation = repopulations.value
                    if (filterChanged || appliedRepopulation != repopulation) {
                        timeline.reset(state)
                        appliedRepopulation = repopulation
                    }
                    algorithm.tick(sendItem)
                    delay(1000 / 20) // always check for cancellation
                }
            }.flowOn(flowCoroutineContext)

            override fun requestRepopulate() {
                repopulations.update { it + 1 }
            }
        }

        // 下面的算法有 bug, 而且会创建大量协程影响性能

//        var lastTime: Duration = Duration.ZERO
//        var lastIndex = -1// last index at which we accessed [list]
//        return progress.map { it - shiftMillis.milliseconds }
//            .let {
//                if (samplePeriod == Duration.ZERO) it else it.sample(samplePeriod)
//            }
//            .transformLatest { curTime ->
//                if (curTime < lastTime) {
//                    // Went back, reset position to the correct one
//                    lastIndex = list.indexOfFirst { it.playTimeMillis >= curTime.inWholeMilliseconds } - 1
//                    if (lastIndex == -2) {
//                        lastIndex = -1
//                    }
//                }
//
//                lastTime = curTime
//
//                val curTimeSecs = curTime.inWholeMilliseconds
//
//                for (i in (lastIndex + 1)..list.lastIndex) {
//                    val item = list[i]
//                    if (curTimeSecs >= item.playTimeMillis // 达到了弹幕发送的时间
//                    ) {
//                        if (curTimeSecs - item.playTimeMillis > 3000) {
//                            // 只发送三秒以内的, 否则会导致快进之后发送大量过期弹幕
//                            continue
//                        }
//                        lastIndex = i
//                        emit(item) // Note: 可能会因为有新的 [curTime] 而 cancel
//                    } else {
//                        // not yet, 因为 list 是排序的, 这也说明后面的弹幕都还没到时间
//                        break
//                    }
//                }
//            }
//            .flowOn(coroutineContext)
    }
}

private fun <T : Any> ReceiveChannel<T>.takeLatest(): T? {
    var latest = tryReceive().getOrNull() ?: return null
    while (true) latest = tryReceive().getOrNull() ?: return latest
}

internal class DanmakuSessionFlowState(
    initialList: List<DanmakuInfo>,
    /**
     * 每当快进/快退超过这个阈值后, 重新装填整个屏幕弹幕
     */
    val repopulateThreshold: () -> Duration = { 3.seconds },
    /**
     * 重新装填屏幕弹幕时, 从当前时间开始往旧重新装填的距离. 例如当前时间为 15s, repopulateDistance 为 3s, 则会装填 12-15s 的弹幕
     * 需要根据屏幕宽度, 弹幕密度, 以及弹幕速度计算
     */
    val repopulateDistance: () -> Duration,
    /**
     * 重新装填屏幕弹幕时, 最多装填的弹幕数量
     */
    val repopulateMaxCount: Int = 40,
) {
    @Volatile
    var list: List<DanmakuInfo> = initialList

    var lastTime: Duration = Duration.INFINITE

    /**
     * 当前视频播放进度
     */
    @Volatile
    var curTimeShared: Duration = Duration.INFINITE

    /**
     * 最后成功发送了的弹幕的索引
     */
    @JvmField
    var lastIndex = -1

    /**
     * @see DanmakuSession.requestRepopulate
     */
    fun requestRepopulate(replaceExisting: Boolean = false) {
        if (replaceExisting) this.replaceExisting = true
        lastTime = Duration.INFINITE
    }

    var replaceExisting = false

    fun updateList(newList: List<DanmakuInfo>) {
        list = newList
    }
}


/**
 * 弹幕装填算法的具体实现
 */ // see DanmakuSessionAlgorithmTest
internal class DanmakuSessionAlgorithm(
    val state: DanmakuSessionFlowState,
) {
    /**
     * 对于每一个时间已经到达的弹幕, 并更新 [DanmakuSessionFlowState.lastIndex]
     */
    private inline fun useEachDanmaku(block: (DanmakuInfo) -> Unit) {
        var i = state.lastIndex + 1
        val list = state.list
        try {
            while (i <= list.lastIndex) {
                block(list[i])
                i++
            }
            // 都发送成功了, 说明我们到了最后
        } finally {
            state.lastIndex = i - 1
        }
    }

    fun tick(sendEvent: (DanmakuEvent) -> Boolean) {
        val curTime = state.curTimeShared
        if (curTime == Duration.INFINITE) {
            return
        }
        val list = state.list

        try {
            if (state.replaceExisting || state.lastTime == Duration.INFINITE // 第一帧
                || (curTime - state.lastTime).absoluteValue >= state.repopulateThreshold().coerceAtLeast(3.seconds)
            ) {
                // 移动太远, 重新装填屏幕弹幕
                // 初次播放如果进度不是在 0 也会触发这个

                val targetTime = (curTime - state.repopulateDistance()).inWholeMilliseconds

                //   1   2   3   4   5   6   7   8   9   10
                //     ^             ^ 
                //  curTime      lastTime

                // 跳到 repopulateDistance 时间前的一个
                state.lastIndex = list
                    .binarySearchBy(targetTime, selector = { it.playTimeMillis })
                    .let {
                        if (it >= 0) {
                            if (list[it].playTimeMillis < targetTime) {
                                it + 1
                            } else it
                        } else -(it + 1) - 1
                    }
                    .coerceAtLeast(-1)

                // Now:

                // 
                // repopulateDistance = 3
                // 
                // 
                // lastIndex
                //   v
                //   1   2   3   4   5   6   7   8   9   10
                //     ^             ^ 
                //  curTime      lastTime

                // 发送所有在 repopulateDistance 时间内的弹幕
                val curTimeMillis = curTime.inWholeMilliseconds
                val sent = sendEvent(
                    DanmakuEvent.Repopulate(
                        buildList seq@{
                            var emitted = 0
                            useEachDanmaku { item ->
                                if (curTimeMillis < item.playTimeMillis) {
                                    // 还没有达到弹幕发送时间, 因为 list 是排序的, 这也说明后面的弹幕都还没到时间
                                    return@seq
                                }
                                if (emitted >= state.repopulateMaxCount) {
                                    return@seq
                                }
                                add(item)
                                emitted++
                            }
                        },
                        curTimeMillis,
                        replaceExisting = state.replaceExisting,
                    ),
                )
                if (sent) state.replaceExisting = false
                return
            }
        } finally { // 总是更新
            state.lastTime = curTime
        }

        val curTimeMillis = curTime.inWholeMilliseconds

        useEachDanmaku { item ->
            if (curTimeMillis < item.playTimeMillis) {
                // 还没有达到弹幕发送时间, 因为 list 是排序的, 这也说明后面的弹幕都还没到时间
                return
            }
            if (!sendEvent(DanmakuEvent.Add(item))) {
                return // 发送失败, 意味着 channel 满了, 即 flow collector 满了, 下一逻辑帧再尝试
            }
        }
    }

}
