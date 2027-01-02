/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.fetch

import io.ktor.client.plugins.ServerResponseException
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.io.IOException
import me.him188.ani.app.data.models.episode.EpisodeInfo
import me.him188.ani.app.data.models.episode.displayName
import me.him188.ani.app.data.models.subject.SubjectInfo
import me.him188.ani.app.data.models.subject.SubjectSeriesInfo
import me.him188.ani.app.data.models.subject.nameCnOrName
import me.him188.ani.app.data.repository.RepositoryAuthorizationException
import me.him188.ani.app.data.repository.RepositoryException
import me.him188.ani.app.data.repository.RepositoryNetworkException
import me.him188.ani.app.data.repository.RepositoryRateLimitedException
import me.him188.ani.app.data.repository.RepositoryRequestError
import me.him188.ani.app.data.repository.RepositoryServiceUnavailableException
import me.him188.ani.app.data.repository.RepositoryUnknownException
import me.him188.ani.app.domain.mediasource.instance.MediaSourceInstance
import me.him188.ani.app.domain.mediasource.web.BlockReason
import me.him188.ani.app.domain.mediasource.web.BlockedException
import me.him188.ani.app.platform.currentAniBuildConfig
import me.him188.ani.datasources.api.Media
import me.him188.ani.datasources.api.paging.SizedSource
import me.him188.ani.datasources.api.source.MediaFetchRequest
import me.him188.ani.datasources.api.source.MediaMatch
import me.him188.ani.datasources.api.source.MediaSource
import me.him188.ani.datasources.api.source.MediaSourceInfo
import me.him188.ani.datasources.api.source.MediaSourceKind
import me.him188.ani.datasources.api.source.toStringMultiline
import me.him188.ani.utils.coroutines.cancellableCoroutineScope
import me.him188.ani.utils.coroutines.flows.flowOfEmptyList
import me.him188.ani.utils.logging.error
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.warn
import me.him188.ani.utils.platform.collections.EnumMap
import me.him188.ani.utils.platform.collections.ImmutableEnumMap
import me.him188.ani.utils.platform.currentTimeMillis
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.Duration.Companion.seconds

private val DEFAULT_RATE_LIMIT_RETRY_DELAY = 30.seconds

/**
 * [MediaFetcher], 为支持从多个 [MediaSource] 并行获取 [Media] 的综合查询工具.
 *
 * 封装了获取查询进度, 重试失败的查询, 以及合并结果等功能.
 *
 * @see MediaSourceMediaFetcher
 */
interface MediaFetcher {
    /**
     * 创建一个惰性查询会话, 从多个 [MediaSource] 并行获取 [Media].
     *
     * 查询仅在 [MediaFetchSession.cumulativeResults] 被 collect 时开始.
     *
     * @param flowContext 传递给 [MediaFetchSession] 的 flow 的 context. (用于 [Flow.flowOn].) 将会与 [MediaSourceMediaFetcher.flowContext] 叠加.
     * @see MediaFetchRequest.Companion.create
     */
    fun newSession(
        request: MediaFetchRequest,
        flowContext: CoroutineContext = EmptyCoroutineContext
    ): MediaFetchSession {
        return newSession(flowOf(request), flowContext)
    }

    /**
     * 创建一个惰性查询会话, 从多个 [MediaSource] 并行获取 [Media].
     *
     * 查询仅在 [MediaFetchSession.cumulativeResults] 被 collect 时开始.
     *
     * @param requestLazy 用于动态请求的 [MediaFetchRequest] 流. 只有第一个元素会被使用.
     *
     * @param flowContext 传递给 [MediaFetchSession] 的 flow 的 context. (用于 [Flow.flowOn].) 将会与 [MediaSourceMediaFetcher.flowContext] 叠加.
     *
     * @see MediaFetchRequest.Companion.create
     */
    fun newSession(
        requestLazy: Flow<MediaFetchRequest>,
        flowContext: CoroutineContext = EmptyCoroutineContext,
    ): MediaFetchSession
}

/**
 * 根据 [SubjectInfo] 和 [EpisodeInfo] 创建一个 [MediaFetchRequest].
 *
 * @param episode 当前剧集, 仅作提示.
 * @param episodes 条目的全部剧集, 按剧集顺序; 数据源用它做序号映射与缓存陈旧判定.
 * @param seriesInfo 系列信息, 用于推导回退搜索关键词 ([computeFallbackSearchKeywords]). 未知时只能从条目自己的名字推导.
 */
fun MediaFetchRequest.Companion.create(
    subject: SubjectInfo,
    episode: EpisodeInfo,
    episodes: List<EpisodeInfo> = emptyList(),
    seriesInfo: SubjectSeriesInfo? = null,
): MediaFetchRequest {
    return MediaFetchRequest(
        subjectId = subject.subjectId.toString(),
        episodeId = episode.episodeId.toString(),
        subjectNameCN = subject.nameCnOrName,
        subjectNames = subject.allNames,
        episodeSort = episode.sort,
        episodeName = episode.displayName,
        episodeEp = episode.ep,
        episodes = episodes.map {
            MediaFetchRequest.Episode(
                episodeId = it.episodeId.toString(),
                sort = it.sort,
                ep = it.ep,
                name = it.displayName,
                airDate = it.airDate,
            )
        },
        fallbackSearchKeywords = computeFallbackSearchKeywords(
            subject.allNames,
            seriesInfo?.seriesSubjectNamesWithoutSelf.orEmpty(),
        ),
        sourceNames = subject.sourceNames,
    )
}

class MediaFetcherConfig(
    val enableBTFetcher: Boolean
) { // 战未来
    companion object {
        val Default = MediaFetcherConfig(true)
    }
}

/**
 * 一个 [MediaFetcher] 的实现, 从多个 [MediaSource] 并行[查询][MediaSource.fetch].
 *
 * @param configProvider 配置每一个 [MediaFetchSession]. 会在创建 [MediaFetchSession] 时调用.
 * @param flowContext 传递给 [MediaFetchSession] 的 flow 的 context. (用于 [Flow.flowOn].)
 */
class MediaSourceMediaFetcher(
    private val configProvider: () -> MediaFetcherConfig,
    private val mediaSources: List<MediaSourceInstance>,
    private val flowContext: CoroutineContext = Dispatchers.Default,
) : MediaFetcher {
    private inner class MediaSourceResultImpl(
        override val instanceId: String,
        override val mediaSourceId: String,
        override val sourceInfo: MediaSourceInfo,
        override val kind: MediaSourceKind,
        private val config: MediaFetcherConfig,
        val disabled: Boolean,
        fetch: suspend () -> SizedSource<MediaMatch>,
        private val flowContext: CoroutineContext,
    ) : MediaSourceFetchResult, SynchronizedObject() {
        /**
         * 为了确保线程安全, 对 [state] 的写入必须谨慎.
         *
         * [state] 只能在 [results] 的 flow 里, 或者在 [restart] 中修改.
         */
        override val state: MutableStateFlow<MediaSourceFetchState> =
            MutableStateFlow(if (disabled) MediaSourceFetchState.Disabled else MediaSourceFetchState.Idle)
        private val restartCount = MutableStateFlow(0) // 只能在 [restart] 内修改

        override val searchStats: MutableStateFlow<MediaSourceSearchStats?> = MutableStateFlow(null)

        /**
         * 数据源在 [results] 的收集上下文里报告每个关键词是否命中搜索缓存.
         */
        private val telemetry = MediaSourceFetchTelemetry { _, cacheHit ->
            searchStats.update { stats ->
                val current = stats ?: MediaSourceSearchStats()
                if (cacheHit) current.copy(cacheHits = current.cacheHits + 1)
                else current.copy(onlineSearches = current.onlineSearches + 1)
            }
        }

        override val results by lazy {
            restartCount.flatMapLatest { restartCount ->

                state.value.let { currentState ->
                    // 注意, 读 state 可能是线程不安全的, 因此检查一次 coroutine cancellation.
                    // 因为 [results] flow 被 share, 只有可能有一个协程在执行本代码, 相当于拥有 mutual exclusion.
                    // [state] 还能在 [restart] 中修改, 但 [restart] 在修改 [state] 之后一定会操作 [restartCount], 
                    // 导致本 flow 被 cancel ([flatMapLatest]).
                    currentCoroutineContext().ensureActive()

                    // 此时的 currentState 是可信的

                    if (restartCount == 0 && currentState is MediaSourceFetchState.Disabled)
                        return@flatMapLatest flowOf(FetchUpdate.Results(restartCount, emptyList())) // 禁用的数据源, 第一次查询给空列表, 必须要 restart 才能发起查询

                    val lastRestartCount = when (currentState) {
                        is MediaSourceFetchState.Completed -> currentState.id
                        else -> -1
                    }
                    if (lastRestartCount == restartCount) {
                        // 这个 [restartCount] 已经跑过一次了, 不要重复跑
                        return@flatMapLatest emptyFlow() // 返回空 flow, 复用 replayCache
                    }
                }

                var terminalState: MediaSourceFetchState.Completed? = null
                channelFlow<Media> {
                    try {
                        fetch().results.collect { send(it.media) }
                    } catch (e: Exception) {
                        currentCoroutineContext().ensureActive()
                        // 让下游读完已发送的资源后再收到异常. 生产协程直接抛出异常会取消
                        // 正在挂起的下游 emit, 此时 Flow.catch 会把异常继续抛给 shareIn.
                        close(e)
                    }
                }
                    .onStart {
                        searchStats.value = null
                        state.value = MediaSourceFetchState.Working
                    }
                    .catch { exception ->
                        terminalState = when {
                            exception is BlockedException -> when (val reason = exception.reason) {
                                is BlockReason.Captcha -> MediaSourceFetchState.CaptchaRequired(
                                    exception.request,
                                    restartCount,
                                )

                                is BlockReason.RateLimited -> MediaSourceFetchState.RateLimited(
                                    retryAt = currentTimeMillis() +
                                            (reason.retryAfter ?: DEFAULT_RATE_LIMIT_RETRY_DELAY).inWholeMilliseconds,
                                    id = restartCount,
                                )

                                else -> MediaSourceFetchState.Failed(exception, restartCount)
                            }

                            else -> MediaSourceFetchState.Failed(exception, restartCount)
                        }
                        logUpstreamException(exception)
                    }
                    .runningFold(emptyList<Media>()) { acc, list ->
                        acc + list
                    }
                    .map<List<Media>, FetchUpdate> { list ->
                        FetchUpdate.Results(restartCount, list.distinctBy { it.mediaId })
                    }
                    .onStart {
                        // 启动时 emit emptyList, 更新 replayCache 为 empty. 
                        // 这是为了处理 cancellation. 如果 results collect 在 emit 第一个 list 之前就被 cancel, 就会记忆一个 MediaSourceFetchState.Failed, 并且下次重新 collect 也不会重试.
                        emit(FetchUpdate.Results(restartCount, emptyList()))
                    }
                    .onCompletion { exception ->
                        if (exception == null) {
                            // flatMapLatest buffers its output. Publish the terminal state only after
                            // all preceding results have reached shareIn, including partial failures.
                            emit(FetchUpdate.Completed(terminalState ?: MediaSourceFetchState.Succeed(restartCount)))
                        } else {
                            synchronized(this@MediaSourceResultImpl) {
                                // Cancellation of an old run must not terminate a restarted query.
                                if (this@MediaSourceResultImpl.restartCount.value == restartCount &&
                                    state.value !is MediaSourceFetchState.Completed
                                ) {
                                    state.value = MediaSourceFetchState.Abandoned(exception, restartCount)
                                }
                            }
                            if (exception !is CancellationException) {
                                logger.error(exception) { "Failed to fetch media from $mediaSourceId due to downstream error" }
                            }
                        }
                    }
            }.transform { update ->
                currentCoroutineContext().ensureActive()
                if (update.generation != restartCount.value) return@transform
                when (update) {
                    is FetchUpdate.Results -> emit(update.results)
                    is FetchUpdate.Completed -> {
                        // This transform runs on the shareIn collector side of flatMapLatest's buffer.
                        // Earlier emits have updated replay before a terminal state becomes visible.
                        val published = synchronized(this@MediaSourceResultImpl) {
                            if (update.generation != restartCount.value) false else {
                                if (update.state is MediaSourceFetchState.Succeed) rateLimitAutoRestartBudget = 1
                                state.value = update.state
                                true
                            }
                        }
                        if (published && update.state is MediaSourceFetchState.RateLimited && state.value == update.state) {
                            scheduleRateLimitAutoRestart(update.state)
                        }
                    }
                }
            }.shareIn(
                // 数据源的搜索在这个作用域里执行; telemetry 随上下文传给它, 用于报告搜索缓存命中.
                CoroutineScope(flowContext + telemetry), replay = 1, started = SharingStarted.WhileSubscribed(),
            ).onCompletion {
                if (it == null)
                    logger.error { "results is completed normally, however it shouldn't" }
            }
        }

        private fun logUpstreamException(exception: Throwable) {
            when (exception) {
                is ServerResponseException -> {
                    logger.warn { "Failed to fetch media from ${sourceInfo.displayName} due to ${exception.response.status}" }
                }

                is IOException -> {
                    logger.warn { "Failed to fetch media from ${sourceInfo.displayName} due to network error" }
                }

                is BlockedException -> {
                    logger.warn { "Failed to fetch media from ${sourceInfo.displayName} due to blocked: ${exception.reason}" }
                }

                is CancellationException -> {
                    logger.warn { "Failed to fetch media from ${sourceInfo.displayName} due to CancellationException" }
                }

                is RepositoryException -> {
                    when (exception) {
                        is RepositoryAuthorizationException -> {
                            logger.warn { "Failed to fetch media from ${sourceInfo.displayName} due to forbidden" }
                        }

                        is RepositoryNetworkException -> {
                            logger.warn { "Failed to fetch media from ${sourceInfo.displayName} due to network error" }
                        }

                        is RepositoryRateLimitedException -> {
                            logger.warn { "Failed to fetch media from ${sourceInfo.displayName} due to rate limited" }
                        }

                        is RepositoryServiceUnavailableException -> {
                            logger.warn { "Failed to fetch media from ${sourceInfo.displayName} due to service unavailable" }
                        }

                        is RepositoryUnknownException -> {
                            logger.error(exception) { "Failed to fetch media from ${sourceInfo.displayName} due to unknown error" }
                        }

                        is RepositoryRequestError -> {
                            logger.warn { "Failed to fetch media from ${sourceInfo.displayName} due to request error: ${exception.localizedMessage}" }
                        }
                    }
                }

                else -> {
                    logger.error(exception) { "Failed to fetch media from ${sourceInfo.displayName} due to upstream error" }
                }
            }
        }

        // 限流自动重试: 到点自动 restart 一次. 若重试后仍被限流则不再自动重试, 等待用户手动操作.
        private var rateLimitAutoRestartBudget = 1

        private fun scheduleRateLimitAutoRestart(rateLimited: MediaSourceFetchState.RateLimited) {
            val allowed = synchronized(this) {
                if (rateLimitAutoRestartBudget <= 0) {
                    false
                } else {
                    rateLimitAutoRestartBudget--
                    true
                }
            }
            if (!allowed) return
            CoroutineScope(flowContext).launch {
                delay((rateLimited.retryAt - currentTimeMillis()).coerceAtLeast(0))
                if (state.value == rateLimited) {
                    restart()
                }
            }
        }

        override fun restart() {
            // 不允许同时调用 restart
            synchronized(this) {
                while (true) {
                    when (val value = state.value) {
                        is MediaSourceFetchState.Completed,
                        MediaSourceFetchState.Disabled -> {
                            restartCount.value += 1
                            // 必须使用 CAS
                            // 如果 [results] 现在有人 collect, [state] 可能会被变更. 
                            // 我们只需要在它没有被其他人修改的时候, 把它修改为 [Idle].
                            if (state.compareAndSet(value, MediaSourceFetchState.Idle)) {
                                break
                            }
                            // Ok if we lost race - the [results] must be running
                        }

                        MediaSourceFetchState.Idle,
                        MediaSourceFetchState.Working -> {
                            break
                        }
                    }
                }
            }
        }

        override fun enable() {
            while (true) {
                val value = state.value
                if (value == MediaSourceFetchState.Disabled) {
                    if (restartCount.compareAndSet(0, 1)) { // 非 0 表示有人已经 [restart] 过了
                        state.compareAndSet(value, MediaSourceFetchState.Idle)
                        break
                    }
                } else {
                    break
                }
            }
        }
    }

    private inner class MediaFetchSessionImpl(
        request: Flow<MediaFetchRequest>,
        private val config: MediaFetcherConfig,
        private val flowContext: CoroutineContext,
    ) : MediaFetchSession {
        private val initialFetchRequest: Flow<MediaFetchRequest> =
            request.take(1) // 只采用第一个, as per described in [fetch]
                .onEach {
                    logger.info { "MediaFetchSessionImpl pagedSources creating, request: \n${it.toStringMultiline()}" }
                }
                .shareIn(CoroutineScope(flowContext), started = SharingStarted.Lazily, replay = 1) // only 
                .take(1) // 只采用 replayCache, 让后面 flow 能完结

        private val overrideFetchRequest = MutableStateFlow<MediaFetchRequest?>(null)

        override val latestRequest: Flow<MediaFetchRequest> =
            combine(initialFetchRequest, overrideFetchRequest) { initial, override ->
                override ?: initial
            }
        override val request: Flow<MediaFetchRequest> = latestRequest.take(1) // 否则会一直显示加载

        override val mediaSourceResults: List<MediaSourceFetchResult> = mediaSources
            .filter {
                if (config.enableBTFetcher) true else it.source.kind != MediaSourceKind.BitTorrent
            }
            .map { instance ->
                MediaSourceResultImpl(
                    instanceId = instance.instanceId,
                    mediaSourceId = instance.source.mediaSourceId,
                    sourceInfo = instance.source.info,
                    kind = instance.source.kind,
                    config = config,
                    disabled = !instance.isEnabled,
                    fetch = { instance.source.fetch(this.request.first()) },
                    flowContext = flowContext,
                )
            }

        override val cumulativeResults: Flow<List<Media>> = kotlin.run {
            if (mediaSourceResults.isEmpty()) {
                return@run flowOfEmptyList()
            }
            combine(mediaSourceResults.map { it.results }) { lists ->
                lists.asSequence().flatten().toList()
            }.map { list ->
                list.distinctBy { it.mediaId } // distinct globally by id, just to be safe
            }.flowOn(flowContext)
                .run {
                    if (currentAniBuildConfig.isDebug && ENABLE_WATCHDOG) {
                        flow {
                            cancellableCoroutineScope {
                                val watchdog = launch {
                                    while (true) {
                                        delay(2000)
                                        logger.info {
                                            val states = mediaSourceResults.map { it.state.value }
                                            "cumulativeResults is still being collected, states=$states"
                                        }
                                    }
                                }
                                collect { emit(it) }
                                watchdog.cancel()
                            }
                        }
                    } else {
                        this
                    }
                }.onCompletion {
                    if (it == null)
                        logger.error { "cumulativeResults is completed normally, however it shouldn't" }
                }
        }

        override val hasCompleted = if (mediaSourceResults.isEmpty()) {
            flowOf(CompletedConditions.AllCompleted)
        } else {
            combine(mediaSourceResults.map { it.state }) {
                val pairs = mediaSourceResults.groupBy { it.kind }.mapValues { results ->
                    val states = results.value.map { it.state }
                    when {
                        // 该类型数据源全部禁用时返回 null，如果返回 false 会导致 awaitCompletion 无法结束
                        states.all { it.value is MediaSourceFetchState.Disabled } -> null
                        states.all { it.value is MediaSourceFetchState.Completed || it.value is MediaSourceFetchState.Disabled } -> true
                        else -> false
                    }
                }
                CompletedConditions(
                    ImmutableEnumMap<MediaSourceKind, _> { kind ->
                        pairs[kind]
                    },
                )
            }.flowOn(flowContext)
        }

        override fun setFetchRequest(request: MediaFetchRequest) {
            if (request == overrideFetchRequest.value) {
                return
            }
            overrideFetchRequest.value = request
            restartAll()
        }
    }

    override fun newSession(
        requestLazy: Flow<MediaFetchRequest>,
        flowContext: CoroutineContext
    ): MediaFetchSession {
        return MediaFetchSessionImpl(requestLazy, configProvider(), this.flowContext + flowContext)
    }

    private companion object {
        private val logger = logger<MediaSourceMediaFetcher>()
        private const val ENABLE_WATCHDOG = false
    }
}

data class CompletedConditions(
    private val values: EnumMap<MediaSourceKind, Boolean?>
) {
    fun allCompleted() = values.values.all { it ?: true }

    operator fun get(kind: MediaSourceKind): Boolean? = try {
        values[kind]
    } catch (e: NoSuchElementException) {
        null
    }

    companion object {
        val AllCompleted = CompletedConditions(
            ImmutableEnumMap { true },
        )
    }
}

/** Ordered updates crossing flatMapLatest's buffer before entering the shared result cache. */
private sealed interface FetchUpdate {
    val generation: Int

    data class Results(override val generation: Int, val results: List<Media>) : FetchUpdate
    data class Completed(val state: MediaSourceFetchState.Completed) : FetchUpdate {
        override val generation: Int get() = state.id
    }
}

/**
 * 用户在查询请求编辑器里改了当前集的集数时, 选择器按改后的集数匹配 (站点集数与 Bangumi 对不上时的修正手段).
 * 请求里的集数只对请求指向的那一集生效 (查询会话按条目共用).
 */
internal fun EpisodeInfo.withRequestedNumbers(request: MediaFetchRequest): EpisodeInfo {
    if (request.episodeId != episodeId.toString()) return this
    if (request.episodeSort == sort && request.episodeEp == ep) return this
    return copy(sort = request.episodeSort, ep = request.episodeEp)
}
