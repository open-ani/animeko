/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.episode

import me.him188.ani.app.domain.featureflag.FeatureFlag
import me.him188.ani.app.domain.featureflag.FeatureFlagConfig
import me.him188.ani.app.domain.player.VideoLoadingState
import org.openani.mediamp.source.MediaData
import org.openani.mediamp.source.UriMediaData
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * 播放器打开一个网络资源的期限, 由 [PlayerSession.loadMedia] 在交给播放器打开 ([MediaLoadPhase.SET_MEDIA_DATA]) 时使用.
 *
 * mpv 打开网络资源没有总的期限: 一次读取卡住要 60 秒才失败, 而服务器涓流发送, 或者 moov 在文件尾而尾部的 Range 请求卡住时,
 * 打开永远不会结束, 界面一直停在 "正在准备视频". 期限从交给播放器时算起, 不含解析阶段 (解析有自己的期限).
 *
 * 只用于网络资源 ([isNetworkMediaData]); BT、云盘和本地文件的打开由各自的引擎负责.
 *
 * @property timeout 从交给播放器时算起的期限.
 * @property failOnTimeout 到期时是否放弃这次打开. 为 `true` 时加载以 [VideoLoadingState.OpenTimedOut] 失败,
 * 由自动换源换到下一个资源; 为 `false` 时继续等待, 只把 [VideoLoadingState.DecodingData.slowOpen] 置为 `true` 提示连接较慢.
 */
data class PlayerOpenDeadline(
    val timeout: Duration,
    val failOnTimeout: Boolean,
) {
    companion object {
        /**
         * 功能开关 [FeatureFlag.PLAYER_OPEN_TIMEOUT] 没有配置时的期限.
         *
         * mpv 打开 MP4 要先读完 moov, 一集 24 分钟的视频的 moov 约 1 到 3 MB. 在 100 KB/s 的连接上, moov 为 0.9 MB 和 2.1 MB 的文件
         * 分别要 9 秒和 21 秒才打开, 10 秒一段的 HLS 要 11 秒; 3 MB 的 moov 约 30 秒. 期限留出余量, 不把这些能播放的资源判为失败.
         */
        val DefaultTimeout: Duration = 45.seconds

        /**
         * 功能开关 [FeatureFlag.PLAYER_OPEN_TIMEOUT] 配置的期限. `seconds` 不是正数时返回 `null`, 即不设期限.
         */
        fun timeoutFrom(config: FeatureFlagConfig): Duration? {
            val seconds = config.long("seconds", DefaultTimeout.inWholeSeconds)
            return if (seconds > 0) seconds.seconds else null
        }

        /**
         * [data] 是否是播放器要经过网络打开的资源: `http` 或 `https` 地址, 包括本机的 HLS 代理.
         */
        fun isNetworkMediaData(data: MediaData): Boolean {
            if (data !is UriMediaData) return false
            val scheme = data.uri.substringBefore(':', missingDelimiterValue = "")
            return scheme.equals("http", ignoreCase = true) || scheme.equals("https", ignoreCase = true)
        }
    }
}
