/*
 * Copyright (C) 2024-2025 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.settings

import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.isActive
import me.him188.ani.app.data.models.preference.ProxyConfig
import me.him188.ani.app.data.models.preference.ProxyMode
import me.him188.ani.app.data.models.preference.ProxySettings
import me.him188.ani.app.data.repository.user.SettingsRepository
import me.him188.ani.app.domain.media.fetch.toClientProxyConfig
import me.him188.ani.app.platform.SystemProxyDetector
import me.him188.ani.utils.ktor.setProxy
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger

interface ProxyProvider {
    val proxy: Flow<ProxyConfig?>
}

suspend fun ProxyProvider.collectProxyTo(client: HttpClient) {
    proxy.collect {
        client.engineConfig.setProxy(it?.toClientProxyConfig())
    }
}

data object NoProxyProvider : ProxyProvider {
    override val proxy: Flow<ProxyConfig?> = flowOf(null)
}

data class ConstantProxyProvider(
    val value: ProxyConfig?,
) : ProxyProvider {
    override val proxy: Flow<ProxyConfig?> = flowOf(value)
}

data class FlowProxyProvider(
    override val proxy: Flow<ProxyConfig?>,
) : ProxyProvider

class SystemProxyProvider(
    backgroundScope: CoroutineScope,
    detector: SystemProxyDetector? = null,
) : ProxyProvider {
    private val logger = logger<SystemProxyDetector>()

    override val proxy: Flow<ProxyConfig?> = flow {
        val platformDetector = detector ?: SystemProxyDetector.instance
        while (currentCoroutineContext().isActive) {
            emit(platformDetector.detect()?.let { ProxyConfig(url = it.url.toString()) })
            delay(platformDetector.refreshInterval)
        }
    }.distinctUntilChanged()
        .onEach {
            logger.info { "Detected system proxy: $it" }
        }
        .shareIn(backgroundScope, started = SharingStarted.WhileSubscribed(replayExpirationMillis = 0), replay = 1)
}


class SettingsBasedProxyProvider(
    private val settingsRepository: SettingsRepository,
    backgroundScope: CoroutineScope,
    systemProxyProvider: SystemProxyProvider = SystemProxyProvider(backgroundScope),
) : ProxyProvider by ProxySettingsFlowProxyProvider(
    settingsRepository.proxySettings.flow, backgroundScope, systemProxyProvider,
)

class ProxySettingsFlowProxyProvider(
    private val flow: Flow<ProxySettings>,
    backgroundScope: CoroutineScope,
    private val systemProxyProvider: SystemProxyProvider = SystemProxyProvider(backgroundScope),
) : ProxyProvider {
    override val proxy: Flow<ProxyConfig?> by lazy {
        flow.map { it.default }
            .distinctUntilChanged()
            .flatMapLatest { settings ->
                when (settings.mode) {
                    ProxyMode.DISABLED -> NoProxyProvider.proxy
                    ProxyMode.SYSTEM -> systemProxyProvider.proxy
                    ProxyMode.CUSTOM -> ConstantProxyProvider(settings.customConfig).proxy
                }
            }
            .shareIn(backgroundScope, started = SharingStarted.WhileSubscribed(), replay = 1)
    }
}
