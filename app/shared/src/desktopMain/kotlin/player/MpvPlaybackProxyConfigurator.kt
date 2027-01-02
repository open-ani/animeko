/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.player

import io.ktor.http.Url
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import me.him188.ani.app.data.models.preference.PlayerKernelConfig
import me.him188.ani.app.data.models.preference.ProxyConfig
import me.him188.ani.app.data.models.preference.parseMpvOptions
import me.him188.ani.app.domain.media.fetch.toClientProxyConfig
import me.him188.ani.app.domain.player.PlaybackProxyConfigurator
import me.him188.ani.app.domain.settings.ProxyProvider
import me.him188.ani.app.domain.settings.ProxyResolution
import me.him188.ani.app.videoplayer.player.MPV_HTTP_PROXY_OPTION
import me.him188.ani.app.videoplayer.player.setMpvHttpProxy
import me.him188.ani.utils.ktor.bypassesProxy
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger
import org.openani.mediamp.MediampPlayer
import org.openani.mediamp.source.UriMediaData

/**
 * 通过 mpv 的 `http-proxy` 选项让播放走应用的代理.
 *
 * 该选项对 http 和 https 资源都有效, HLS 的子播放列表和分片沿用打开时的值. 因此每次打开资源前设置,
 * 播放途中更改代理设置从下一次打开起生效, 绕过规则也只按打开的地址判断一次.
 *
 * mpv (FFmpeg) 不支持 SOCKS 代理, 使用 SOCKS 代理时播放仍然直连. 用户在自定义 mpv 选项里写了 `http-proxy` 时以它为准.
 */
class MpvPlaybackProxyConfigurator(
    private val proxyProvider: ProxyProvider,
    private val playerKernelConfig: Flow<PlayerKernelConfig>,
) : PlaybackProxyConfigurator {
    override suspend fun configure(player: MediampPlayer, data: UriMediaData) {
        val userOptions = parseMpvOptions(playerKernelConfig.first().mpvOptions)
        if (MPV_HTTP_PROXY_OPTION in userOptions) return

        val config = (proxyProvider.resolution.first() as? ProxyResolution.Ready)?.config
        val proxy = config?.toMpvHttpProxy(data.uri)
        if (proxy != null) {
            logger.info { "Playing through proxy ${config.url}" } // 不打印 proxy, 它含密码
        }
        player.setMpvHttpProxy(proxy)
    }

    private companion object {
        private val logger = logger<MpvPlaybackProxyConfigurator>()
    }
}

/**
 * 访问 [uri] 时应传给 mpv 的代理地址, `null` 表示直连.
 */
internal fun ProxyConfig.toMpvHttpProxy(uri: String): String? {
    if (!uri.startsWith("http://", ignoreCase = true) && !uri.startsWith("https://", ignoreCase = true)) return null
    if (url.startsWith("socks", ignoreCase = true)) return null
    return try {
        // 本机地址: HLS 本地代理已经按代理设置访问源站
        if (Url(uri).host in LOOPBACK_HOSTS || toClientProxyConfig().bypassesProxy(uri)) return null
        val proxy = Url(url)
        val userInfo = authorization?.let {
            "${it.username.encodeURLParameter()}:${it.password.encodeURLParameter()}@"
        }.orEmpty()
        "http://$userInfo${proxy.host}:${proxy.port}"
    } catch (_: Exception) { // 地址无效
        null
    }
}

private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "[::1]")
