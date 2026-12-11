/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.episode

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import me.him188.ani.app.data.models.subject.SubjectSeriesInfo
import me.him188.ani.app.data.repository.media.EpisodePreferencesRepository
import me.him188.ani.app.data.repository.user.SettingsRepository
import me.him188.ani.app.domain.media.fetch.MediaFetchSession
import me.him188.ani.app.domain.media.fetch.MediaSourceManager
import me.him188.ani.app.domain.media.fetch.create
import me.him188.ani.app.domain.media.fetch.createFetchFetchSession
import me.him188.ani.app.domain.media.selector.DefaultMediaSelector
import me.him188.ani.app.domain.media.selector.MediaSelectorContextFlowProducer
import me.him188.ani.app.domain.usecase.UseCase
import me.him188.ani.datasources.api.source.MediaFetchRequest
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.platform.collections.tupleOf
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.coroutines.CoroutineContext
import me.him188.ani.app.domain.media.fetch.withRequestedNumbers

/**
 * A use case that constructs [MediaFetchSelectBundle]s according to [MediaFetchRequest] or [SubjectEpisodeInfoBundle].
 *
 * It simply calls factories and does not perform I/O.
 *
 * @see MediaFetchSelectBundle
 */
fun interface CreateMediaFetchSelectBundleFlowUseCase : UseCase {

    /**
     * Creates a [MediaFetchSelectBundle] for the given [SubjectEpisodeInfoBundle].
     *
     * This function does not throw.
     */
    operator fun invoke(
        subjectEpisodeInfoBundleFlow: Flow<SubjectEpisodeInfoBundle?>,
    ): Flow<MediaFetchSelectBundle?>

    /**
     * 与 [invoke] 相同, 但查询会话由 [fetchSessions] 提供, 同一条目的各集共用一个会话.
     * 默认实现忽略 [fetchSessions].
     */
    operator fun invoke(
        subjectEpisodeInfoBundleFlow: Flow<SubjectEpisodeInfoBundle?>,
        fetchSessions: SubjectMediaFetchSessions,
    ): Flow<MediaFetchSelectBundle?> = invoke(subjectEpisodeInfoBundleFlow)
}

/**
 * bundle 随条目信息建立. 条目信息先来自本地缓存, 缓存过期时网络数据随后到达, 两者可能不同:
 *
 * - 没有资源被选中时, 影响查询或选择的条目信息变化会重建查询会话与选择器, 用新的信息查询.
 * - 有资源被选中期间 bundle 保持不变. 重建选择器会丢失选择, 自动选择随即让播放器重新加载,
 *   打断正在进行的播放; 这期间的条目信息变化由下一个剧集的 bundle 采用.
 */
class CreateMediaFetchSelectBundleFlowUseCaseImpl(
    private val flowContext: CoroutineContext = Dispatchers.Default,
) : CreateMediaFetchSelectBundleFlowUseCase, KoinComponent {
    private val mediaSourceManager: MediaSourceManager by inject()
    private val episodePreferencesRepository: EpisodePreferencesRepository by inject()
    private val settingsRepository: SettingsRepository by inject()

    override fun invoke(
        subjectEpisodeInfoBundleFlow: Flow<SubjectEpisodeInfoBundle?>
    ): Flow<MediaFetchSelectBundle?> = createBundleFlow(subjectEpisodeInfoBundleFlow) { request ->
        mediaSourceManager.createFetchFetchSession(flowOf(request))
    }

    override fun invoke(
        subjectEpisodeInfoBundleFlow: Flow<SubjectEpisodeInfoBundle?>,
        fetchSessions: SubjectMediaFetchSessions,
    ): Flow<MediaFetchSelectBundle?> = createBundleFlow(subjectEpisodeInfoBundleFlow) { request ->
        fetchSessions.get(request)
    }

    private fun createBundleFlow(
        subjectEpisodeInfoBundleFlow: Flow<SubjectEpisodeInfoBundle?>,
        createFetchSession: suspend (MediaFetchRequest) -> MediaFetchSession,
    ): Flow<MediaFetchSelectBundle?> = flow {
        // 以下状态只在 transformLatest 的变换里读写. 上一次变换结束后才开始下一次, 不会并发访问.
        var request: MediaFetchRequest? = null
        var fetchSession: MediaFetchSession? = null
        var current: MediaFetchSelectBundle? = null

        emitAll(
            subjectEpisodeInfoBundleFlow
                .distinctUntilChangedBy { bundle ->
                    if (bundle == null) {
                        null
                    } else {
                        // 这里需要指定所有影响查询或选择的参数, 这些参数变更时重建 bundle
                        tupleOf(
                            bundle.subjectInfo.subjectId,
                            bundle.episodeInfo.episodeId,

                            bundle.subjectCollectionInfo.subjectInfo.nameCn,
                            bundle.subjectCollectionInfo.subjectInfo.name,
                            bundle.subjectCollectionInfo.subjectInfo.allNames,
                            bundle.subjectCollectionInfo.subjectInfo.sourceNames,

                            bundle.episodeInfo.sort,
                            bundle.episodeInfo.ep,

                            bundle.episodeInfo.name,
                            bundle.episodeInfo.nameCn,

                            bundle.seriesInfo,
                            bundle.subjectCompleted,

                            // 剧集列表变化 (例如新集开播) 时重建查询
                            bundle.subjectCollectionInfo.episodes.map { it.episodeId },
                        )
                    }
                }
                .transformLatest { bundle ->
                    if (current?.mediaSelector?.selected?.value != null) {
                        // 有资源被选中, 保持现有的 bundle
                        return@transformLatest
                    }
                    if (bundle == null) {
                        // 条目信息正在加载, 或者在加载出错后由用户重试
                        current = null
                        emit(null)
                        return@transformLatest
                    }

                    val newRequest = MediaFetchRequest.create(
                        bundle.subjectCollectionInfo.subjectInfo,
                        bundle.episodeCollectionInfo.episodeInfo,
                        episodes = bundle.subjectCollectionInfo.episodes.map { it.episodeInfo },
                        seriesInfo = bundle.seriesInfo,
                    )
                    // 请求跨重新加载比较: 重新加载得到的条目信息往往与之前相同, 请求不变时沿用查询会话, 不重新查询.
                    val session = fetchSession?.takeIf { newRequest == request }
                        ?: run {
                            logger.info { "MediaFetchRequest changed. Creating MediaFetchSession for reqeust: $newRequest" }
                            createFetchSession(newRequest).also {
                                request = newRequest
                                fetchSession = it
                            }
                        }

                    val selector = DefaultMediaSelector(
                        MediaSelectorContextFlowProducer(
                            // TODO: 2025/4/22 Collect all these information from the ani server
                            flowOf(bundle.subjectCompleted ?: false), // accesses network
                            mediaSourceManager.allInstances.map { list ->
                                list.map { it.mediaSourceId }
                            },
                            flowOf(bundle.seriesInfo),
                            flowOf(bundle.subjectInfo),
                            session.latestRequest.map { bundle.episodeInfo.withRequestedNumbers(it) },
                            mediaSourceManager.mediaSourceTiersFlow(), // only access local settings
                        ).flow,
                        session.cumulativeResults,
                        savedUserPreference = episodePreferencesRepository.mediaPreferenceFlow(bundle.subjectId), // only access local settings
                        savedDefaultPreference = settingsRepository.defaultMediaPreference.flow,
                        mediaSelectorSettings = settingsRepository.mediaSelectorSettings.flow,
                        flowCoroutineContext = flowContext,
                    )

                    emit(MediaFetchSelectBundle(session, selector).also { current = it })
                },
        )
    }.flowOn(flowContext)

    private companion object {
        private val logger = logger<CreateMediaFetchSelectBundleFlowUseCaseImpl>()
    }
}
