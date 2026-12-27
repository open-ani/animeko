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
 * 这个平台上是否提供投屏. Android TV 本身就是大屏, 不提供.
 */
fun Platform.supportsCasting(): Boolean = when (this) {
    is Platform.Android -> !isTv
    is Platform.Desktop -> true
    Platform.Ios -> true
}
