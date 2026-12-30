/*
 * Copyright (C) 2024-2025 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.settings

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.isActive
import me.him188.ani.app.data.models.preference.ProxyAuthorization
import me.him188.ani.app.data.models.preference.ProxyConfig
import me.him188.ani.app.data.models.preference.ProxyMode
import me.him188.ani.app.data.models.preference.ProxySettings
import me.him188.ani.app.data.repository.user.SettingsRepository
import me.him188.ani.app.platform.SystemProxyDetector
import me.him188.ani.utils.coroutines.IO_
import me.him188.ani.utils.coroutines.runCatchingCancellable
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.warn
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

sealed interface ProxyResolution {
    /** 已确认的代理配置。null 表示直连。 */
    data class Ready(val config: ProxyConfig?) : ProxyResolution

    /** 首次读取失败，等待重试或用户选择其他模式。 */
    data object Unavailable : ProxyResolution
}

interface ProxyProvider {
    /** 需要确定配置才能初始化的组件（如 JCEF）只订阅成功的结果。 */
    val proxy: Flow<ProxyConfig?>
    val resolution: Flow<ProxyResolution> get() = proxy.map { ProxyResolution.Ready(it) }
}

private fun Flow<ProxyResolution>.readyConfigs(): Flow<ProxyConfig?> =
    filterIsInstance<ProxyResolution.Ready>().map { it.config }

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
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO_,
) : ProxyProvider {
    private val logger = logger<SystemProxyDetector>()

    override val resolution: Flow<ProxyResolution> = flow {
        val platformDetector = detector ?: SystemProxyDetector.instance
        var hasResult = false
        var retried = false
        while (currentCoroutineContext().isActive) {
            val result = runCatchingCancellable { platformDetector.detect() }
            if (result.isFailure) {
                logger.warn { "System proxy detection failed: ${result.exceptionOrNull()?.let { it::class.simpleName }}" }
                if (!hasResult) {
                    // 首次短暂失败时快速重试，持续失败时允许设置页启动并切换模式。
                    if (retried) emit(ProxyResolution.Unavailable)
                    delay(if (retried) 5.seconds else 250.milliseconds)
                    retried = true
                } else {
                    delay(platformDetector.refreshInterval)
                }
                continue
            }
            hasResult = true
            val config = result.getOrNull()?.let { info ->
                ProxyConfig(
                    url = info.url.toString(),
                    authorization = info.username?.let { ProxyAuthorization(it, info.password.orEmpty()) },
                    bypassHosts = info.bypassHosts,
                )
            }
            emit(ProxyResolution.Ready(config))
            delay(platformDetector.refreshInterval)
        }
    }.distinctUntilChanged()
        .onEach {
            if (it is ProxyResolution.Ready) logger.info { "Detected system proxy: ${it.config?.url}" }
        }
        .flowOn(ioDispatcher)
        .shareIn(backgroundScope, started = SharingStarted.WhileSubscribed(replayExpirationMillis = 0), replay = 1)

    override val proxy = resolution.readyConfigs()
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
    override val resolution: Flow<ProxyResolution> by lazy {
        flow.map { it.default }
            .distinctUntilChanged()
            .flatMapLatest { settings ->
                when (settings.mode) {
                    ProxyMode.DISABLED -> NoProxyProvider.resolution
                    ProxyMode.SYSTEM -> systemProxyProvider.resolution
                    ProxyMode.CUSTOM -> ConstantProxyProvider(settings.customConfig).resolution
                }
            }
            .shareIn(backgroundScope, started = SharingStarted.WhileSubscribed(replayExpirationMillis = 0), replay = 1)
    }

    override val proxy by lazy { resolution.readyConfigs() }
}
