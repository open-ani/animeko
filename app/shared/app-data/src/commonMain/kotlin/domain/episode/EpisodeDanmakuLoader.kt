/*
 * Copyright (C) 2024-2025 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.episode

import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.update
import me.him188.ani.app.data.repository.danmaku.SearchDanmakuRequest
import me.him188.ani.app.domain.danmaku.DanmakuFetcher
import me.him188.ani.app.domain.danmaku.DanmakuLoaderImpl
import me.him188.ani.app.domain.danmaku.DanmakuLoadingState
import me.him188.ani.app.domain.danmaku.DanmakuRepository
import me.him188.ani.app.domain.danmaku.DanmakuTextConversionSettings
import me.him188.ani.app.domain.danmaku.DanmakuTextConverter
import me.him188.ani.app.domain.danmaku.sourceProvider
import me.him188.ani.app.domain.danmaku.toFetchRequest
import me.him188.ani.app.domain.media.player.data.filenameOrNull
import me.him188.ani.app.domain.settings.GetDanmakuRegexFilterListFlowUseCase
import me.him188.ani.danmaku.api.DanmakuCollection
import me.him188.ani.danmaku.api.DanmakuTimeline
import me.him188.ani.danmaku.api.DanmakuEvent
import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.DanmakuServiceId
import me.him188.ani.danmaku.api.DanmakuSession
import me.him188.ani.danmaku.api.TimeBasedDanmakuSession
import me.him188.ani.danmaku.api.provider.DanmakuFetchResult
import me.him188.ani.danmaku.api.provider.DanmakuMatchInfo
import me.him188.ani.danmaku.api.provider.DanmakuMatchMethod
import me.him188.ani.danmaku.api.provider.DanmakuProviderId
import me.him188.ani.datasources.api.Media
import me.him188.ani.utils.platform.annotations.TestOnly
import org.openani.mediamp.MediampPlayer
import org.openani.mediamp.features.PlaybackSpeed
import org.openani.mediamp.metadata.duration
import org.openani.mediamp.source.SeekableInputMediaData
import kotlin.time.Duration.Companion.milliseconds

/**
 * Connects episode data, the player, and the danmaku loader.
 *
 * It reads [bundleFlow] to launch danmaku loading, and provides a [danmakuEventFlow] that is connected to the player.
 */
class EpisodeDanmakuLoader(
    player: MediampPlayer,
    private val selectedMedia: Flow<Media?>,
    private val bundleFlow: Flow<SubjectEpisodeInfoBundle?>,
    private val danmakuRepository: DanmakuRepository,
    getDanmakuRegexFilterListFlowUseCase: GetDanmakuRegexFilterListFlowUseCase,
    backgroundScope: CoroutineScope,
    sharingStarted: SharingStarted = SharingStarted.WhileSubscribed(),
    private val danmakuTextConversion: Flow<DanmakuTextConversionSettings> =
        flowOf(DanmakuTextConversionSettings.Default),
) {
    private val flowScope = backgroundScope

//    val playerExtension = object : PlayerExtension("EpisodeDanmakuLoader") {
//        override fun onStart(backgroundTaskScope: ExtensionBackgroundTaskScope) {
//            backgroundTaskScope.launch("DanmakuLoader") {
//                danmakuLoader.collectionFlow.first()
//            }
//        }
//    }

    private val danmakuLoader = DanmakuLoaderImpl(
        requestFlow = bundleFlow.map { info ->
            if (info == null) return@map null
            SearchDanmakuRequest(
                info.subjectInfo,
                info.episodeInfo,
                info.episodeId,
                splitSeason = info.seriesInfo.splitSeason,
            )
        },
        flowScope = backgroundScope,
        fetchUpdates = { request ->
            danmakuRepository.fetchUpdates(
                request.toFetchRequest(),
                fileMatchRequests = combine(player.mediaData, selectedMedia, player.mediaProperties) { media, selected, props ->
                    if (media == null || props == null) null else request.copy(
                        filename = media.filenameOrNull ?: selected?.originalTitle,
                        fileLength = (media as? SeekableInputMediaData)?.fileLength(),
                        videoDuration = props.duration ?: 0.milliseconds,
                    )
                }.filterNotNull().distinctUntilChanged().map { it.toFetchRequest() },
            )
        },
        cacheManualResults = { subjectId, episodeId, results ->
            danmakuRepository.cacheDanmakuIfNeeded(subjectId, episodeId, results, isAutomatic = false)
        },
        sharingStarted = sharingStarted,
    )

    private val config = MutableStateFlow(persistentMapOf<DanmakuServiceId, DanmakuOriginConfig>())
    val configFlow = config.asStateFlow()

    private val danmakuTextConverter = DanmakuTextConverter()

    private val danmakuSessionFlow: Flow<DanmakuSession> =
        combine(config, danmakuTextConversion) { configMap, conversion -> configMap to conversion }
            .mapLatest { (configMap, conversion) ->
                createDanmakuCollection(danmakuLoader.fetchResultFlow, configMap, conversion).at(
                    progress = player.currentPositionMillis.map { it.milliseconds },
                    playbackSpeed = { player.features[PlaybackSpeed]?.value ?: 1f },
                    danmakuRegexFilterList = getDanmakuRegexFilterListFlowUseCase(),
                )
            }.shareIn(flowScope, started = sharingStarted, replay = 1)

    val danmakuLoadingStateFlow: StateFlow<DanmakuLoadingState> = danmakuLoader.danmakuLoadingStateFlow

    // this flow must emit a value quickly when started, otherwise it will block ui
    val fetchResults: Flow<List<DanmakuFetchResultWithConfig>> = combine(
        danmakuLoader.fetchResultFlow.onStart { emit(null) },
        configFlow,
    ) { results, configs ->
        results.orEmpty().map {
            DanmakuFetchResultWithConfig(
                it.sourceProvider,
                it.matchInfo.serviceId,
                it.matchInfo,
                configs[it.matchInfo.serviceId] ?: DanmakuOriginConfig.Default,
            )
        }
    }.shareIn(flowScope, started = sharingStarted, replay = 1)

    val danmakuEventFlow: Flow<DanmakuEvent> = danmakuSessionFlow.flatMapLatest { it.events }

    suspend fun requestRepopulate() {
        danmakuSessionFlow.first().requestRepopulate()
    }

    fun getInteractiveDanmakuFetcherOrNull(providerId: DanmakuProviderId?): DanmakuFetcher? {
        return danmakuRepository.getInteractiveDanmakuFetcherOrNull(providerId ?: return null)
    }

    fun setEnabled(serviceId: DanmakuServiceId, enabled: Boolean) {
        config.update { conf ->
            conf.put(
                serviceId,
                conf.getConfigOrDefault(serviceId).copy(enabled = enabled),
            )
        }
    }

    fun setShiftMillis(serviceId: DanmakuServiceId, shiftMillis: Long) {
        config.update { conf ->
            conf.put(
                serviceId,
                conf.getConfigOrDefault(serviceId).copy(shiftMillis = shiftMillis),
            )
        }
    }

    private fun Map<DanmakuServiceId, DanmakuOriginConfig>.getConfigOrDefault(providerId: DanmakuServiceId) =
        this[providerId] ?: DanmakuOriginConfig.Default

    private fun createDanmakuCollection(
        danmakuListFlow: Flow<List<DanmakuFetchResult>?>,
        config: Map<DanmakuServiceId, DanmakuOriginConfig>,
        textConversion: DanmakuTextConversionSettings,
    ): DanmakuCollection {
        return TimeBasedDanmakuSession.createWithUpdates(
            danmakuListFlow.map { snapshot ->
                val results = snapshot.orEmpty()
                val dandanplay = results.filter { it.providerId == DanmakuProviderId.Dandanplay }
                val items = results.flatMap { result ->
                    val config = config[result.matchInfo.serviceId] ?: DanmakuOriginConfig.Default

                    if (!config.enabled) {
                        return@flatMap emptyList()
                    }

                    result.list
                        .mapNotNull { danmaku ->
                            val newText = sanitizeDanmakuText(danmaku.text) ?: return@mapNotNull null
                            danmaku.copy(
                                content = danmaku.content.copy(
                                    playTimeMillis = danmaku.playTimeMillis + config.shiftMillis,
                                    text = newText,
                                ),
                            )
                        }
                        .let { list ->
                            danmakuTextConverter.convertDanmakuInfos(
                                list,
                                result.matchInfo.serviceId,
                                textConversion,
                            )
                        }
                }
                DanmakuTimeline(
                    items, sourceRevision = dandanplay.firstOrNull()?.matchInfo,
                    continuesFrom = dandanplay.firstOrNull()?.continuesFrom,
                    services = dandanplay.mapTo(mutableSetOf()) { it.matchInfo.serviceId },
                )
            },
        )
    }

    private fun sanitizeDanmakuText(text: String): String? {
        if (text.isEmpty()) {
            return null
        }
        // 全部是空白或者控制字符不行
        // https://github.com/open-ani/animeko/issues/1643
        val result = text
            .trim {
                it.isWhitespace() || it.isISOControl()
            }
            .filterNot { it.isISOControl() }
        if (result.isEmpty()) {
            return null
        }
        return result
    }

    fun overrideResults(subjectId: Int, episodeId: Int, provider: DanmakuProviderId, result: List<DanmakuFetchResult>) {
        danmakuLoader.overrideResults(subjectId, episodeId, provider, result)
    }

    /**
     * 获取所有弹幕数据的流，用于弹幕列表显示
     */
    val allDanmakuFlow: Flow<List<DanmakuInfo>> = combine(
        fetchResults,
        danmakuLoader.fetchResultFlow.onStart { emit(null) },
        danmakuTextConversion,
    ) { fetchResultsWithConfig, rawResults, textConversion ->
        rawResults?.flatMap { result ->
            val configResult = fetchResultsWithConfig.find { it.serviceId == result.matchInfo.serviceId }
            if (configResult?.config?.enabled == true) {
                result.list.mapNotNull { danmaku ->
                    val newText = sanitizeDanmakuText(danmaku.text) ?: return@mapNotNull null
                    danmaku.copy(
                        serviceId = result.matchInfo.serviceId,
                        content = danmaku.content.copy(
                            playTimeMillis = danmaku.playTimeMillis + configResult.config.shiftMillis,
                            text = newText,
                        ),
                    )
                }.let { list ->
                    danmakuTextConverter.convertDanmakuInfos(
                        list,
                        result.matchInfo.serviceId,
                        textConversion,
                    )
                }
            } else emptyList()
        } ?: emptyList()
    }.shareIn(flowScope, started = SharingStarted.WhileSubscribed(5000), replay = 1)

}

/**
 * 配置一个弹幕数据源
 */
data class DanmakuOriginConfig(
    val enabled: Boolean,
    val shiftMillis: Long,
) {
    companion object {
        val Default = DanmakuOriginConfig(enabled = true, shiftMillis = 0)
    }
}

/**
 * 一个弹幕数据源的结果, 包含了匹配信息和弹幕列表, 还包含本次会话的配置
 */
data class DanmakuFetchResultWithConfig(
    val providerId: DanmakuProviderId,
    val serviceId: DanmakuServiceId,
    val matchInfo: DanmakuMatchInfo,
    val config: DanmakuOriginConfig,
)

@TestOnly
fun createTestDanmakuFetchResultWithConfig(
    serviceId: String,
    matchInfo: DanmakuMatchInfo = DanmakuMatchInfo(
        DanmakuServiceId(serviceId),
        100,
        DanmakuMatchMethod.Exact(
            subjectTitle = "条目标题",
            episodeTitle = "剧集标题",
        ),
    ),
    config: DanmakuOriginConfig = DanmakuOriginConfig.Default,
): DanmakuFetchResultWithConfig =
    DanmakuFetchResultWithConfig(DanmakuProviderId(serviceId), DanmakuServiceId(serviceId), matchInfo, config)
