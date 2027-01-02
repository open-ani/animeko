/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.desktop

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.io.files.Path
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.him188.ani.app.domain.media.hls.HlsPlaybackOptions
import me.him188.ani.app.domain.media.hls.HlsPlaybackPreparer
import me.him188.ani.app.domain.media.hls.HlsPlaybackProxySession
import me.him188.ani.app.domain.media.hls.PlatformHlsPlaybackPreparer
import me.him188.ani.app.platform.DesktopContext
import me.him188.ani.app.videoplayer.player.AniMpvMediampPlayerFactory
import me.him188.ani.app.videoplayer.player.applyMpvOptions
import me.him188.ani.utils.logging.error
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import org.openani.mediamp.ExperimentalMediampApi
import org.openani.mediamp.MediaStatus
import org.openani.mediamp.MediampPlayerFactory
import org.openani.mediamp.mpv.MPVHandle
import org.openani.mediamp.mpv.MpvMediampPlayer
import org.openani.mediamp.source.MediaExtraFiles
import org.openani.mediamp.source.SystemFileMediaData
import org.openani.mediamp.source.UriMediaData
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.system.exitProcess
import kotlin.time.TimeSource

/**
 * 打包验证任务 `playback-test`: 用打包后的应用真实播放仓库内的测试夹具, 覆盖 HTTP 直连、本地文件
 * (`SystemFileMediaData` / `SeekableInput`) 及经 [PlatformHlsPlaybackPreparer] 代理的全部 HLS 变体
 * (VOD、master、AES-128、fMP4、广告过滤).
 *
 * 播放器由主程序相同的 [AniMpvMediampPlayerFactory] 创建, 加载前统一设置 `ao=null` 与 `vo=null`
 * 以适配无音频设备或无加速 OpenGL 渲染上下文的 CI 机器, 因此不覆盖画面最终上屏呈现 (渲染由 mediamp 渲染测试覆盖).
 *
 * 视频真实解码判定结合两类跨平台信号:
 * - `vo-configured=yes`、`video-out-params/w,h,pixelformat` 匹配预期尺寸及 `estimated-vf-fps > 0`;
 * - mpv `perf-info` 中持续活跃的 VO 帧处理 (`vo/iterations > 0` 且存在 `vo/video-draw/time` 与 `vo/video-flip/time`),
 *   在起播推进、恢复播放和跳转后播放三阶段分别校验.
 * 该信号证明视频在各阶段持续被真实解码并送入 VO; 不覆盖 GPU 硬解、像素视觉内容与 OS 音频输出.
 */
object PlaybackTestTask : KoinComponent {
    private val logger = logger<PlaybackTestTask>()
    private const val WATCHDOG_MILLIS = 150_000L
    private const val POLL_MILLIS = 100L
    private const val PERF_POLL_MILLIS = 300L
    private const val MAX_LOG_LINES = 60

    private class Case(
        val name: String,
        val path: String,
        val seekMillis: Long,
        val resolutions: Set<Pair<Int, Int>> = setOf(64 to 36),
        val hls: HlsPlaybackOptions? = null,
        val localFile: Boolean = false,
    )

    private val proxyOnly = HlsPlaybackOptions(proxySegments = true)
    private val cases = listOf(
        Case("http-plain", "/single/all.ts", 24_000L),
        Case("local-file", "single/all.ts", 24_000L, localFile = true),
        Case("hls-vod", "/vod/index.m3u8", 30_000L, hls = proxyOnly),
        Case("hls-master", "/master.m3u8", 24_000L, setOf(64 to 36, 128 to 72), hls = proxyOnly),
        Case("hls-aes128", "/aes/index.m3u8", 24_000L, hls = proxyOnly),
        Case("hls-fmp4", "/fmp4/index.m3u8", 24_000L, hls = proxyOnly),
        Case("hls-ads-filtered", "/withads.m3u8", 54_000L, hls = HlsPlaybackOptions(filterSegments = true, proxySegments = true)),
    )

    private val mpvLogs = ArrayDeque<String>()

    fun run(args: List<String>, context: DesktopContext): Nothing {
        val fixturesDir = resolveFixturesDir(args)
        val runtimeDir = File(
            System.getProperty("compose.application.resources.dir") ?: fail("compose.application.resources.dir is not set"),
        ).parentFile.absolutePath

        runCatching {
            MPVHandle.setRuntimeLibraryDirectory(runtimeDir, false)
            MPVHandle.setLogHandler { msg ->
                if (msg.level <= 40) synchronized(mpvLogs) {
                    if (mpvLogs.size >= MAX_LOG_LINES) mpvLogs.removeFirst()
                    mpvLogs.addLast("[${msg.level}/${msg.prefix}] ${msg.line.trimEnd()}")
                }
            }
        }.onFailure {
            logger.error(it) { "playback-test FAILED during mpv runtime initialization" }
            exitProcess(1)
        }

        val playerFactory = get<MediampPlayerFactory<*>>() as? AniMpvMediampPlayerFactory
            ?: fail("Expected AniMpvMediampPlayerFactory from Koin")
        val hlsPreparer = get<HlsPlaybackPreparer>() as? PlatformHlsPlaybackPreparer
            ?: fail("Expected PlatformHlsPlaybackPreparer from Koin")

        val watchdog = thread(isDaemon = true, name = "playback-test-watchdog") {
            if (runCatching { Thread.sleep(WATCHDOG_MILLIS) }.isFailure) return@thread
            val dump = Thread.getAllStackTraces().entries.joinToString("\n\n") { (t, f) ->
                "\"${t.name}\" state=${t.state}\n" + f.take(15).joinToString("\n") { "\tat $it" }
            }
            logger.error { "playback-test watchdog timeout after ${WATCHDOG_MILLIS / 1000}s; halting.\n$dump" }
            Runtime.getRuntime().halt(1)
        }

        val totalMark = TimeSource.Monotonic.markNow()
        try {
            val timings = runBlocking {
                // 没有窗口时, 事件队列一空, AWT 就可能回收事件线程, 之后 Dispatchers.Main 换到新线程, 播放器会拒绝调用.
                // yield 在当前事件结束前排入下一个事件, 所以队列一直不空.
                val keepaliveScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
                val keepalive = keepaliveScope.launch {
                    while (isActive) {
                        Thread.sleep(5)
                        yield()
                    }
                }
                try {
                    withContext(Dispatchers.Main) {}
                    FixtureHttpServer(fixturesDir).use { server ->
                        cases.map { c -> "${c.name}=${runCase(c, fixturesDir, server, context, playerFactory, hlsPreparer)}ms" }
                    }
                } finally {
                    keepalive.cancel()
                    keepaliveScope.cancel()
                }
            }
            logger.info {
                "playback-test PASSED: ${cases.size} cases in ${totalMark.elapsedNow().inWholeMilliseconds}ms (${timings.joinToString(", ")})"
            }
            watchdog.interrupt()
            exitProcess(0)
        } catch (e: Throwable) {
            if (e !is LoggedFailure) {
                val logs = synchronized(mpvLogs) { mpvLogs.joinToString("\n") }
                logger.error(e) { "playback-test FAILED: ${e::class.simpleName}: ${e.message}\nmpv logs:\n$logs" }
            }
            watchdog.interrupt()
            exitProcess(1)
        }
    }

    @OptIn(ExperimentalMediampApi::class)
    private suspend fun runCase(
        case: Case,
        fixturesDir: File,
        server: FixtureHttpServer,
        context: DesktopContext,
        playerFactory: AniMpvMediampPlayerFactory,
        hlsPreparer: PlatformHlsPlaybackPreparer,
    ): Long {
        val mark = TimeSource.Monotonic.markNow()
        synchronized(mpvLogs) { mpvLogs.clear() }
        logger.info { "playback-test case START [${case.name}]" }

        val playerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var player: MpvMediampPlayer? = null
        var handle: MPVHandle? = null
        var hlsSession: HlsPlaybackProxySession? = null

        suspend fun <T> step(name: String, timeoutMillis: Long, block: suspend () -> T): T = try {
            withTimeout(timeoutMillis) { block() }
        } catch (e: TimeoutCancellationException) {
            reportFailure(case.name, name, "Timed out after ${timeoutMillis}ms", player, handle, e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: LoggedFailure) {
            throw e
        } catch (e: Throwable) {
            reportFailure(case.name, name, e.message ?: e::class.simpleName.orEmpty(), player, handle, e)
        }

        try {
            val mediaData = step("prepare", 15_000L) {
                when {
                    case.localFile -> SystemFileMediaData(Path(File(fixturesDir, case.path).absolutePath), MediaExtraFiles(), emptyList())
                    case.hls != null -> {
                        val origin = server.url(case.path)
                        val prepared = hlsPreparer.prepare(UriMediaData(origin, emptyMap(), MediaExtraFiles()), case.hls)
                        hlsSession = checkNotNull(prepared.session) { "HLS preparer did not create proxy for $origin" }
                        check(prepared.data.uri.startsWith("http://127.0.0.1:") && prepared.data.uri != origin) {
                            "Expected local proxy URI, got ${prepared.data.uri}"
                        }
                        prepared.data
                    }
                    else -> UriMediaData(server.url(case.path), emptyMap(), MediaExtraFiles())
                }
            }

            val mpvPlayer = step("open", 25_000L) {
                val created = playerFactory.create(context, playerScope.coroutineContext).also { player = it }
                val h = (created.impl as? MPVHandle ?: error("Expected MPVHandle impl")).also { handle = it }
                created.applyMpvOptions(mapOf("ao" to "null", "vo" to "null"))
                check(h.getPropertyString("options/ao") == "null" && h.getPropertyString("options/vo") == "null") {
                    "Failed to apply ao=null / vo=null"
                }
                withContext(created.mainDispatcher) { created.setMediaData(mediaData, playWhenReady = true) }
                while (true) when (val st = created.state.value.mediaStatus) {
                    MediaStatus.Ready -> break
                    is MediaStatus.Error, MediaStatus.Ended, MediaStatus.Released -> error("Unexpected status while opening: $st")
                    MediaStatus.Idle, MediaStatus.Opening -> delay(POLL_MILLIS)
                }
                // 首帧解码后 vo-configured 变为 true; 若仅靠音频推进 >= 2.5s 仍未配置, 立即判失败 (如 vid=no 或损坏视频).
                val openPos = created.currentPositionMillis.value
                while (!h.getPropertyBoolean("vo-configured")) {
                    ensureActivePlayback(created, h)
                    val advanced = created.currentPositionMillis.value - openPos
                    check(advanced < 2_500L) { "vo-configured remained false while position advanced ${advanced}ms" }
                    delay(POLL_MILLIS)
                }
                h.getPropertyString("perf-info") // 首次读取启动 mpv stats 采集
                created
            }
            val mpvHandle = checkNotNull(handle)

            val startPolls = step("play", 15_000L) {
                awaitVideoPlaying(mpvPlayer, mpvHandle, minAdvanceMillis = 2_000L, minDrawPolls = 2).also {
                    verifyDecodedVideo(mpvHandle, case.resolutions)
                }
            }

            step("pause", 6_000L) {
                withContext(mpvPlayer.mainDispatcher) { mpvPlayer.pause() }
                while (mpvPlayer.state.value.playWhenReady || !mpvHandle.getPropertyBoolean("pause")) delay(POLL_MILLIS)
                delay(300L)
                val posBefore = mpvPlayer.currentPositionMillis.value
                repeat(4) {
                    delay(PERF_POLL_MILLIS)
                    ensureActivePlayback(mpvPlayer, mpvHandle)
                    mpvHandle.getPropertyString("perf-info")
                }
                val posAfter = mpvPlayer.currentPositionMillis.value
                check(!mpvPlayer.state.value.playWhenReady && mpvHandle.getPropertyBoolean("pause")) { "Player did not stay paused" }
                check(abs(posAfter - posBefore) <= 250L) { "Position kept advancing while paused: ${posBefore}ms -> ${posAfter}ms" }
            }

            val resumePolls = step("resume", 12_000L) {
                withContext(mpvPlayer.mainDispatcher) { mpvPlayer.play() }
                awaitVideoPlaying(mpvPlayer, mpvHandle, minAdvanceMillis = 1_000L, minDrawPolls = 1)
            }

            val (seekLanded, postSeekPolls) = step("seek", 20_000L) {
                withContext(mpvPlayer.mainDispatcher) { mpvPlayer.seekTo(case.seekMillis) }
                val targetRange = (case.seekMillis - 2_000L).coerceAtLeast(0L)..(case.seekMillis + 4_000L)
                var landed = -1L
                while (landed < 0L) {
                    delay(200L)
                    ensureActivePlayback(mpvPlayer, mpvHandle)
                    mpvHandle.getPropertyString("perf-info")
                    val pos = mpvPlayer.currentPositionMillis.value
                    if (!mpvHandle.getPropertyBoolean("seeking") && pos in targetRange) landed = pos
                }
                val polls = awaitVideoPlaying(mpvPlayer, mpvHandle, minAdvanceMillis = 1_200L, minDrawPolls = 1)
                verifyDecodedVideo(mpvHandle, case.resolutions)
                landed to polls
            }

            step("close", 10_000L) {
                withContext(mpvPlayer.mainDispatcher) { mpvPlayer.stopPlayback() }
                while (mpvPlayer.state.value.mediaStatus != MediaStatus.Idle) delay(POLL_MILLIS)
                withContext(mpvPlayer.mainDispatcher) { mpvPlayer.close() }
                player = null
                handle = null
                hlsSession?.close()
                hlsSession = null
            }

            val elapsed = mark.elapsedNow().inWholeMilliseconds
            logger.info {
                "playback-test case PASS [${case.name}]: ${elapsed}ms, seek=${seekLanded}ms, " +
                        "voDrawPolls=${startPolls + resumePolls + postSeekPolls}"
            }
            return elapsed
        } finally {
            player?.let { p -> runCatching { withTimeout(10_000L) { withContext(p.mainDispatcher) { p.close() } } } }
            runCatching { hlsSession?.close() }
            playerScope.cancel()
        }
    }

    private suspend fun awaitVideoPlaying(
        player: MpvMediampPlayer,
        handle: MPVHandle,
        minAdvanceMillis: Long,
        minDrawPolls: Int,
    ): Int {
        val startPos = player.currentPositionMillis.value
        handle.getPropertyString("perf-info")
        var drawPolls = 0
        while (true) {
            delay(PERF_POLL_MILLIS)
            ensureActivePlayback(player, handle)
            if (hasActiveVoDrawAndFlip(handle.getPropertyString("perf-info"))) drawPolls++
            val elapsed = player.currentPositionMillis.value - startPos
            if (elapsed >= minAdvanceMillis && !handle.getPropertyBoolean("pause") && drawPolls >= minDrawPolls) return drawPolls
            check(elapsed < minAdvanceMillis + 3_000L) {
                "Position advanced ${elapsed}ms without active VO draw/flip (drawPolls=$drawPolls, min=$minDrawPolls)"
            }
        }
    }

    private fun verifyDecodedVideo(handle: MPVHandle, expectedResolutions: Set<Pair<Int, Int>>) {
        check(handle.getPropertyBoolean("vo-configured")) { "vo-configured is false" }
        val w = handle.getPropertyLongOrNull("video-out-params/w")?.toInt()
        val h = handle.getPropertyLongOrNull("video-out-params/h")?.toInt()
        check(w != null && h != null && (w to h) in expectedResolutions) {
            "Unexpected video-out-params size: ${w}x${h}, expected one of $expectedResolutions"
        }
        check(!handle.getPropertyString("video-out-params/pixelformat").isNullOrBlank()) { "Missing video-out-params/pixelformat" }
        val vfFps = handle.getPropertyDoubleOrNull("estimated-vf-fps")
        check(vfFps != null && vfFps.isFinite() && vfFps > 0.0) { "Invalid estimated-vf-fps: $vfFps" }
    }

    private fun hasActiveVoDrawAndFlip(perfJson: String?): Boolean {
        if (perfJson.isNullOrBlank()) return false
        return runCatching {
            var voIterations = 0.0
            var hasDraw = false
            var hasFlip = false
            for (element in Json.parseToJsonElement(perfJson).jsonArray) {
                val obj = element.jsonObject
                when (obj["name"]?.jsonPrimitive?.content) {
                    "vo/iterations" -> voIterations = obj["value"]?.jsonPrimitive?.doubleOrNull ?: 0.0
                    "vo/video-draw/time" -> hasDraw = true
                    "vo/video-flip/time" -> hasFlip = true
                }
            }
            voIterations > 0.0 && hasDraw && hasFlip
        }.getOrDefault(false)
    }

    private fun ensureActivePlayback(player: MpvMediampPlayer, handle: MPVHandle) {
        val st = player.state.value.mediaStatus
        check(st !is MediaStatus.Error && st != MediaStatus.Ended && st != MediaStatus.Released && !handle.getPropertyBoolean("eof-reached")) {
            "Playback stopped unexpectedly: status=$st eof=${handle.getPropertyBoolean("eof-reached")}"
        }
    }

    private class LoggedFailure : RuntimeException()

    private fun reportFailure(
        caseName: String,
        stepName: String,
        reason: String,
        player: MpvMediampPlayer?,
        handle: MPVHandle?,
        cause: Throwable?,
    ): Nothing {
        fun s(p: String) = handle?.let { runCatching { it.getPropertyString(p) }.getOrNull() }
        val st = player?.let { runCatching { it.state.value.toString() }.getOrNull() }
        val pos = player?.let { runCatching { it.currentPositionMillis.value }.getOrNull() }
        val snap = "state=$st pos=${pos}ms vo=${s("current-vo")} voConfigured=${s("vo-configured")} ao=${s("current-ao")} " +
                "out=${s("video-out-params/w")}x${s("video-out-params/h")}/${s("video-out-params/pixelformat")} " +
                "vfFps=${s("estimated-vf-fps")} audio=${s("audio-codec-name")} timePos=${s("time-pos")} " +
                "paused=${s("pause")} seeking=${s("seeking")} eof=${s("eof-reached")}"
        val logs = synchronized(mpvLogs) { mpvLogs.joinToString("\n") { "    $it" } }.ifEmpty { "    (none)" }
        logger.error(cause) {
            "playback-test FAILED\n  case: $caseName\n  step: $stepName\n  reason: $reason\n  player: $snap\n  mpv logs:\n$logs"
        }
        throw LoggedFailure()
    }

    private fun resolveFixturesDir(args: List<String>): File {
        val raw = args.firstOrNull()?.takeIf { it.isNotBlank() }
            ?: fail("Missing fixtures dir (expected ANIMEKO_DESKTOP_TEST_ARGC=1, ANIMEKO_DESKTOP_TEST_ARGV_0=<dir>)")
        val dir = File(raw).canonicalFile
        if (!dir.isDirectory) fail("Fixtures directory does not exist: ${dir.absolutePath}")
        val missing = cases.map { it.path.removePrefix("/") }.distinct().filterNot { File(dir, it).isFile }
        if (missing.isNotEmpty()) fail("Fixtures directory ${dir.absolutePath} is missing: $missing")
        return dir
    }

    private fun fail(message: String): Nothing {
        logger.error { "playback-test FAILED: $message" }
        exitProcess(1)
    }
}

/** 仅依赖 `java.base` 的本地 HTTP/1.1 文件服务器 (127.0.0.1 随机端口), 支持 `GET` 与单区间 `Range`. */
private class FixtureHttpServer(rootDir: File) : AutoCloseable {
    private val closed = AtomicBoolean(false)
    private val canonicalRoot = rootDir.canonicalFile
    private val serverSocket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))

    init {
        thread(name = "PlaybackFixtureHttp-${serverSocket.localPort}", isDaemon = true) {
            while (!closed.get()) {
                val socket = runCatching { serverSocket.accept() }.getOrNull() ?: continue
                thread(name = "PlaybackFixtureHttp-conn", isDaemon = true) { socket.use(::handle) }
            }
        }
    }

    fun url(path: String): String = "http://127.0.0.1:${serverSocket.localPort}/${path.removePrefix("/")}"

    private fun handle(socket: Socket) {
        try {
            socket.soTimeout = 10_000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII))
            val path = reader.readLine()?.split(' ')?.getOrNull(1)?.substringBefore('?') ?: return
            var rangeHeader: String? = null
            while (true) {
                val line = reader.readLine()?.takeIf { it.isNotEmpty() } ?: break
                if (line.startsWith("Range:", ignoreCase = true)) rangeHeader = line.substringAfter(':').trim()
            }

            val out = socket.getOutputStream()
            val file = File(canonicalRoot, path.removePrefix("/")).canonicalFile
            if (!file.path.startsWith(canonicalRoot.path + File.separator) || !file.isFile) {
                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                out.flush()
                return
            }

            val bytes = file.readBytes()
            val type = when (file.extension.lowercase()) {
                "m3u8" -> "application/vnd.apple.mpegurl"
                "ts" -> "video/mp2t"
                "mp4", "m4s" -> "video/mp4"
                else -> "application/octet-stream"
            }
            val range = rangeHeader?.let { parseRange(it, bytes.size) }
            val start = range?.first ?: 0
            val len = if (range != null) range.last - range.first + 1 else bytes.size
            val status = if (range != null) "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes ${range.first}-${range.last}/${bytes.size}\r\n" else "HTTP/1.1 200 OK\r\n"
            out.write("${status}Content-Type: $type\r\nAccept-Ranges: bytes\r\nContent-Length: $len\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
            out.write(bytes, start, len)
            out.flush()
        } catch (_: IOException) {
        }
    }

    private fun parseRange(header: String, total: Int): IntRange? {
        if (total <= 0 || !header.startsWith("bytes=", ignoreCase = true)) return null
        val spec = header.substring(6).substringBefore(',').trim()
        val start = spec.substringBefore('-').toIntOrNull() ?: return null
        if (start !in 0 until total) return null
        val endPart = spec.substringAfter('-', "")
        val end = if (endPart.isEmpty()) total - 1 else (endPart.toIntOrNull() ?: return null).coerceAtMost(total - 1)
        return if (end >= start) start..end else null
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) runCatching { serverSocket.close() }
    }
}
