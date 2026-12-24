/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import org.openani.mediamp.InternalForInheritanceMediampApi
import org.openani.mediamp.MediampPlayer
import org.openani.mediamp.PlaybackEvent
import org.openani.mediamp.PlaybackState
import org.openani.mediamp.PlayerState
import org.openani.mediamp.features.PlayerFeatures
import org.openani.mediamp.metadata.MediaProperties
import org.openani.mediamp.source.MediaData

/**
 * 把播放路由到本机播放器或一个远端播放器 (投屏) 的 [MediampPlayer].
 *
 * 播放页的控制栏、进度记忆、自动连播等都只面对一个 [MediampPlayer]. 投屏时把这个对象路由到远端播放器,
 * 它们读到的状态与发出的命令就都落在电视上, 不需要各自区分本机与投屏.
 *
 * - 状态 ([state], [currentPositionMillis], [mediaProperties], [mediaData], [events]) 与播放命令跟随当前路由.
 * - [impl], [features] 与 [mainDispatcher] 始终来自 [local]: 它们描述的是本机的渲染与解码能力.
 *   需要具体后端类型的代码 (视频画面, 截图, 画中画) 用 [localBackend] 取得本机播放器.
 *
 * 切换路由不迁移媒体: [routeTo] 停止原路由上的播放, 调用方随后对本对象重新 [setMediaData].
 *
 * @param local 本机播放器. 随本对象一起关闭.
 */
@OptIn(InternalForInheritanceMediampApi::class)
class RoutedMediampPlayer(
    val local: MediampPlayer,
) : MediampPlayer {
    private val active = MutableStateFlow(local)

    private val _remote = MutableStateFlow<MediampPlayer?>(null)

    /**
     * 当前承载播放的远端播放器. 在本机播放时为 `null`.
     */
    val remote: StateFlow<MediampPlayer?> = _remote.asStateFlow()

    /**
     * 把播放路由到 [remote], 传 `null` 回到本机. 目标与当前路由相同时什么也不做.
     *
     * 原路由上的播放被停止 (媒体被卸载, 进行中的 [setMediaData] 以取消结束); 原路由是远端播放器时它还会被关闭,
     * 所以每次投屏要传入新的实例. 必须在 [mainDispatcher] 的线程上调用.
     */
    fun routeTo(remote: MediampPlayer?) {
        val target = remote ?: local
        val previous = active.value
        if (previous === target) return
        previous.stopPlayback()
        active.value = target
        _remote.value = remote
        if (previous !== local) previous.close()
    }

    override val impl: Any get() = local.impl
    override val features: PlayerFeatures get() = local.features
    override val mainDispatcher: CoroutineDispatcher get() = local.mainDispatcher

    override val state: StateFlow<PlayerState> = RoutedStateFlow { it.state }
    override val mediaData: StateFlow<MediaData?> = RoutedStateFlow { it.mediaData }
    override val mediaProperties: StateFlow<MediaProperties?> = RoutedStateFlow { it.mediaProperties }
    override val currentPositionMillis: StateFlow<Long> = RoutedStateFlow { it.currentPositionMillis }

    override val playbackProgress: Flow<Float> = flow {
        collectRouted({ it.playbackProgress }) { emit(it) }
    }

    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    override val events: SharedFlow<PlaybackEvent> = object : SharedFlow<PlaybackEvent> {
        override val replayCache: List<PlaybackEvent> get() = emptyList()
        override suspend fun collect(collector: FlowCollector<PlaybackEvent>): Nothing =
            collectRouted({ it.events }) { collector.emit(it) }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override val playbackState: StateFlow<PlaybackState> = RoutedStateFlow { it.playbackState }

    override suspend fun setMediaData(data: MediaData, playWhenReady: Boolean, startPositionMillis: Long) {
        active.value.setMediaData(data, playWhenReady, startPositionMillis)
    }

    override fun play() = active.value.play()
    override fun pause() = active.value.pause()
    override fun stopPlayback() = active.value.stopPlayback()
    override fun seekTo(positionMillis: Long) = active.value.seekTo(positionMillis)
    override fun skip(deltaMillis: Long) = active.value.skip(deltaMillis)

    override fun close() {
        val current = active.value
        if (current !== local) current.close()
        local.close()
    }

    /**
     * 收集当前路由的播放器的流, 路由切换后改为收集新路由的.
     *
     * 值在调用方的协程里直接交给 [emit], 不经过中间缓冲: 与直接收集播放器的流相比, 送达时机和顺序没有变化.
     */
    private suspend fun <T> collectRouted(select: (MediampPlayer) -> Flow<T>, emit: suspend (T) -> Unit): Nothing {
        while (true) {
            val player = active.value
            try {
                coroutineScope {
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        active.first { it !== player }
                        this@coroutineScope.cancel(RouteChangedException())
                    }
                    select(player).collect { emit(it) }
                    // 播放器的流都是热流, 正常不会结束; 结束了就等路由切换
                    awaitCancellation()
                }
            } catch (_: RouteChangedException) {
                // 与调用方自身的取消同时发生时, 以调用方的取消为准
                currentCoroutineContext().ensureActive()
            }
        }
    }

    private class RouteChangedException : CancellationException("Playback route changed")

    /**
     * 跟随当前路由的 [StateFlow]: [value] 同步读自当前路由的播放器, 所以发出命令后立即读到新状态
     * (例如 [pause] 后的 [PlayerState.playWhenReady]).
     */
    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    private inner class RoutedStateFlow<T>(
        private val select: (MediampPlayer) -> StateFlow<T>,
    ) : StateFlow<T> {
        override val value: T get() = select(active.value).value
        override val replayCache: List<T> get() = listOf(value)
        override suspend fun collect(collector: FlowCollector<T>): Nothing {
            var hasLast = false
            var last: T? = null
            collectRouted(select) { value ->
                // 切换路由后新播放器的当前值可能与刚发出的相同
                if (!hasLast || last != value) {
                    hasLast = true
                    last = value
                    collector.emit(value)
                }
            }
        }
    }
}

/**
 * 本机播放器: 对 [RoutedMediampPlayer] 是它的 [RoutedMediampPlayer.local], 否则是 [this].
 *
 * 渲染视频画面、截图、画中画等需要具体后端类型的代码用它取得后端.
 */
fun MediampPlayer.localBackend(): MediampPlayer = (this as? RoutedMediampPlayer)?.local ?: this
