/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.danmaku

import me.him188.ani.app.data.network.danmaku.AuthorizationFailureException
import me.him188.ani.app.data.network.danmaku.DanmakuRateLimitedException
import me.him188.ani.app.data.network.danmaku.DanmakuRejectedException
import me.him188.ani.app.data.network.danmaku.DanmakuSuspendedException
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.danmaku_send_failed
import me.him188.ani.app.ui.lang.danmaku_send_login_required
import me.him188.ani.app.ui.lang.danmaku_send_rate_limited
import me.him188.ani.app.ui.lang.danmaku_send_rejected
import me.him188.ani.app.ui.lang.danmaku_send_suspended
import org.jetbrains.compose.resources.getString

internal suspend fun danmakuSendErrorMessage(error: Throwable): String = getString(
    when (error) {
        is DanmakuRejectedException -> Lang.danmaku_send_rejected
        is DanmakuRateLimitedException -> Lang.danmaku_send_rate_limited
        is DanmakuSuspendedException -> Lang.danmaku_send_suspended
        is AuthorizationFailureException -> Lang.danmaku_send_login_required
        else -> Lang.danmaku_send_failed
    },
)
