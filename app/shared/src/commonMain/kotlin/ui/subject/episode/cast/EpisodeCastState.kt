/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode.cast

import androidx.compose.runtime.Stable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import me.him188.ani.app.domain.cast.CastDevice
import me.him188.ani.app.domain.cast.CastMediampPlayer
import me.him188.ani.app.platform.ContextMP
import me.him188.ani.app.platform.PermissionManager

/**
 * 播放页的投屏状态与操作.
 *
 * @param device 正在投屏到的设备, 在本机播放时为 `null`. 选择设备后立即更新, 设备是否已经开始播放看播放器状态.
 * @param discoveredDevices 局域网内找到的设备. 只在被收集期间搜索, 所以只在选择设备的界面里收集.
 * @param castPlayer 正在投屏的播放器, 用来读取与调节设备音量, 以及得知媒体是否由本机转发.
 * 选择设备后要等资源开始加载才有值.
 * @param alwaysRelay 设置项 "一律由本机转发".
 * @param danmaku 设置项 "把弹幕画进画面".
 * @param danmakuSupported 本机能否把弹幕画进画面, 不能时不显示这个设置项. 第一次收集时要试一次转码, 所以只在选择设备的界面里收集.
 */
@Stable
class EpisodeCastState(
    val device: StateFlow<CastDevice?>,
    val discoveredDevices: Flow<List<CastDevice>>,
    val castPlayer: StateFlow<CastMediampPlayer?>,
    val alwaysRelay: Flow<Boolean>,
    val danmaku: Flow<Boolean>,
    val danmakuSupported: Flow<Boolean>,
    private val onCast: (CastDevice?) -> Unit,
    private val onSetAlwaysRelay: (Boolean) -> Unit,
    private val onSetDanmaku: (Boolean) -> Unit,
    private val permissionManager: PermissionManager,
) {
    /**
     * 正在投屏的视频是否由本机转发给设备. 转发期间本应用必须保持运行, 设备才能继续取到视频.
     */
    val isRelaying: Flow<Boolean> = castPlayer.flatMapLatest { it?.isRelaying ?: flowOf(false) }

    /**
     * 正在投屏的视频里是否画进了弹幕. 此时视频由本机转码, [isRelaying] 也为 `true`.
     */
    val hasDanmaku: Flow<Boolean> = castPlayer.flatMapLatest { it?.hasDanmaku ?: flowOf(false) }

    /**
     * 投屏到 [device]. 对正在投屏的设备调用会重新连接它.
     */
    fun cast(device: CastDevice) = onCast(device)

    /**
     * 回到本机播放, 从电视上的进度继续.
     */
    fun stopCasting() = onCast(null)

    fun setAlwaysRelay(value: Boolean) = onSetAlwaysRelay(value)

    /**
     * 正在投屏时改变它会让设备重新加载视频, 从原位置继续.
     */
    fun setDanmaku(value: Boolean) = onSetDanmaku(value)

    /**
     * 请求访问局域网的权限, 搜索设备之前调用. 不需要授权的系统上直接返回 `true`.
     */
    suspend fun requestLocalNetworkPermission(context: ContextMP): Boolean =
        permissionManager.requestLocalNetworkPermission(context)

    fun hasLocalNetworkPermission(context: ContextMP): Boolean =
        permissionManager.checkLocalNetworkPermission(context)

    /**
     * 用户可能已经拒绝了访问局域网, 而 [hasLocalNetworkPermission] 反映不出来. 此时搜不到设备要提示用户去系统设置里检查.
     */
    val mayLackLocalNetworkPermission: Boolean get() = permissionManager.isLocalNetworkPermissionOpaque

    /**
     * 打开系统设置让用户手动授权. 用户拒绝过之后系统不一定再弹出询问, 这是始终可用的途径.
     */
    fun openPermissionSettings(context: ContextMP) = permissionManager.openSystemAppSettings(context)
}
