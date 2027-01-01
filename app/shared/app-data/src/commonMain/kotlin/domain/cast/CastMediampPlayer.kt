/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast

import kotlinx.coroutines.flow.StateFlow
import org.openani.mediamp.InternalForInheritanceMediampApi
import org.openani.mediamp.MediampPlayer
import org.openani.mediamp.PlaybackException
import kotlin.coroutines.CoroutineContext

/**
 * 在一台投屏设备上播放的 [MediampPlayer]: [setMediaData] 让设备加载并播放媒体, 状态与进度来自设备.
 *
 * 一个实例对应一次投屏, [close] 后不能再用.
 */
@OptIn(InternalForInheritanceMediampApi::class)
interface CastMediampPlayer : MediampPlayer {
    val device: CastDevice

    /**
     * 下一次 [setMediaData] 使用的参数. 在调用 [setMediaData] 之前设置.
     */
    var mediaOptions: CastMediaOptions

    /**
     * 当前媒体是否由本机转发给设备 (见 [CastMediaPublisher]). 转发期间本应用必须保持运行.
     */
    val isRelaying: StateFlow<Boolean>

    /**
     * 当前媒体的画面里是否画进了弹幕 ([CastMediaOptions.danmaku]). 此时媒体由本机转码, [isRelaying] 也为 `true`.
     */
    val hasDanmaku: StateFlow<Boolean>

    /**
     * 设备的音量, 范围 `0..100`. 设备不支持调节音量或尚未取得时为 `null`.
     */
    val volume: StateFlow<Int?>

    /**
     * 设置设备的音量, 超出 `0..100` 的值会被限制到范围内. 设备不支持时什么也不做.
     */
    fun setVolume(volume: Int)
}

/**
 * 本机能否在投屏时把弹幕画进画面.
 */
fun interface CastDanmakuSupport {
    /**
     * 第一次调用时要实际试一次转码, 可能需要一两秒.
     */
    suspend fun isSupported(): Boolean
}

fun interface CastPlayerFactory {
    /**
     * @param parentCoroutineContext 播放器的生命周期随其中的 Job 结束.
     */
    fun create(device: CastDevice, parentCoroutineContext: CoroutineContext): CastMediampPlayer
}

/**
 * 投屏设备没有应答: 设备已关机, 离开了网络, 或系统不允许本应用访问局域网.
 *
 * 作为 [PlaybackException.cause] 出现. 与设备拒绝播放某个媒体不同, 这时换一个资源也同样会失败.
 */
class CastDeviceUnreachableException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * 这次播放失败是否因为投屏设备不可达, 见 [CastDeviceUnreachableException].
 */
val PlaybackException.isCastDeviceUnreachable: Boolean get() = cause is CastDeviceUnreachableException
