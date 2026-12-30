/*
 * Copyright (C) 2024-2025 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.mediasource.web

import io.ktor.client.call.body
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.statement.bodyAsText
import io.ktor.client.request.accept
import io.ktor.client.request.prepareGet
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.peek
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.bytestring.decodeToString
import kotlinx.io.readString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import me.him188.ani.app.data.repository.RepositoryException
import me.him188.ani.app.data.repository.RepositoryRateLimitedException
import me.him188.ani.app.domain.mediasource.MediaListFilter
import me.him188.ani.app.domain.mediasource.MediaListFilterContext
import me.him188.ani.app.domain.mediasource.MediaListFilters
import me.him188.ani.app.domain.mediasource.MediaSourceEngineHelpers
import me.him188.ani.app.domain.mediasource.asCandidate
import me.him188.ani.app.domain.mediasource.web.format.SelectedChannelEpisodes
import me.him188.ani.app.domain.mediasource.web.format.SelectorChannelFormat
import me.him188.ani.app.domain.mediasource.web.format.SelectorFormatConfig
import me.him188.ani.app.domain.mediasource.web.format.SelectorFormatId
import me.him188.ani.app.domain.mediasource.web.format.SelectorSubjectFormat
import me.him188.ani.app.domain.mediasource.web.format.SelectorSubjectFormatA
import me.him188.ani.datasources.api.DefaultMedia
import me.him188.ani.datasources.api.EpisodeSort
import me.him188.ani.datasources.api.Media
import me.him188.ani.datasources.api.MediaProperties
import me.him188.ani.datasources.api.SubtitleKind
import me.him188.ani.datasources.api.WebMediaRoute
import me.him188.ani.datasources.api.matcher.WebVideo
import me.him188.ani.datasources.api.matcher.WebVideoMatcher
import me.him188.ani.datasources.api.source.MediaSourceKind
import me.him188.ani.datasources.api.source.MediaSourceLocation
import me.him188.ani.datasources.api.topic.EpisodeRange
import me.him188.ani.datasources.api.topic.FileSize
import me.him188.ani.datasources.api.topic.ResourceLocation
import me.him188.ani.datasources.api.topic.SubtitleLanguage
import me.him188.ani.datasources.api.topic.titles.LabelFirstRawTitleParser
import me.him188.ani.utils.coroutines.IO_
import me.him188.ani.utils.ktor.ScopedHttpClient
import me.him188.ani.utils.xml.Document
import me.him188.ani.utils.xml.Element
import me.him188.ani.utils.xml.Html
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException

/**
 * For [SelectorMediaSourceEngine.selectMedia]
 *
 * [episodeSort], [episodeEp] 与 [episodeName] 是发起查询时的当前剧集, 只用于数据源编辑器的测试功能按集过滤.
 */
data class SelectorSearchQuery(
    val subjectName: String,
    val allSubjectNames: Set<String>,
    val episodeSort: EpisodeSort,
    val episodeEp: EpisodeSort?,
    val episodeName: String?,
    /**
     * 用于判断缓存的条目页面是否陈旧的剧集: 页面包含这一集才算命中. 为 `null` 时以当前剧集判断.
     */
    val freshnessProbe: SelectorEpisodeProbe? = null,
)

/**
 * 判断缓存的条目页面是否包含某一集时使用的剧集信息.
 * @see SelectorSearchQuery.freshnessProbe
 */
data class SelectorEpisodeProbe(
    val episodeSort: EpisodeSort,
    val episodeEp: EpisodeSort?,
    val episodeName: String?,
)

fun SelectorSearchQuery.toFilterContext() = MediaListFilterContext(
    subjectNames = allSubjectNames,
    episodeSort = episodeSort,
    episodeEp = episodeEp,
    episodeName = episodeName,
)

/**
 * 基于 CSS Selector 解析页面的数据源引擎.
 *
 * 解析流程:
 *
 * 1. 搜索条目列表: [SelectorMediaSourceEngine.searchSubjects]
 * 2. 解析条目页面: [SelectorMediaSourceEngine.selectSubjects]
 * 3. 搜索一个条目的剧集列表 [SelectorMediaSourceEngine.searchEpisodes]
 * 4. 解析剧集列表页面 [SelectorMediaSourceEngine.selectEpisodes]
 * 5. 将剧集信息转换为 [Media]: [SelectorMediaSourceEngine.selectMedia]
 */
abstract class SelectorMediaSourceEngine {
    companion object {
        const val CURRENT_VERSION: UInt = 1u

        // single instance to save memory
        private val defaultSubtitleLanguages = listOf(SubtitleLanguage.ChineseSimplified.id)
    }

    data class SearchSubjectResult(
        val url: Url,
        /**
         * `null` means 404
         */
        val document: Document?,
        val captchaKind: WebCaptchaKind? = null,
    ) {
        override fun toString(): String = "SearchSubjectResult(url=$url, document=${document?.toString()?.length ?: 0}...)"
    }

    /**
     * 根据给定信息搜索条目列表.
     * @param subjectFormatId 搜索结果格式, 用于请求相应的响应类型.
     */
    @Throws(RepositoryException::class, CancellationException::class)
    suspend fun searchSubjects(
        searchUrl: String,
        subjectName: String,
        useOnlyFirstWord: Boolean,
        removeSpecial: Boolean,
        subjectFormatId: SelectorFormatId = SelectorSubjectFormatA.id,
    ): SearchSubjectResult {
        val encodedUrl = MediaSourceEngineHelpers.encodeUrlSegment(
            MediaSourceEngineHelpers.getSearchKeyword(subjectName, removeSpecial, useOnlyFirstWord),
        )

        val finalUrl = Url(
            searchUrl.replace("{keyword}", encodedUrl),
        )

        return searchImpl(finalUrl, subjectFormatId)
    }

    fun parseSearchResult(
        finalUrl: Url,
        html: String,
    ): SearchSubjectResult {
        val captchaKind = WebCaptchaDetector.detect(finalUrl.toString(), html)
        if (captchaKind != null) {
            return SearchSubjectResult(finalUrl, document = null, captchaKind = captchaKind)
        }
        return SearchSubjectResult(finalUrl, document = Html.parse(html))
    }

    fun parseDocument(
        pageUrl: String,
        html: String,
    ): Document {
        val captchaKind = WebCaptchaDetector.detect(pageUrl, html)
        if (captchaKind != null) {
            throw WebPageCaptchaException(pageUrl, captchaKind)
        }
        return Html.parse(html)
    }

    @Throws(RepositoryException::class, CancellationException::class)
    protected abstract suspend fun searchImpl(
        finalUrl: Url,
        subjectFormatId: SelectorFormatId,
    ): SearchSubjectResult

    /**
     * 解析条目搜索结果. 返回该页面的所有条目.
     *
     * @return `null` if config is invalid
     */
    open fun selectSubjects(
        document: Element,
        config: SelectorSearchConfig,
    ): List<WebSearchSubjectInfo>? {
        return selectSubjectsForCaptchaProbe(document, config)
    }

    suspend fun searchEpisodes(
        subjectDetailsPageUrl: String,
    ): Document? = try {
        doHttpGet(subjectDetailsPageUrl)
    } catch (e: ClientRequestException) {
        e.response.status.let {
            if (it == HttpStatusCode.NotFound) {
                return null
            }
            throw e
        }
    }

    /**
     * @param subjectUrl episode 所属 (来自) 的条目的完整 URL.
     * @return `null` if config is invalid
     */
    fun selectEpisodes(
        subjectDetailsPage: Element,
        subjectUrl: String,
        config: SelectorSearchConfig,
    ): SelectedChannelEpisodes? = selectEpisodesImpl(subjectDetailsPage, subjectUrl, config)

    data class SelectMediaResult(
        val originalList: List<DefaultMedia>,
        val filteredList: List<DefaultMedia>,
    )

    fun selectMedia(
        episodes: Sequence<WebSearchEpisodeInfo>,
        config: SelectorSearchConfig,
        query: SelectorSearchQuery,
        mediaSourceId: String,
        subjectName: String,
        subjectUrl: String? = null,
        configurationId: String = MediaSourceEngineHelpers.playbackConfigurationId(
            Json.encodeToString(SelectorSearchConfig.serializer(), config),
        ),
        ambiguousChannels: Set<String?> = emptySet(),
    ): SelectMediaResult {
        val parser = LabelFirstRawTitleParser()
        val episodeList = episodes.toList()
        // 同一归一化线路名下同一集出现多个地址或名称碰撞时，停用跨集线路身份。
        val ambiguous = ambiguousChannels + episodeList.ambiguousChannelNames()
        val originalMediaList = episodeList.mapNotNull { info ->
            val episodeSort = info.matchingEpisodeSort(query.episodeSort, query.episodeEp) ?: return@mapNotNull null
            createMedia(
                info,
                episodeSort,
                config,
                mediaSourceId,
                subjectName,
                parser,
                subjectUrl.takeUnless { info.channel in ambiguous },
                configurationId,
            )
        }.toList()

        return with(query.toFilterContext()) {
            val filters = config.createFiltersForEpisode()
            val filteredList = originalMediaList.filter {
                filters.applyOn(it.asCandidate())
            }
            SelectMediaResult(originalMediaList, filteredList)
        }
    }

    /**
     * 把站点上的一集转换为 [DefaultMedia]. 自动匹配 ([selectMedia]) 与浏览手动选集共用, 保证同一集两种途径得到相同的 [Media.mediaId].
     *
     * @param episodeSort 该资源对应条目服务的哪一集. `null` 表示未知, 此时 [Media.episodeRange] 为 `null`.
     */
    fun createMedia(
        info: WebSearchEpisodeInfo,
        episodeSort: EpisodeSort?,
        config: SelectorSearchConfig,
        mediaSourceId: String,
        subjectName: String,
        parser: LabelFirstRawTitleParser = LabelFirstRawTitleParser(),
        subjectUrl: String? = null,
        configurationId: String = MediaSourceEngineHelpers.playbackConfigurationId(
            Json.encodeToString(SelectorSearchConfig.serializer(), config),
        ),
    ): DefaultMedia {
        val subtitleLanguages = guessSubtitleLanguageIds(info.channel, info.name, parser)
        return DefaultMedia(
            mediaId = buildString {
                append(mediaSourceId)
                append(".")
                if (config.selectMedia.distinguishSubjectName) {
                    append(subjectName)
                    append("-")
                }
                if (config.selectMedia.distinguishChannelName) {
                    append(info.channel)
                    append("-")
                }
                append(info.name)
                append("-")
                append(episodeSort ?: info.episodeSortOrEp ?: info.name)
            },
            mediaSourceId = mediaSourceId,
            originalUrl = info.playUrl,
            download = ResourceLocation.WebVideo(info.playUrl),
            originalTitle = buildString {
                if (config.selectMedia.distinguishSubjectName) {
                    append(subjectName)
                    append(" ")
                }
                append(info.name)
            },
            publishedTime = 0L,
            properties = MediaProperties(
                subjectName = subjectName,
                episodeName = info.name,
                subtitleLanguageIds = subtitleLanguages ?: listOf(config.defaultSubtitleLanguage.id),
                resolution = config.defaultResolution.id,
                alliance = info.channel ?: "",
                size = FileSize.Unspecified,
                subtitleKind = SubtitleKind.EMBEDDED,
                webRoute = subjectUrl?.let { WebMediaRoute(it, info.channel.orEmpty(), configurationId) },
            ),
            episodeRange = episodeSort?.let { EpisodeRange.single(it) },
            location = MediaSourceLocation.Online,
            kind = MediaSourceKind.WEB,
        )
    }

    fun shouldLoadPage(url: String, config: SelectorSearchConfig.MatchVideoConfig): Boolean {
        if (config.enableNestedUrl) {
            config.matchNestedUrlRegex?.find(url)?.let {
                return true
            }
        }
        return false
    }

    /**
     * @param userAgent 数据源配置的 UA ([SelectorSearchConfig.userAgentOrNull]), 播放器请求匹配到的视频时使用.
     */
    fun matchWebVideo(
        url: String,
        searchConfig: SelectorSearchConfig.MatchVideoConfig,
        userAgent: String?,
    ): WebVideoMatcher.MatchResult {
        if (shouldLoadPage(url, searchConfig)) {
            return WebVideoMatcher.MatchResult.LoadPage
        }

        val result = searchConfig.matchVideoUrlRegex?.find(url) ?: return WebVideoMatcher.MatchResult.Continue
        val videoUrl = try {
            result.groups["v"]?.value ?: url
        } catch (_: IllegalArgumentException) { // no group
            url
        }

        return WebVideoMatcher.MatchResult.Matched(
            WebVideo(
                videoUrl,
                mapOf(
                    @Suppress("DEPRECATION")
                    "User-Agent" to (userAgent ?: searchConfig.addHeadersToVideo.userAgent),
                    "Referer" to searchConfig.addHeadersToVideo.referer,
                    "Sec-Ch-Ua-Mobile" to "?0",
                    "Sec-Ch-Ua-Platform" to "macOS",
                    "Sec-Fetch-Dest" to "video",
                    "Sec-Fetch-Mode" to "no-cors",
                    "Sec-Fetch-Site" to "cross-site",
                ),
            ),
        )
    }

    @Throws(RepositoryException::class, CancellationException::class)
    protected abstract suspend fun doHttpGet(uri: String): Document
}

/**
 * 从线路名与剧集名猜测字幕语言: 有的线路会叫 "简中" 和 "繁中". 都猜不出时为 `null`, 由调用方用数据源的默认值.
 * 在线站点类数据源 (Selector, JSON API) 共用.
 */
internal fun guessSubtitleLanguageIds(
    channel: String?,
    episodeName: String,
    parser: LabelFirstRawTitleParser,
): List<String>? {
    val languagesFromChannel = channel?.let { parser.parseSubtitleLanguages(it) } ?: emptyList()
    val languagesFromName = parser.parseSubtitleLanguages(episodeName)

    return when {
        languagesFromChannel.isEmpty() && languagesFromName.isEmpty() -> null
        else -> languagesFromChannel.asSequence()
            .plus(languagesFromName)
            .map { it.id }
            .toList()
            .ifEmpty { null }
    }
}

/**
 * 解析条目详情页的剧集列表. 纯函数, 供 [SelectorMediaSourceEngine.selectEpisodes] 与 [PageEvaluator] 共用.
 *
 * @return `null` if config is invalid
 */
internal fun selectEpisodesImpl(
    subjectDetailsPage: Element,
    subjectUrl: String,
    config: SelectorSearchConfig,
): SelectedChannelEpisodes? {
    val channelFormat = SelectorChannelFormat.findById(config.channelFormatId)
        ?: throw UnsupportedOperationException("Unsupported channel format: ${config.channelFormatId}")

    @Suppress("UNCHECKED_CAST")
    channelFormat as SelectorChannelFormat<SelectorFormatConfig>
    val formatConfig = config.getFormatConfig(channelFormat)
    if (!formatConfig.isValid()) {
        return null
    }

    val finalBaseUrl = kotlin.runCatching {
        URLBuilder(subjectUrl).apply {
            pathSegments = pathSegments.dropLast(1)
        }.buildString()
    }.getOrElse {
        return null
    }
    return channelFormat.select(
        subjectDetailsPage,
        finalBaseUrl,
        formatConfig,
    )
}

internal fun selectSubjectsForCaptchaProbe(
    document: Element,
    config: SelectorSearchConfig,
): List<WebSearchSubjectInfo>? {
    val subjectFormat = SelectorSubjectFormat.findById(config.subjectFormatId)
        ?: throw UnsupportedOperationException("Unsupported subject format: ${config.subjectFormatId}")

    @Suppress("UNCHECKED_CAST")
    subjectFormat as SelectorSubjectFormat<SelectorFormatConfig>

    val formatConfig = config.getFormatConfig(subjectFormat)
    if (!formatConfig.isValid()) {
        return null
    }
    return subjectFormat.select(document, config.finalBaseUrl, formatConfig)
}

// TODO: require MediaListFilterContext when context parameters
fun WebSearchSubjectInfo.asCandidate(): MediaListFilter.Candidate {
    val info = this
    return object : MediaListFilter.Candidate {
        override val originalTitle: String get() = info.name
        override val episodeRange: EpisodeRange? get() = null
    }
}

/**
 * 自动匹配阶段的条目顺序: [SelectorAutoMatchConfig.preferShorterName] 开启时按名称长度稳定排序, 否则保持页面顺序.
 * 浏览不经过这里.
 */
fun SelectorSearchConfig.orderSubjectsForAutoMatch(subjects: List<WebSearchSubjectInfo>): List<WebSearchSubjectInfo> {
    if (!autoMatch.preferShorterName) return subjects
    return subjects.sortedBy { it.name.length }
}

/**
 * 自动匹配阶段实际要搜索的回退关键词: 去掉按本配置归一化 ([MediaSourceEngineHelpers.getSearchKeyword]) 后与 [primary] 或彼此相同的
 * (取首词时「出包王女 第二季」与「出包王女」是同一个关键词), 保持原顺序.
 */
internal fun SelectorSearchConfig.distinctFallbackKeywords(primary: List<String>, fallback: List<String>): List<String> {
    fun normalize(name: String) = MediaSourceEngineHelpers.getSearchKeyword(
        name,
        removeSpecial = autoMatch.searchRemoveSpecial,
        useOnlyFirstWord = autoMatch.searchUseOnlyFirstWord,
    ).trim().lowercase()

    val seen = primary.mapTo(HashSet()) { normalize(it) }
    return fallback.filter { name ->
        val keyword = normalize(name)
        keyword.isNotEmpty() && seen.add(keyword)
    }
}

internal fun SelectorSearchConfig.createFiltersForEpisode(): List<MediaListFilter<MediaListFilterContext>> = buildList {
    // 不按条目名过滤: web 的剧集名称通常为 "第x集", 不包含条目名. 条目名匹配由 MediaSelector 负责.
    if (autoMatch.filterByEpisodeSort) add(MediaListFilters.ContainsAnyEpisodeInfo)
}

class DefaultSelectorMediaSourceEngine(
    /**
     * Engine 自己不会 cache 实例, 每次都调用 `.first()`.
     */
    private val client: ScopedHttpClient,
    private val ioDispatcher: CoroutineContext = Dispatchers.IO_,
) : SelectorMediaSourceEngine() {
    override suspend fun searchImpl(
        finalUrl: Url,
        subjectFormatId: SelectorFormatId,
    ): SearchSubjectResult = withContext(ioDispatcher) {
        try {
            client.use {
                prepareGet(finalUrl) {
                    acceptSelectorSearch(subjectFormatId)
                }.execute { response ->
                    when (response.status) {
                        HttpStatusCode.NotFound -> SearchSubjectResult(
                            finalUrl,
                            document = null,
                        )

                        // 限流不是验证码: 429 走独立的异常, 不伪装成 captchaKind.
                        HttpStatusCode.TooManyRequests -> throw RepositoryRateLimitedException()

                        in blockedSearchStatuses -> SearchSubjectResult(
                            finalUrl,
                            document = null,
                            captchaKind = detectCaptchaKindFromBlockedResponse(
                                finalUrl.toString(),
                                response.bodyAsText(),
                            ),
                        )

                        else -> {
                            val channel = response.body<ByteReadChannel>()
                            parseSearchResult(finalUrl, channel)
                        }
                    }
                }
            }
        } catch (e: ClientRequestException) {
            return@withContext when (e.response.status) {
                HttpStatusCode.NotFound -> SearchSubjectResult(
                    finalUrl,
                    document = null,
                )

                HttpStatusCode.TooManyRequests -> throw RepositoryRateLimitedException(cause = e)

                in blockedSearchStatuses -> SearchSubjectResult(
                    finalUrl,
                    document = null,
                    captchaKind = detectCaptchaKindFromBlockedResponse(
                        finalUrl.toString(),
                        runCatching { e.response.bodyAsText() }.getOrDefault(""),
                    ),
                )

                else -> throw RepositoryException.wrapOrThrowCancellation(e)
            }
        } catch (e: RepositoryException) {
            throw e
        } catch (e: Exception) {
            throw RepositoryException.wrapOrThrowCancellation(e)
        }
    }


    @Throws(RepositoryException::class, CancellationException::class)
    public override suspend fun doHttpGet(uri: String): Document = withContext(ioDispatcher) {
        try {
            client.use {
                prepareGet(uri) {
                    accept(ContentType.Text.Html)
                }.execute { response ->
                    if (response.status == HttpStatusCode.TooManyRequests) {
                        throw RepositoryRateLimitedException()
                    }
                    if (response.status in blockedSearchStatuses) {
                        throw WebPageCaptchaException(
                            uri,
                            detectCaptchaKindFromBlockedResponse(
                                uri,
                                response.bodyAsText(),
                            ),
                        )
                    }
                    parseDocument(
                        uri,
                        response.body<ByteReadChannel>(),
                    )
                }
            }
        } catch (e: ClientRequestException) {
            if (e.response.status == HttpStatusCode.TooManyRequests) {
                throw RepositoryRateLimitedException(cause = e)
            }
            if (e.response.status in blockedSearchStatuses) {
                throw WebPageCaptchaException(
                    uri,
                    detectCaptchaKindFromBlockedResponse(
                        uri,
                        runCatching { e.response.bodyAsText() }.getOrDefault(""),
                    ),
                )
            }
            throw e
        } catch (e: RepositoryException) {
            throw e
        } catch (e: Exception) {
            throw RepositoryException.wrapOrThrowCancellation(e)
        }
    }

    private fun detectCaptchaKindFromBlockedResponse(
        pageUrl: String,
        html: String,
    ): WebCaptchaKind {
        return WebCaptchaDetector.detect(pageUrl, html) ?: WebCaptchaKind.Unknown
    }

    private companion object {
        val blockedSearchStatuses = setOf(
            HttpStatusCode.Forbidden,
            HttpStatusCode(468, "Captcha Required"),
        )
    }

    private suspend fun parseSearchResult(
        finalUrl: Url,
        channel: ByteReadChannel,
    ): SearchSubjectResult {
        val html = readHtml(channel)
        return parseSearchResult(finalUrl, html)
    }

    private suspend fun parseDocument(
        uri: String,
        channel: ByteReadChannel,
    ): Document {
        val html = readHtml(channel)
        return parseDocument(uri, html)
    }

    private suspend fun readHtml(channel: ByteReadChannel): String {
        if (channel.peek(1)?.decodeToString() == "\"") {
            // 非常奇怪, 有时候会是一个字符串
            // slow path

            // Channel can only read once, and we may need to read twice, so we must cache
            var body = channel.readRemaining().readString()
            if (body.startsWith("\"")) {
                body = runCatching {
                    Json.parseToJsonElement(body).jsonPrimitive.content
                }.getOrNull() ?: body
            }
            return body
        } else {
            return channel.readRemaining().readString()
        }
    }
}
