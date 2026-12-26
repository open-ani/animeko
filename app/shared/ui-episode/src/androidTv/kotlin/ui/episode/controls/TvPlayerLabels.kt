/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.tv.ui.episode.controls

import androidx.compose.runtime.Composable
import me.him188.ani.app.ui.foundation.LocalContentLanguage
import me.him188.ani.app.ui.foundation.LocalSubjectAppearanceSettings
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.subject_episode_default_title
import me.him188.ani.tv.ui.episode.TvEpisodeTitle
import me.him188.ani.tv.ui.episode.TvStripEpisode
import me.him188.ani.tv.ui.episode.displayTitle
import me.him188.ani.tv.ui.episode.episodeDisplayName
import org.jetbrains.compose.resources.stringResource

/** 倍速展示: 1.0 -> "1x", 1.25 -> "1.25x". */
internal fun formatSpeedLabel(speed: Float): String {
    val text = if (speed == speed.toLong().toFloat()) {
        speed.toLong().toString()
    } else {
        speed.toString()
    }
    return "${text}x"
}

internal val TvStripEpisode.sortLabel: String
    @Composable get() = stringResource(Lang.subject_episode_default_title, sort)

internal val TvEpisodeTitle.episodeLine: String
    @Composable get() {
        val name = episodeDisplayName(
            useOriginalTitle = LocalSubjectAppearanceSettings.current.useOriginalTitle,
            language = LocalContentLanguage.current,
        )
        return listOf(
            if (episodeSort.isBlank()) "" else stringResource(Lang.subject_episode_default_title, episodeSort),
            name,
        ).filter { it.isNotBlank() }.joinToString(" · ")
    }

internal val TvStripEpisode.displayTitleLabel: String
    @Composable get() = displayTitle(
        useOriginalTitle = LocalSubjectAppearanceSettings.current.useOriginalTitle,
        language = LocalContentLanguage.current,
    )
