/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.models.subject

import me.him188.ani.app.data.models.episode.EpisodeInfo
import me.him188.ani.app.data.models.episode.displayNameIn as episodeDisplayNameIn
import me.him188.ani.app.data.models.episode.nameOrNameCn as episodeNameOrNameCn
import me.him188.ani.app.data.models.person.PersonSubjectSummary
import me.him188.ani.app.data.models.recommend.RecommendedSubjectInfo
import me.him188.ani.app.data.models.recommend.displayNameIn as recommendedDisplayNameIn

/**
 * 按内容语言选择各类内容显示名的统一入口.
 *
 * UI 层通过 `me.him188.ani.app.ui.foundation` 中的 composable helper 间接使用;
 * 这里集中入口, 使不同模型同名的 `displayNameIn` / `localizedNameIn` 不必在 UI 层重复 import.
 */
object LocalizedNames {
    fun subject(info: SubjectInfo, useOriginalTitle: Boolean, language: ContentLanguage): String =
        if (useOriginalTitle) info.nameOrNameCn else info.displayNameIn(language)

    fun episode(info: EpisodeInfo, useOriginalTitle: Boolean, language: ContentLanguage): String =
        if (useOriginalTitle) info.episodeNameOrNameCn else info.episodeDisplayNameIn(language)

    fun character(info: CharacterInfo, language: ContentLanguage): String =
        info.displayNameIn(language)

    fun person(info: PersonInfo, language: ContentLanguage): String =
        info.displayNameIn(language)

    fun personSubject(info: PersonSubjectSummary, language: ContentLanguage): String =
        info.displayNameIn(language)

    fun relatedSubject(info: RelatedSubjectInfo, language: ContentLanguage): String =
        info.displayNameIn(language)

    fun recommendedSubject(info: RecommendedSubjectInfo, language: ContentLanguage): String =
        info.recommendedDisplayNameIn(language)

    fun personPosition(position: PersonPosition, language: ContentLanguage): String? =
        position.localizedNameIn(language)

    fun characterRole(role: CharacterRole, language: ContentLanguage): String =
        role.localizedNameIn(language)

    fun tag(tag: Tag, language: ContentLanguage): String =
        tag.localizedNameIn(language)
}
