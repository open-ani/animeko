/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.tools.datasourcetestmcp.source

import kotlinx.serialization.Serializable
import me.him188.ani.tools.datasourcetestmcp.DEFAULT_ANI_API_BASE_URL

@Serializable
data class SourceSearchInput(
    val mediaSource: MediaSourceSpec,
    /**
     * 原样用于搜索, 不做取首词等处理.
     */
    val keyword: String,
)

@Serializable
data class SourceSubject(
    val name: String,
    val url: String,
)

@Serializable
data class SourceSearchResult(
    val ok: Boolean,
    val summary: String,
    val subjects: List<SourceSubject> = emptyList(),
    /**
     * 站点挡住了请求 (人机验证解不掉, 限流, 封禁). 换关键词重试没有意义.
     */
    val blocked: Boolean = false,
    val errors: List<String> = emptyList(),
    val durationMillis: Long? = null,
)

@Serializable
data class SourceBrowseInput(
    val mediaSource: MediaSourceSpec,
    /**
     * `source_search` 返回的条目.
     */
    val subject: SourceSubject,
)

@Serializable
data class SourceEpisode(
    /**
     * 站点上的剧集名, 如 "第01集", "OVA1", "剧场版".
     */
    val name: String,
    /**
     * 数据源从 [name] 解析出的集号, 解析不出为 `null`.
     */
    val episodeSort: String? = null,
)

@Serializable
data class SourceChannel(
    val name: String? = null,
    val episodes: List<SourceEpisode>,
)

@Serializable
data class SourceBrowseResult(
    val ok: Boolean,
    val summary: String,
    val channels: List<SourceChannel> = emptyList(),
    val blocked: Boolean = false,
    val errors: List<String> = emptyList(),
    val durationMillis: Long? = null,
)

@Serializable
data class SourceNamesInput(
    val searchKeywords: List<String> = emptyList(),
    val names: List<SourceNameInput> = emptyList(),
)

@Serializable
data class SourceNameInput(
    val name: String,
    val episodes: List<SourceNameEpisodeInput>? = null,
)

@Serializable
data class SourceNameEpisodeInput(
    val episodeId: Long,
    val sorts: List<String>,
)

@Serializable
data class SourceAutoMatchInput(
    val mediaSource: MediaSourceSpec,
    val subjectId: Long,
    val episodeId: Long,
    /**
     * 代替服务端下发的数据. 省略时使用 Ani API 为该条目返回的; 传空对象表示不使用任何下发数据, 只测条目名搜索.
     */
    val sourceNames: SourceNamesInput? = null,
    val aniApiBaseUrl: String = DEFAULT_ANI_API_BASE_URL,
    val aniBearerToken: String? = null,
    val fetchTimeoutMillis: Long = 120_000,
    /**
     * 最多返回多少个被排除的候选. 通过过滤的候选总是全部返回.
     */
    val maxExcludedCandidates: Int = 30,
)

@Serializable
data class SourceSearchTrace(
    val keyword: String,
    val cacheHit: Boolean,
)

@Serializable
data class SourceMatchCandidate(
    /**
     * 资源所在页面在站点上的条目名.
     */
    val pageName: String? = null,
    val channel: String? = null,
    val episodeName: String? = null,
    /**
     * 资源对应的剧集范围. 页名是下发名字的页面上, 它已经是条目自己的序号.
     */
    val episodeRange: String? = null,
    val included: Boolean,
    /**
     * `EpisodeMismatch` / `SubjectNameMismatch` / `FromSeriesSeason` / `FromSequelSeason` 等.
     */
    val exclusionReason: String? = null,
    /**
     * `EXACT` / `FUZZY`, 仅通过过滤的候选有.
     */
    val subjectMatchKind: String? = null,
    val episodeMatchKind: String? = null,
)

@Serializable
data class SourceAutoMatchResult(
    /**
     * 当前剧集有没有通过过滤的候选.
     */
    val ok: Boolean,
    val summary: String,
    val subjectNames: List<String> = emptyList(),
    val fallbackSearchKeywords: List<String> = emptyList(),
    /**
     * 实际用于这次查询的下发数据.
     */
    val sourceNames: SourceNamesInput? = null,
    val episodeSort: String? = null,
    val episodeEp: String? = null,
    /**
     * 数据源依次搜索的关键词 (取首词等处理之前的形态).
     */
    val searches: List<SourceSearchTrace> = emptyList(),
    /**
     * 数据源为整个条目返回的资源数, 包括其他剧集的.
     */
    val fetchedCount: Int = 0,
    /**
     * 当前剧集的候选: 通过过滤的全部列出, 被排除的列出前几个.
     */
    val candidates: List<SourceMatchCandidate> = emptyList(),
    val includedCount: Int = 0,
    /**
     * 通过过滤并且页名与条目名 (或下发的名字) 精确相同的候选数. 快速选择只选这样的.
     */
    val exactCount: Int = 0,
    val blocked: Boolean = false,
    val errors: List<String> = emptyList(),
    val durationMillis: Long? = null,
)
