/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.danmaku.dandanplay

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.DanmakuServiceId
import me.him188.ani.danmaku.api.provider.DanmakuEpisode
import me.him188.ani.danmaku.api.provider.DanmakuEpisodeWithSubject
import me.him188.ani.danmaku.api.provider.DanmakuFetchRequest
import me.him188.ani.danmaku.api.provider.DanmakuFetchResult
import me.him188.ani.danmaku.api.provider.DanmakuMatchInfo
import me.him188.ani.danmaku.api.provider.DanmakuMatchMethod
import me.him188.ani.danmaku.api.provider.DanmakuMatcher
import me.him188.ani.danmaku.api.provider.DanmakuMatchers
import me.him188.ani.danmaku.api.provider.DanmakuProviderId
import me.him188.ani.danmaku.api.provider.DanmakuSplitSeasonMatcher
import me.him188.ani.danmaku.api.provider.DanmakuSubject
import me.him188.ani.danmaku.api.provider.MatchingDanmakuProvider
import me.him188.ani.danmaku.dandanplay.data.SearchEpisodesAnime
import me.him188.ani.danmaku.dandanplay.data.toDanmakuOrNull
import me.him188.ani.datasources.api.EpisodeSort
import me.him188.ani.datasources.api.seasonMonth
import me.him188.ani.utils.coroutines.runCatchingCancellable
import me.him188.ani.utils.ktor.ScopedHttpClient
import me.him188.ani.utils.logging.error
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.thisLogger
import me.him188.ani.utils.logging.warn
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds

class DandanplayDanmakuProvider(
    dandanplayAppId: String,
    dandanplayAppSecret: String,
    client: ScopedHttpClient,
    private val defaultDispatcher: CoroutineContext = Dispatchers.Default,
    private val poolSource: DandanplayPoolSource? = null,
    private val getFilteredCacheById: suspend (Long) -> List<DanmakuFetchResult>? = { null },
) : MatchingDanmakuProvider {
    private val logger = thisLogger()
    override val providerId: DanmakuProviderId get() = DanmakuProviderId.Dandanplay
    override val mainServiceId: DanmakuServiceId get() = DanmakuServiceId.Dandanplay

    private val dandanplayClient = DandanplayClient(client, dandanplayAppId, dandanplayAppSecret)

    override suspend fun fetchAutomatic(
        request: DanmakuFetchRequest,
    ): List<DanmakuFetchResult> = fetchAutomaticUpdates(request).last()

    fun fetchAutomaticUpdates(
        request: DanmakuFetchRequest,
        cachedResults: suspend () -> List<DanmakuFetchResult>? = { null },
        fileMatchRequests: Flow<DanmakuFetchRequest> = flowOf(request),
        onServerEpisode: (Long) -> Unit = {},
    ): Flow<List<DanmakuFetchResult>> = channelFlow {
        val source = poolSource?.takeIf { it.enabled }
        val offline = if (source == null) launch {
            runCatchingCancellable { cachedResults() }.getOrNull()?.let { send(it) }
        } else null
        val exact = DanmakuMatchMethod.ExactId(request.subjectId, request.episodeId)
        val serverMatch = MutableStateFlow(DandanplayMapping())
        val primaryPool = async {
            val pool = runCatchingCancellable {
                source?.byEpisode(request.episodeId) { id ->
                    if (serverMatch.value.id != id) {
                        onServerEpisode(id)
                        serverMatch.value = DandanplayMapping(id)
                    }
                }
            }.getOrNull()
            // READY 由过滤池直接接管，避免同时唤醒直连或确认尚未核对的临时匹配。
            if (pool is DandanplayPoolResult.Ready) {
                if (pool.episodeId != serverMatch.value.id) onServerEpisode(pool.episodeId)
            } else {
                serverMatch.value = serverMatch.value.copy(settled = true)
            }
            pool
        }
        val titleMatcher = DanmakuMatchers.mostRelevant(
            request.subjectPrimaryName,
            "第${(request.episodeEp ?: request.episodeSort).toString().removePrefix("0")}话 ${request.episodeName}",
        )
        val byTitle = async(start = CoroutineStart.LAZY) { runCatchingCancellable { matchEpisode(request, titleMatcher) } }
        val directDeadline = launch { delay(2.seconds) }
        val changes = Channel<DanmakuFetchRequest>(Channel.CONFLATED)
        val firstFile = CompletableDeferred<DanmakuFetchRequest>()
        // 只有标题等匹配均失败时才订阅播放器。第一份文件信息供已在等待的匹配使用。
        val observeFiles = launch(start = CoroutineStart.LAZY) {
            try {
                fileMatchRequests.collect { file -> if (!firstFile.complete(file)) changes.send(file) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn(e) { "Could not read video file information" }
            } finally {
                firstFile.complete(request)
                changes.close()
            }
        }
        try {
            flow {
                emit(null)
                for (file in changes) emit(file)
            }.collectLatest { file ->
                supervisorScope {
                    val match = async(start = CoroutineStart.LAZY) {
                        byTitle.await().getOrThrow() ?: run {
                            observeFiles.start()
                            val media = file ?: firstFile.await()
                            runCatchingCancellable { matchFile(media, titleMatcher) }
                                .onFailure { logger.warn(it) { "Failed to match danmaku by file" } }.getOrNull()
                        }
                    }
                    try {
                        if (source == null) {
                            val episode = match.await()
                            val results = fetchDirect(episode)
                            if (episode != null) offline?.cancelAndJoin()
                            send(results)
                        } else {
                            dandanplayPoolUpdates(
                                cachedResults = cachedResults,
                                fetchPool = {
                                    when (val pool = primaryPool.await()) {
                                        is DandanplayPoolResult.Ready -> pool.toResults(exact)
                                        DandanplayPoolResult.Unmatched -> match.await()?.let { source.fetchMatchedPool(it) }
                                        null -> null
                                    }
                                },
                                awaitDirectDeadline = { directDeadline.join() },
                                serverEpisode = serverMatch,
                                directUpdates = directUpdates(match, serverMatch, exact),
                            ).collect { send(it) }
                        }
                        // 按集或标题确定的匹配与所选文件无关。
                        if (!firstFile.isCompleted || primaryPool.await() is DandanplayPoolResult.Ready ||
                            serverMatch.value.id != null
                        ) {
                            observeFiles.cancel()
                            changes.close()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        offline?.join()
                        if (!firstFile.isCompleted) throw e
                        logger.warn(e) { "Could not fetch danmaku for the selected file" }
                        send(listOf(DanmakuFetchResult.noMatch(providerId, mainServiceId)))
                    } finally {
                        match.cancel()
                    }
                }
            }
        } finally {
            directDeadline.cancel()
            observeFiles.cancel()
            byTitle.cancel()
        }
    }.flowOn(defaultDispatcher)

    private data class EpisodeMatch(val id: Long, val method: DanmakuMatchMethod)

    /** 直连可以先用本地匹配。服务端确认另一集时，取消旧请求并替换临时弹幕。 */
    private fun directUpdates(
        local: Deferred<EpisodeMatch?>,
        server: StateFlow<DandanplayMapping>,
        exact: DanmakuMatchMethod,
    ): Flow<List<DanmakuFetchResult>> = channelFlow {
        val firstMapping = async { server.first { it.id != null || it.settled } }
        val matches = flow {
            if (server.value.id == null && !server.value.settled) {
                select {
                    firstMapping.onJoin {}
                    local.onJoin {}
                }
            }
            if (server.value.id == null && !server.value.settled && local.isCompleted) {
                // 本地匹配失败时，仍可用随后到达的服务端映射。
                runCatchingCancellable { local.await() }.getOrNull()?.let { emit(it) }
            }
            var mapping = firstMapping.await()
            while (true) {
                emit(mapping.id?.let { EpisodeMatch(it, exact) } ?: local.await())
                if (mapping.settled) break
                mapping = server.first { it.settled || it.id != mapping.id }
            }
        }
        var hasProvisionalComments = false
        matches.distinctUntilChangedBy { it?.id }.collectLatest { match ->
            if (hasProvisionalComments) {
                // 先撤下错集弹幕，正确剧集的直连也可能耗时或失败。
                send(listOf(DanmakuFetchResult.noMatch(providerId, mainServiceId)))
            }
            hasProvisionalComments = false
            val result = runCatchingCancellable { fetchDirect(match) }
            val current = server.value
            if (result.isSuccess && !current.settled && (current.id == null || current.id == match?.id)) {
                val comments = result.getOrThrow()
                send(comments.map {
                    DanmakuFetchResult(
                        it.providerId, it.matchInfo, it.list,
                        directDandanplayEpisodeId = it.directDandanplayEpisodeId, isProvisional = true,
                    )
                })
                hasProvisionalComments = comments.any { it.list.isNotEmpty() }
            }
            val confirmed = server.first { it.settled || (it.id != null && it.id != match?.id) }
            if (confirmed.id == null || confirmed.id == match?.id) send(result.getOrThrow())
        }
    }

    private suspend fun DandanplayPoolSource.fetchMatchedPool(match: EpisodeMatch): List<DanmakuFetchResult>? =
        (byDandanplayEpisode(match.id) as? DandanplayPoolResult.Ready)?.toResults(match.method)

    private fun DandanplayPoolResult.Ready.toResults(method: DanmakuMatchMethod) =
        categorizeByService(items, method, episodeId)

    private fun categorizeByService(
        items: List<DanmakuInfo>,
        method: DanmakuMatchMethod,
        filteredEpisodeId: Long? = null,
        directEpisodeId: Long? = null,
    ): List<DanmakuFetchResult> {
        val groups = items.groupBy { it.serviceId }.toMutableMap()
        groups.getOrPut(DanmakuServiceId.Dandanplay) { emptyList() }
        return groups.map { (service, list) ->
            DanmakuFetchResult(
                providerId, DanmakuMatchInfo(service, list.size, method), list, filteredEpisodeId,
                directDandanplayEpisodeId = directEpisodeId,
            )
        }
    }

    private fun DanmakuInfo.withDirectOrigin(): DanmakuInfo = copy(
        serviceId = when {
            senderId.startsWith("[BiliBili]") -> DanmakuServiceId.Bilibili
            senderId.startsWith("[Acfun]") -> DanmakuServiceId.AcFun
            senderId.startsWith("[Tucao]") -> DanmakuServiceId.Tucao
            senderId.startsWith("[Gamer]", ignoreCase = true) ||
                    senderId.startsWith("[Gamers]", ignoreCase = true) ||
                    senderId.startsWith("[Baha]", ignoreCase = true) -> DanmakuServiceId.Baha

            else -> DanmakuServiceId.Dandanplay
        },
    )

    private suspend fun matchEpisode(
        request: DanmakuFetchRequest,
        matcher: DanmakuMatcher,
    ): EpisodeMatch? {
        // 获取剧集流程:
        //
        // 1. 用 Bangumi subject id 请求弹弹 Play 的 Bangumi.tv 映射接口
        // 2. 若失败且当前条目是拆分季的后半, 用前面各段的 subject id 请求映射接口
        // 3. 若失败, 获取该番剧所属季度的所有番的名字, 匹配 bangumi 条目所有别名
        // 4. 若失败, 用番剧名字搜索, 匹配 bangumi 条目所有别名
        // 5. 如果按别名精准匹配到了, 那就获取该番的所有剧集
        // 6. 如果没有, 那就提交条目名字给弹弹直接让弹弹获取相关剧集 (很不准)
        //
        // 匹配剧集流程:
        // 1. 用剧集标题精确匹配
        // 2. 用剧集在系列中的序号 (sort) 匹配
        // 3. 用剧集在当前季度中的序号 (ep) 匹配
        // 4. 用剧集名字模糊匹配
        //
        // 拆分季的后半不用 2-4, 按季内序号匹配, 见 [tryMatchSplitSeasonEpisodes].

        val bgmtvEpisodes = getEpisodesByBgmtvSubjectIdOrNull(request.subjectId, request.subjectPrimaryName)
        tryMatchEpisodes(request, bgmtvEpisodes, matcher, mappedToSelf = true)?.let { return it }

        // 弹弹常把拆分季合成一部番剧, 只关联到第一段的条目
        request.splitSeason?.previousPartSubjectIds?.forEach { subjectId ->
            val episodes = getEpisodesByBgmtvSubjectIdOrNull(subjectId, fallbackSubjectName = null)
            tryMatchEpisodes(request, episodes, matcher)?.let { return it }
        }

        val episodes: List<DanmakuEpisodeWithSubject>? =
            runCatching { getEpisodesByExactSubjectMatch(request) }
                .onFailure {
                    if (it is CancellationException) throw it
                    logger.error(it) { "Failed to fetch episodes by exact match" }
                }.getOrNull()
                ?: runCatching {
                    getEpisodesByFuzzyEpisodeSearch(request)
                }.onFailure {
                    if (it is CancellationException) throw it
                    logger.error(it) { "Failed to fetch episodes by fuzzy search" }
                }.getOrNull()
        tryMatchEpisodes(request, episodes, matcher)?.let { return it }

        return null
    }

    private suspend fun matchFile(media: DanmakuFetchRequest, matcher: DanmakuMatcher): EpisodeMatch? {
        media.filename?.let { filename ->
            val resp = dandanplayClient.matchVideo(
                filename = filename,
                fileHash = media.fileHash,
                fileSize = media.fileSize,
                videoDuration = media.videoDuration,
            )
            if (!resp.success) {
                logger.warn {
                    "Dandanplay file match failed for '$filename', " +
                            "errorCode=${resp.errorCode}, errorMessage=${resp.errorMessage}"
                }
                return null
            }
            val matches = resp.matches.orEmpty()
            val match = if (resp.isMatched) {
                matches.firstOrNull() ?: return null
            } else if (media.splitSeason != null) {
                // 拆分季的后半按集名模糊匹配会选到合并番剧上前半的同号集
                return null
            } else {
                matcher.match(
                    matches.map {
                        DanmakuEpisodeWithSubject(
                            it.episodeId.toString(),
                            it.animeTitle.orEmpty(),
                            it.episodeTitle.orEmpty(),
                            null,
                        )
                    },
                )?.let { match ->
                    matches.first { it.episodeId.toString() == match.id }
                } ?: return null
            }
            logger.info { "Best match by file match: ${match.animeTitle} - ${match.episodeTitle}" }
            val episodeId = match.episodeId
            return EpisodeMatch(
                episodeId,
                DanmakuMatchMethod.Fuzzy(match.animeTitle.orEmpty(), match.episodeTitle.orEmpty()),
            )
        }
        return null
    }

    /**
     * @param mappedToSelf 弹弹把 [episodes] 所在的番剧关联到了当前条目.
     */
    private fun tryMatchEpisodes(
        request: DanmakuFetchRequest,
        episodes: List<DanmakuEpisodeWithSubject>?,
        matcher: DanmakuMatcher,
        mappedToSelf: Boolean = false,
    ): EpisodeMatch? {
        if (episodes == null) return null
        request.splitSeason?.let { return tryMatchSplitSeasonEpisodes(request, it, episodes, mappedToSelf) }

        // 先用标题精确匹配. 弹弹 play 会把 Bangumi 拆成多个条目的分段放送合并为一个番剧并连续编号,
        // 此时 Bangumi 的 ep 与弹弹的集数对不上, 只有标题是可靠的.
        matchEpisodeByTitle(request, episodes)?.let {
            logger.info { "Matched episode by exact title: ${it.subjectName} - ${it.episodeName}" }
            return EpisodeMatch(it.id.toLong(), DanmakuMatchMethod.Exact(it.subjectName, it.episodeName))
        }

        // 用剧集编号匹配. 先用系列的, 因为系列的更大.
        episodes.firstOrNull { it.epOrSort != null && it.epOrSort == request.episodeSort }?.let {
            logger.info { "Matched episode by exact episodeSort: ${it.subjectName} - ${it.episodeName}" }
            return EpisodeMatch(it.id.toLong(), DanmakuMatchMethod.Exact(it.subjectName, it.episodeName))
        }
        episodes.firstOrNull { it.epOrSort != null && it.epOrSort == request.episodeEp }?.let {
            logger.info { "Matched episode by exact episodeEp: ${it.subjectName} - ${it.episodeName}" }
            return EpisodeMatch(it.id.toLong(), DanmakuMatchMethod.Exact(it.subjectName, it.episodeName))
        }

        // 用名字不精确匹配.
        if (episodes.isNotEmpty()) {
            matcher.match(episodes)?.let {
                logger.info { "Matched episode by ep search: ${it.subjectName} - ${it.episodeName}" }
                return EpisodeMatch(
                    it.id.toLong(),
                    DanmakuMatchMethod.ExactSubjectFuzzyEpisode(it.subjectName, it.episodeName),
                )
            }
        }

        return null
    }

    /**
     * 拆分季的后半: 先按标题精确匹配, 再按 [splitSeason] 的规则用集号匹配, 都在本季的番剧里找.
     *
     * 不按 sort, ep 和集名模糊匹配: 合并番剧上的集号是季内序号, 按 ep 或带集号的集名会选到前半的同号集.
     * 宁可匹配不到, 让用户手动选.
     */
    private fun tryMatchSplitSeasonEpisodes(
        request: DanmakuFetchRequest,
        splitSeason: DanmakuSplitSeasonMatcher,
        episodes: List<DanmakuEpisodeWithSubject>,
        mappedToSelf: Boolean,
    ): EpisodeMatch? {
        val seasonEpisodes = episodes.filterNot { splitSeason.isOtherSeason(it.subjectName) }

        // 标题相同的不止一集时交给集号规则
        findEpisodesByTitle(request, seasonEpisodes).singleOrNull()?.let {
            logger.info { "Matched split season episode by exact title: ${it.subjectName} - ${it.episodeName}" }
            return EpisodeMatch(it.id.toLong(), DanmakuMatchMethod.Exact(it.subjectName, it.episodeName))
        }

        for ((subjectName, subjectEpisodes) in seasonEpisodes.groupBy { it.subjectName }) {
            val numbered = subjectEpisodes.mapNotNull { episode -> episode.mainEpisodeNumber()?.let { it to episode } }
            val numbers = numbered.mapTo(HashSet()) { it.first }
            val match = numbered.firstOrNull { (number, _) ->
                splitSeason.isCurrentEpisode(subjectName, numbers, number, mappedToSelf)
            }?.second ?: continue
            logger.info { "Matched split season episode by season number: ${match.subjectName} - ${match.episodeName}" }
            return EpisodeMatch(
                match.id.toLong(),
                DanmakuMatchMethod.Exact(match.subjectName, match.episodeName),
            )
        }
        return null
    }

    /**
     * 按标题精确匹配. 多个候选标题相同时, 用集数消歧; 仍无法确定则返回 `null`, 交给后续的集数匹配.
     */
    private fun matchEpisodeByTitle(
        request: DanmakuFetchRequest,
        episodes: List<DanmakuEpisodeWithSubject>,
    ): DanmakuEpisodeWithSubject? {
        val candidates = findEpisodesByTitle(request, episodes)
        return candidates.singleOrNull()
            ?: candidates.firstOrNull { it.epOrSort != null && it.epOrSort == request.episodeSort }
            ?: candidates.firstOrNull { it.epOrSort != null && it.epOrSort == request.episodeEp }
    }

    /**
     * 标题与当前集相同的剧集. 标题去掉 "第x话" 前缀并归一化后比较, 同时接受 [DanmakuFetchRequest.episodeNames] 中的任一名称.
     */
    private fun findEpisodesByTitle(
        request: DanmakuFetchRequest,
        episodes: List<DanmakuEpisodeWithSubject>,
    ): List<DanmakuEpisodeWithSubject> {
        val expectedTitles = (request.episodeNames + request.episodeName)
            .map { normalizeEpisodeTitle(it) }
            .filterTo(HashSet()) { it.isNotEmpty() }
        if (expectedTitles.isEmpty()) return emptyList()
        return episodes.filter { normalizeEpisodeTitle(it.episodeName) in expectedTitles }
    }

    /**
     * 没有关联或请求失败时返回 `null`.
     *
     * @param fallbackSubjectName 弹弹没有给出番剧名时使用的名字. 为 `null` 时不使用没有名字的番剧.
     */
    private suspend fun getEpisodesByBgmtvSubjectIdOrNull(
        subjectId: Int,
        fallbackSubjectName: String?,
    ): List<DanmakuEpisodeWithSubject>? = runCatching { getEpisodesByBgmtvSubjectId(subjectId, fallbackSubjectName) }
        .onFailure {
            if (it is CancellationException) throw it
            logger.warn(it) { "Failed to fetch episodes by Bangumi subject id: $subjectId" }
        }.getOrNull()

    private suspend fun getEpisodesByBgmtvSubjectId(
        subjectId: Int,
        fallbackSubjectName: String?,
    ): List<DanmakuEpisodeWithSubject>? {
        if (subjectId <= 0) return null

        val response = dandanplayClient.getBangumiEpisodesByBgmtvSubjectId(subjectId)
        val bangumi = response.bangumi
        if (!response.success || bangumi == null) {
            logger.info {
                "No Dandanplay Bangumi mapping found for Bangumi subject id: $subjectId, " +
                        "errorCode=${response.errorCode}, errorMessage=${response.errorMessage}"
            }
            return null
        }

        val episodes = bangumi.episodes.orEmpty()
        if (episodes.isEmpty()) return null
        val subjectName = bangumi.animeTitle ?: fallbackSubjectName ?: return null

        logger.info {
            "Matched Dandanplay Bangumi by Bangumi subject id: $subjectId ${bangumi.animeTitle}"
        }
        return episodes.map { episode ->
            DanmakuEpisodeWithSubject(
                id = episode.episodeId.toString(),
                subjectName = subjectName,
                episodeName = episode.episodeTitle ?: "",
                epOrSort = episode.episodeNumber?.let { EpisodeSort(it) },
            )
        }
    }

    private suspend fun DandanplayDanmakuProvider.getEpisodesByExactSubjectMatch(
        request: DanmakuFetchRequest
    ): List<DanmakuEpisodeWithSubject>? {
        if (!request.subjectPublishDate.isValid) return null

        // 将筛选范围缩小到季度
        val anime = getDandanplayAnimeIdOrNull(request) ?: return null
        return dandanplayClient.getBangumiEpisodes(anime.bangumiId ?: anime.animeId)
            .bangumi?.episodes?.map { episode ->
                DanmakuEpisodeWithSubject(
                    id = episode.episodeId.toString(),
                    subjectName = request.subjectPrimaryName,
                    episodeName = episode.episodeTitle ?: "",
                    epOrSort = episode.episodeNumber?.let { EpisodeSort(it) },
                )
            }
    }

    private suspend fun getEpisodesByFuzzyEpisodeSearch(request: DanmakuFetchRequest): List<DanmakuEpisodeWithSubject> {
        val searchEpisodeResponse = request.subjectNames.flatMap { name ->
            kotlin.runCatching {
                dandanplayClient.searchEpisode(
                    subjectName = name.trim().substringBeforeLast(" "),
                    episodeName = null, // 用我们的匹配算法
                    //            episodeName = "第${(request.episodeEp ?: request.episodeSort).toString().removePrefix("0")}话",
                    // 弹弹的是 EP 顺序
                    // 弹弹数据库有时候会只有 "第x话" 没有具体标题, 所以不带标题搜索就够了
                ).animes
            }.onFailure {
                if (it is CancellationException) throw it
                logger.error(it) { "Failed to getEpisodesByFuzzyEpisodeSearch with '$name'" }
            }.getOrNull() ?: emptySet()
        }
        logger.info { "Ep search result: ${searchEpisodeResponse}}" }
        // 按条目的各个名字搜索常返回同一部番剧, 重复的剧集会让标题匹配以为有多个候选
        return searchEpisodeResponse.distinctBy { it.animeId }.flatMap { anime ->
            anime.episodes.map { ep ->
                DanmakuEpisodeWithSubject(
                    id = ep.episodeId.toString(),
                    subjectName = anime.animeTitle ?: "",
                    episodeName = ep.episodeTitle ?: "",
                    epOrSort = ep.episodeNumber?.let { EpisodeSort(it) },
                )
            }
        }
    }

    private suspend fun getDandanplayAnimeIdOrNull(
        request: DanmakuFetchRequest
    ): SearchEpisodesAnime? = withContext(defaultDispatcher) {
        val date = request.subjectPublishDate
        val mo = date.seasonMonth
        if (mo == 0) return@withContext null

        val expectedNames = request.subjectNames.toSet()

        kotlin.runCatching {
            // 搜索这个季度的所有的番, 然后用名字匹配
            // 不建议用名字去请求弹弹 play 搜索, 它的搜索很不准
            dandanplayClient.getSeasonAnimeList(date.year, date.seasonMonth)
        }.onFailure {
            if (it is CancellationException) throw it
            logger.warn(it) { "Failed to fetch season anime list" }
        }.getOrNull()
            ?.bangumiList
            ?.firstOrNull { it.animeTitle in expectedNames }
            ?.let {
                logger.info { "Matched Dandanplay Anime in season using name: ${it.animeId} ${it.animeTitle}" }
                return@withContext it
            }


        request.subjectNames.flatMap { name ->
            kotlin.runCatching {
                dandanplayClient.searchSubject(name).animes
            }.onFailure {
                if (it is CancellationException) throw it
                logger.warn(it) { "Failed to fetch anime list by name" }
            }.getOrNull() ?: emptySet()
        }
            .firstOrNull { it.animeTitle in expectedNames }
            ?.let {
                logger.info { "Matched Dandanplay Anime by search using name: ${it.animeId} ${it.animeTitle}" }
                return@withContext it
            }

        null
    }

    private suspend fun fetchDirect(match: EpisodeMatch?): List<DanmakuFetchResult> {
        if (match == null) return listOf(DanmakuFetchResult.noMatch(providerId, mainServiceId))
        val comments = dandanplayClient.getDanmakuList(match.id)
        logger.info { "${DanmakuServiceId.Dandanplay} Fetched danmaku list: ${comments.size}" }
        return categorizeByService(
            comments.mapNotNull { it.toDanmakuOrNull()?.withDirectOrigin() }, match.method, directEpisodeId = match.id,
        )
    }

    override suspend fun fetchSubjectList(name: String): List<DanmakuSubject> = withContext(defaultDispatcher) {
        dandanplayClient.searchSubject(subjectName = name).animes.map {
            DanmakuSubject(
                it.animeId.toString(),
                it.animeTitle ?: it.animeId.toString(),
            )
        }
    }

    override suspend fun fetchEpisodeList(subject: DanmakuSubject): List<DanmakuEpisode> =
        withContext(defaultDispatcher) {
            val animeId = subject.id.toIntOrNull() ?: throw IllegalArgumentException("Invalid anime id: ${subject.id}")
            val bangumi = dandanplayClient.getBangumiEpisodes(animeId)

            bangumi.bangumi?.episodes?.map {
                DanmakuEpisode(
                    id = it.episodeId.toString(),
                    name = it.episodeTitle ?: "",
                )
            } ?: emptyList()
        }

    override suspend fun fetchDanmakuList(
        subject: DanmakuSubject,
        episode: DanmakuEpisode,
    ): List<DanmakuFetchResult> = fetchDanmakuListUpdates(subject, episode).last()

    override fun fetchDanmakuListUpdates(
        subject: DanmakuSubject,
        episode: DanmakuEpisode,
    ): Flow<List<DanmakuFetchResult>> = flow {
        val episodeId = episode.id.toLongOrNull() ?: throw IllegalArgumentException("Invalid episode id: ${episode.id}")
        val match = EpisodeMatch(episodeId, DanmakuMatchMethod.Exact(subject.name, episode.name))
        val source = poolSource
        if (source == null || !source.enabled) {
            emit(fetchDirect(match))
        } else {
            emitAll(dandanplayPoolUpdates(
                cachedResults = { getFilteredCacheById(episodeId) },
                fetchPool = { source.fetchMatchedPool(match) },
                directUpdates = flow { emit(fetchDirect(match)) },
            ))
        }
    }.flowOn(defaultDispatcher)
}

private val episodeNumberPrefixRegex = Regex("""^第\s*(\d+)\s*[话話集]""")

/**
 * 正片的整数集号: 弹弹的 episodeNumber, 剧集搜索结果没有它时取标题的 "第x话" 前缀. 特别篇 (S1, C1) 为 `null`.
 */
private fun DanmakuEpisodeWithSubject.mainEpisodeNumber(): Int? {
    val sort = epOrSort ?: return episodeNumberPrefixRegex.find(episodeName.trim())?.groupValues?.get(1)?.toIntOrNull()
    val number = (sort as? EpisodeSort.Normal)?.number ?: return null
    return if (number % 1f == 0f) number.toInt() else null
}

/**
 * 去掉 "第x话" 前缀, 全角 ASCII 转半角, 去除所有空白并转小写.
 * 弹弹 play 的标题形如 "第18话 ラム", Bangumi 的原名则是 "ラム"; 标点也可能在 "／" 与 " / " 之间变化.
 */
internal fun normalizeEpisodeTitle(title: String): String {
    val stripped = episodeNumberPrefixRegex.replace(title.trim(), "")
    return buildString(stripped.length) {
        for (c in stripped) {
            val half = if (c in '\uFF01'..'\uFF5E') (c - 0xFEE0) else c
            if (half.isWhitespace()) continue
            append(half.lowercaseChar())
        }
    }
}
