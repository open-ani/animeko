/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.selector

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import me.him188.ani.app.platform.NetworkEnvironment
import me.him188.ani.datasources.api.Media
import me.him188.ani.datasources.api.WebMediaRoute
import me.him188.ani.datasources.api.source.MediaSourceKind
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * 同一播放页的在线线路运行记录。切集保留，关闭页面释放；不写入手动偏好、数据源开关或订阅配置。
 * 只有带条目与线路身份的在线资源参与跨集记录，单集资源黑名单由错误处理器单独维护。
 */
class PlaybackSourceMemory(private val clock: Clock = Clock.System) {
    data class Route(val sourceId: String, val web: WebMediaRoute)

    enum class FailureReason { RESOLUTION, PLAYBACK }
    data class Failure(val reason: FailureReason, val recordedAt: Instant)

    /** 每次加载持有独立实例，并绑定剧集与资源；旧回调只能更新自己的尝试。 */
    class Attempt internal constructor(
        val episodeId: Int,
        val mediaId: String,
        val route: Route?,
    )

    data class Snapshot(
        val recentSuccess: Route? = null,
        val failures: Map<Route, Failure> = emptyMap(),
        /** true 表示系统已验证联网，false 表示已知断网，null 表示未确定。 */
        val networkAvailable: Boolean? = null,
    ) {
        fun allows(media: Media): Boolean = routeOf(media) !in failures
        fun isRecentSuccess(media: Media): Boolean = routeOf(media)?.let { it == recentSuccess } == true
    }

    private data class State(
        val snapshot: Snapshot = Snapshot(),
        val active: Attempt? = null,
        val pendingEpisodeId: Int? = null,
        val pendingFailures: Map<Route, Failure> = emptyMap(),
    )
    private val state = MutableStateFlow(State())
    val snapshots: Flow<Snapshot> = state.map { it.snapshot }.distinctUntilChanged()
    fun snapshot(): Snapshot = state.value.snapshot

    fun beginAttempt(episodeId: Int, media: Media): Attempt {
        while (true) {
            val before = state.value
            val attempt = Attempt(episodeId, media.mediaId, routeOf(media))
            val resetPending = before.pendingEpisodeId != null && before.pendingEpisodeId != episodeId
            val next = before.copy(
                active = attempt,
                pendingEpisodeId = if (resetPending) null else before.pendingEpisodeId,
                pendingFailures = if (resetPending) emptyMap() else before.pendingFailures,
            )
            if (state.compareAndSet(before, next)) return attempt
        }
    }

    fun finishAttempt(attempt: Attempt) {
        state.update {
            it.copy(active = it.active.takeUnless { active -> active == attempt })
        }
    }

    /**
     * 记录线路失败。已知联网时立即记入跨集失败集合；已知断网时忽略；
     * 网络状态未知时先暂存于本集，待同一集有其他线路真实播放成功后再升级为跨集失败。
     */
    fun recordFailure(attempt: Attempt, reason: FailureReason) {
        val route = attempt.route ?: return
        state.update {
            if (it.active != attempt || it.snapshot.networkAvailable == false) {
                it
            } else {
                val failure = Failure(reason, clock.now())
                val updatedRecent = it.snapshot.recentSuccess.takeUnless { success -> success == route }
                if (it.snapshot.networkAvailable == true) {
                    it.copy(
                        snapshot = it.snapshot.copy(
                            failures = it.snapshot.failures + (route to failure),
                            recentSuccess = updatedRecent,
                        ),
                    )
                } else {
                    val basePending = if (it.pendingEpisodeId == attempt.episodeId) it.pendingFailures else emptyMap()
                    it.copy(
                        snapshot = it.snapshot.copy(recentSuccess = updatedRecent),
                        pendingEpisodeId = attempt.episodeId,
                        pendingFailures = basePending + (route to failure),
                    )
                }
            }
        }
    }

    /** 手动选择可以绕过失败记录，但只有真实播放成功才恢复该线路并确认同集待定失败。 */
    fun recordSuccess(attempt: Attempt) {
        val route = attempt.route ?: return
        state.update {
            if (it.active != attempt) {
                it
            } else {
                val promoted = if (it.pendingEpisodeId == attempt.episodeId) it.pendingFailures - route else emptyMap()
                it.copy(
                    snapshot = it.snapshot.copy(
                        recentSuccess = route,
                        failures = (it.snapshot.failures + promoted) - route,
                    ),
                    pendingEpisodeId = null,
                    pendingFailures = emptyMap(),
                )
            }
        }
    }

    /** 仅更新已知的系统网络连通状态，不中断播放或重建剧集会话。 */
    fun updateEnvironment(environment: NetworkEnvironment?) {
        if (environment == null) return
        state.update {
            it.copy(
                snapshot = it.snapshot.copy(
                    networkAvailable = when {
                        !environment.isConnected -> false
                        environment.isValidated -> true
                        else -> null
                    },
                ),
            )
        }
    }

    fun clear() {
        state.update { State() }
    }

    companion object {
        fun routeOf(media: Media): Route? =
            if (media.kind == MediaSourceKind.WEB) media.properties.webRoute?.let { Route(media.mediaSourceId, it) }
            else null
    }
}
