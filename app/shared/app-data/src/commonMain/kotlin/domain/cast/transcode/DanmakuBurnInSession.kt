/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.transcode

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import me.him188.ani.app.domain.cast.danmaku.CastDanmaku
import me.him188.ani.app.domain.cast.danmaku.CastDanmakuStyle
import me.him188.ani.app.domain.cast.danmaku.DanmakuAssRenderer
import me.him188.ani.app.domain.cast.danmaku.DanmakuAssScript
import me.him188.ani.utils.coroutines.IO_
import me.him188.ani.utils.io.SystemPath
import me.him188.ani.utils.io.absolutePath
import me.him188.ani.utils.io.createDirectories
import me.him188.ani.utils.io.delete
import me.him188.ani.utils.io.deleteRecursively
import me.him188.ani.utils.io.exists
import me.him188.ani.utils.io.moveTo
import me.him188.ani.utils.io.readBytes
import me.him188.ani.utils.io.resolve
import me.him188.ani.utils.io.writeText
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.warn
import kotlin.concurrent.Volatile
import kotlin.coroutines.CoroutineContext
import kotlin.math.roundToLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * 转码无法继续: FFmpeg 反复失败, 或者迟迟产生不出设备要的分片.
 */
internal class TranscodeFailedException(message: String) : Exception(message)

/**
 * 把一个媒体连同弹幕实时转码成 HLS, 按设备的请求产生分片.
 *
 * 设备拿到的是一份列出了全部分片的播放列表 ([playlist]), 因此知道总时长并可以任意跳转;
 * 分片在被请求时才存在: FFmpeg 从某个分片开始往后转码, 设备请求的分片不在它正在产生的范围内, 就让它从那个分片重新开始.
 * 各次转码产生的分片能接在一起播放, 见 [SegmentTimeline].
 *
 * FFmpeg 的一次运行在这些时候被停下, 之后由 [watchdog] 或设备的请求重新开始:
 *
 * - 设备跳转到了别处.
 * - 弹幕变了 ([danmakuUpdates]): 已有的分片全部作废, 设备之后取到的是带新弹幕的画面.
 * - 领先设备太多 (设备暂停了), 再转下去只是占磁盘.
 * - 接上了以前转码过的分片.
 * - 别的任务在等 FFmpeg ([CastFFmpeg.pendingExecutions]).
 *
 * @param initialDanmaku 开始转码时的弹幕. 弹幕还没加载出来时为 `null`, 此时先不带弹幕转码.
 * @param danmakuUpdates 之后的弹幕. 弹幕加载完成、用户改了屏蔽规则或样式时发出新值.
 * @param directory 专供本会话使用的目录, 关闭时删除.
 * @param pollInterval 检查 FFmpeg 产生了哪些分片的间隔.
 * @param segmentTimeout 等一个分片的最长时间.
 */
internal class DanmakuBurnInSession(
    private val ffmpeg: CastFFmpeg,
    private val input: TranscodeInput,
    media: ProbedMedia,
    private val output: TranscodeOutput,
    private val encoder: H264Encoder,
    private val font: SubtitleFont,
    initialDanmaku: CastDanmaku?,
    danmakuUpdates: Flow<CastDanmaku?>,
    private val directory: SystemPath,
    parentCoroutineContext: CoroutineContext,
    private val ioDispatcher: CoroutineContext = Dispatchers.IO_,
    private val pollInterval: Duration = 100.milliseconds,
    private val segmentTimeout: Duration = 60.seconds,
) : AutoCloseable {
    val timeline = SegmentTimeline(media.durationMillis, output.frameRate)
    private val hasAudio = media.hasAudio
    private val videoStartSeconds = media.videoStartSeconds

    /** 整集的播放列表, 分片的地址是相对的 [segmentName]. */
    val playlist: String = timeline.playlist(::segmentName)

    private val scope = CoroutineScope(
        parentCoroutineContext + SupervisorJob(parentCoroutineContext[Job]) + ioDispatcher,
    )

    /** 关闭之后删除目录. 不随会话取消: FFmpeg 停下来之前目录还在被写入. */
    private val cleanupScope = CoroutineScope(SupervisorJob() + ioDispatcher)

    /**
     * @param generation 弹幕的版本. 分片属于产生它时的版本, 弹幕一变就全部作废.
     * @param ready 当前版本下已经完整的分片.
     * @param run 正在运行的 FFmpeg.
     * @param endIndex FFmpeg 转码到了媒体的结尾: 它实际产生的分片数. 播放列表按容器报告的时长列出分片,
     * 可能比实际多出一两个.
     * @param failure 转码已经放弃.
     */
    private data class State(
        val generation: Int = 0,
        val ready: Set<Int> = emptySet(),
        val run: RunState? = null,
        val endIndex: Int? = null,
        val failure: TranscodeFailedException? = null,
        /** 每次修改都递增: 等待分片的请求靠它得知 "有变化", 包括一次运行失败这种不改变其他字段的变化. */
        val revision: Long = 0,
    )

    /**
     * @param frontier FFmpeg 正在写的分片. 它之前的, 自 [startSegment] 起的分片都已完整.
     */
    private data class RunState(val id: Int, val startSegment: Int, val frontier: Int) {
        /** 设备请求的 [index] 是否很快就会由这次运行产生. */
        fun covers(index: Int): Boolean = index >= startSegment && index <= frontier + WAIT_AHEAD_SEGMENTS
    }

    private class Run(val id: Int, val generation: Int, val startSegment: Int) {
        lateinit var job: Job

        /** 下一个要确认的分片. 只在持有 [mutex] 时读写. */
        var frontier: Int = startSegment

        /** FFmpeg 已经开始写分片, 也就是这次运行不在排队. 只在持有 [mutex] 时读写. */
        var started = false
    }

    private val state = MutableStateFlow(State())

    /** 保护 [state] 的修改与下面这些字段. */
    private val mutex = Mutex()
    private var activeRun: Run? = null
    private var danmaku: CastDanmaku? = initialDanmaku
    private var script: DanmakuAssScript? = null
    private var runIds = 0
    private var consecutiveFailures = 0

    /** 设备最近请求的分片. */
    @Volatile
    private var lastRequested = 0

    /** 请求的序号, 用来认出最新的那个请求. 只在持有 [mutex] 时写. */
    @Volatile
    private var requestSequence = 0L

    init {
        // 所有 FFmpeg 都停下之后才删目录, 无论会话是被关闭的还是随上层一起取消的
        scope.coroutineContext.job.invokeOnCompletion {
            cleanupScope.launch {
                runCatching { directory.deleteRecursively() }
                cleanupScope.cancel()
            }
        }
        scope.launch { watchdog() }
        scope.launch {
            danmakuUpdates.collectLatest { value ->
                // 弹幕分几批加载出来, 等它稳定下来再重新转码. 加载期间 (null) 画面上留着原来的弹幕
                delay(DANMAKU_SETTLE_TIME)
                if (value != null) updateDanmaku(value)
            }
        }
    }

    /**
     * 第 [index] 个分片的内容. 还没有转码到时挂起等待.
     *
     * @return 这个分片不存在时为 `null`: 序号超出范围, 或者媒体比播放列表声明的短.
     * @throws TranscodeFailedException 转码失败, 或者等了 [segmentTimeout] 仍没有产生
     */
    suspend fun readSegment(index: Int): ByteArray? {
        if (index !in 0 until timeline.count) return null
        val sequence = mutex.withLock {
            lastRequested = index
            ++requestSequence
        }
        val segment = withTimeoutOrNull(segmentTimeout) { awaitSegment(index, sequence) }
            ?: throw TranscodeFailedException("Timed out waiting for segment $index")
        return (segment as? Segment.Content)?.bytes
    }

    private sealed interface Segment {
        class Content(val bytes: ByteArray) : Segment
        data object Missing : Segment
    }

    private suspend fun awaitSegment(index: Int, sequence: Long): Segment {
        while (true) {
            val snapshot = mutex.withLock {
                val current = state.value
                when {
                    index in current.ready -> {}
                    current.endIndex != null && index >= current.endIndex -> return Segment.Missing
                    current.failure != null -> throw current.failure
                    current.run?.covers(index) == true -> {}
                    // 只有最新的请求才能让 FFmpeg 换地方: 设备跳转后, 旧位置上还没断开的请求不应把它拉回去
                    activeRun == null || sequence == requestSequence -> startRunLocked(index)
                }
                state.value
            }
            if (index in snapshot.ready) {
                val bytes = readReadySegment(snapshot.generation, index)
                if (bytes != null) {
                    trimBehind(index)
                    return Segment.Content(bytes)
                }
                // 读的时候分片恰好作废了 (弹幕变了): 重新等
            }
            state.first { it.revision != snapshot.revision }
        }
    }

    override fun close() {
        scope.cancel()
    }

    /**
     * 没有 FFmpeg 在运行而设备快要播到没转码的地方时, 从那里开始转码. 会话一开始的第一次运行也由它发起.
     */
    private suspend fun watchdog() {
        while (true) {
            mutex.withLock {
                val current = state.value
                if (activeRun != null || current.failure != null) return@withLock
                // 别的任务在等 FFmpeg 时不去排队: 设备真的需要分片时, 它的请求会发起转码
                if (ffmpeg.pendingExecutions.value > 0) return@withLock
                val end = minOf(current.endIndex ?: timeline.count, timeline.count)
                val needed = (lastRequested until end).firstOrNull { it !in current.ready } ?: return@withLock
                if (needed - lastRequested <= RESUME_MARGIN_SEGMENTS) {
                    startRunLocked(needed)
                }
            }
            delay(WATCHDOG_INTERVAL)
        }
    }

    private suspend fun updateDanmaku(value: CastDanmaku) {
        val obsoleteGeneration = mutex.withLock {
            val previous = danmaku
            if (value == previous) return
            danmaku = value
            if (previous == null && value.items.isEmpty()) return // 画出来的仍然是空的
            script = null
            stopRunLocked()
            val current = state.value
            logger.info { "Danmaku changed, discarding ${current.ready.size} transcoded segments" }
            state.value = State(
                generation = current.generation + 1,
                failure = current.failure,
                revision = current.revision + 1,
            )
            current.generation
        }
        withContext(NonCancellable) {
            runCatching { readyDirectory(obsoleteGeneration).deleteRecursively() }
        }
    }

    /** 必须持有 [mutex]. */
    private fun stopRunLocked() {
        val run = activeRun ?: return
        activeRun = null
        update { it.copy(run = null) }
        run.job.cancel()
    }

    /** 必须持有 [mutex]. */
    private fun startRunLocked(startSegment: Int) {
        stopRunLocked()
        val run = Run(++runIds, state.value.generation, startSegment)
        val script = script ?: DanmakuAssRenderer.layout(
            danmaku ?: CastDanmaku(emptyList(), NO_DANMAKU_STYLE),
            output.width, output.height, font.family,
        ).also { script = it }
        activeRun = run
        update { it.copy(run = RunState(run.id, startSegment, startSegment)) }
        // 上一次运行的 FFmpeg 可能还没停下: FFmpeg 的调用按先后排队, 不需要在这里等
        run.job = scope.launch { execute(run, script) }
    }

    private suspend fun execute(run: Run, script: DanmakuAssScript) {
        val runDirectory = directory.resolve("run-${run.id}")
        // 只留最后的一些行, 失败时用来说明原因
        val logTail = FFmpegLogBuffer(LOG_TAIL_LINES)
        var exitCode: Int? = null
        var error: Throwable? = null
        try {
            runDirectory.createDirectories()
            readyDirectory(run.generation).createDirectories()
            val subtitleFile = runDirectory.resolve("danmaku.ass")
            subtitleFile.writeText(
                script.render(fromMillis = (timeline.startSeconds(run.startSegment) * 1000).roundToLong()),
            )
            val args = BurnInCommands.transcode(
                input, timeline, output, encoder, font,
                startSegment = run.startSegment,
                subtitleFile = subtitleFile.absolutePath,
                outputDirectory = runDirectory.absolutePath,
                hasAudio = hasAudio,
                videoStartSeconds = videoStartSeconds,
            )
            logger.info { "Transcoding from segment ${run.startSegment}/${timeline.count}: ffmpeg ${args.joinToString(" ")}" }
            coroutineScope {
                val execution = async {
                    ffmpeg.execute(args, logTail::add)
                }
                val monitor = launch {
                    monitor(run, runDirectory)
                    execution.cancel()
                }
                exitCode = try {
                    execution.await()
                } catch (e: CancellationException) {
                    // 被 monitor 停下的不算取消, 也没有退出码
                    currentCoroutineContext().ensureActive()
                    null
                } finally {
                    monitor.cancel()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            error = e
        } finally {
            withContext(NonCancellable) {
                finish(run, runDirectory, exitCode, error, logTail)
            }
        }
    }

    /**
     * 确认 FFmpeg 写完的分片, 直到这次运行应该停下时返回.
     */
    private suspend fun monitor(run: Run, runDirectory: SystemPath) {
        while (true) {
            delay(pollInterval)
            val shouldStop = mutex.withLock {
                if (activeRun !== run) return@withLock true
                promoteLocked(run, runDirectory, reachedEnd = false)
                if (!run.started) {
                    run.started = run.frontier > run.startSegment || runDirectory
                        .resolve(BurnInCommands.temporarySegmentFileName(run.startSegment)).exists()
                }
                val current = state.value
                when {
                    // 接上了以前转码过的分片
                    run.frontier in current.ready -> true
                    run.frontier - lastRequested > MAX_AHEAD_SEGMENTS -> true
                    // 这次运行自己还在排队时, 排队的数量里包括它自己: 只有已经在运行了才需要让
                    run.started && ffmpeg.pendingExecutions.value > 0 -> true
                    else -> false
                }
            }
            if (shouldStop) return
        }
    }

    /**
     * 把 [run] 写完的分片移进当前版本的目录. 必须持有 [mutex].
     *
     * FFmpeg 写完一个分片才把它从临时文件改名, 所以运行中的 FFmpeg 已经开始写下一个分片时, 前一个是完整的;
     * 最后一个分片要等它转码到媒体结尾 ([reachedEnd]) 才完整.
     *
     * 这只对还在运行的 FFmpeg 成立. 它被停下之后数据写不进去, 收尾却照常进行: 正在写的分片和后面的几个都成了空文件.
     * 所以要求它停下之后不能再调用.
     */
    private fun promoteLocked(run: Run, runDirectory: SystemPath, reachedEnd: Boolean) {
        while (true) {
            val index = run.frontier
            val file = runDirectory.resolve(BurnInCommands.segmentFileName(index))
            if (!file.exists()) return
            val complete = reachedEnd ||
                    runDirectory.resolve(BurnInCommands.temporarySegmentFileName(index + 1)).exists() ||
                    runDirectory.resolve(BurnInCommands.segmentFileName(index + 1)).exists()
            if (!complete) return
            val current = state.value
            if (run.generation == current.generation && index < timeline.count && index !in current.ready) {
                file.moveTo(readyDirectory(run.generation).resolve(BurnInCommands.segmentFileName(index)))
                consecutiveFailures = 0
                update {
                    it.copy(
                        ready = it.ready + index,
                        run = if (it.run?.id == run.id) it.run.copy(frontier = index + 1) else it.run,
                    )
                }
            } else {
                file.delete()
            }
            run.frontier = index + 1
        }
    }

    private suspend fun finish(
        run: Run,
        runDirectory: SystemPath,
        exitCode: Int?,
        error: Throwable?,
        logTail: FFmpegLogBuffer,
    ) {
        mutex.withLock {
            val reachedEnd = exitCode == 0
            // 被停下或者失败的 FFmpeg 最后写出的文件不可信, 只收下它自己转码到结尾时余下的分片
            if (reachedEnd) runCatching { promoteLocked(run, runDirectory, reachedEnd = true) }
            if (activeRun === run) {
                activeRun = null
                update { it.copy(run = null) }
            }
            if (run.generation != state.value.generation) return@withLock
            when {
                reachedEnd -> {
                    logger.info { "Transcoding reached the end at segment ${run.frontier}/${timeline.count}" }
                    update { it.copy(endIndex = run.frontier) }
                }

                exitCode != null || error != null -> {
                    consecutiveFailures++
                    val detail = error?.toString() ?: "exit code $exitCode"
                    val log = logTail.drain().joinToString("\n")
                    logger.warn { "Transcoding from segment ${run.startSegment} failed ($detail):\n$log" }
                    val failure = TranscodeFailedException("FFmpeg failed: $detail")
                        .takeIf { consecutiveFailures >= MAX_CONSECUTIVE_FAILURES }
                    // 没有放弃时也要更新: 等待中的请求醒来后重新发起转码
                    update { it.copy(failure = failure) }
                }
            }
        }
        runCatching { runDirectory.deleteRecursively() }
    }

    private suspend fun readReadySegment(generation: Int, index: Int): ByteArray? = withContext(ioDispatcher) {
        try {
            readyDirectory(generation).resolve(BurnInCommands.segmentFileName(index)).readBytes()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 删掉设备已经播过去的分片. 留下最近的一段, 小幅回退时不必重新转码.
     */
    private suspend fun trimBehind(index: Int) {
        mutex.withLock {
            val current = state.value
            val obsolete = current.ready.filter { it < index - KEEP_BEHIND_SEGMENTS }
            if (obsolete.isEmpty()) return
            update { it.copy(ready = it.ready - obsolete.toSet()) }
            val readyDirectory = readyDirectory(current.generation)
            for (segment in obsolete) {
                runCatching { readyDirectory.resolve(BurnInCommands.segmentFileName(segment)).delete() }
            }
        }
    }

    private fun readyDirectory(generation: Int): SystemPath = directory.resolve("ready-$generation")

    /** 必须持有 [mutex]. */
    private inline fun update(transform: (State) -> State) {
        val current = state.value
        state.value = transform(current).copy(revision = current.revision + 1)
    }

    companion object {
        private val logger = logger<DanmakuBurnInSession>()

        /** 播放列表里第 [index] 个分片的地址. */
        fun segmentName(index: Int): String = "$index.ts"

        /** [segmentName] 的逆运算. */
        fun segmentIndexOf(name: String): Int? = name.removeSuffix(".ts").takeIf { it != name }?.toIntOrNull()

        /** 设备请求的分片在 FFmpeg 正在写的分片之后这么多个以内时, 等它转码过来, 而不是让它跳过去. */
        private const val WAIT_AHEAD_SEGMENTS = 2

        /** FFmpeg 领先设备这么多分片 (5 分钟) 就停下. */
        private const val MAX_AHEAD_SEGMENTS = 75

        /** 设备离没转码的地方只剩这么多分片 (2 分钟) 时恢复转码. */
        private const val RESUME_MARGIN_SEGMENTS = 30

        /** 设备播过去的分片保留这么多个 (1 分钟). */
        private const val KEEP_BEHIND_SEGMENTS = 15
        private const val MAX_CONSECUTIVE_FAILURES = 2
        private const val LOG_TAIL_LINES = 30
        private val WATCHDOG_INTERVAL = 500.milliseconds
        private val DANMAKU_SETTLE_TIME = 1.seconds

        private val NO_DANMAKU_STYLE = CastDanmakuStyle(
            fontSize = 0.045f, speed = 0.22f, safeSeparation = 0.09f, strokeWidth = 0.002f, bold = true, alpha = 1f,
            displayArea = 0.25f, enableColor = true, enableTop = true, enableFloating = true, enableBottom = true,
        )
    }
}
