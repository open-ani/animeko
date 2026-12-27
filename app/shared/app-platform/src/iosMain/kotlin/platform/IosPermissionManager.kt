/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.platform

import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString

/**
 * iOS 上的权限都由系统在用到时自行询问, 应用只需要能把用户带到系统设置里本应用的页面.
 */
object IosPermissionManager : PermissionManager by GrantedPermissionManager {
    override val isLocalNetworkPermissionOpaque: Boolean get() = true

    override fun openSystemAppSettings(context: ContextMP) {
        val settings = NSURL.URLWithString(UIApplicationOpenSettingsURLString) ?: return
        UIApplication.sharedApplication.openURL(settings, emptyMap<Any?, Any>(), null)
    }
}
