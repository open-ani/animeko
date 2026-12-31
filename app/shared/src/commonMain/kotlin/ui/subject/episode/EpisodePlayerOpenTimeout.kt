/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode

import me.him188.ani.app.domain.episode.EpisodeFetchSelectPlayState
import me.him188.ani.app.domain.episode.PlayerOpenDeadline
import me.him188.ani.app.domain.featureflag.FeatureFlag
import me.him188.ani.app.domain.featureflag.FeatureFlagConfig
import me.him188.ani.app.videoplayer.player.isMpv
import org.openani.mediamp.MediampPlayer
import kotlin.time.Duration

/**
 * 播放页交给 [EpisodeFetchSelectPlayState] 的打开期限 ([PlayerOpenDeadline]): 只有本机播放器 [localPlayer] 是 mpv 时才有,
 * 每次加载资源时从功能开关 [FeatureFlag.PLAYER_OPEN_TIMEOUT] 的当前配置 [config] 读取.
 *
 * mpv 打开网络资源可能永远不结束. 其他后端 (Android 的 ExoPlayer, iOS 的 AVKit) 有自己的连接和读取超时, 不设期限.
 */
internal fun playerOpenTimeoutFor(
    localPlayer: MediampPlayer,
    config: () -> FeatureFlagConfig,
): () -> Duration? = playerOpenTimeoutFor(isMpv = localPlayer.isMpv(), config)

/**
 * @see playerOpenTimeoutFor
 */
internal fun playerOpenTimeoutFor(
    isMpv: Boolean,
    config: () -> FeatureFlagConfig,
): () -> Duration? = if (isMpv) {
    { PlayerOpenDeadline.timeoutFrom(config()) }
} else {
    { null }
}
