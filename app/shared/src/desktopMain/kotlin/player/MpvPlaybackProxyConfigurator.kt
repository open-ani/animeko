/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.player

import io.ktor.http.URLParserException
import io.ktor.http.Url
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.him188.ani.app.data.models.preference.PlayerKernelConfig
import me.him188.ani.app.data.models.preference.ProxyConfig
import me.him188.ani.app.data.models.preference.parseMpvOptions
import me.him188.ani.app.domain.media.fetch.toClientProxyConfig
import me.him188.ani.app.domain.player.PlaybackProxyConfigurator
import me.him188.ani.app.domain.settings.ProxyProvider
import me.him188.ani.app.domain.settings.ProxyResolution
import me.him188.ani.app.videoplayer.player.MPV_HTTP_PROXY_OPTION
import me.him188.ani.app.videoplayer.player.setMpvHttpProxy
import me.him188.ani.utils.ktor.ClientProxyConfigValidator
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
 * mpv (FFmpeg) 不支持 SOCKS 代理, 使用 SOCKS 代理时经本机的 [SocksHttpProxyRelay] 转发.
 * 用户在自定义 mpv 选项里写了 `http-proxy` 时以它为准.
 */
class MpvPlaybackProxyConfigurator(
    private val proxyProvider: ProxyProvider,
    private val playerKernelConfig: Flow<PlayerKernelConfig>,
) : PlaybackProxyConfigurator {
    private val socksRelayLock = Mutex()

    /** 只在代理地址改变时更换. 不再使用 SOCKS 代理时保留: 已经打开的视频可能还在用它. */
    private var socksRelay: SocksHttpProxyRelay? = null

    override suspend fun configure(player: MediampPlayer, data: UriMediaData) {
        val userOptions = parseMpvOptions(playerKernelConfig.first().mpvOptions)
        if (MPV_HTTP_PROXY_OPTION in userOptions) return

        val config = (proxyProvider.resolution.first() as? ProxyResolution.Ready)?.config
        val proxy = when {
            config == null || !config.appliesTo(data.uri) -> null
            config.isSocks -> getSocksRelayUrl(config)
            else -> config.toMpvHttpProxy()
        }
        if (proxy != null) {
            logger.info { "Playing through proxy ${config?.url}" } // 不打印 proxy, 它含密码
        }
        player.setMpvHttpProxy(proxy)
    }

    private suspend fun getSocksRelayUrl(config: ProxyConfig): String = socksRelayLock.withLock {
        withContext(Dispatchers.IO) {
            val socksProxy = ClientProxyConfigValidator.parseProxy(config.url)
            socksRelay?.takeIf { it.socksProxy == socksProxy }
                ?: SocksHttpProxyRelay(socksProxy).also {
                    socksRelay?.close()
                    socksRelay = it
                }
        }.url
    }

    private companion object {
        private val logger = logger<MpvPlaybackProxyConfigurator>()
    }
}

/**
 * 播放 [uri] 时是否要使用此代理.
 */
internal fun ProxyConfig.appliesTo(uri: String): Boolean {
    if (!uri.startsWith("http://", ignoreCase = true) && !uri.startsWith("https://", ignoreCase = true)) return false
    // 本机地址: HLS 本地代理已经按代理设置访问源站
    return Url(uri).host !in LOOPBACK_HOSTS && !toClientProxyConfig().bypassesProxy(uri)
}

private val ProxyConfig.isSocks: Boolean get() = url.startsWith("socks", ignoreCase = true)

/**
 * 应传给 mpv 的代理地址. 地址无效时为 `null`.
 */
internal fun ProxyConfig.toMpvHttpProxy(): String? {
    val proxy = try {
        Url(url)
    } catch (_: URLParserException) {
        return null
    }
    val userInfo = authorization?.let {
        "${it.username.encodeURLParameter()}:${it.password.encodeURLParameter()}@"
    }.orEmpty()
    return "http://$userInfo${proxy.host}:${proxy.port}"
}

private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "[::1]")
