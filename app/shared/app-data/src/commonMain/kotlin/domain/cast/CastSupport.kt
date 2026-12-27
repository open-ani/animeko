/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast

import me.him188.ani.utils.platform.Platform

/**
 * 这个平台上是否提供投屏.
 *
 * - Android TV 本身就是大屏, 不提供.
 * - iOS 不提供: 搜索设备要向组播地址发包, iOS 要求应用持有 `com.apple.developer.networking.multicast` 授权,
 *   这项授权需要向 Apple 单独申请并写进签名用的描述文件, 自签名安装的包拿不到.
 */
fun Platform.supportsCasting(): Boolean = when (this) {
    is Platform.Android -> !isTv
    is Platform.Desktop -> true
    Platform.Ios -> false
}
