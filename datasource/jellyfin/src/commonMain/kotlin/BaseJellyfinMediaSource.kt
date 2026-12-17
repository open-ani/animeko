/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.datasources.jellyfin

import io.ktor.client.call.body
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.request
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.appendPathSegments
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.asFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import me.him188.ani.datasources.api.DefaultMedia
import me.him188.ani.datasources.api.EpisodeSort
import me.him188.ani.datasources.api.MediaExtraFiles
import me.him188.ani.datasources.api.MediaProperties
import me.him188.ani.datasources.api.Subtitle
import me.him188.ani.datasources.api.SubtitleKind
import me.him188.ani.datasources.api.paging.SinglePagePagedSource
import me.him188.ani.datasources.api.paging.SizedSource
import me.him188.ani.datasources.api.source.ConnectionStatus
import me.him188.ani.datasources.api.source.HttpMediaSource
import me.him188.ani.datasources.api.source.MatchKind
import me.him188.ani.datasources.api.source.MediaFetchRequest
import me.him188.ani.datasources.api.source.MediaMatch
import me.him188.ani.datasources.api.source.MediaSourceKind
import me.him188.ani.datasources.api.source.MediaSourceLocation
import me.him188.ani.datasources.api.topic.EpisodeRange
import me.him188.ani.datasources.api.topic.FileSize
import me.him188.ani.datasources.api.topic.ResourceLocation
import me.him188.ani.utils.ktor.ScopedHttpClient
import me.him188.ani.utils.logging.warn

private const val TYPE_EPISODE = "Episode"
private const val TYPE_MOVIE = "Movie"
private const val TYPE_SEASON = "Season"
private const val TYPE_SERIES = "Series"
private const val TITLE_SEARCH_PAGE_SIZE = 50
private const val TITLE_SEARCH_MAX_PAGES = 4
private const val TITLE_SEARCH_ITEM_TYPES = "$TYPE_SERIES,$TYPE_SEASON,$TYPE_EPISODE,$TYPE_MOVIE"
private const val MEDIA_STREAMS_BATCH_SIZE = 50
private const val FIELD_PROVIDER_IDS = "ProviderIds"
private const val PROVIDER_ID_BANGUMI = "Bangumi"
private const val PROVIDER_ID_BANGUMI_SUBJECT = "BangumiSubject"

abstract class BaseJellyfinMediaSource(
    private val client: ScopedHttpClient,
) : HttpMediaSource() {
    companion object {
        const val PLAY_MODE_DOWNLOAD = "download"
        const val PLAY_MODE_STREAM = "stream"
        const val DEFAULT_TRANSCODE_BITRATE_MBPS = 20
        private const val BITS_PER_MBPS = 1_000_000L
    }

    abstract val baseUrl: String
    protected abstract val apiKeyQueryParameterName: String
    protected open val playMode: String get() = PLAY_MODE_DOWNLOAD
    protected open val transcode: Boolean get() = false
    protected open val transcodeBitrateMbps: Int get() = DEFAULT_TRANSCODE_BITRATE_MBPS

    protected data class Authorization(
        val userId: String,
        val accessToken: String,
        val headerValue: String,
    )

    protected abstract suspend fun getAuthorization(): Authorization

    protected open fun getMediaId(itemId: String): String = itemId

    protected open fun apiParameterName(name: String): String = name

    protected open val searchUsingBaseTitle: Boolean = false

    protected open fun getDownloadLocation(itemId: String, accessToken: String): ResourceLocation =
        ResourceLocation.HttpStreamingFile(getMediaUri(itemId, accessToken))

    /**
     * Invalidates [authorization] after the server rejects it.
     *
     * @return `true` when the request can be retried with a newly acquired authorization.
     */
    protected open suspend fun invalidateAuthorization(authorization: Authorization): Boolean = false

    override suspend fun checkConnection(): ConnectionStatus {
        try {
            doSearch(
                subjectName = "AA测试BB",
                limit = 1,
                enableTotalRecordCount = false,
            )
            return ConnectionStatus.SUCCESS
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return ConnectionStatus.FAILED
        }
    }

    override suspend fun fetch(query: MediaFetchRequest): SizedSource<MediaMatch> {
        return SinglePagePagedSource {
            val matches = hydrateMediaStreams(findBySubjectNames(query))
            val authorization = getAuthorization()
            matches
                .mapNotNull { it.toMediaMatch(query, authorization.accessToken) }
                .asFlow()
        }
    }

    /**
     * Tries all known subject names and their season-less variants in order, but stops once a
     * container (series or season) backed by Bangumi provider ids has been enumerated, as its
     * episodes then cover the whole subject. Results from other title matches are retained as a fallback,
     * see [preferVerified].
     */
    private suspend fun findBySubjectNames(query: MediaFetchRequest): List<MatchedItem> {
        val fallbackMatches = linkedMapOf<String, MatchedItem>()
        val discovery = DiscoveryCache()
        val searches = createSubjectSearches(query.subjectNames)

        for (subjectSearch in searches) {
            val searchTerm = if (searchUsingBaseTitle) parseSubjectName(subjectSearch.name).baseName else subjectSearch.name
            val searchResults = discovery.titles.getOrPut(searchTerm) { searchByTitle(searchTerm) }

            if (searchResults.isEmpty()) {
                continue
            }

            val preferredCandidates = searchResults.preferredCandidatesFor(subjectSearch.name, searches.map { it.name })
            val preferredMatches = findRequestedItems(
                preferredCandidates,
                query,
                subjectSearch.targetSeason,
                subjectSearch.name,
                subjectSearch.isExplicitSeasonTitle,
                discovery,
            )
            val matches = if (preferredMatches.isNotEmpty()) {
                preferredMatches
            } else {
                findRequestedItems(
                    searchResults.filterNot { candidate ->
                        preferredCandidates.any { it.Id == candidate.Id }
                    },
                    query,
                    subjectSearch.targetSeason,
                    subjectSearch.name,
                    subjectSearch.isExplicitSeasonTitle,
                    discovery,
                )
            }

            if (matches.isEmpty()) {
                continue
            }

            matches.forEach { match ->
                val existing = fallbackMatches[match.item.Id]
                if (existing == null || match.confidence > existing.confidence) {
                    fallbackMatches[match.item.Id] = match
                }
            }

            if (fallbackMatches.values.any { it.confidence != BangumiMatchConfidence.NONE && it.fromContainer }) {
                return fallbackMatches.values.preferVerified()
            }
        }

        return fallbackMatches.values.preferVerified()
    }

    /**
     * Matches backed by Bangumi provider ids supersede title-only guesses: once any item is verified, only
     * verified items and the other episodes of their containers are kept, so an unrelated library entry
     * sharing a title does not contribute its episodes.
     */
    private fun Collection<MatchedItem>.preferVerified(): List<MatchedItem> {
        val verifiedContainers = filter { it.confidence != BangumiMatchConfidence.NONE }
            .mapTo(HashSet()) { it.containerId }
        val kept = if (verifiedContainers.isEmpty()) this else filter { it.containerId in verifiedContainers }
        return kept.sortedByDescending { it.confidence }
    }

    private suspend fun searchByTitle(subjectName: String): List<Item> {
        val results = mutableListOf<Item>()
        for (page in 0 until TITLE_SEARCH_MAX_PAGES) {
            val pageItems = doSearch(
                subjectName = subjectName,
                fields = FIELD_PROVIDER_IDS,
                includeItemTypes = TITLE_SEARCH_ITEM_TYPES,
                startIndex = page * TITLE_SEARCH_PAGE_SIZE,
                limit = TITLE_SEARCH_PAGE_SIZE,
                enableTotalRecordCount = false,
            ).Items
            results += pageItems.filter(Item::isSupportedSearchResult)
            if (pageItems.size < TITLE_SEARCH_PAGE_SIZE) {
                break
            }
        }
        return results.distinctBy(Item::Id)
    }

    /**
     * Prefer the narrowest exact container so a season title does not expand the whole series.
     */
    private fun List<Item>.preferredCandidatesFor(subjectName: String, subjectNames: List<String>): List<Item> {
        val exactMatches = filter { it.hasExactTitle(subjectName) }.ifEmpty {
            filter { item -> subjectNames.any { item.hasExactTitle(it) } }
        }
        if (exactMatches.isEmpty()) return this

        return exactMatches.filter { it.Type == TYPE_SEASON }
            .ifEmpty { exactMatches.filter { it.Type == TYPE_MOVIE } }
            .ifEmpty { exactMatches.filter { it.Type == TYPE_SERIES } }
            .ifEmpty { exactMatches.filter { it.Type == TYPE_EPISODE } }
    }

    /** One fetch shares container responses across aliases; subsequent fetches read the server again. */
    private class DiscoveryCache {
        val titles = mutableMapOf<String, List<Item>>()
        val seasons = mutableMapOf<String, List<Item>>()
        val episodes = mutableMapOf<Pair<String, Int>, List<Item>>()
        val children = mutableMapOf<String, List<Item>>()
    }

    private suspend fun findRequestedItems(
        candidates: List<Item>,
        query: MediaFetchRequest,
        targetSeason: Int?,
        searchName: String,
        isExplicitSeasonTitle: Boolean,
        discovery: DiscoveryCache,
    ): List<MatchedItem> {
        return buildList {
            for (candidate in candidates) {
                val containerSubjectMatch = candidate.containerSubjectIdMatch(query)
                val episodeMatch = candidate.episodeIdMatch(query)
                if (
                    containerSubjectMatch == ProviderIdMatch.CONFLICT ||
                    episodeMatch == ProviderIdMatch.CONFLICT
                ) {
                    continue
                }
                if (
                    containerSubjectMatch != ProviderIdMatch.MATCH &&
                    episodeMatch != ProviderIdMatch.MATCH &&
                    candidate.hasConflictingTargetSeason(targetSeason)
                ) {
                    continue
                }
                if (
                    containerSubjectMatch != ProviderIdMatch.MATCH &&
                    episodeMatch != ProviderIdMatch.MATCH &&
                    !candidate.hasExactContainerTitle(searchName) &&
                    !candidate.matchesTargetSeason(targetSeason)
                ) {
                    continue
                }

                val requestedItems: List<RequestedItem> = when (candidate.Type) {
                    TYPE_SERIES -> {
                        val seasons = discovery.seasons.getOrPut(candidate.Id) {
                            doGetSeasons(seriesId = candidate.Id).Items
                        }
                        val seriesSubjectMatch = candidate.seriesSubjectIdMatch(query)
                        val matchesExplicitSeasonTitle =
                            isExplicitSeasonTitle && candidate.hasExactContainerTitle(searchName)
                        val hasIsolatedSeriesEvidence =
                            seriesSubjectMatch == ProviderIdMatch.MATCH || matchesExplicitSeasonTitle
                        // S00 specials do not make an isolated series a multi-season library.
                        // Only its sole non-special season can use the series' subject identity.
                        val locallyNumberedSeason = seasons.singleOrNull { it.IndexNumber != 0 }
                            ?.takeIf { hasIsolatedSeriesEvidence }
                        val matchedSeasons = seasons.mapNotNull { season ->
                            val seasonSubjectMatch = season.containerSubjectIdMatch(query)
                            when {
                                seasonSubjectMatch == ProviderIdMatch.CONFLICT -> null
                                seasonSubjectMatch == ProviderIdMatch.MATCH ->
                                    MatchedSeason(season, inheritedSubjectMatch = true)

                                season == locallyNumberedSeason ->
                                    MatchedSeason(
                                        season,
                                        inheritedSubjectMatch =
                                            seriesSubjectMatch == ProviderIdMatch.MATCH,
                                    )

                                season.hasConflictingTargetSeason(targetSeason) -> null

                                season.hasExactContainerTitle(searchName) ->
                                    MatchedSeason(season, inheritedSubjectMatch = false)

                                season.matchesTargetSeason(targetSeason) ->
                                    MatchedSeason(season, inheritedSubjectMatch = false)

                                else -> null
                            }
                        }

                        if (matchedSeasons.isNotEmpty()) {
                            buildList {
                                for ((season, inheritedSubjectMatch) in matchedSeasons) {
                                    val episodeItems = season.IndexNumber?.let { seasonNumber ->
                                        discovery.episodes.getOrPut(candidate.Id to seasonNumber) {
                                            doGetEpisodes(seriesId = candidate.Id, seasonNum = seasonNumber).Items
                                        }
                                    } ?: discovery.children.getOrPut(season.Id) {
                                        doSearch(
                                            parentId = season.Id,
                                            fields = FIELD_PROVIDER_IDS,
                                            enableTotalRecordCount = false,
                                        ).Items
                                    }
                                    episodeItems
                                        .filter(Item::isPlayableSearchResult)
                                        .forEach { item ->
                                            add(
                                                RequestedItem(
                                                    item = item,
                                                    inheritedSubjectMatch = inheritedSubjectMatch,
                                                    fromContainer = true,
                                                ),
                                            )
                                        }
                                }
                            }
                        } else {
                            discovery.children.getOrPut(candidate.Id) {
                                doSearch(
                                    parentId = candidate.Id,
                                    fields = FIELD_PROVIDER_IDS,
                                    enableTotalRecordCount = false,
                                ).Items
                            }
                                .filter(Item::isPlayableSearchResult)
                                .filter { item ->
                                    val itemSubjectMatch = item.containerSubjectIdMatch(query)
                                    val itemEpisodeMatch = item.episodeIdMatch(query)
                                    when {
                                        itemSubjectMatch == ProviderIdMatch.CONFLICT -> false
                                        itemEpisodeMatch == ProviderIdMatch.CONFLICT -> false
                                        itemSubjectMatch == ProviderIdMatch.MATCH -> true
                                        itemEpisodeMatch == ProviderIdMatch.MATCH -> true
                                        item.hasConflictingTargetSeason(targetSeason) -> false
                                        item.hasExactContainerTitle(searchName) -> true
                                        else -> item.matchesTargetSeason(targetSeason)
                                    }
                                }
                                .map { RequestedItem(it, inheritedSubjectMatch = false, fromContainer = true) }
                        }
                    }

                    TYPE_SEASON -> {
                        discovery.children.getOrPut(candidate.Id) {
                            doSearch(
                                parentId = candidate.Id,
                                fields = FIELD_PROVIDER_IDS,
                                enableTotalRecordCount = false,
                            ).Items
                        }
                            .filter(Item::isPlayableSearchResult)
                            .map {
                                RequestedItem(
                                    item = it,
                                    inheritedSubjectMatch =
                                        containerSubjectMatch == ProviderIdMatch.MATCH,
                                    fromContainer = true,
                                )
                            }
                    }

                    TYPE_EPISODE, TYPE_MOVIE -> listOf(
                        RequestedItem(
                            item = candidate,
                            inheritedSubjectMatch = containerSubjectMatch == ProviderIdMatch.MATCH,
                            fromContainer = false,
                        ),
                    )

                    else -> emptyList()
                }

                requestedItems.forEach itemLoop@ { requestedItem ->
                    val item = requestedItem.item
                    val confidence = item.bangumiMatchConfidence(
                        query = query,
                        inheritedSubjectMatch = requestedItem.inheritedSubjectMatch,
                    ) ?: return@itemLoop
                    add(MatchedItem(item, confidence, requestedItem.fromContainer, containerId = candidate.Id))
                }
            }
        }.groupBy { it.item.Id }
            .values
            .map { matches -> matches.maxWith(compareBy({ it.confidence }, { it.fromContainer })) }
            .sortedByDescending { it.confidence }
    }

    /**
     * MediaStreams is large and unnecessary during discovery. Fetch it only for selected items.
     * Bounded batches keep the item ids query within reverse proxy request URI limits.
     * If this optional enrichment fails, keep the playable item and continue without subtitles.
     */
    private suspend fun hydrateMediaStreams(matches: List<MatchedItem>): List<MatchedItem> {
        if (matches.isEmpty()) return emptyList()

        val hydratedItems = buildMap {
            for (batch in matches.distinctBy { it.item.Id }.chunked(MEDIA_STREAMS_BATCH_SIZE)) {
                try {
                    doSearch(
                        recursive = false,
                        itemIds = batch.joinToString(",") { it.item.Id },
                        fields = "MediaStreams",
                        limit = batch.size,
                        enableTotalRecordCount = false,
                    ).Items.forEach { put(it.Id, it) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    logger.warn(e) {
                        "Failed to load MediaStreams for Jellyfin items; continuing without subtitle metadata for this batch"
                    }
                }
            }
        }

        return matches.map { match ->
            val item = match.item
            match.copy(
                item = hydratedItems[item.Id]
                    ?.let { item.copy(MediaStreams = it.MediaStreams) }
                    ?: item,
            )
        }
    }

    /**
     * Episode number in the subject: the Bangumi episode in [MediaFetchRequest.episodes] with the item's
     * Bangumi episode provider id wins; without that mapping, the current episode's number is used when
     * the item's provider id identifies it and Jellyfin's own number is stale; otherwise Jellyfin's number.
     */
    private fun MatchedItem.toMediaMatch(
        query: MediaFetchRequest,
        accessToken: String,
    ): MediaMatch? = with(item) {
        val (originalTitle, episodeRange) = when (Type) {
            TYPE_EPISODE -> {
                val indexNumber = IndexNumber ?: return null
                val jellyfinEpisodeSort = EpisodeSort(indexNumber)
                val mappedEpisode = providerId(PROVIDER_ID_BANGUMI)?.let { id ->
                    query.episodes.firstOrNull { it.episodeId == id }
                }
                val selectedEpisodeSort = when {
                    mappedEpisode != null -> mappedEpisode.ep ?: mappedEpisode.sort

                    confidence == BangumiMatchConfidence.EPISODE &&
                            jellyfinEpisodeSort != query.episodeSort &&
                            jellyfinEpisodeSort != query.episodeEp -> query.episodeEp ?: query.episodeSort

                    else -> jellyfinEpisodeSort
                }
                "$indexNumber $Name" to EpisodeRange.single(selectedEpisodeSort)
            }

            TYPE_MOVIE -> Name to EpisodeRange.unknownSeason()
            else -> return null
        }

        return MediaMatch(
            media = DefaultMedia(
                mediaId = getMediaId(Id),
                mediaSourceId = mediaSourceId,
                originalUrl = "$baseUrl/Items/$Id",
                download = getDownloadLocation(Id, accessToken),
                originalTitle = originalTitle,
                publishedTime = 0,
                properties = MediaProperties(
                    subjectName = subjectNameFor(query),
                    episodeName = Name,
                    subtitleLanguageIds = listOf("CHS"),
                    resolution = "1080P",
                    alliance = mediaSourceId,
                    size = FileSize.Unspecified,
                    subtitleKind = SubtitleKind.EXTERNAL_PROVIDED,
                ),
                extraFiles = MediaExtraFiles(
                    subtitles = getSubtitles(Id, Id, MediaStreams, accessToken),
                ),
                episodeRange = episodeRange,
                location = MediaSourceLocation.Lan,
                kind = MediaSourceKind.WEB,
            ),
            kind = if (confidence != BangumiMatchConfidence.NONE) {
                MatchKind.EXACT
            } else {
                MatchKind.FUZZY
            },
        )
    }

    protected fun getMediaUri(itemId: String, accessToken: String, mediaSourceId: String = itemId): String =
        URLBuilder(baseUrl).apply {
            when (playMode) {
                PLAY_MODE_DOWNLOAD -> appendPathSegments("Items", itemId, "Download", encodeSlash = true)
                PLAY_MODE_STREAM -> {
                    if (transcode) {
                        appendPathSegments("Videos", itemId, "master.m3u8", encodeSlash = true)
                        val bitrateBps = transcodeBitrateMbps.coerceAtLeast(1) * BITS_PER_MBPS
                        parameters.append("MediaSourceId", mediaSourceId)
                        parameters.append("VideoCodec", "h264")
                        parameters.append("AudioCodec", "aac")
                        parameters.append("VideoBitrate", bitrateBps.toString())
                        parameters.append("MaxStreamingBitrate", bitrateBps.toString())
                    } else {
                        appendPathSegments("Videos", itemId, "stream", encodeSlash = true)
                        parameters.append("static", "true")
                        parameters.append("MediaSourceId", mediaSourceId)
                    }
                }
                else -> error("Unknown Jellyfin play mode: $playMode")
            }
            parameters.append(apiKeyQueryParameterName, accessToken)
        }.buildString()

    internal fun getSubtitles(
        itemId: String,
        mediaSourceId: String,
        mediaStreams: List<MediaStream>,
        accessToken: String,
    ): List<Subtitle> {
        return mediaStreams
            .filter { it.Type == "Subtitle" && it.IsTextSubtitleStream && it.IsExternal && it.Index >= 0 }
            .map { stream ->
                val rawCodec = stream.Codec.orEmpty().lowercase()
                val (requestFormat, mimeType) = when (rawCodec) {
                    "ass", "ssa" -> rawCodec to "text/x-ssa"
                    "", "srt", "subrip" -> "srt" to "application/x-subrip"
                    // 将 vtt/webvtt 请求为 srt，避免服务端 VttWriter 附加的 region/line 定位信息导致 mpv 无法渲染
                    "vtt", "webvtt" -> "srt" to "application/x-subrip"
                    else -> rawCodec to "application/octet-stream"
                }
                Subtitle(
                    uri = getSubtitleUri(itemId, mediaSourceId, stream.Index, requestFormat, accessToken),
                    language = stream.Language,
                    mimeType = mimeType,
                    label = formatSubtitleLabel(stream),
                )
            }
    }

    private fun formatSubtitleLabel(stream: MediaStream): String? {
        val title = stream.Title?.trim()?.takeIf {
            it.isNotBlank() && !it.equals("Undefined", ignoreCase = true) && it != "未定义"
        }
        if (title != null) return title

        return when (stream.Language?.trim()?.lowercase()) {
            "chs", "sc", "zh-cn", "zh-hans" -> "简体中文"
            "cht", "tc", "zh-tw", "zh-hk", "zh-hant" -> "繁体中文"
            "chi", "zho", "zh" -> "中文"
            "jpn", "ja" -> "日语"
            "eng", "en" -> "英语"
            else -> stream.Language?.takeIf { it.isNotBlank() } ?: stream.Codec?.uppercase()
        }
    }

    private fun getSubtitleUri(itemId: String, mediaSourceId: String, index: Int, codec: String, accessToken: String): String =
        URLBuilder(baseUrl).apply {
            appendPathSegments("Videos", itemId, mediaSourceId, "Subtitles", index.toString(), "0", "Stream.$codec", encodeSlash = true)
            parameters.append(apiKeyQueryParameterName, accessToken)
        }.buildString()

    private data class ParsedSubjectName(
        val baseName: String,
        val targetSeason: Int?,
    )

    private data class SubjectSearch(
        val name: String,
        val targetSeason: Int?,
        val isExplicitSeasonTitle: Boolean,
    )

    private fun createSubjectSearches(subjectNames: List<String>): List<SubjectSearch> {
        val parsedNames = subjectNames
            .asSequence()
            .map(String::trim)
            .filter(String::isNotBlank)
            .distinct()
            .map { name -> name to parseSubjectName(name) }
            .toList()
        val sharedTargetSeason = parsedNames
            .mapNotNull { (_, parsed) -> parsed.targetSeason }
            .distinct()
            .singleOrNull()

        return parsedNames
            .asSequence()
            .flatMap { (name, parsed) ->
                val targetSeason = parsed.targetSeason ?: sharedTargetSeason
                sequence {
                    yield(
                        SubjectSearch(
                            name = name,
                            targetSeason = targetSeason,
                            isExplicitSeasonTitle = parsed.targetSeason != null,
                        ),
                    )
                    if (parsed.baseName != name) {
                        yield(
                            SubjectSearch(
                                name = parsed.baseName,
                                targetSeason = targetSeason,
                                isExplicitSeasonTitle = false,
                            ),
                        )
                    }
                }
            }
            .distinctBy { search -> search.name.lowercase() to search.targetSeason }
            .toList()
    }

    private fun parseSubjectName(name: String): ParsedSubjectName {
        // Chinese: "无职转生 第三季 ～到了异世界就拿出真本事～" → base="无职转生", season=3
        val chineseSeasonRegex = Regex("第\\s*([0-9]+|[一二三四五六七八九十]+)\\s*季")
        val chineseMatch = chineseSeasonRegex.find(name)
        if (chineseMatch != null) {
            val baseName = name.substring(0, chineseMatch.range.first).trim()
            if (baseName.isNotEmpty()) {
                val number = chineseMatch.groupValues[1]
                return ParsedSubjectName(baseName, number.toIntOrNull() ?: chineseToNumber(number))
            }
        }
        // English: "Mushoku Tensei Season 2", "Mushoku Tensei S2"
        val enSeasonRegex = Regex("""\b(?:Season|S)\s*(\d+)\b""", RegexOption.IGNORE_CASE)
        val enMatch = enSeasonRegex.find(name)
        if (enMatch != null) {
            val baseName = name.substring(0, enMatch.range.first).trim()
            if (baseName.isNotEmpty()) {
                return ParsedSubjectName(baseName, enMatch.groupValues[1].toIntOrNull())
            }
        }
        return ParsedSubjectName(name, null)
    }

    private fun chineseToNumber(chinese: String): Int? {
        val digits = "一二三四五六七八九"
        if (chinese.length == 1 && chinese[0] in digits) {
            return digits.indexOf(chinese[0]) + 1
        }
        val match = Regex("([一二三四五六七八九]?)十([一二三四五六七八九]?)").matchEntire(chinese)
            ?: return null
        val tens = match.groupValues[1].firstOrNull()?.let { digits.indexOf(it) + 1 } ?: 1
        val ones = match.groupValues[2].firstOrNull()?.let { digits.indexOf(it) + 1 } ?: 0
        return tens * 10 + ones
    }

    private suspend fun doGetSeasons(seriesId: String): SearchResponse {
        return authorizedGet("$baseUrl/Shows/$seriesId/Seasons") {
            parameter(apiParameterName("fields"), FIELD_PROVIDER_IDS)
        }
    }

    private suspend fun doGetEpisodes(seriesId: String, seasonNum: Int): SearchResponse {
        return authorizedGet("$baseUrl/Shows/$seriesId/Episodes") {
            parameter(apiParameterName("Season"), seasonNum)
            parameter(apiParameterName("fields"), FIELD_PROVIDER_IDS)
        }
    }

    private suspend fun doSearch(
        subjectName: String? = null,
        recursive: Boolean = true,
        parentId: String? = null,
        itemIds: String? = null,
        fields: String? = null,
        includeItemTypes: String? = null,
        startIndex: Int? = null,
        limit: Int? = null,
        enableTotalRecordCount: Boolean? = null,
    ): SearchResponse {
        return authorizedGet("$baseUrl/Items") {
            parameter(apiParameterName("enableImages"), false)
            parameter(apiParameterName("recursive"), recursive)
            subjectName?.let { parameter(apiParameterName("searchTerm"), it) }
            parentId?.let { parameter(apiParameterName("parentId"), it) }
            itemIds?.let { parameter(apiParameterName("ids"), it) }
            fields?.let { parameter(apiParameterName("fields"), it) }
            includeItemTypes?.let { parameter(apiParameterName("includeItemTypes"), it) }
            startIndex?.let { parameter(apiParameterName("startIndex"), it) }
            limit?.let { parameter(apiParameterName("limit"), it) }
            enableTotalRecordCount?.let { parameter(apiParameterName("enableTotalRecordCount"), it) }
        }
    }

    protected suspend fun authorizedGetJson(
        url: String,
        configure: HttpRequestBuilder.() -> Unit = {},
    ): JsonObject = authorizedGet(url, configure)

    protected suspend fun authorizedPostJson(
        url: String,
        configure: HttpRequestBuilder.() -> Unit,
    ): JsonObject = authorizedRequest(url, HttpMethod.Post, configure)

    protected suspend fun authorizedDelete(
        url: String,
        configure: HttpRequestBuilder.() -> Unit,
    ): Unit = authorizedRequest(url, HttpMethod.Delete, configure)

    private suspend inline fun <reified T> authorizedGet(
        url: String,
        crossinline configure: HttpRequestBuilder.() -> Unit = {},
    ): T = authorizedRequest(url, HttpMethod.Get, configure)

    private suspend inline fun <reified T> authorizedRequest(
        url: String,
        method: HttpMethod,
        crossinline configure: HttpRequestBuilder.() -> Unit,
    ): T {
        var authorization = getAuthorization()
        var hasRetried = false

        while (true) {
            try {
                return client.use {
                    val response = request(url) {
                        this.method = method
                        header(HttpHeaders.Authorization, authorization.headerValue)
                        parameter(apiParameterName("userId"), authorization.userId)
                        configure()
                    }
                    if (response.status == HttpStatusCode.Unauthorized) {
                        throw JellyfinAuthorizationException()
                    }
                    response.body()
                }
            } catch (e: JellyfinAuthorizationException) {
                if (hasRetried || !invalidateAuthorization(authorization)) {
                    throw e
                }
            } catch (e: ClientRequestException) {
                if (e.response.status != HttpStatusCode.Unauthorized ||
                    hasRetried ||
                    !invalidateAuthorization(authorization)
                ) {
                    throw e
                }
            }

            hasRetried = true
            authorization = getAuthorization()
        }
    }
}

private val Item.isSupportedSearchResult: Boolean
    get() = Type == TYPE_SERIES || Type == TYPE_SEASON || Type == TYPE_EPISODE || Type == TYPE_MOVIE

private val Item.isPlayableSearchResult: Boolean
    get() = Type == TYPE_EPISODE || Type == TYPE_MOVIE

private fun Item.matchesTargetSeason(targetSeason: Int?): Boolean {
    if (Type == TYPE_MOVIE) return false
    if (targetSeason == null) return true
    return when (Type) {
        TYPE_SEASON -> IndexNumber == targetSeason
        TYPE_EPISODE -> ParentIndexNumber == targetSeason
        else -> true
    }
}

private fun Item.hasConflictingTargetSeason(targetSeason: Int?): Boolean {
    if (targetSeason == null) return false
    val actualSeason = when (Type) {
        TYPE_SEASON -> IndexNumber
        TYPE_EPISODE -> ParentIndexNumber
        else -> null
    }
    return actualSeason != null && actualSeason != targetSeason
}

private fun Item.subjectNameFor(query: MediaFetchRequest): String? {
    val matchingSeasonName = SeasonName
        ?.trim()
        ?.takeIf(String::isNotEmpty)
        ?.takeIf { seasonName ->
            sequenceOf(query.subjectNameCN)
                .plus(query.subjectNames.asSequence())
                .filterNotNull()
                .map(String::trim)
                .any { it.equals(seasonName, ignoreCase = true) }
        }
    return matchingSeasonName
        ?: query.subjectNames.firstOrNull()?.takeIf(String::isNotBlank)
        ?: query.subjectNameCN?.takeIf(String::isNotBlank)
        ?: SeriesName?.takeIf(String::isNotBlank)
}

private fun Item.hasExactTitle(subjectName: String): Boolean {
    return sequenceOf(Name, SeasonName, SeriesName, OriginalTitle)
        .filterNotNull()
        .map(String::trim)
        .any { it.equals(subjectName, ignoreCase = true) }
}

private fun Item.hasExactContainerTitle(subjectName: String): Boolean {
    val titles = when (Type) {
        TYPE_EPISODE -> sequenceOf(SeasonName)
        TYPE_MOVIE, TYPE_SEASON, TYPE_SERIES -> sequenceOf(Name, OriginalTitle)
        else -> emptySequence()
    }
    return titles
        .filterNotNull()
        .map(String::trim)
        .any { it.equals(subjectName, ignoreCase = true) }
}

private fun Item.containerSubjectIdMatch(query: MediaFetchRequest): ProviderIdMatch {
    // A Jellyfin Series can contain several Bangumi subjects, one per season. Its provider ID
    // commonly points to the first season, so it cannot authenticate or reject a child episode.
    if (Type == TYPE_SERIES) return ProviderIdMatch.UNKNOWN

    val actualSubjectId = when (Type) {
        TYPE_EPISODE -> providerId(PROVIDER_ID_BANGUMI_SUBJECT)
        TYPE_MOVIE, TYPE_SEASON -> providerId(PROVIDER_ID_BANGUMI)
        else -> null
    }
    return compareProviderId(actualSubjectId, query.subjectId)
}

private fun Item.seriesSubjectIdMatch(query: MediaFetchRequest): ProviderIdMatch {
    if (Type != TYPE_SERIES) return ProviderIdMatch.UNKNOWN
    return compareProviderId(providerId(PROVIDER_ID_BANGUMI), query.subjectId)
}

private fun Item.episodeIdMatch(query: MediaFetchRequest): ProviderIdMatch {
    if (Type != TYPE_EPISODE) return ProviderIdMatch.UNKNOWN
    val actual = providerId(PROVIDER_ID_BANGUMI) ?: return ProviderIdMatch.UNKNOWN
    if (query.episodes.isNotEmpty()) {
        return if (query.episodes.any { it.episodeId.trim() == actual }) {
            ProviderIdMatch.MATCH
        } else {
            ProviderIdMatch.CONFLICT
        }
    }
    // Without the subject's episode list, a different id may belong to a sibling episode.
    return if (compareProviderId(actual, query.episodeId) == ProviderIdMatch.MATCH) {
        ProviderIdMatch.MATCH
    } else {
        ProviderIdMatch.UNKNOWN
    }
}

private fun Item.bangumiMatchConfidence(
    query: MediaFetchRequest,
    inheritedSubjectMatch: Boolean,
): BangumiMatchConfidence? {
    val subjectMatch = when (Type) {
        TYPE_EPISODE -> compareProviderId(
            providerId(PROVIDER_ID_BANGUMI_SUBJECT),
            query.subjectId,
        )

        TYPE_MOVIE -> compareProviderId(
            providerId(PROVIDER_ID_BANGUMI),
            query.subjectId,
        )

        else -> ProviderIdMatch.UNKNOWN
    }
    if (subjectMatch == ProviderIdMatch.CONFLICT) return null

    val episodeMatch = episodeIdMatch(query)
    if (episodeMatch == ProviderIdMatch.CONFLICT) return null

    return when {
        episodeMatch == ProviderIdMatch.MATCH -> BangumiMatchConfidence.EPISODE
        subjectMatch == ProviderIdMatch.MATCH || inheritedSubjectMatch ->
            BangumiMatchConfidence.SUBJECT

        else -> BangumiMatchConfidence.NONE
    }
}

private fun Item.providerId(name: String): String? {
    return ProviderIds.entries
        .firstOrNull { it.key.equals(name, ignoreCase = true) }
        ?.value
        ?.trim()
        ?.takeIf(String::isNotEmpty)
}

private fun compareProviderId(actual: String?, expected: String): ProviderIdMatch {
    val normalizedExpected = expected.trim().takeIf(String::isNotEmpty)
        ?: return ProviderIdMatch.UNKNOWN
    val normalizedActual = actual?.trim()?.takeIf(String::isNotEmpty)
        ?: return ProviderIdMatch.UNKNOWN
    return if (normalizedActual == normalizedExpected) {
        ProviderIdMatch.MATCH
    } else {
        ProviderIdMatch.CONFLICT
    }
}

private enum class ProviderIdMatch {
    UNKNOWN,
    MATCH,
    CONFLICT,
}

private enum class BangumiMatchConfidence {
    NONE,
    SUBJECT,
    EPISODE,
}

private data class MatchedItem(
    val item: Item,
    val confidence: BangumiMatchConfidence,
    /**
     * Enumerated from a series or season, so the container's other episodes were fetched too.
     */
    val fromContainer: Boolean,
    /**
     * Id of the search result this item came from: the series or season it was enumerated from,
     * or the item itself when it was a direct hit.
     */
    val containerId: String,
)

private data class RequestedItem(
    val item: Item,
    val inheritedSubjectMatch: Boolean,
    val fromContainer: Boolean,
)

private data class MatchedSeason(
    val item: Item,
    val inheritedSubjectMatch: Boolean,
)

private class JellyfinAuthorizationException :
    IllegalStateException("Jellyfin rejected the configured authorization")

@Serializable
private class SearchResponse(
    val Items: List<Item> = emptyList(),
)

@Serializable
@Suppress("PropertyName")
internal data class MediaStream(
    val Title: String? = null,
    val DisplayTitle: String? = null,
    val Language: String? = null,
    val Type: String,
    val Codec: String? = null,
    val Index: Int = -1,
    val IsExternal: Boolean = false,
    val IsTextSubtitleStream: Boolean = false,
)

@Serializable
@Suppress("PropertyName")
private data class Item(
    val Name: String,
    val SeasonName: String? = null,
    val SeriesName: String? = null,
    val Id: String,
    val OriginalTitle: String? = null,
    val IndexNumber: Int? = null,
    val ParentIndexNumber: Int? = null,
    val Type: String,
    val ProviderIds: Map<String, String> = emptyMap(),
    val MediaStreams: List<MediaStream> = emptyList(),
)
