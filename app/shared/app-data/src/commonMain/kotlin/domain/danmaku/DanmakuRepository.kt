/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.danmaku

import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds
import kotlinx.atomicfu.atomic
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retry
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import me.him188.ani.app.data.models.preference.DanmakuCacheStrategy
import me.him188.ani.app.data.network.danmaku.AniDandanplayPoolSource
import me.him188.ani.app.data.network.danmaku.AniDanmakuProvider
import me.him188.ani.app.data.network.danmaku.AniDanmakuSender
import me.him188.ani.app.data.network.danmaku.SendDanmakuException
import me.him188.ani.app.data.persistent.database.dao.DanmakuDao
import me.him188.ani.app.data.persistent.database.dao.DanmakuEntity
import me.him188.ani.app.data.persistent.database.dao.LocalDanmakuProvider
import me.him188.ani.app.data.repository.RepositoryException
import me.him188.ani.app.data.repository.user.SettingsRepository
import me.him188.ani.app.domain.episode.GetSubjectEpisodeInfoBundleFlowUseCase
import me.him188.ani.app.domain.foundation.HttpClientProvider
import me.him188.ani.app.domain.foundation.get
import me.him188.ani.app.domain.media.cache.GetMediaCacheUseCase
import me.him188.ani.app.domain.media.cache.MediaCache
import me.him188.ani.app.platform.currentAniBuildConfig
import me.him188.ani.app.ui.foundation.BackgroundScope
import me.him188.ani.app.ui.foundation.HasBackgroundScope
import me.him188.ani.client.apis.DanmakuAniApi
import me.him188.ani.danmaku.api.DanmakuContent
import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.DanmakuServiceId
import me.him188.ani.danmaku.api.provider.DanmakuFetchRequest
import me.him188.ani.danmaku.api.provider.DanmakuFetchResult
import me.him188.ani.danmaku.api.provider.DanmakuMatchMethod
import me.him188.ani.danmaku.api.provider.DanmakuProvider
import me.him188.ani.danmaku.api.provider.DanmakuProviderId
import me.him188.ani.danmaku.api.provider.MatchingDanmakuProvider
import me.him188.ani.danmaku.dandanplay.DandanplayDanmakuProvider
import me.him188.ani.datasources.api.topic.UnifiedCollectionType
import me.him188.ani.utils.ktor.ApiInvoker
import me.him188.ani.utils.logging.debug
import me.him188.ani.utils.logging.error
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger

/**
 * 管理多个弹幕源 [DanmakuProvider]
 */
class DanmakuRepository(
    parentCoroutineContext: CoroutineContext = EmptyCoroutineContext,
    danmakuApi: ApiInvoker<DanmakuAniApi>,
    private val danmakuDao: DanmakuDao,
    httpClientProvider: HttpClientProvider,
    private val getMediaCacheUseCase: GetMediaCacheUseCase,
    private val getSubjectEpisodeInfoBundleFlowUseCase: GetSubjectEpisodeInfoBundleFlowUseCase,
    private val settingsRepository: SettingsRepository,
    private val serverPoolEnabled: () -> Boolean = { false },
) : HasBackgroundScope by BackgroundScope(parentCoroutineContext) {

    private val sender by lazy { AniDanmakuSender(danmakuApi) }
    private val localProvider = LocalDanmakuProvider(danmakuDao)
    private val aniProvider = AniDanmakuProvider(danmakuApi)
    private val dandanplayProvider by lazy {
        DandanplayDanmakuProvider(
            dandanplayAppId = currentAniBuildConfig.dandanplayAppId,
            dandanplayAppSecret = currentAniBuildConfig.dandanplayAppSecret,
            httpClientProvider.get(),
            poolSource = AniDandanplayPoolSource(danmakuApi, serverPoolEnabled),
            getFilteredCacheById = localProvider::getFilteredDandanplayById,
        )
    }

    val selfId: Flow<String?> get() = sender.selfId

    fun getInteractiveDanmakuFetcherOrNull(providerId: DanmakuProviderId): DanmakuFetcher? =
        if (providerId == DanmakuProviderId.Dandanplay) DanmakuFetcher(dandanplayProvider) else null

    /** 每次发出一个来源的快照。本地读取与两个后端请求可以独立完成。 */
    internal fun fetchUpdates(
        request: DanmakuFetchRequest,
        fileMatchRequests: Flow<DanmakuFetchRequest> = flowOf(request),
        cacheAllowed: suspend () -> Boolean = { shouldCache(request.subjectId, request.episodeId) },
    ): Flow<List<DanmakuFetchResult>> = channelFlow {
        val local = async {
            try {
                localProvider.fetchAutomatic(request)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.error(e) { "Failed to read cached danmaku" }
                emptyList()
            }
        }
        // 解除旧池的自动关联不阻塞播放，正确剧集入库前需等待它完成。
        val mappingCheck = atomic<Job?>(null)
        val dandanplay = dandanplayProvider.fetchAutomaticUpdates(
            request,
            cachedResults = {
                local.await().filter { it.sourceProvider == DanmakuProviderId.Dandanplay }.takeIf { it.isNotEmpty() }
            },
            fileMatchRequests = fileMatchRequests,
            onServerEpisode = { id ->
                val previous = mappingCheck.value
                mappingCheck.value = launch {
                    previous?.join()
                    val cachedId = local.await().firstNotNullOfOrNull { it.filteredDandanplayEpisodeId } ?: return@launch
                    if (cachedId == id) return@launch
                    try {
                        danmakuDao.clearAutomaticMapping(request.subjectId, request.episodeId, cachedId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        logger.error(e) { "Failed to clear stale danmaku mapping" }
                    }
                }
            },
        ).catch { error ->
            if (error is CancellationException) throw error
            logger.error(error) { "Failed to fetch Dandanplay danmaku" }
            emit(listOf(DanmakuFetchResult.noMatch(DanmakuProviderId.Dandanplay, DanmakuServiceId.Dandanplay)))
        }
        val updates = merge(
            flow { emit(local.await().filter { it.sourceProvider == DanmakuProviderId.Animeko }) },
            flow { emit(DanmakuFetcher(aniProvider).fetch(request)) },
            dandanplay,
        )
        var canCache: Boolean? = null
        updates.onEach { if (it.isNotEmpty()) send(it) }.buffer().collect { results ->
            if (results.none { it.providerId != DanmakuProviderId.Local && !it.isProvisional }) return@collect
            try {
                val enabled = canCache ?: cacheAllowed().also { canCache = it }
                if (enabled) {
                    if (results.first().providerId == DanmakuProviderId.Dandanplay) mappingCheck.value?.join()
                    saveToLocal(request.subjectId, request.episodeId, results, isAutomatic = true)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.error(e) { "Failed to cache danmaku" }
            }
        }
    }

    fun cacheDanmakuIfNeeded(request: DanmakuFetchRequest) = backgroundScope.launch {
        if (shouldCache(request.subjectId, request.episodeId)) {
            fetchUpdates(request, cacheAllowed = { true }).collect {}
        }
    }

    fun cacheDanmakuIfNeeded(
        subjectId: Int,
        episodeId: Int,
        list: List<DanmakuFetchResult>,
        isAutomatic: Boolean = true,
    ) = backgroundScope.launch {
        if (shouldCache(subjectId, episodeId)) {
            saveToLocal(subjectId, episodeId, list, isAutomatic)
        }
    }

    fun deleteDanmakuIfDontNeeded(subjectId: Int, episodeId: Int) = backgroundScope.launch {
        if (!shouldCache(subjectId, episodeId)) {
            logger.info { "deleteBySubjectAndEpisode, subjectId: $subjectId, episodeId: $episodeId" }
            danmakuDao.deleteBySubjectAndEpisode(subjectId, episodeId)
        }
    }

    private suspend fun saveToLocal(
        subjectId: Int,
        episodeId: Int,
        list: List<DanmakuFetchResult>,
        isAutomatic: Boolean,
    ) {
        val (filtered, ordinary) = list.filter {
            !it.isProvisional && it.providerId != DanmakuProviderId.Local && it.matchInfo.method !is DanmakuMatchMethod.NoMatch
        }.partition { it.filteredDandanplayEpisodeId != null }
        if (filtered.isNotEmpty()) {
            localProvider.saveFilteredDandanplay(subjectId, episodeId, filtered, isAutomatic)
        }
        // 普通缓存只按当前番剧和剧集索引，手选的其他剧集只能按弹弹play ID 保存过滤池。
        val successful = if (isAutomatic) ordinary else ordinary.filterNot { it.providerId == DanmakuProviderId.Dandanplay }
        if (successful.isEmpty()) return
        val services = buildSet {
            if (successful.any { it.providerId == DanmakuProviderId.Animeko }) add(DanmakuServiceId.Animeko)
            if (successful.any { it.providerId == DanmakuProviderId.Dandanplay }) {
                addAll(
                    listOf(
                        DanmakuServiceId.Dandanplay, DanmakuServiceId.Bilibili, DanmakuServiceId.Baha,
                        DanmakuServiceId.AcFun, DanmakuServiceId.Tucao,
                    ),
                )
            }
        }
        danmakuDao.replaceSources(
            subjectId, episodeId, services,
            successful.flatMap { it.toEntityList(subjectId, episodeId) },
        )
    }

    /**
     * 是否需要缓存这个剧集的弹幕到本地.
     * 
     * * 如果 strategy 不是 [DanmakuCacheStrategy.DON_NOT_CACHE], 只要有对应的 [MediaCache] 就一定缓存.
     * * 如果 strategy 是 [DanmakuCacheStrategy.CACHE_ON_MEDIA_CACHE], 只考虑是否有 [MediaCache].
     * * 如果 strategy 是 [DanmakuCacheStrategy.CACHE_ON_COLLECTION_DOING_MEDIA_PLAY], 不仅要考虑 [MediaCache], 还要考虑 [UnifiedCollectionType].
     */
    private suspend fun shouldCache(subjectId: Int, episodeId: Int): Boolean {
        val strategy = settingsRepository.mediaCacheSettings.flow.first().danmakuCacheStrategy
        val hasMediaCache = getMediaCacheUseCase(subjectId, episodeId).isNotEmpty()
        val isCollectionDoing = getSubjectEpisodeInfoBundleFlowUseCase(
            flowOf(GetSubjectEpisodeInfoBundleFlowUseCase.SubjectIdAndEpisodeId(subjectId, episodeId)),
        ).first().subjectCollectionInfo.collectionType == UnifiedCollectionType.DOING

        logger.debug {
            "shouldCache, subjectId: ${subjectId}, episodeId: ${episodeId}, strategy: $strategy, " +
                    "hasMediaCache: $hasMediaCache, isCollectionDoing: $isCollectionDoing"
        }

        return when (strategy) {
            DanmakuCacheStrategy.DON_NOT_CACHE -> false
            DanmakuCacheStrategy.CACHE_ON_MEDIA_CACHE -> hasMediaCache
            DanmakuCacheStrategy.CACHE_ON_COLLECTION_DOING_MEDIA_PLAY -> hasMediaCache || isCollectionDoing
        }
    }

    suspend fun post(
        episodeId: Int,
        danmaku: DanmakuContent
    ): DanmakuInfo {
        return try {
            sender.send(episodeId, danmaku)
        } catch (e: SendDanmakuException) {
            throw e
        } catch (e: Throwable) {
            throw RepositoryException.wrapOrThrowCancellation(e)
        }
    }

    private fun DanmakuFetchResult.toEntityList(subjectId: Int, episodeId: Int): List<DanmakuEntity> {
        return list.map {
            DanmakuEntity(
                id = it.id,
                subjectId = subjectId,
                episodeId = episodeId,
                serviceId = it.serviceId,
                presentationServiceId = matchInfo.serviceId,
                senderId = it.senderId,
                content = it.content,
                quality = it.quality,
            )
        }
    }


    companion object {
        private val logger = logger<DanmakuRepository>()
    }
}


class DanmakuFetcher(
    private val provider: DanmakuProvider
) {
    suspend fun fetch(
        request: DanmakuFetchRequest
    ): List<DanmakuFetchResult> {
        return flow {
            emit(
                withTimeout(60.seconds) {
                    provider.fetchAutomatic(request)
                },
            )
        }.retry(1) {
            if (it is CancellationException && !currentCoroutineContext().isActive) {
                // collector was cancelled
                return@retry false
            }
            logger.error(it) { "Failed to fetch danmaku from service '${provider.mainServiceId}'" }
            true
        }.catch {
            emit(
                listOf(
                    DanmakuFetchResult.noMatch(provider.providerId, provider.mainServiceId),
                ),
            )// 忽略错误, 否则一个源炸了会导致所有弹幕都不发射了
            // 必须要 emit 一个, 否则下面 .first 会出错
        }.first()
    }

    val providerId get() = provider.providerId
    val supportsInteractiveMatching get() = provider is MatchingDanmakuProvider

    fun startInteractiveMatch(): MatchingDanmakuProvider {
        check(provider is MatchingDanmakuProvider) {
            "Provider $provider does not support interactive matching"
        }
        return provider
    }

    private companion object {
        private val logger = logger<DanmakuFetcher>()
    }
}

///**
// * 手动选择弹幕条目的会话.
// *
// * This is not thread-safe.
// */
//class InteractiveDanmakuMatchSession(
//    private val provider: MatchingDanmakuProvider,
//    private val defaultDispatcher: CoroutineContext = Dispatchers.Default,
//) {
//    private val _subjectState = MutableStateFlow<SubjectState>(SubjectState.Waiting)
//    val subjectState = _subjectState.asStateFlow()
//    private val _episodeState = MutableStateFlow<EpisodeState>(EpisodeState.Waiting)
//    val episodeState = _episodeState.asStateFlow()
//
//    suspend fun setSubjectName(name: String) {
//        withContext(defaultDispatcher) {
//            _subjectState.value = SubjectState.Fetching(name)
//            try {
//                val subjects = provider.fetchSubjectList(name)
//                _subjectState.value = SubjectState.Success(subjects)
//            } catch (e: CancellationException) {
//                _subjectState.value = SubjectState.Waiting
//                throw e
//            } catch (e: Throwable) {
//                _subjectState.value = SubjectState.Failed(e)
//            }
//        }
//    }
//
//    fun dismissSubject() {
//        _subjectState.value = SubjectState.Waiting
//    }
//
//    suspend fun setEpisodeName(subject: DanmakuSubject) {
//        withContext(defaultDispatcher) {
//            _episodeState.value = EpisodeState.Fetching
//            try {
//                val episodes = provider.fetchEpisodeList(subject)
//                _episodeState.value = EpisodeState.Success(episodes)
//            } catch (e: CancellationException) {
//                _episodeState.value = EpisodeState.Waiting
//                throw e
//            } catch (e: Throwable) {
//                _episodeState.value = EpisodeState.Failed(e)
//            }
//        }
//    }
//
//    fun dismissEpisode() {
//        _episodeState.value = EpisodeState.Waiting
//    }
//
//    sealed class SubjectState {
//        data object Waiting : SubjectState()
//
//        data class Fetching(
//            val query: String,
//        ) : SubjectState()
//
//        data class Success(
//            val subjects: List<DanmakuSubject>,
//        ) : SubjectState()
//
//        data class Failed(
//            val error: Throwable,
//        ) : SubjectState()
//    }
//
//    sealed class EpisodeState {
//        data object Waiting : EpisodeState()
//
//        data object Fetching : EpisodeState()
//
//        data class Success(
//            val episodes: List<DanmakuEpisode>,
//        ) : EpisodeState()
//
//        data class Failed(
//            val error: Throwable,
//        ) : EpisodeState()
//    }
//}
//
//@Immutable
//data class InteractiveDanmakuMatchSessionPresentation(
//    val showInputQuery: Boolean,
//    val showSelectSubjects: Boolean,
//    val subjects: List<DanmakuSubject>,
//    val showSelectEpisodes: Boolean,
//    val episodes: List<DanmakuEpisode>,
//    val showSearching: Boolean,
//
//    val error: Throwable?,
//)
//
//class InteractiveDanmakuMatchSessionPresenter(
//    private val session: InteractiveDanmakuMatchSession,
//) {
//    suspend fun setQuery(name: String) {
//        session.setSubjectName(name)
//    }
//
//    fun dismissError() {
//        session.dismissSubject()
//        session.dismissEpisode()
//    }
//
//    val presentationFlow = combine(
//        session.subjectState,
//        session.episodeState,
//    ) { subjectState, episodeState ->
//        val showInputQuery = subjectState is InteractiveDanmakuMatchSession.SubjectState.Waiting
//        val showSelectSubjects = subjectState is InteractiveDanmakuMatchSession.SubjectState.Success
//        val subjects = (subjectState as? InteractiveDanmakuMatchSession.SubjectState.Success)?.subjects ?: emptyList()
//        val showSelectEpisodes = episodeState is InteractiveDanmakuMatchSession.EpisodeState.Success
//        val episodes = (episodeState as? InteractiveDanmakuMatchSession.EpisodeState.Success)?.episodes ?: emptyList()
//        val showSearching = subjectState is InteractiveDanmakuMatchSession.SubjectState.Fetching ||
//                episodeState is InteractiveDanmakuMatchSession.EpisodeState.Fetching
//
//        val error = when {
//            subjectState is InteractiveDanmakuMatchSession.SubjectState.Failed -> subjectState.error
//            episodeState is InteractiveDanmakuMatchSession.EpisodeState.Failed -> episodeState.error
//            else -> null
//        }
//
//        InteractiveDanmakuMatchSessionPresentation(
//            showInputQuery,
//            showSelectSubjects,
//            subjects,
//            showSelectEpisodes,
//            episodes,
//            showSearching,
//            error,
//        )
//    }.shareIn(CoroutineScope(Dispatchers.Default), started = SharingStarted.WhileSubscribed(), replay = 1)
//}
