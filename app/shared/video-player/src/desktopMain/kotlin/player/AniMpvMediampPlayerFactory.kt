/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.player

import org.openani.mediamp.MediampPlayerFactory
import org.openani.mediamp.mpv.MpvMediampPlayer
import org.openani.mediamp.mpv.MpvMediampPlayerFactory
import kotlin.coroutines.CoroutineContext
import kotlin.reflect.KClass

/**
 * 在 mediamp 默认选项之上应用 [PlayerBufferPolicy] 的 mpv 播放器工厂.
 *
 * 选项在 mpv 初始化前设置, 用户在设置中填写的自定义 mpv 选项 ([applyMpvOptions]) 在之后应用, 仍可覆盖这里的值.
 */
class AniMpvMediampPlayerFactory(
    private val delegate: MpvMediampPlayerFactory = MpvMediampPlayerFactory(),
) : MediampPlayerFactory<MpvMediampPlayer> {
    override val forClass: KClass<MpvMediampPlayer> get() = MpvMediampPlayer::class

    override fun create(context: Any, parentCoroutineContext: CoroutineContext): MpvMediampPlayer {
        return delegate.create(
            context, parentCoroutineContext,
            configureOptions = { handle ->
                for ((key, value) in mpvBufferOptions()) {
                    handle.option(key, value)
                }
            },
            configurePreviewOptions = { preview, player ->
                for (key in MPV_PREVIEW_INHERITED_OPTIONS) {
                    player.getPropertyString("options/$key")?.let { preview.option(key, it) }
                }
            },
        )
    }
}

/**
 * 进度条预览由另一个 mpv 实例解码, 这些选项沿用播放器当前的值: 代理 ([setMpvHttpProxy]) 和用户的自定义选项 ([applyMpvOptions])
 * 决定了资源能否连上、能否解码, 预览要与播放一致. 其他选项 (例如缓冲) 只对播放有意义, 预览有自己的默认值.
 */
private val MPV_PREVIEW_INHERITED_OPTIONS = listOf(
    "http-proxy", "network-timeout", "stream-lavf-o", "tls-verify", "tls-ca-file",
    "hwdec", "hwdec-codecs", "vd",
)

/**
 * 把 [PlayerBufferPolicy] 翻译成 mpv 选项.
 *
 * - `cache-secs`: 缓存启用时 (网络流) 往前预读的秒数.
 * - `demuxer-max-bytes` / `demuxer-max-back-bytes`: 往前 / 往后的字节上限. mpv 的往后缓存只有字节维度,
 *   所以往后的时长由 [PlayerBufferPolicy.MPV_MAX_BYTES_PER_DIRECTION] 近似.
 * - `cache-pause-wait`: 缓存耗尽进入缓冲后, 攒够多少秒才恢复播放, 见 [MPV_CACHE_PAUSE_WAIT_SECONDS].
 *
 * 注意 mpv 只在 `cache` 启用时才保留往后的数据 (默认 `auto`, 对网络流启用). BT 源的数据本身在磁盘上, 往后退直接读文件, 不依赖这里.
 */
internal fun mpvBufferOptions(policy: PlayerBufferPolicy = PlayerBufferPolicy): Map<String, String> = linkedMapOf(
    "cache-secs" to policy.forward.inWholeSeconds.toString(),
    "demuxer-max-bytes" to PlayerBufferPolicy.MPV_MAX_BYTES_PER_DIRECTION.toString(),
    "demuxer-max-back-bytes" to PlayerBufferPolicy.MPV_MAX_BYTES_PER_DIRECTION.toString(),
    "cache-pause-wait" to MPV_CACHE_PAUSE_WAIT_SECONDS.toString(),
)

/**
 * mpv 进入缓冲后, 缓存攒够多少秒才恢复播放 (`cache-pause-wait`, mpv 默认 1 秒).
 *
 * 带宽略低于码率时, 只攒 1 秒就恢复播放, 缓存很快再次耗尽, 画面"放一下卡一下". 攒 3 秒时缓冲次数约为原来的三分之一,
 * 总的等待时间和观看进度基本不变, 只是每次等得久一些. 这样的慢源在起播和跳转后通常也要先缓冲, 会多等约 2 秒.
 * 带宽高于码率时不会进入缓冲, 起播和跳转都不受影响.
 *
 * 只对启用了缓存的网络流生效. BT 和本地文件走 stream_cb, 没有缓存, demuxer 只往前读 `demuxer-readahead-secs` (1 秒),
 * 所以它们仍在攒够约 1 秒后恢复播放, 不受这个值影响.
 */
internal const val MPV_CACHE_PAUSE_WAIT_SECONDS: Int = 3
