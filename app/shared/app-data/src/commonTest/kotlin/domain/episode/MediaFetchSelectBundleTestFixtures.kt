/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.episode

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import me.him188.ani.app.data.models.preference.MediaPreference
import me.him188.ani.app.data.models.preference.MediaSelectorSettings
import me.him188.ani.app.data.repository.user.Settings
import me.him188.ani.app.data.repository.user.SettingsRepository
import me.him188.ani.app.domain.media.fetch.MediaFetcher
import me.him188.ani.app.domain.media.fetch.MediaSourceManager
import me.him188.ani.app.domain.media.selector.MediaSelectorSourceTiers
import me.him188.ani.app.domain.mediasource.codec.MediaSourceTier
import me.him188.ani.app.domain.mediasource.instance.MediaSourceInstance
import me.him188.ani.datasources.api.source.FactoryId
import me.him188.ani.datasources.api.source.MediaSourceConfig

/**
 * [CreateMediaFetchSelectBundleFlowUseCaseImpl] 从 Koin 取得的 [MediaSourceManager], 只实现它用到的成员.
 */
internal class BundleTestMediaSourceManager(
    instances: List<MediaSourceInstance>,
    fetcher: MediaFetcher,
) : MediaSourceManager {
    override val allInstances = MutableStateFlow(instances)
    override val mediaFetcher = flowOf(fetcher)
    override fun mediaSourceTiersFlow(): Flow<MediaSelectorSourceTiers> =
        flowOf(MediaSelectorSourceTiers(emptyMap(), emptyMap()) { MediaSourceTier.Fallback })

    override val allFactories get() = error("not used")
    override val allFactoryIds get() = error("not used")
    override val webVideoMatcherLoader get() = error("not used")
    override fun instanceConfigFlow(instanceId: String) = error("not used")
    override suspend fun addInstance(
        instanceId: String, mediaSourceId: String, factoryId: FactoryId, config: MediaSourceConfig,
    ) = error("not used")

    override suspend fun getListBySubscriptionId(subscriptionId: String) = error("not used")
    override suspend fun partiallyReorderInstances(instanceIds: List<String>) = error("not used")
    override suspend fun updateConfig(instanceId: String, config: MediaSourceConfig) = error("not used")
    override suspend fun setEnabled(instanceId: String, enabled: Boolean) = error("not used")
    override suspend fun removeInstance(instanceId: String) = error("not used")
}

/**
 * [CreateMediaFetchSelectBundleFlowUseCaseImpl] 从 Koin 取得的 [SettingsRepository], 只实现它用到的成员.
 */
internal class BundleTestSettingsRepository : SettingsRepository {
    override val mediaSelectorSettings = staticSettings(MediaSelectorSettings.Default)
    override val defaultMediaPreference = staticSettings(MediaPreference.Empty)

    override val danmakuEnabled get() = error("not used")
    override val danmakuConfig get() = error("not used")
    override val danmakuFilterConfig get() = error("not used")
    override val danmakuTextConversionOverrides get() = error("not used")
    override val profileSettings get() = error("not used")
    override val proxySettings get() = error("not used")
    override val mediaCacheSettings get() = error("not used")
    override val danmakuSettings get() = error("not used")
    override val uiSettings get() = error("not used")
    override val themeSettings get() = error("not used")
    override val updateSettings get() = error("not used")
    override val videoScaffoldConfig get() = error("not used")
    override val playerKernelConfig get() = error("not used")
    override val videoResolverSettings get() = error("not used")
    override val anitorrentConfig get() = error("not used")
    override val pikpakConfig get() = error("not used")
    override val torrentPeerConfig get() = error("not used")
    override val oneshotActionConfig get() = error("not used")
    override val analyticsSettings get() = error("not used")
    override val debugSettings get() = error("not used")
    override val watchTogetherSettings get() = error("not used")
    override val notificationSettings get() = error("not used")

    private fun <T> staticSettings(value: T): Settings<T> = object : Settings<T> {
        override val flow: Flow<T> = MutableStateFlow(value)
        override suspend fun set(value: T) = error("not used")
    }
}
