/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.player

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.StateFlow
import me.him188.ani.app.domain.episode.PlayerOpenDeadline
import me.him188.ani.app.domain.media.cache.engine.MediaCacheEngineKey
import me.him188.ani.app.domain.media.resolver.MediaResolver
import me.him188.ani.app.domain.media.selector.MediaSelector
import me.him188.ani.datasources.api.Media

@Immutable
sealed interface VideoLoadingState {
    sealed interface Progressing : VideoLoadingState

    /**
     * 等待选择 [Media] ([MediaSelector])
     */
    data object Initial : VideoLoadingState

    /**
     * 在解析磁力链/寻找文件
     */
    data object ResolvingSource : VideoLoadingState, Progressing

    /**
     * WEB: 已经成功解析到 m3u8 链接
     * BT: 要解析磁力链, 查询元数据
     * 云盘: 要查询文件并等待取流就绪
     *
     * [engineKey] 为 `null` 表示不经过种子引擎.
     *
     * [slowOpen] 表示播放器过了打开期限仍未打开网络资源, 但这次加载不放弃, 继续等待 (见 [PlayerOpenDeadline]).
     */
    data class DecodingData(
        val engineKey: MediaCacheEngineKey?,
        val slowOpen: Boolean = false,
    ) : VideoLoadingState, Progressing

    /**
     * 文件成功找到
     *
     * [engineKey] 是实际承载播放的引擎, 为 `null` 表示不经过种子引擎. 打开阶段可能从云盘回退到本地
     * BT, 因此它未必等于 [DecodingData.engineKey].
     */
    data class Succeed(
        val engineKey: MediaCacheEngineKey?,
    ) : VideoLoadingState, Progressing

    sealed class Failed : VideoLoadingState
    data object ResolutionTimedOut : Failed()
    data object NetworkError : Failed()
    data object Cancelled : Failed()

    /**
     * 播放器在期限内没有打开网络资源, 这次打开已被放弃 (见 [PlayerOpenDeadline]). 换一个资源可能就能播放, 自动换源对它有效.
     *
     * 每次超时都是新的实例, 两次超时互不相等, [StateFlow] 不会把它们当作同一个值合并掉. 自动换源并不依赖这一点:
     * 两次超时之间, 加载状态会先回到 [Initial] 等状态.
     */
    class OpenTimedOut : Failed() {
        override fun toString(): String = "OpenTimedOut"
    }

    /**
     * 不支持的媒体, 或者说是未启用支持该媒体的 [MediaResolver]
     */
    data object UnsupportedMedia : Failed()
    data object NoMatchingFile : Failed()

    /**
     * 负责加载网页的引擎未初始化或已不可用, 所有网页资源都无法解析.
     * 自动换源对此无效, 见 [me.him188.ani.app.domain.player.extension.PlayerLoadErrorHandler].
     */
    data object WebEngineUnavailable : Failed()

    /**
     * 投屏设备没有应答 (已关机, 离开了网络, 或系统不允许本应用访问局域网). 换任何资源都会同样失败,
     * 自动换源对此无效, 见 [me.him188.ani.app.domain.player.extension.PlayerLoadErrorHandler].
     */
    data object CastDeviceUnreachable : Failed()
    data class UnknownError(
        val cause: Throwable,
    ) : Failed()
}
