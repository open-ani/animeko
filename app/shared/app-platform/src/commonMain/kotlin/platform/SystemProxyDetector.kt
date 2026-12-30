/*
 * Copyright (C) 2024 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.platform

import io.ktor.http.Url
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

data class SystemProxyInfo(
    val url: Url,
    val username: String? = null,
    val password: String? = null,
    val bypassHosts: List<String> = emptyList(),
) {
    override fun toString(): String = "SystemProxyInfo(url=$url)"
}

interface SystemProxyDetector {
    /** 使用系统代理期间，两次检测之间的间隔。 */
    val refreshInterval: Duration get() = 1.hours

    /**
     * 返回 null 表示未配置代理。读取失败时抛出异常，调用方保留上次成功的结果。
     * 检测可能阻塞，需要在 IO 线程执行。
     */
    fun detect(): SystemProxyInfo?

    companion object {
        val instance by lazy { createSystemProxyDetector() }
    }
}

internal object NoOpSystemProxyDetector : SystemProxyDetector {
    override fun detect(): SystemProxyInfo? = null
}

internal expect fun createSystemProxyDetector(): SystemProxyDetector
