/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.bilibili

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import me.him188.ani.app.data.models.subject.SubjectCollectionInfo
import me.him188.ani.app.data.network.AnimeScheduleService
import me.him188.ani.app.data.repository.episode.EpisodeCollectionRepository
import me.him188.ani.app.data.repository.subject.SubjectCollectionRepository
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.warn
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.time.Duration.Companion.milliseconds

/**
 * 把哔哩哔哩的追番列表导入 Ani 的收藏. 三步: [fetchFollows] 读取追番列表, [preview] 对应到 Bangumi 条目并计算修改,
 * 用户确认后 [apply] 写入.
 *
 * 对应关系来自 bangumi-data (由 Ani 服务器查询), 没有收录的番不导入. 修改规则见 [planBilibiliImport].
 */
class BilibiliImporter(
    private val animeScheduleService: AnimeScheduleService,
    private val subjectCollectionRepository: SubjectCollectionRepository,
    private val episodeCollectionRepository: EpisodeCollectionRepository,
    /**
     * [apply] 在这里运行, 离开导入页面不会中断写入.
     */
    private val applicationScope: CoroutineScope,
) {
    private val logger = logger<BilibiliImporter>()

    /**
     * 读取全部追番. [onProgress] 的参数为已读取数与总数.
     */
    suspend fun fetchFollows(
        client: BilibiliClient,
        session: BilibiliSession,
        onProgress: (loaded: Int, total: Int) -> Unit = { _, _ -> },
    ): List<BilibiliFollow> {
        val follows = ArrayList<BilibiliFollow>()
        var page = 1
        while (true) {
            val result = client.getFollowListPage(session, page)
            follows += result.items
            onProgress(follows.size, result.total)
            if (result.items.isEmpty() || follows.size >= result.total) break
            page++
            delay(PAGE_INTERVAL) // 连续请求过快会被风控拦截
        }
        return follows.distinctBy { it.mediaId }
    }

    /**
     * 查出每部番对应的条目, 从服务器读取条目当前的收藏 (只更新本地缓存), 计算要做的修改.
     * [onProgress] 的参数为已读取的条目数与总数.
     */
    @OptIn(ExperimentalAtomicApi::class)
    suspend fun preview(
        follows: List<BilibiliFollow>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): List<BilibiliImportEntry> {
        val subjectIds = follows.chunked(SUBJECT_LOOKUP_CHUNK).flatMap { chunk ->
            animeScheduleService.batchGetBilibiliSubjects(chunk.map { it.mediaId }).also {
                check(it.size == chunk.size) { "Expected ${chunk.size} results, got ${it.size}" }
            }
        }
        val assignment = assignBilibiliFollows(follows.zip(subjectIds))
        val done = AtomicInt(0)
        val semaphore = Semaphore(SUBJECT_FETCH_CONCURRENCY)
        onProgress(0, assignment.toFetch.size)
        val fetched = coroutineScope {
            assignment.toFetch.map { (subjectId, follow) ->
                async {
                    semaphore.withPermit { previewSubject(subjectId, follow) }
                        .also { onProgress(done.incrementAndFetch(), assignment.toFetch.size) }
                }
            }.awaitAll()
        }
        return fetched + assignment.entries
    }

    private suspend fun previewSubject(subjectId: Int, follow: BilibiliFollow): BilibiliImportEntry {
        val collection = try {
            subjectCollectionRepository.fetchSubjectCollection(subjectId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "Failed to load subject $subjectId for bilibili media ${follow.mediaId}" }
            null
        }
        return if (collection == null) {
            BilibiliImportEntry.Failed(follow, subjectId)
        } else {
            BilibiliImportEntry.Matched(
                follow = follow,
                subject = collection,
                change = planBilibiliImport(follow, collection.collectionType, collection.episodes),
            )
        }
    }

    /**
     * 写入 [entries] 中的修改. 一部番失败不影响其他番. 返回失败的条目.
     *
     * 写入在 [applicationScope] 中进行, 调用方被取消时写入继续.
     */
    suspend fun apply(
        entries: List<BilibiliImportEntry.Matched>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): List<BilibiliImportEntry.Matched> = applicationScope.async { applyAll(entries, onProgress) }.await()

    private suspend fun applyAll(
        entries: List<BilibiliImportEntry.Matched>,
        onProgress: (done: Int, total: Int) -> Unit,
    ): List<BilibiliImportEntry.Matched> {
        val toApply = entries.filter { !it.change.isEmpty }
        val failed = ArrayList<BilibiliImportEntry.Matched>()
        toApply.forEachIndexed { index, entry ->
            try {
                entry.change.collectionType?.let {
                    subjectCollectionRepository.setSubjectCollectionTypeOrDelete(entry.subjectId, it)
                }
                // 只写本地队列, 由 EpisodeCollectionSyncer 批量推送. 条目要先被收藏, 服务器才接受剧集进度.
                episodeCollectionRepository.setEpisodesWatched(entry.subjectId, entry.change.episodeIds)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn(e) { "Failed to import bilibili media ${entry.follow.mediaId} into subject ${entry.subjectId}" }
                failed += entry
            }
            onProgress(index + 1, toApply.size)
        }
        return failed
    }

    private companion object {
        val PAGE_INTERVAL = 300.milliseconds
        const val SUBJECT_LOOKUP_CHUNK = 500
        const val SUBJECT_FETCH_CONCURRENCY = 4
    }
}

/**
 * [assignBilibiliFollows] 的结果.
 *
 * @property toFetch 需要读取条目再计算修改的 (条目 ID, 追番)
 * @property entries 不需要读取条目就能确定的预览项
 */
class BilibiliFollowAssignment(
    val toFetch: List<Pair<Int, BilibiliFollow>>,
    val entries: List<BilibiliImportEntry>,
)

/**
 * 决定每部番导入到哪些条目. [follows] 中每部番附带它对应的条目 ID.
 *
 * - 没有对应条目的番为 [BilibiliImportEntry.Unmatched].
 * - 对应多个条目而且在看的番为 [BilibiliImportEntry.Ambiguous]: 进度无法分到各个条目.
 * - 多部番对应同一个条目时 (例如大陆与港澳台的两个页面), 只导入状态最靠后、进度最大的那部,
 *   其余为 [BilibiliImportEntry.Duplicate]. 否则它们会按各自的状态先后写入同一个条目.
 */
fun assignBilibiliFollows(follows: List<Pair<BilibiliFollow, List<Int>>>): BilibiliFollowAssignment {
    val entries = ArrayList<BilibiliImportEntry>()
    val candidates = LinkedHashMap<Int, MutableList<BilibiliFollow>>()
    for ((follow, subjectIds) in follows) {
        when {
            subjectIds.isEmpty() -> entries += BilibiliImportEntry.Unmatched(follow)
            subjectIds.size > 1 && follow.status == BilibiliFollowStatus.DOING ->
                entries += BilibiliImportEntry.Ambiguous(follow, subjectIds)

            else -> subjectIds.forEach { candidates.getOrPut(it) { ArrayList() } += follow }
        }
    }
    val toFetch = candidates.map { (subjectId, list) ->
        val chosen = list.maxWith(compareBy({ it.status.rank }, { it.currentEpisode ?: 0 }))
        list.filter { it !== chosen }.forEach { entries += BilibiliImportEntry.Duplicate(it, subjectId, chosen) }
        subjectId to chosen
    }
    return BilibiliFollowAssignment(toFetch, entries)
}

private val BilibiliFollowStatus.rank: Int
    get() = when (this) {
        BilibiliFollowStatus.UNKNOWN -> 0
        BilibiliFollowStatus.WISH -> 1
        BilibiliFollowStatus.DOING -> 2
        BilibiliFollowStatus.DONE -> 3
    }

/**
 * 预览中的一项.
 */
sealed interface BilibiliImportEntry {
    val follow: BilibiliFollow

    /** bangumi-data 没有收录这部番. */
    data class Unmatched(override val follow: BilibiliFollow) : BilibiliImportEntry

    /** 这部番对应多个条目, 而哔哩哔哩的进度无法分到各个条目. */
    data class Ambiguous(override val follow: BilibiliFollow, val subjectIds: List<Int>) : BilibiliImportEntry

    /** 条目 [subjectId] 按另一部番 [chosen] 导入. */
    data class Duplicate(
        override val follow: BilibiliFollow,
        val subjectId: Int,
        val chosen: BilibiliFollow,
    ) : BilibiliImportEntry

    /** 读取条目失败. */
    data class Failed(override val follow: BilibiliFollow, val subjectId: Int) : BilibiliImportEntry

    data class Matched(
        override val follow: BilibiliFollow,
        val subject: SubjectCollectionInfo,
        val change: BilibiliImportChange,
    ) : BilibiliImportEntry {
        val subjectId: Int get() = subject.subjectId
    }
}

/**
 * 在列表中区分预览项的键. 一部番可能对应多个条目, 所以带上条目 ID.
 */
val BilibiliImportEntry.key: String
    get() = when (this) {
        is BilibiliImportEntry.Unmatched -> "unmatched-${follow.mediaId}"
        is BilibiliImportEntry.Ambiguous -> "ambiguous-${follow.mediaId}"
        is BilibiliImportEntry.Duplicate -> "duplicate-${follow.mediaId}-$subjectId"
        is BilibiliImportEntry.Failed -> "failed-${follow.mediaId}-$subjectId"
        is BilibiliImportEntry.Matched -> "matched-${follow.mediaId}-$subjectId"
    }
