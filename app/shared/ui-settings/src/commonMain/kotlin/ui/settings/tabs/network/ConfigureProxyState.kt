/*
 * Copyright (C) 2024-2025 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.settings.tabs.network

import androidx.compose.material.icons.Icons
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import me.him188.ani.app.data.models.preference.MediaSourceProxySettings
import me.him188.ani.app.data.models.preference.ProxyAuthorization
import me.him188.ani.app.data.models.preference.ProxyMode
import me.him188.ani.app.data.models.preference.ProxySettings
import me.him188.ani.app.domain.settings.ProxyResolution
import me.him188.ani.app.ui.foundation.icons.Animeko
import me.him188.ani.app.ui.foundation.icons.AnimekoIconColor

@Stable
class ConfigureProxyState(
    val state: Flow<ConfigureProxyUIState>,
    systemProxy: Flow<ProxyResolution>,
    private val onUpdateConfig: (ProxyUIConfig) -> Unit,
    val onRequestReTest: () -> Unit,
) {
    /** 系统检测结果可用于预览，实际网络请求使用已保存的代理模式。 */
    val systemProxy: Flow<SystemProxyPresentation> = systemProxy.map { result ->
        when (result) {
            is ProxyResolution.Ready -> result.config?.let { SystemProxyPresentation.Detected(it.url) }
                ?: SystemProxyPresentation.NotDetected
            ProxyResolution.Unavailable -> SystemProxyPresentation.Unavailable
        }
    }

    suspend fun updateConfig(currentConfig: ProxyUIConfig, newConfig: ProxyUIConfig) {
        onUpdateConfig(newConfig)
        if (shouldRerunProxyTestManually(currentConfig, newConfig)) {
            onRequestReTest()
        }
    }

    private suspend fun shouldRerunProxyTestManually(prev: ProxyUIConfig, curr: ProxyUIConfig): Boolean {
        if (prev == curr) return true

        // 生效的代理发生变化时客户端会自动触发测试。两种模式都直连时需要手动触发。
        val switchingBetweenSystemAndDisabled =
            (prev.mode == ProxyUIMode.SYSTEM && curr.mode == ProxyUIMode.DISABLED) ||
                    (prev.mode == ProxyUIMode.DISABLED && curr.mode == ProxyUIMode.SYSTEM)
        return switchingBetweenSystemAndDisabled && systemProxy.first() is SystemProxyPresentation.NotDetected
    }
}

@Immutable
sealed class SystemProxyPresentation {
    @Immutable
    data object Detecting : SystemProxyPresentation()

    @Immutable
    data class Detected(val url: String) : SystemProxyPresentation()

    @Immutable
    data object Unavailable : SystemProxyPresentation()

    @Immutable
    data object NotDetected : SystemProxyPresentation()
}

@Immutable
enum class ProxyTestCaseEnums {
    ANI,
}

@Immutable
sealed class ProxyTestCase(
    val name: ProxyTestCaseEnums,
    val icon: ImageVector,
    val color: Color
) {
    data object AniDanmakuApi : ProxyTestCase(
        name = ProxyTestCaseEnums.ANI,
        icon = Icons.Default.Animeko,
        color = AnimekoIconColor,
    )
}

// region transform between ui ProxyUIConfig and data ProxySettings

fun ProxyMode.toUIMode(): ProxyUIMode {
    return when (this) {
        ProxyMode.DISABLED -> ProxyUIMode.DISABLED
        ProxyMode.SYSTEM -> ProxyUIMode.SYSTEM
        ProxyMode.CUSTOM -> ProxyUIMode.CUSTOM
    }
}

fun ProxyUIMode.toDataMode(): ProxyMode {
    return when (this) {
        ProxyUIMode.DISABLED -> ProxyMode.DISABLED
        ProxyUIMode.SYSTEM -> ProxyMode.SYSTEM
        ProxyUIMode.CUSTOM -> ProxyMode.CUSTOM
    }
}

fun ProxySettings.toUIConfig(): ProxyUIConfig {
    return ProxyUIConfig(
        mode = default.mode.toUIMode(),
        manualUrl = default.customConfig.url,
        manualUsername = default.customConfig.authorization?.username,
        manualPassword = default.customConfig.authorization?.password,
    )
}

fun ProxyUIConfig.toDataSettings(): ProxySettings {
    return ProxySettings(
        default = MediaSourceProxySettings(
            mode = mode.toDataMode(),
            customConfig = MediaSourceProxySettings.Default.customConfig.copy(
                url = manualUrl,
                authorization = if (manualUsername != null && manualPassword != null) {
                    ProxyAuthorization(manualUsername, manualPassword)
                } else null,
            ),
        ),
    )
}

// endregion
