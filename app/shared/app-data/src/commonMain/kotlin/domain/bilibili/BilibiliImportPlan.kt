/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.bilibili

import me.him188.ani.app.data.models.episode.EpisodeCollectionInfo
import me.him188.ani.app.data.models.episode.EpisodeInfo
import me.him188.ani.datasources.api.EpisodeType
import me.him188.ani.datasources.api.topic.UnifiedCollectionType

/**
 * 哔哩哔哩追番列表中的一部番.
 */
data class BilibiliFollow(
    /** 番剧的 `media_id`, 即 `bilibili.com/bangumi/media/md{mediaId}`. bangumi-data 用它关联 Bangumi 条目. */
    val mediaId: Long,
    val seasonId: Long,
    val title: String,
    val status: BilibiliFollowStatus,
    /** 观看进度的原文, 例如 "看到第3话 12:34", 看完一集时为 "已看完第3话". 没看过时为空. */
    val progress: String,
    val totalCount: Int?,
    val coverUrl: String?,
) {
    /**
     * 从 [progress] 读出的正在看的那一集, 例如 "看到第3话" 为 `3`. 没有集数时为 `null`.
     */
    val currentEpisode: Int? get() = parseBilibiliProgressEpisode(progress)

    /**
     * [currentEpisode] 已经看完, 即进度为 "已看完第 N 话". 为 "看到第 N 话" 时第 N 话可能只看了一部分.
     */
    val currentEpisodeFinished: Boolean get() = progress.trimStart().startsWith("已看完")
}

enum class BilibiliFollowStatus {
    WISH,
    DOING,
    DONE,
    UNKNOWN,
    ;

    companion object {
        fun fromCode(code: Int): BilibiliFollowStatus = when (code) {
            1 -> WISH
            2 -> DOING
            3 -> DONE
            else -> UNKNOWN
        }
    }
}

private val progressEpisodeRegex = Regex("""第\s*(\d+)\s*[话集話]""")

internal fun parseBilibiliProgressEpisode(progress: String): Int? =
    progressEpisodeRegex.find(progress)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }

/**
 * 导入一部番时对 Ani 收藏的修改. 只新增或推进, 不撤销已有的进度.
 *
 * @property collectionType 要设置的收藏类型, `null` 表示不修改
 * @property episodeIds 要标为看过的剧集
 */
data class BilibiliImportChange(
    val collectionType: UnifiedCollectionType?,
    val episodeIds: List<Int>,
) {
    val isEmpty: Boolean get() = collectionType == null && episodeIds.isEmpty()

    companion object {
        val None = BilibiliImportChange(null, emptyList())
    }
}

/**
 * 根据一部番在哔哩哔哩的状态和它在 Ani 的收藏, 计算要做的修改.
 *
 * - 收藏类型只向 "想看 → 在看 → 看过" 推进. Ani 中已是看过、搁置或抛弃的不修改.
 * - 哔哩哔哩为看过并且导入后为看过时, 把全部本篇标为看过.
 * - 导入后为在看时, 把 "看到第 N 话" 之前的本篇标为看过. 第 N 话可能只看了一部分, 不标; 进度为 "已看完第 N 话" 时也标第 N 话.
 * - 已经看过的剧集不会出现在 [BilibiliImportChange.episodeIds] 中.
 *
 * @param currentType 条目在 Ani 的收藏类型, 没有收藏时为 [UnifiedCollectionType.NOT_COLLECTED]
 * @param episodes 条目的剧集
 */
fun planBilibiliImport(
    follow: BilibiliFollow,
    currentType: UnifiedCollectionType,
    episodes: List<EpisodeCollectionInfo>,
): BilibiliImportChange {
    val desired = when (follow.status) {
        BilibiliFollowStatus.WISH -> UnifiedCollectionType.WISH
        BilibiliFollowStatus.DOING -> UnifiedCollectionType.DOING
        BilibiliFollowStatus.DONE -> UnifiedCollectionType.DONE
        BilibiliFollowStatus.UNKNOWN -> return BilibiliImportChange.None
    }
    val newType = when (currentType) {
        UnifiedCollectionType.NOT_COLLECTED -> desired
        UnifiedCollectionType.WISH -> desired.takeIf { it != UnifiedCollectionType.WISH }
        UnifiedCollectionType.DOING -> desired.takeIf { it == UnifiedCollectionType.DONE }
        UnifiedCollectionType.DONE,
        UnifiedCollectionType.ON_HOLD,
        UnifiedCollectionType.DROPPED -> null
    }
    val finalType = newType ?: currentType

    val mainEpisodes = episodes.filter { it.episodeInfo.type == EpisodeType.MainStory || it.episodeInfo.type == null }
    val watched = when {
        finalType == UnifiedCollectionType.DONE && newType == UnifiedCollectionType.DONE -> mainEpisodes
        finalType == UnifiedCollectionType.DOING -> follow.currentEpisode
            ?.let { mainEpisodes.watchedUpTo(it, follow.currentEpisodeFinished) }
            .orEmpty()
        else -> emptyList()
    }
    return BilibiliImportChange(
        collectionType = newType,
        episodeIds = watched.filter { it.collectionType != UnifiedCollectionType.DONE }.map { it.episodeId },
    )
}

/**
 * 看到第 [episode] 话时看过的剧集: 第 [episode] 话之前的剧集, [finished] 时也包括第 [episode] 话.
 *
 * 哔哩哔哩的集数可能是条目内的编号 ([EpisodeInfo.ep]), 也可能沿用系列的编号 ([EpisodeInfo.sort]), 依次匹配.
 * 都对不上时, 集数不超过条目的集数则按位置算; 超过时 (哔哩哔哩把几季放在一页, 编号接着上一季)
 * 只取系列编号更小的剧集, 编号也对不上时不标任何剧集.
 */
private fun List<EpisodeCollectionInfo>.watchedUpTo(episode: Int, finished: Boolean): List<EpisodeCollectionInfo> {
    val n = episode.toFloat()
    val index = indexOfFirst { it.episodeInfo.ep?.number == n }.takeIf { it >= 0 }
        ?: indexOfFirst { it.episodeInfo.sort.number == n }.takeIf { it >= 0 }
    if (index != null) return subList(0, if (finished) index + 1 else index)
    if (episode <= size) return subList(0, if (finished) episode else episode - 1)
    return filter { info -> info.episodeInfo.sort.number?.let { it < n } == true }
}
