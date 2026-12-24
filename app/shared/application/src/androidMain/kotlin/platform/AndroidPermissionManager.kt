/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.platform

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger

class AndroidPermissionManager : PermissionManager {
    private val logger = logger<AndroidPermissionManager>()

    override fun checkNotificationPermission(context: ContextMP): Boolean {
        val activity = context.findActivity() as? AniComponentActivity ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ActivityCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
        } else {
            // For API 32 and below, check if notifications are enabled
            NotificationManagerCompat.from(activity).areNotificationsEnabled()
        }
    }

    override suspend fun requestNotificationPermission(context: ContextMP): Boolean {
        // To send notifications on API levels below 32, you don't need to request the POST_NOTIFICATIONS permission,
        // as it is only required for API level 33 (Android 13) and above.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        val activity = context.findActivity() as? AniComponentActivity ?: return false
        return activity.requestPermission(Manifest.permission.POST_NOTIFICATIONS)
    }

    override suspend fun requestWriteExternalStoragePermission(context: ContextMP): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return true
        val activity = context.findActivity() as? AniComponentActivity ?: return false
        if (
            ActivityCompat.checkSelfPermission(activity, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return true
        }
        return activity.requestPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }

    override fun openSystemNotificationSettings(context: ContextMP) {
        val openSystemNotificationIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        }
        context.startActivity(openSystemNotificationIntent)
    }

    override fun checkLocalNetworkPermission(context: ContextMP): Boolean {
        // Android 17 起, 以它为目标版本的应用访问局域网 (含组播与监听端口) 需要这项运行时权限; 更早的系统上不存在这项权限
        if (Build.VERSION.SDK_INT < LOCAL_NETWORK_PERMISSION_SDK) return true
        return ActivityCompat.checkSelfPermission(context, ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED
    }

    override suspend fun requestLocalNetworkPermission(context: ContextMP): Boolean {
        if (checkLocalNetworkPermission(context)) return true
        val activity = context.findActivity() as? AniComponentActivity ?: return false
        return activity.requestPermission(ACCESS_LOCAL_NETWORK)
    }

    override fun openSystemAppSettings(context: ContextMP) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    override suspend fun requestExternalDocumentTree(context: ContextMP): String? {
        val activity = context.findActivity() as? AniComponentActivity ?: return null
        val result = activity.requestExternalDocumentTree()
        logger.info { "request external document tree result: $result" }
        return result
    }

    private companion object {
        const val ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

        /** Android 17. */
        const val LOCAL_NETWORK_PERMISSION_SDK = 37
    }
}
