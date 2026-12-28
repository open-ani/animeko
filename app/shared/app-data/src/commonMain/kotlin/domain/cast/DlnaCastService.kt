/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast

import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import me.him188.ani.app.domain.cast.dlna.DlnaMediampPlayer
import me.him188.ani.app.domain.cast.dlna.DlnaRendererClient
import me.him188.ani.app.domain.cast.transcode.CastTranscoder
import me.him188.ani.app.domain.cast.transcode.FFmpegKitCastFFmpeg
import me.him188.ani.app.domain.foundation.HttpClientProvider
import me.him188.ani.app.domain.media.hls.HlsPlaybackPreparer
import me.him188.ani.utils.coroutines.IO_
import me.him188.ani.utils.ktor.createDefaultHttpClient
import me.him188.ani.utils.ktor.engineDirectConnection

// Dispatchers.IO 的视图和默认 IO 共享线程, 各自计算并发额度. 即使后台网络读取占满默认 IO,
// 局域网控制请求和本机媒体读取也能继续. 所有投屏会话和转发连接共用这一份额度.
internal val castIoDispatcher = Dispatchers.IO_.limitedParallelism(16)

/**
 * DLNA 投屏的装配: 提供设备搜索 [discovery], 投屏播放器 [playerFactory], 以及本机能否把弹幕画进画面 [danmakuSupport].
 *
 * @param httpClientProvider 用于访问源站 (转发媒体, 探测能否直连), 遵循用户的代理设置.
 * 访问投屏设备本身用内部的直连 client, 不经过代理.
 * @param scope 应用级作用域, 设备搜索在其中进行.
 * @param createTranscoder 本机的转码能力, 第一次需要时创建. 没有时为 `null`.
 */
class DlnaCastService internal constructor(
    httpClientProvider: HttpClientProvider,
    hlsPlaybackPreparer: HlsPlaybackPreparer,
    scope: CoroutineScope,
    createTranscoder: () -> CastTranscoder?,
) {
    constructor(
        httpClientProvider: HttpClientProvider,
        hlsPlaybackPreparer: HlsPlaybackPreparer,
        scope: CoroutineScope,
    ) : this(httpClientProvider, hlsPlaybackPreparer, scope, ::createCastTranscoder)

    /**
     * 与局域网设备通信的 client: 直连, 并把设备返回的错误状态交给调用方解析 (SOAP fault 以 HTTP 500 返回).
     * 第一次投屏时才创建, 之后在应用生命周期内复用.
     */
    private val lanClient: HttpClient by lazy {
        createDefaultHttpClient(bare = true) {
            engineDirectConnection()
            engine { dispatcher = castIoDispatcher }
            expectSuccess = false
        }
    }

    private val transcoder: CastTranscoder? by lazy(createTranscoder)

    private val publisher by lazy { CastMediaPublisher(httpClientProvider, hlsPlaybackPreparer, transcoder) }

    /**
     * 本机能否在投屏时把弹幕画进画面.
     */
    val danmakuSupport: CastDanmakuSupport = CastDanmakuSupport { transcoder?.support() != null }

    val discovery: CastDeviceDiscovery = DlnaCastDeviceDiscovery({ lanClient }, scope)

    val playerFactory: CastPlayerFactory = CastPlayerFactory { device, parentCoroutineContext ->
        DlnaMediampPlayer(
            DlnaRendererClient(lanClient, device),
            publisher,
            parentCoroutineContext,
            ioDispatcher = castIoDispatcher,
        )
    }
}

/**
 * 应用内置的 FFmpeg 提供的转码能力.
 */
private fun createCastTranscoder(): CastTranscoder =
    CastTranscoder(FFmpegKitCastFFmpeg(), ioDispatcher = castIoDispatcher)
