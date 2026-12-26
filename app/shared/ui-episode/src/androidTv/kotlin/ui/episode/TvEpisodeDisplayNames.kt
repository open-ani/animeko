/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 */

package me.him188.ani.tv.ui.episode

import me.him188.ani.app.data.models.subject.ContentLanguage
import me.him188.ani.app.data.models.subject.LocalizedNames

/**
 * 顶部标题的条目名: 持有原始条目信息时按界面语言与「显示原名」偏好选择, 否则使用预计算名称.
 */
internal fun TvEpisodeTitle.subjectDisplayName(useOriginalTitle: Boolean, language: ContentLanguage): String =
    subjectInfo?.let { LocalizedNames.subject(it, useOriginalTitle, language) } ?: subjectName

/**
 * 顶部标题的剧集名, 选择规则同 [subjectDisplayName].
 */
internal fun TvEpisodeTitle.episodeDisplayName(useOriginalTitle: Boolean, language: ContentLanguage): String =
    episodeInfo?.let { LocalizedNames.episode(it, useOriginalTitle, language) } ?: episodeName

/**
 * 选集条的剧集名, 选择规则同 [TvEpisodeTitle.subjectDisplayName].
 */
internal fun TvStripEpisode.displayTitle(useOriginalTitle: Boolean, language: ContentLanguage): String =
    episodeInfo?.let { LocalizedNames.episode(it, useOriginalTitle, language) } ?: title
