/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.download.subject

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import me.him188.ani.app.data.models.subject.SubjectInfo
import me.him188.ani.app.ui.download.components.DownloadItem
import me.him188.ani.app.ui.foundation.localizedDisplayName
import me.him188.ani.app.ui.foundation.localizedTitle
import me.him188.ani.datasources.api.EpisodeSort
import me.him188.ani.datasources.api.topic.UnifiedCollectionType

@Immutable
data class EpisodeDownloadItem(
    val episodeId: Int,
    val sort: EpisodeSort,
    val title: String,
    val watchStatus: UnifiedCollectionType,
    val hasPublished: Boolean,
    /** 剧集原名, 供"显示原名"设置开启时使用; 默认与 [title] 相同. */
    val originalTitle: String = title,
)

/**
 * 剧集显示名: 按界面语言与「显示原名」设置, 在 [EpisodeDownloadItem.title] 与 [EpisodeDownloadItem.originalTitle] 中选择.
 */
@Composable
fun EpisodeDownloadItem.localizedDisplayName(): String = localizedTitle(title, originalTitle)

sealed interface SubjectDownloadListItem {
    val key: String

    data class Episode(val episode: EpisodeDownloadItem) : SubjectDownloadListItem {
        override val key = "episode-${episode.episodeId}"
    }

    data class Download(val download: DownloadItem) : SubjectDownloadListItem {
        override val key = "download-${download.id}"
    }
}

@Immutable
data class DownloadRequestUiState(
    val episodeIds: Set<Int> = emptySet(),
    val busy: Boolean = false,
    val canCancel: Boolean = false,
)

@Immutable
data class SubjectDownloadsUiState(
    /**
     * 已知的条目名, 用于条目信息加载完成前的标题与无法本地化的兜底.
     * 条目信息可用时界面用 [subjectInfo] 按界面语言与「显示原名」设置选择标题, 见 [displayTitle].
     */
    val title: String? = null,
    val items: List<SubjectDownloadListItem> = emptyList(),
    val downloads: List<DownloadItem> = emptyList(),
    val totalEpisodes: Int? = null,
    val episodesLoading: Boolean = true,
    val downloadsLoading: Boolean = true,
    val episodesFailed: Boolean = false,
    val downloadsFailed: Boolean = false,
    val request: DownloadRequestUiState = DownloadRequestUiState(),
    /**
     * 当前条目的完整信息, 尚未加载到时为 `null`. 页面标题经它按界面语言与「显示原名」设置本地化.
     */
    val subjectInfo: SubjectInfo? = null,
)

/**
 * 页面标题栏显示的条目名: 条目信息可用时按界面语言与「显示原名」设置选择, 否则用已知的 [SubjectDownloadsUiState.title].
 */
@Composable
fun SubjectDownloadsUiState.displayTitle(): String? =
    subjectInfo?.localizedDisplayName() ?: title
