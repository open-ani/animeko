/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.mediasource

import me.him188.ani.app.domain.mediasource.web.WebSearchEpisodeInfo
import me.him188.ani.datasources.api.EpisodeSort
import me.him188.ani.datasources.api.source.MediaFetchRequest
import me.him188.ani.datasources.api.source.SubjectSourceNames

/**
 * 一次条目查询里 [SubjectSourceNames] 的用法. 在线站点类数据源 (Selector, JSON API) 共用.
 *
 * 它回答两个从站点页面自己读不出来的问题:
 *
 * - **哪个页面是这个条目的** ([find]): 页名与下发的名字相同 (按 [MediaListFilters.normalizeForCompare] 比较) 的页面.
 *   用 [searchKeywords] 搜索时只打开这样的页面, 不像按条目名搜索那样把搜到的每个页面都打开.
 * - **页面上哪一集是条目的哪一集** ([assignEpisodes]): 共用页面上只有映射里列出的集属于本条目;
 *   专属页面上, 只有一集正片的条目 (剧场版) 对应页面上每条线路唯一的那一集, 不论它叫 "剧场版" 还是 "HD中字".
 *
 * 这两条规则对任何页名相同的页面生效, 不论它是哪个关键词搜到的, 也不论来自搜索还是缓存:
 * 共用页面的名字同时是别的条目的名字, 只要漏掉一处, 那个条目的同号集就会被当成本条目的.
 */
class SourceNameResolver private constructor(
    private val sourceNames: SubjectSourceNames,
    private val episodes: List<MediaFetchRequest.Episode>,
    /** [episodes] 是否是条目的全部剧集. 不是的话数不出条目有几集正片. */
    episodesComplete: Boolean,
) {
    /**
     * 先于条目名搜索的关键词, 原样使用.
     */
    val searchKeywords: List<String> = sourceNames.searchKeywords.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    /**
     * 下发的全部页名.
     */
    val names: List<String> = sourceNames.names.map { it.name }

    private val normalizedNames: List<String> = names.map { MediaListFilters.normalizeForCompare(it) }

    /**
     * 条目只有一集正片时, 这一集的序号. 剧场版的页面上这一集的名字各式各样, 解析不出集号.
     */
    private val onlyMainEpisodeSort: EpisodeSort? =
        if (episodesComplete) episodes.filter { it.sort is EpisodeSort.Normal }.singleOrNull()?.sort else null

    /**
     * 页名与 [pageName] 相同的下发名字. 没有时为 `null`, 页面按通常的规则处理.
     */
    fun find(pageName: String): SubjectSourceNames.SourceName? {
        val normalized = MediaListFilters.normalizeForCompare(pageName)
        val index = normalizedNames.indexOfFirst { it.equals(normalized, ignoreCase = true) }
        return if (index == -1) null else sourceNames.names[index]
    }

    /**
     * 页面 [pageName] 上各集对应条目的哪一集.
     *
     * @param toInfo 数据源自己的剧集类型在集号匹配时的形态.
     * @param defaultSort 按集号解析一集, 即没有下发数据时的规则. 解析不出为 `null`, 这一集不产生资源.
     * @return 属于本条目的集及其在条目里的序号, 页面上其余的集不在其中. `null` 表示页面没有特殊规则, 每一集都按 [defaultSort] 处理.
     */
    fun <E> assignEpisodes(
        pageName: String,
        pageEpisodes: List<E>,
        toInfo: (E) -> WebSearchEpisodeInfo,
        defaultSort: (WebSearchEpisodeInfo) -> EpisodeSort?,
    ): List<Pair<E, EpisodeSort>>? {
        val sourceName = find(pageName) ?: return null
        val mappings = sourceName.episodes
        if (mappings != null) {
            return pageEpisodes.mapNotNull { episode ->
                val info = toInfo(episode)
                val mapping = mappings.firstOrNull { mapping -> mapping.sorts.any { info.isLabelled(it) } }
                    ?: return@mapNotNull null
                val sort = episodes.firstOrNull { it.episodeId == mapping.episodeId }?.sort
                    ?: return@mapNotNull null
                episode to sort
            }
        }

        val onlySort = onlyMainEpisodeSort ?: return null
        val infos = pageEpisodes.map(toInfo)
        val episodeCountByChannel = infos.groupingBy { it.channel }.eachCount()
        return pageEpisodes.indices.mapNotNull { index ->
            val info = infos[index]
            // 线路上还有别的条目 (预告, 特典) 时分不清哪个是正片, 仍按集号解析
            val sort = if (episodeCountByChannel[info.channel] == 1) onlySort else defaultSort(info)
            sort?.let { pageEpisodes[index] to it }
        }
    }

    /**
     * 站点上的这一集是否就是映射里写的 [label]: 剧集名相同, 或者解析出的集号相同 ("OVA1" 与 "OVA01").
     */
    private fun WebSearchEpisodeInfo.isLabelled(label: String): Boolean {
        val trimmed = label.trim()
        if (trimmed.isEmpty()) return false
        if (name.trim().equals(trimmed, ignoreCase = true)) return true
        return episodeSortOrEp == EpisodeSort(trimmed)
    }

    companion object {
        /**
         * @return 请求没有携带 [MediaFetchRequest.sourceNames] 时为 `null`.
         */
        fun createOrNull(request: MediaFetchRequest): SourceNameResolver? {
            val sourceNames = request.sourceNames?.takeIf { !it.isEmpty } ?: return null
            if (request.episodes.isNotEmpty()) return SourceNameResolver(sourceNames, request.episodes, episodesComplete = true)
            // 剧集列表未知时, 至少还知道当前这一集, 共用页面的映射仍能找到它
            val current = MediaFetchRequest.Episode(
                episodeId = request.episodeId,
                sort = request.episodeSort,
                ep = request.episodeEp,
                name = request.episodeName,
            )
            return SourceNameResolver(sourceNames, listOf(current), episodesComplete = false)
        }
    }
}
