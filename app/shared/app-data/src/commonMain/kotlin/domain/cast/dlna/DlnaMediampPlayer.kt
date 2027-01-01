/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.dlna

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.IOException
import me.him188.ani.app.domain.cast.CastDevice
import me.him188.ani.app.domain.cast.CastDeviceUnreachableException
import me.him188.ani.app.domain.cast.CastMediaOptions
import me.him188.ani.app.domain.cast.CastMediaPublisher
import me.him188.ani.app.domain.cast.CastMediampPlayer
import me.him188.ani.app.domain.cast.PublishedCastMedia
import me.him188.ani.app.domain.cast.UnsupportedCastMediaException
import me.him188.ani.app.domain.media.player.data.filenameOrNull
import me.him188.ani.utils.coroutines.IO_
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.warn
import org.openani.mediamp.AbstractMediampPlayer
import org.openani.mediamp.InternalForInheritanceMediampApi
import org.openani.mediamp.InternalMediampApi
import org.openani.mediamp.OpenResult
import org.openani.mediamp.PlaybackErrorCode
import org.openani.mediamp.PlaybackException
import org.openani.mediamp.PlaybackSessionHandle
import org.openani.mediamp.TransportSnapshot
import org.openani.mediamp.features.PlayerFeatures
import org.openani.mediamp.features.playerFeaturesOf
import org.openani.mediamp.metadata.MediaProperties
import org.openani.mediamp.source.MediaData
import kotlin.concurrent.Volatile
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * 在一台 DLNA 设备上播放的 [CastMediampPlayer].
 *
 * 播放状态机由 [AbstractMediampPlayer] 提供, 这里把它的命令翻译成 AVTransport 动作, 并把设备的状态报告给它:
 *
 * - **打开** ([openImpl]): 经 [CastMediaPublisher] 得到设备能取到的地址, `SetAVTransportURI` + `Play`,
 *   等设备上报播放后才算打开成功. 规范的设备播不了媒体时在这里失败; 另一些设备先上报播放, 取到数据后才停下,
 *   它们的失败在播放中发现.
 * - **播放中**: 设备不主动通知状态 (不订阅 UPnP 事件: 那需要设备回连本机, 且各厂商实现参差),
 *   每个会话一个协程每隔 [pollInterval] 查询一次传输状态与位置. 用户用电视遥控器暂停、设备播完、设备被关掉,
 *   都是在轮询中发现的.
 * - **命令**: 播放、暂停、跳转进入会话的命令队列, 由同一个协程依次执行, 之后立即查询一次状态.
 *
 * 对设备的所有调用由 [rendererLock] 串行化, 并按发起的先后执行: 切换媒体时, 上一个媒体的 `Stop` 一定先于
 * 下一个媒体的 `SetAVTransportURI` 到达设备.
 *
 * @param pollInterval 查询设备状态的间隔.
 */
@OptIn(InternalMediampApi::class, InternalForInheritanceMediampApi::class)
internal class DlnaMediampPlayer(
    private val renderer: DlnaRendererClient,
    private val publisher: CastMediaPublisher,
    parentCoroutineContext: CoroutineContext,
    mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
    private val ioDispatcher: CoroutineContext = Dispatchers.IO_,
    private val resolveLocalAddress: suspend (device: CastDevice) -> String? = ::localAddressFor,
    private val pollInterval: Duration = 1.seconds,
) : AbstractMediampPlayer(parentCoroutineContext, mainDispatcher, releaseDispatcher = ioDispatcher), CastMediampPlayer {
    override val device: CastDevice get() = renderer.device
    override val impl: Any get() = renderer
    override val features: PlayerFeatures = playerFeaturesOf()

    @Volatile
    override var mediaOptions: CastMediaOptions = CastMediaOptions()

    private val _isRelaying = MutableStateFlow(false)
    override val isRelaying: StateFlow<Boolean> = _isRelaying.asStateFlow()

    private val _hasDanmaku = MutableStateFlow(false)
    override val hasDanmaku: StateFlow<Boolean> = _hasDanmaku.asStateFlow()

    private val _volume = MutableStateFlow<Int?>(null)
    override val volume: StateFlow<Int?> = _volume.asStateFlow()

    private val scope = CoroutineScope(
        parentCoroutineContext + SupervisorJob(parentCoroutineContext[Job]) + ioDispatcher,
    )

    /**
     * 发送收尾的 `Stop`. 不随播放器关闭而取消: 退出播放页时播放器立即关闭, `Stop` 仍要送达, 否则电视会继续播放.
     */
    private val stopScope = CoroutineScope(SupervisorJob() + ioDispatcher)

    /** 串行化对设备的调用. [Mutex] 按请求的先后授予, 调用因此保持发起时的顺序. */
    private val rendererLock = Mutex()

    @Volatile
    private var session: Session? = null

    /** 设备上可能还加载着本播放器设置的媒体, 需要 `Stop`. */
    @Volatile
    private var loadedOnDevice = false

    override suspend fun openImpl(
        data: MediaData,
        session: PlaybackSessionHandle,
        playWhenReady: Boolean,
        startPositionMillis: Long,
    ): OpenResult = withContext(ioDispatcher) {
        val options = mediaOptions
        val title = options.title ?: data.filenameOrNull ?: device.name
        val localAddress = resolveLocalAddress(device) ?: throw PlaybackException(
            PlaybackErrorCode.IO,
            "Cannot determine the local address to reach ${device.host}",
            CastDeviceUnreachableException("No route to ${device.host}"),
        )
        val media = try {
            publisher.publish(data, localAddress, options, startPositionMillis)
        } catch (e: UnsupportedCastMediaException) {
            throw PlaybackException(PlaybackErrorCode.UNSUPPORTED_FORMAT, e.message ?: "Media cannot be cast", e)
        }
        try {
            val newSession = Session(session, media, title, playWhenReady)
            logger.info {
                "Casting to ${device.name}: ${media.uri} (relayed=${media.isRelayed}, danmaku=${media.hasDanmaku})"
            }
            rendererLock.withLock {
                loadedOnDevice = true
                newSession.load(startPositionMillis, playWhenReady)
                refreshVolume()
            }
            _isRelaying.value = media.isRelayed
            _hasDanmaku.value = media.hasDanmaku
            this@DlnaMediampPlayer.session = newSession
            newSession.job = scope.launch { newSession.loop() }
            OpenResult(
                sessionResources = newSession,
                initialSnapshot = TransportSnapshot(nativePlayWhenReady = playWhenReady, isStalled = false),
                initialProperties = MediaProperties(title = title, durationMillis = newSession.durationMillis),
            )
        } catch (e: Throwable) {
            media.close()
            throw when (e) {
                is CancellationException, is PlaybackException -> e
                is DlnaActionException -> PlaybackException(
                    PlaybackErrorCode.UNSUPPORTED_FORMAT, "${device.name} rejected the media: ${e.message}", e,
                )

                is IOException -> PlaybackException(
                    PlaybackErrorCode.IO, "${device.name} is unreachable",
                    CastDeviceUnreachableException("${device.name} is unreachable", e),
                )

                else -> PlaybackException(PlaybackErrorCode.INTERNAL, "Failed to cast: ${e.message}", e)
            }
        }
    }

    override fun playImpl() {
        session?.run {
            desiredPlayWhenReady = true
            commands.trySend(Command.Play)
        }
    }

    override fun pauseImpl() {
        session?.run {
            desiredPlayWhenReady = false
            commands.trySend(Command.Pause)
        }
    }

    override fun seekImpl(positionMillis: Long, seekGeneration: Int) {
        session?.commands?.trySend(Command.Seek(positionMillis))
    }

    /** 设备只按原速播放. */
    override fun setRateImpl(rate: Float) {
    }

    override fun stopImpl() {
        session = null
        _isRelaying.value = false
        _hasDanmaku.value = false
        if (!loadedOnDevice) return
        loadedOnDevice = false
        // UNDISPATCHED: 在返回前就排进 rendererLock 的队列, 之后发起的打开一定排在它后面
        stopScope.launch(start = CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull(STOP_TIMEOUT) {
                rendererLock.withLock {
                    try {
                        renderer.stop()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // 设备已经停止或离线
                        logger.info { "Stop on ${device.name} failed: ${e.message}" }
                    }
                }
            }
        }
    }

    override fun closeImpl() {
        scope.cancel()
    }

    override fun setVolume(volume: Int) {
        if (device.renderingControl == null) return
        val target = volume.coerceIn(0, 100)
        _volume.value = target
        scope.launch {
            try {
                rendererLock.withLock { renderer.setVolume(target) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn(e) { "Failed to set volume of ${device.name}" }
            }
        }
    }

    /** 必须持有 [rendererLock]. 失败时保留原值: 音量不是播放所必需的. */
    private suspend fun refreshVolume() {
        try {
            renderer.getVolume()?.let { _volume.value = it }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private sealed interface Command {
        data object Play : Command
        data object Pause : Command
        class Seek(val positionMillis: Long) : Command
    }

    /**
     * 一个已加载到设备上的媒体. 除标明的以外, 可变状态只在 [loop] 的协程里访问 ([load] 在它启动之前执行).
     */
    private inner class Session(
        private val handle: PlaybackSessionHandle,
        private val media: PublishedCastMedia,
        private val title: String,
        /** 最近一次命令要求的播放意图. 设备缓冲时用它作为上报的意图. 由主线程写入. */
        @Volatile var desiredPlayWhenReady: Boolean,
    ) : AutoCloseable {
        val commands = Channel<Command>(Channel.UNLIMITED)
        var job: Job? = null

        var durationMillis: Long? = null
        private var lastPositionMillis = 0L

        /** 起播位置. 设备确实从这里播下去之前保留, 见 [restoreStartPosition]. */
        private var pendingStartPositionMillis: Long? = null
        private var startSeekAttempts = 0

        /** 设备上报过位置. 有的设备不上报 (`NOT_IMPLEMENTED`), 对它们无从判断是否播放过. */
        private var reportsPosition = false

        /** 最近一次跳转之后设备上报的第一个位置, 之后的位置与它比较. */
        private var baselinePositionMillis: Long? = null

        /**
         * 设备确实播放过这个媒体: 它上报的位置自己变化过. 传输状态不能作为依据,
         * 一部分设备在媒体加载完成之前就上报 `PLAYING`.
         */
        private var playbackObserved = false

        /** 设备上报着播放, 位置却还没有动过的查询次数. */
        private var unstartedPolls = 0

        /** 已上报播放失败, 会话结束. */
        private var failed = false

        /**
         * 设备已停止播放这个媒体: 播完了, 或者被设备一侧停止 (用户按了返回, 其他应用占用了设备).
         * 此时再次播放要重新加载, 从 [lastPositionMillis] 继续.
         */
        private var stopped = false
        private var consecutiveFailures = 0
        private var pollCount = 0

        override fun close() {
            job?.cancel()
            media.close()
        }

        /**
         * 让设备加载并开始播放, 直到设备进入播放或暂停状态才返回. 必须持有 [rendererLock].
         *
         * @throws PlaybackException 设备接受了地址但没能播放
         */
        suspend fun load(startPositionMillis: Long, playWhenReady: Boolean) {
            pendingStartPositionMillis = null
            reportsPosition = false
            baselinePositionMillis = null
            playbackObserved = false
            unstartedPolls = 0
            try {
                renderer.stop()
            } catch (_: DlnaActionException) {
                // 已经处于停止状态时一部分设备拒绝 Stop
            }
            try {
                renderer.setUri(media.uri, didlLiteMetadata(title, media.uri, media.mimeType))
            } catch (e: DlnaActionException) {
                // 一部分设备解析不了元数据而拒绝整个调用; 元数据只影响标题显示
                logger.warn { "${device.name} rejected SetAVTransportURI with metadata (${e.message}), retrying without" }
                renderer.setUri(media.uri, "")
            }
            renderer.play()
            awaitStarted()
            val info = runCatchingAction { renderer.getPositionInfo() }
            updateDuration(info)
            info?.positionMillis?.let(::observePosition)
            if (startPositionMillis > 0) {
                // 不支持跳转的媒体从头播放
                runCatchingAction { renderer.seek(startPositionMillis) }
                baselinePositionMillis = null
                lastPositionMillis = startPositionMillis
                pendingStartPositionMillis = startPositionMillis
                startSeekAttempts = 1
            }
            if (!playWhenReady) {
                runCatchingAction { renderer.pause() }
            }
            stopped = false
        }

        private suspend fun awaitStarted() {
            var waited = Duration.ZERO
            var sawTransition = false
            while (true) {
                when (renderer.getTransportState()) {
                    DlnaTransportState.PLAYING, DlnaTransportState.PAUSED -> return
                    DlnaTransportState.TRANSITIONING -> sawTransition = true
                    DlnaTransportState.STOPPED, DlnaTransportState.NO_MEDIA -> {
                        // 刚发出 Play 时设备可能还没离开停止状态; 加载过又回到停止, 或迟迟不离开, 才是播放失败
                        if (sawTransition || waited >= START_STOPPED_GRACE) {
                            throw PlaybackException(PlaybackErrorCode.IO, "${device.name} could not play the media")
                        }
                    }

                    DlnaTransportState.UNKNOWN -> {}
                }
                if (waited >= START_TIMEOUT) {
                    throw PlaybackException(PlaybackErrorCode.IO, "${device.name} did not start playback in time")
                }
                delay(START_POLL_INTERVAL)
                waited += START_POLL_INTERVAL
            }
        }

        /**
         * 会话的主循环: 依次执行命令, 没有命令时每隔 [pollInterval] 查询一次设备状态.
         * 设备持续不可达, 或设备没能播放这个媒体时, 上报错误并结束.
         */
        suspend fun loop() {
            var pending: Command? = null
            while (true) {
                // select 而不是给 receive 套超时: 超时与命令同时到达时, 被取消的 receive 会把已取出的命令丢掉,
                // 而每个跳转命令都必须执行并上报完成
                var command = pending ?: select<Command?> {
                    commands.onReceive { it }
                    onTimeout(pollInterval) { null }
                }
                pending = null
                if (command is Command.Seek) {
                    // 拖动进度条会连续发出多个跳转, 只执行最后一个; 它完成时之前的跳转一并视为完成
                    while (true) {
                        val next = commands.tryReceive().getOrNull() ?: break
                        if (next is Command.Seek) {
                            command = next
                        } else {
                            pending = next
                            break
                        }
                    }
                }
                try {
                    rendererLock.withLock { execute(command) }
                    consecutiveFailures = 0
                    if (failed) return
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    consecutiveFailures++
                    logger.warn { "${device.name} did not respond ($consecutiveFailures): ${e.message}" }
                    if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                        handle.notifyError(
                            PlaybackException(
                                PlaybackErrorCode.IO, "${device.name} is unreachable",
                                CastDeviceUnreachableException("${device.name} is unreachable", e),
                            ),
                        )
                        return
                    }
                } catch (e: Exception) {
                    // 设备拒绝了这次调用; 下一轮查询会把设备的实际状态报给状态机
                    logger.warn(e) { "Cast command $command failed on ${device.name}" }
                }
            }
        }

        private suspend fun execute(command: Command?) {
            when (command) {
                Command.Play -> if (stopped) reload() else renderer.play()
                Command.Pause -> if (!stopped) renderer.pause()
                is Command.Seek -> {
                    seek(command.positionMillis)
                    return // 跳转完成时已上报状态
                }

                null -> {}
            }
            poll()
        }

        /** 设备停止后重新加载, 从 [lastPositionMillis] 继续. */
        private suspend fun reload() {
            load(lastPositionMillis, playWhenReady = true)
        }

        private suspend fun seek(positionMillis: Long) {
            if (stopped) {
                // 没有媒体可跳转: 记下位置, 重新播放时从这里开始.
                // 要求播放时紧接着会有 Play 命令来重新加载, 这里按加载中上报, 状态机就不会把它当作设备拒绝了播放
                lastPositionMillis = positionMillis
                val playing = desiredPlayWhenReady
                handle.notifySeekCompleted(
                    handle.currentSeekGeneration, positionMillis,
                    TransportSnapshot(nativePlayWhenReady = playing, isStalled = playing),
                )
                return
            }
            // 用户自己选了位置, 起播位置不再作数
            pendingStartPositionMillis = null
            var landed = lastPositionMillis
            var state: DlnaTransportState? = null
            try {
                for (attempt in 1..MAX_SEEK_ATTEMPTS) {
                    renderer.seek(positionMillis)
                    baselinePositionMillis = null
                    landed = positionMillis
                    // 设备定位需要时间, 等它上报的位置落到目标附近再算完成, 否则进度条会先跳回旧位置
                    var waited = Duration.ZERO
                    var firstReported: Long? = null
                    var reported: Long? = null
                    while (waited < SEEK_SETTLE_TIMEOUT) {
                        delay(SEEK_POLL_INTERVAL)
                        waited += SEEK_POLL_INTERVAL
                        reported = renderer.getPositionInfo().positionMillis ?: continue
                        if (firstReported == null) firstReported = reported
                        if (abs(reported - positionMillis) <= SEEK_TOLERANCE_MILLIS) break
                    }
                    if (reported == null || firstReported == null) break // 设备不上报位置, 无从核对
                    val distance = abs(reported - positionMillis)
                    if (distance <= SEEK_TOLERANCE_MILLIS) landed = reported
                    // 位置停着不动是设备还在缓冲目标处的数据; 位置在别处继续前进, 才是这次跳转被丢掉了
                    // (媒体还没加载完时收到的跳转会这样), 再跳一次
                    if (distance <= LOST_SEEK_DISTANCE_MILLIS || reported <= firstReported) break
                    logger.info { "${device.name} plays on at ${reported}ms after seeking to ${positionMillis}ms" }
                }
                state = renderer.getTransportState()
            } catch (e: CancellationException) {
                throw e
            } catch (e: DlnaActionException) {
                logger.warn { "${device.name} rejected seek to ${positionMillis}ms: ${e.message}" }
            } finally {
                // 每个跳转都必须有一次完成通知, 失败时在原位置完成
                lastPositionMillis = landed
                handle.notifySeekCompleted(handle.currentSeekGeneration, landed, snapshotOf(state))
            }
        }

        private suspend fun poll() {
            val transport = renderer.getTransportInfo()
            val state = transport.state
            val info = runCatchingAction { renderer.getPositionInfo() }
            updateDuration(info)
            if (++pollCount % VOLUME_REFRESH_POLLS == 0) refreshVolume()

            when (state) {
                DlnaTransportState.PLAYING -> {
                    stopped = false
                    if (!restoreStartPosition(info)) reportPosition(info)
                    if (neverStartedInTime()) {
                        fail("did not start playback in time")
                        return
                    }
                    handle.reportTransport(snapshotOf(state))
                }

                DlnaTransportState.PAUSED -> {
                    if (!restoreStartPosition(info)) reportPosition(info)
                    // 一部分设备播完后停在暂停状态而不是停止
                    if (desiredPlayWhenReady && isNearEnd()) {
                        stopped = true
                        handle.notifyEnded()
                    } else {
                        handle.reportTransport(snapshotOf(state))
                    }
                }

                DlnaTransportState.TRANSITIONING -> handle.reportTransport(snapshotOf(state))

                DlnaTransportState.STOPPED, DlnaTransportState.NO_MEDIA -> {
                    if (!stopped) {
                        stopped = true
                        when {
                            // 要求了播放, 设备却没播过就停了: 它播不了这个媒体. 先于播完的判断,
                            // 因为这时的时长可能还是上一个媒体留下的
                            stoppedBeforePlaying() -> {
                                fail("could not play the media")
                                return
                            }

                            isNearEnd() -> {
                                handle.notifyEnded()
                                return
                            }

                            transport.errorOccurred -> {
                                fail("could not play the media")
                                return
                            }
                        }
                        logger.info { "${device.name} stopped playback at ${lastPositionMillis}ms" }
                    }
                    // 被设备一侧停止: 表现为暂停, 用户可以从停下的位置继续
                    handle.reportTransport(snapshotOf(state))
                }

                DlnaTransportState.UNKNOWN -> {}
            }
        }

        private fun reportPosition(info: DlnaPositionInfo?) {
            val position = info?.positionMillis ?: return
            observePosition(position)
            lastPositionMillis = position
            handle.notifyPosition(position)
        }

        private fun observePosition(positionMillis: Long) {
            reportsPosition = true
            val baseline = baselinePositionMillis
            if (baseline == null) {
                baselinePositionMillis = positionMillis
            } else if (positionMillis != baseline) {
                playbackObserved = true
            }
        }

        /**
         * 设备在媒体加载完成之前收到的跳转可能被它丢掉: 应答成功, 却从头播放.
         * 在设备确实从起播位置播下去之前, 发现它在远早于起播位置的地方播放, 就再跳一次.
         *
         * @return 设备还没有到起播位置, 这一次查询到的位置不上报, 进度条因此停在起播位置而不是跳回开头.
         */
        private suspend fun restoreStartPosition(info: DlnaPositionInfo?): Boolean {
            val target = pendingStartPositionMillis ?: return false
            val position = info?.positionMillis ?: return false
            observePosition(position)
            when {
                // 位置越过了起播位置, 设备是从那里播下来的.
                // 位置恰好等于起播位置时还不能确认: 一部分设备只是把跳转的目标当作位置报了回来
                position > target -> pendingStartPositionMillis = null

                position < target - LOST_SEEK_DISTANCE_MILLIS -> {
                    // 位置动过才说明媒体加载完了; 在那之前再跳也一样会被丢掉
                    if (!playbackObserved) return true
                    if (startSeekAttempts >= MAX_START_SEEK_ATTEMPTS) {
                        // 设备不能跳转这个媒体, 就从它所在的位置播放
                        pendingStartPositionMillis = null
                        return false
                    }
                    startSeekAttempts++
                    logger.info { "${device.name} plays from ${position}ms instead of ${target}ms, seeking again" }
                    runCatchingAction { renderer.seek(target) }
                    baselinePositionMillis = null
                    return true
                }
            }
            return false
        }

        private fun stoppedBeforePlaying(): Boolean = desiredPlayWhenReady && reportsPosition && !playbackObserved

        /**
         * 一部分设备播不了媒体时既不停止也不报错, 一直上报播放而位置不动. 等够 [START_TIMEOUT] 仍然如此就算失败.
         */
        private fun neverStartedInTime(): Boolean {
            if (playbackObserved || !reportsPosition || !desiredPlayWhenReady) return false
            return pollInterval * ++unstartedPolls >= START_TIMEOUT
        }

        private fun fail(reason: String) {
            failed = true
            handle.notifyError(PlaybackException(PlaybackErrorCode.IO, "${device.name} $reason"))
        }

        private fun updateDuration(info: DlnaPositionInfo?) {
            val duration = info?.durationMillis ?: return
            if (duration != durationMillis) {
                durationMillis = duration
                handle.notifyProperties(MediaProperties(title = title, durationMillis = duration))
            }
        }

        private fun isNearEnd(): Boolean {
            val duration = durationMillis ?: return false
            return duration - lastPositionMillis <= END_TOLERANCE_MILLIS
        }

        private fun snapshotOf(state: DlnaTransportState?): TransportSnapshot = when (state) {
            DlnaTransportState.PLAYING -> TransportSnapshot(nativePlayWhenReady = true, isStalled = false)
            DlnaTransportState.PAUSED,
            DlnaTransportState.STOPPED,
            DlnaTransportState.NO_MEDIA -> TransportSnapshot(nativePlayWhenReady = false, isStalled = false)

            DlnaTransportState.TRANSITIONING ->
                TransportSnapshot(nativePlayWhenReady = desiredPlayWhenReady, isStalled = true)

            DlnaTransportState.UNKNOWN, null ->
                TransportSnapshot(nativePlayWhenReady = desiredPlayWhenReady, isStalled = false)
        }

        /**
         * 执行一个非必需的动作: 设备拒绝时返回 `null`, 设备不可达时照常抛出.
         */
        private suspend inline fun <T> runCatchingAction(action: () -> T): T? {
            return try {
                action()
            } catch (e: DlnaActionException) {
                logger.info { "${device.name}: ${e.message}" }
                null
            }
        }
    }

    private companion object {
        private val logger = logger<DlnaMediampPlayer>()

        /** 等设备开始播放的上限. BT 资源要先下载开头的数据, 留得宽一些. */
        val START_TIMEOUT = 45.seconds
        val START_STOPPED_GRACE = 5.seconds
        val START_POLL_INTERVAL = 300.milliseconds

        val SEEK_SETTLE_TIMEOUT = 3.seconds
        val SEEK_POLL_INTERVAL = 300.milliseconds
        const val SEEK_TOLERANCE_MILLIS = 3_000L

        /**
         * 设备的位置离跳转的目标这么远, 才认为这次跳转被丢掉了. 设备跳转后会落在目标之前的关键帧或分片开头,
         * HLS 的分片常见 10 秒.
         */
        const val LOST_SEEK_DISTANCE_MILLIS = 10_000L

        /** 一次跳转最多发给设备这么多次. */
        const val MAX_SEEK_ATTEMPTS = 2

        /** 起播时最多跳转这么多次, 含加载时的那一次. 不支持跳转的媒体不会一直重试. */
        const val MAX_START_SEEK_ATTEMPTS = 3

        val STOP_TIMEOUT = 5.seconds

        /**
         * 设备停止时, 最后查询到的位置距结尾不超过这个值就认为是播完了. 位置最多滞后一个查询间隔,
         * 一部分设备的时长还比实际多出一两秒.
         */
        const val END_TOLERANCE_MILLIS = 5_000L

        /** 连续这么多次调用都没有应答就认为设备已经离线. 每次调用的超时见 [DlnaRendererClient]. */
        const val MAX_CONSECUTIVE_FAILURES = 3

        /** 每查询这么多次状态刷新一次音量: 用户可能用电视遥控器调了音量. */
        const val VOLUME_REFRESH_POLLS = 5
    }
}
