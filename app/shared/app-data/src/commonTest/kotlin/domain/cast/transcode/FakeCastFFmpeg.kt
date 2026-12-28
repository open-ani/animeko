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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.files.Path
import me.him188.ani.utils.io.exists
import me.him188.ani.utils.io.inSystem
import me.him188.ani.utils.io.moveTo
import me.him188.ani.utils.io.readText
import me.him188.ani.utils.io.resolve
import me.him188.ani.utils.io.writeText
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * 像 FFmpeg 的 HLS 输出那样写分片文件的 [CastFFmpeg]: 一次只执行一条命令, 分片先写到临时文件再改名,
 * 被取消时留下空的分片文件.
 *
 * 分片的内容是 `run=<第几次运行>;segment=<序号>`, 测试据此判断一个分片是哪一次运行产生的.
 *
 * 另外两种命令也有应答: 检查能力的命令按 [capable] 成功或失败, 成功时写出它的播放列表;
 * 读取媒体信息的命令打印 [probeOutput].
 *
 * @param segmentCount 媒体实际有多少个分片. 转码到这里就正常结束.
 * @param segmentInterval 写一个分片花的时间.
 */
class FakeCastFFmpeg(
    private val segmentCount: Int,
    private val segmentInterval: Duration = 20.milliseconds,
) : CastFFmpeg {
    class Run(val number: Int, val startSegment: Int, val subtitle: String) {
        @Volatile
        var cancelled = false

        @Volatile
        var finished = false
    }

    override val pendingExecutions = MutableStateFlow(0)

    private val lock = Mutex()
    private val runsLock = Mutex()
    private val _runs = ArrayList<Run>()

    /** 之后的这么多次转码直接失败. */
    @Volatile
    var failuresToInject = 0

    /** 字幕滤镜与编码器是否可用. */
    @Volatile
    var capable = true

    /** 检查能力时编码出的各个分片的时长. 编码器把关键帧放在要求的位置时, 每个都是一秒. */
    @Volatile
    var checkSegmentDurations: List<String> = listOf("1.000000", "1.000000", "1.000000")

    /** 读取媒体信息时 FFmpeg 打印的内容. 为空表示它读不了输入. */
    @Volatile
    var probeOutput: List<String> = listOf(
        "  Duration: 00:00:${(segmentCount * 4).toString().padStart(2, '0')}.00, start: 0.000000, bitrate: 1000 kb/s",
        "  Stream #0:0: Video: h264 (High), yuv420p, 1280x720 [SAR 1:1 DAR 16:9], 25 fps, 25 tbr, 1k tbn",
        "  Stream #0:1: Audio: aac (LC), 48000 Hz, stereo, fltp",
    )

    /** 读取过媒体信息的输入地址. */
    @Volatile
    var probedInputs: List<String> = emptyList()

    suspend fun runs(): List<Run> = runsLock.withLock { _runs.toList() }

    override suspend fun execute(args: List<String>, onLog: (String) -> Unit): Int = lock.withLock {
        if ("lavfi" in args) {
            if (!capable) return 1
            Path(args.last()).inSystem.writeText(
                checkSegmentDurations.joinToString("") { "#EXTINF:$it,\ncheck.ts\n" },
            )
            return 0
        }
        if ("-hls_segment_filename" !in args) {
            probedInputs = probedInputs + args[args.indexOf("-i") + 1]
            probeOutput.forEach(onLog)
            return 0
        }
        val directory = Path(args[args.indexOf("-hls_segment_filename") + 1].substringBeforeLast('/')).inSystem
        val startSegment = args[args.indexOf("-start_number") + 1].toInt()
        val run = runsLock.withLock {
            Run(_runs.size + 1, startSegment, directory.resolve("danmaku.ass").readText()).also { _runs.add(it) }
        }
        if (failuresToInject > 0) {
            failuresToInject--
            onLog("injected failure")
            run.finished = true
            return 1
        }
        var writing = -1
        try {
            for (index in startSegment until segmentCount) {
                writing = index
                directory.resolve(BurnInCommands.temporarySegmentFileName(index))
                    .writeText("run=${run.number};segment=$index")
                delay(segmentInterval)
                directory.resolve(BurnInCommands.temporarySegmentFileName(index))
                    .moveTo(directory.resolve(BurnInCommands.segmentFileName(index)))
                writing = -1
            }
            run.finished = true
            0
        } catch (e: CancellationException) {
            run.cancelled = true
            if (writing >= 0) {
                // 应用内的 FFmpeg 被停下后写不进数据, 却照常收尾: 正在写的分片和它后面的一两个都成了空文件
                val temporary = directory.resolve(BurnInCommands.temporarySegmentFileName(writing))
                if (temporary.exists()) {
                    temporary.writeText("")
                    temporary.moveTo(directory.resolve(BurnInCommands.segmentFileName(writing)))
                }
                directory.resolve(BurnInCommands.segmentFileName(writing + 1)).writeText("")
            }
            throw e
        }
    }
}
