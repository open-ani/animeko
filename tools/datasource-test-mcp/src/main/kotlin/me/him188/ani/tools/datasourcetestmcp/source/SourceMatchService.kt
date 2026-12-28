/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.tools.datasourcetestmcp.source

import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import me.him188.ani.app.data.models.preference.MediaPreference
import me.him188.ani.app.data.models.preference.MediaSelectorSettings
import me.him188.ani.app.data.models.subject.SubjectSeriesInfo
import me.him188.ani.app.data.repository.episode.toEpisodeCollectionInfo
import me.him188.ani.app.data.repository.subject.toEntity
import me.him188.ani.app.data.repository.subject.toSubjectInfo
import me.him188.ani.app.domain.media.fetch.MediaSourceFetchTelemetry
import me.him188.ani.app.domain.media.fetch.create
import me.him188.ani.app.domain.media.selector.MaybeExcludedMedia
import me.him188.ani.app.domain.media.selector.MediaSelectorContext
import me.him188.ani.app.domain.media.selector.MediaSelectorSourceTiers
import me.him188.ani.app.domain.media.selector.MediaSelectorSubtitlePreferences
import me.him188.ani.app.domain.media.selector.UnsafeOriginalMediaAccess
import me.him188.ani.app.domain.media.selector.filter.MediaSelectorFilterSortAlgorithm
import me.him188.ani.app.domain.mediasource.web.BlockedException
import me.him188.ani.client.apis.SubjectsAniApi
import me.him188.ani.datasources.api.source.BrowseSubject
import me.him188.ani.datasources.api.source.MediaFetchRequest
import me.him188.ani.datasources.api.source.MediaSource
import me.him188.ani.datasources.api.source.SubjectSourceNames
import java.util.concurrent.ConcurrentHashMap

/**
 * 条目与数据源页面的对应关系: 在站点上搜索与浏览 (不做任何匹配), 以及按 App 的流程试跑一次自动匹配.
 *
 * 面向维护「条目在数据源站点上的名字」的工具: 前两个工具给出站点上实际有什么, 第三个工具回答
 * 「带上这些名字之后, App 能不能为这一集选出资源」. 三个工具对所有支持浏览的数据源类型通用.
 *
 * 数据源实例按配置复用: 站点的请求间隔由数据源实例自己维持, 每次调用都新建实例会丢掉它.
 */
class SourceMatchService(
    private val httpClient: HttpClient,
    private val registry: DataSourceRegistry,
    private val json: Json,
) {
    private val sources = ConcurrentHashMap<String, MediaSource>()

    private fun sourceOf(spec: MediaSourceSpec): MediaSource =
        sources.getOrPut(json.encodeToString(MediaSourceSpec.serializer(), spec)) { registry.createSource(spec) }

    suspend fun search(input: SourceSearchInput): SourceSearchResult {
        val start = System.currentTimeMillis()
        return runCatchingSource(
            onFailure = { blocked, error -> SourceSearchResult(ok = false, summary = "搜索失败: $error", blocked = blocked, errors = listOf(error)) },
        ) {
            val source = sourceOf(input.mediaSource)
            require(source.supportsBrowsing) { "数据源 ${source.mediaSourceId} 不支持浏览" }
            val subjects = source.searchSubjects(input.keyword).map { SourceSubject(it.name, it.url) }
            SourceSearchResult(ok = true, summary = "\"${input.keyword}\" 搜到 ${subjects.size} 个条目", subjects = subjects)
        }.copy(durationMillis = System.currentTimeMillis() - start)
    }

    suspend fun browse(input: SourceBrowseInput): SourceBrowseResult {
        val start = System.currentTimeMillis()
        return runCatchingSource(
            onFailure = { blocked, error -> SourceBrowseResult(ok = false, summary = "打开条目失败: $error", blocked = blocked, errors = listOf(error)) },
        ) {
            val source = sourceOf(input.mediaSource)
            require(source.supportsBrowsing) { "数据源 ${source.mediaSourceId} 不支持浏览" }
            val channels = source.browseSubject(BrowseSubject(input.subject.name, input.subject.url)).map { channel ->
                SourceChannel(
                    name = channel.label ?: channel.name,
                    episodes = channel.episodes.map { SourceEpisode(it.name, it.episodeSort?.toString()) },
                )
            }
            SourceBrowseResult(
                ok = true,
                summary = "\"${input.subject.name}\" 有 ${channels.size} 条线路, 共 ${channels.sumOf { it.episodes.size }} 集",
                channels = channels,
            )
        }.copy(durationMillis = System.currentTimeMillis() - start)
    }

    suspend fun autoMatch(input: SourceAutoMatchInput): SourceAutoMatchResult {
        val start = System.currentTimeMillis()
        return runCatchingSource(
            onFailure = { blocked, error -> SourceAutoMatchResult(ok = false, summary = "自动匹配失败: $error", blocked = blocked, errors = listOf(error)) },
        ) {
            autoMatchImpl(input)
        }.copy(durationMillis = System.currentTimeMillis() - start)
    }

    @OptIn(UnsafeOriginalMediaAccess::class)
    private suspend fun autoMatchImpl(input: SourceAutoMatchInput): SourceAutoMatchResult {
        val api = SubjectsAniApi(input.aniApiBaseUrl, httpClient).apply {
            input.aniBearerToken?.takeIf { it.isNotBlank() }?.let(::setBearerToken)
        }
        // 与 App 相同的转换: 条目名, 剧集列表, 系列关系和回退关键词都与播放页发起的查询一致
        val subject = api.getSubject(input.subjectId).body()
        val entity = subject.toEntity(lastFetched = 0)
        val subjectInfo = entity.toSubjectInfo().let { info ->
            input.sourceNames?.let { info.copy(sourceNames = it.toSubjectSourceNames()) } ?: info
        }
        val episodes = subject.episodes.map { it.toEpisodeCollectionInfo().episodeInfo }
        val episode = episodes.firstOrNull { it.episodeId.toLong() == input.episodeId }
            ?: error("条目 ${input.subjectId} 没有剧集 ${input.episodeId}")
        val seriesInfo = SubjectSeriesInfo.compute(subjectInfo, entity.relations)
        val request = MediaFetchRequest.create(subjectInfo, episode, episodes, seriesInfo)

        val searches = mutableListOf<SourceSearchTrace>()
        val telemetry = MediaSourceFetchTelemetry { keyword, cacheHit -> searches += SourceSearchTrace(keyword, cacheHit) }
        val source = sourceOf(input.mediaSource)
        val media = withTimeoutOrNull(input.fetchTimeoutMillis) {
            withContext(telemetry) { source.fetch(request).results.toList() }
        }?.map { it.media } ?: error("数据源查询超过 ${input.fetchTimeoutMillis} 毫秒")

        val context = MediaSelectorContext(
            subjectFinished = false,
            mediaSourcePrecedence = emptyList(),
            subtitlePreferences = MediaSelectorSubtitlePreferences.AllNormal,
            subjectSeriesInfo = seriesInfo,
            subjectInfo = subjectInfo,
            episodeInfo = episode,
            mediaSourceTiers = MediaSelectorSourceTiers.Empty,
        )
        val filtered = MediaSelectorFilterSortAlgorithm().filterMediaList(
            media,
            MediaPreference.Empty.copy(showWithoutSubtitle = true),
            MediaSelectorSettings.Default,
            context,
        )
        val included = filtered.filterIsInstance<MaybeExcludedMedia.Included>()
        val excluded = filtered.filterIsInstance<MaybeExcludedMedia.Excluded>()
        val exactCount = included.count { it.metadata.subjectMatchKind.name == "EXACT" }

        fun MaybeExcludedMedia.toCandidate() = SourceMatchCandidate(
            pageName = original.properties.subjectName,
            channel = original.properties.alliance.takeIf { it.isNotEmpty() },
            episodeName = original.properties.episodeName,
            episodeRange = original.episodeRange?.toString(),
            included = this is MaybeExcludedMedia.Included,
            exclusionReason = exclusionReason?.let { it::class.simpleName },
            subjectMatchKind = (this as? MaybeExcludedMedia.Included)?.metadata?.subjectMatchKind?.name,
            episodeMatchKind = (this as? MaybeExcludedMedia.Included)?.metadata?.episodeMatchKind?.name,
        )

        return SourceAutoMatchResult(
            ok = included.isNotEmpty(),
            summary = "第 ${episode.sort} 话: ${included.size} 个候选通过过滤 (其中 $exactCount 个精确匹配), ${excluded.size} 个被排除",
            subjectNames = request.subjectNames,
            fallbackSearchKeywords = request.fallbackSearchKeywords,
            sourceNames = request.sourceNames?.toInput(),
            episodeSort = episode.sort.toString(),
            episodeEp = episode.ep?.toString(),
            searches = searches.toList(),
            fetchedCount = media.size,
            candidates = included.map { it.toCandidate() } +
                    // 同一页面同一原因的只留一个: 被排除的多是别的集, 逐个列出没有信息量
                    excluded.distinctBy { it.original.properties.subjectName to it.exclusionReason::class }
                        .take(input.maxExcludedCandidates).map { it.toCandidate() },
            includedCount = included.size,
            exactCount = exactCount,
        )
    }

    private inline fun <T> runCatchingSource(onFailure: (blocked: Boolean, error: String) -> T, block: () -> T): T {
        return try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: BlockedException) {
            onFailure(true, "站点挡住了请求: ${e.reason}")
        } catch (e: Throwable) {
            onFailure(false, "${e::class.simpleName}: ${e.message.orEmpty()}")
        }
    }
}

private fun SourceNamesInput.toSubjectSourceNames(): SubjectSourceNames = SubjectSourceNames(
    searchKeywords = searchKeywords,
    names = names.map { name ->
        SubjectSourceNames.SourceName(
            name = name.name,
            episodes = name.episodes?.map { SubjectSourceNames.EpisodeMapping(it.episodeId.toString(), it.sorts) },
        )
    },
)

private fun SubjectSourceNames.toInput(): SourceNamesInput = SourceNamesInput(
    searchKeywords = searchKeywords,
    names = names.map { name ->
        SourceNameInput(
            name = name.name,
            episodes = name.episodes?.map { SourceNameEpisodeInput(it.episodeId.toLong(), it.sorts) },
        )
    },
)
