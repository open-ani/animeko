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
 * 期限按总的打开时间算, 不看打开期间有没有收到数据: mpv 在打开完成 (`FILE_LOADED`) 之前不报告下载速度
 * (`cache-speed`、`demuxer-cache-state` 都不可用, mediamp 的 `NetworkStats` 一直是未知), 分不出 "慢但在下载" 和 "卡住了".
 *
 * 只用于网络资源 ([isNetworkMediaData]); BT、云盘和本地文件的打开由各自的引擎负责.
 *
 * @property timeout 从交给播放器时算起的期限.
 * @property giveUpOnTimeout 到期仍未打开时调用一次, 决定是否放弃这次打开. 返回 `true` 时加载以 [VideoLoadingState.OpenTimedOut] 失败,
 * 由自动换源换到下一个资源; 返回 `false` 时继续等待. 无论哪种, 到期时都会把 [VideoLoadingState.DecodingData.slowOpen] 置为 `true`.
 * 在到期时而不是开始加载时判断, 是因为能不能换源要看那时的候选. 判断期间播放器打开了, 就照常播放.
 */
class PlayerOpenDeadline(
    val timeout: Duration,
    val giveUpOnTimeout: suspend () -> Boolean,
) {
    override fun toString(): String = "PlayerOpenDeadline(timeout=$timeout)"

    companion object {
        /**
         * 功能开关 [FeatureFlag.PLAYER_OPEN_TIMEOUT] 没有配置时的期限.
         *
         * mpv 打开 MP4 要先读完 moov, 一集 24 分钟的视频的 moov 约 1 到 3 MB. 在沙箱里用 Ani 的 libmpv 和限速服务器实测,
         * 100 KB/s 下:
         * - moov 在文件尾, 0.9 MB: 9.0 秒; 2.1 MB: 20.7 秒. 10 秒一段的 HLS: 11.0 秒.
         * - 打开前 mpv 要发两个请求 (文件头, 再到文件尾读 moov), 所以服务器每个请求的首字节延迟算两次:
         *   每秒延迟让打开多约 2 秒. 0.9 MB 的 moov 在 5 秒和 10 秒延迟下是 19.0 和 29.0 秒, 2.1 MB 是 30.7 和 40.7 秒.
         *
         * 按此推算, 60 秒能等到首字节延迟约 25 秒的 0.9 MB moov、约 19.5 秒的 2.1 MB moov、约 15 秒的 3 MB moov
         * (#3692 的日志里, 同一网络下很多请求要 11 到 25 秒). 45 秒在 2.1 MB moov 上只能等到约 12 秒的延迟.
         * 一个卡死的资源要等满期限才换源; 60 秒与 mpv 自己的读取超时 (`network-timeout`, 连上后服务器不回应时约 60 秒失败) 一样长.
         * 误判的代价有上限: 没有可换的资源, 或本集上一个资源也是打开超时时, 到期只提示, 不放弃 (见 [EpisodeFetchSelectPlayState]).
         */
        val DefaultTimeout: Duration = 60.seconds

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
