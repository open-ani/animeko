/*
 * Copyright (C) 2024-2025 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.platform

interface PermissionManager {
    /**
     * 检查应用是否有通知权限
     */
    fun checkNotificationPermission(context: ContextMP): Boolean

    /**
     * 请求应用通知权限
     *
     * @return `true` 成功授权, `false` 拒绝授权或保持现状
     */
    suspend fun requestNotificationPermission(context: ContextMP): Boolean

    /**
     * Android 9 及以下请求写入公共外部存储空间的权限。
     */
    suspend fun requestWriteExternalStoragePermission(context: ContextMP): Boolean

    /**
     * 打开系统设置手动授权通知权限
     */
    fun openSystemNotificationSettings(context: ContextMP)

    /**
     * Android only. 请求一个完全授予可读写权限的外部共享空间路径，返回其 URL string
     */
    suspend fun requestExternalDocumentTree(context: ContextMP): String?

    /**
     * 是否有访问局域网内设备的权限, 搜索投屏设备并与之通信需要它.
     *
     * 只有 Android 17 及以上需要用户授权; 其他系统上不存在这项权限, 返回 `true`.
     */
    fun checkLocalNetworkPermission(context: ContextMP): Boolean = true

    /**
     * 请求 [checkLocalNetworkPermission] 所说的权限.
     *
     * 用户拒绝过两次后系统不再弹出询问而直接返回 `false`, 此时只能由用户到系统设置里授权, 见 [openSystemAppSettings].
     *
     * @return `true` 已有权限或成功授权, `false` 用户拒绝
     */
    suspend fun requestLocalNetworkPermission(context: ContextMP): Boolean = true

    /**
     * 访问局域网的权限是否由系统自行询问, 而应用无从得知用户的选择.
     *
     * iOS 在应用第一次访问局域网时自己弹出询问, 用户拒绝后应用只会发现搜不到设备;
     * [checkLocalNetworkPermission] 与 [requestLocalNetworkPermission] 在那里始终返回 `true`.
     * 界面在搜不到设备时应提示用户到系统设置里检查, 见 [openSystemAppSettings].
     */
    val isLocalNetworkPermissionOpaque: Boolean get() = false

    /**
     * 打开系统设置里本应用的页面, 用户可以在那里手动授予权限. 没有这种页面的系统上什么也不做.
     */
    fun openSystemAppSettings(context: ContextMP) {}
}

object GrantedPermissionManager : PermissionManager {
    override fun checkNotificationPermission(context: ContextMP): Boolean {
        return true
    }
    
    override suspend fun requestNotificationPermission(context: ContextMP): Boolean {
        return true
    }

    override suspend fun requestWriteExternalStoragePermission(context: ContextMP): Boolean {
        return true
    }

    override fun openSystemNotificationSettings(context: ContextMP) {

    }

    override suspend fun requestExternalDocumentTree(context: ContextMP): String? {
        return null
    }
}
