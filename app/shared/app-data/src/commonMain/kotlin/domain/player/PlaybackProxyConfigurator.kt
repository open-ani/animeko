/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.player

import org.openani.mediamp.MediampPlayer
import org.openani.mediamp.source.UriMediaData

/**
 * 在播放器打开在线资源之前, 让它按应用的代理设置访问网络.
 *
 * 只有桌面端需要: mpv 自己发起请求, 不读取系统代理. Android 和 iOS 的播放器由系统处理代理, 不提供实现.
 */
fun interface PlaybackProxyConfigurator {
    /**
     * @param player 本机播放器.
     * @param data 即将打开的资源. 启用了 HLS 本地代理时是本地代理的地址.
     */
    suspend fun configure(player: MediampPlayer, data: UriMediaData)
}
