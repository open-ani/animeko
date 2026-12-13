/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.foundation

import androidx.compose.runtime.Composable
import me.him188.ani.app.data.models.episode.EpisodeInfo
import me.him188.ani.app.data.models.person.PersonSubjectSummary
import me.him188.ani.app.data.models.recommend.RecommendedSubjectInfo
import me.him188.ani.app.data.models.subject.CharacterInfo
import me.him188.ani.app.data.models.subject.CharacterRole
import me.him188.ani.app.data.models.subject.ContentLanguage
import me.him188.ani.app.data.models.subject.LocalizedNames
import me.him188.ani.app.data.models.subject.PersonInfo
import me.him188.ani.app.data.models.subject.PersonPosition
import me.him188.ani.app.data.models.subject.RelatedSubjectInfo
import me.him188.ani.app.data.models.subject.SubjectInfo
import me.him188.ani.app.data.models.subject.Tag

/*
 * 这些 helper 把「用户偏好 + 当前界面语言」收敛到一处, 界面直接使用即可.
 * 纯数据层只提供按 ContentLanguage 选择名称的函数, 不依赖 Compose.
 */

/**
 * 条目显示名: 用户开启「显示原名」时优先原名, 否则按当前界面语言选择.
 */
@Composable
fun SubjectInfo.localizedDisplayName(): String = LocalizedNames.subject(
    this,
    useOriginalTitle = LocalSubjectAppearanceSettings.current.useOriginalTitle,
    language = LocalContentLanguage.current,
)

/**
 * 剧集显示名: 用户开启「显示原名」时优先原名, 否则按当前界面语言选择.
 */
@Composable
fun EpisodeInfo.localizedDisplayName(): String = LocalizedNames.episode(
    this,
    useOriginalTitle = LocalSubjectAppearanceSettings.current.useOriginalTitle,
    language = LocalContentLanguage.current,
)

/** 角色显示名: 中文界面用中文名, 其他语言用原名. */
@Composable
fun CharacterInfo.localizedDisplayName(): String = LocalizedNames.character(this, LocalContentLanguage.current)

/** 人物显示名: 中文界面用中文名, 其他语言用原名. */
@Composable
fun PersonInfo.localizedDisplayName(): String = LocalizedNames.person(this, LocalContentLanguage.current)

/** 关联条目的显示名: 中文界面用中文名, 其他语言用原名. */
@Composable
fun RelatedSubjectInfo.localizedDisplayName(): String =
    LocalizedNames.relatedSubject(this, LocalContentLanguage.current)

/** 推荐条目的显示名: 中文界面用中文名, 其他语言用原名. */
@Composable
fun RecommendedSubjectInfo.localizedDisplayName(): String =
    LocalizedNames.recommendedSubject(this, LocalContentLanguage.current)

/** 人物参与作品中关联条目的显示名: 中文界面用中文名, 其他语言用原名. */
@Composable
fun PersonSubjectSummary.localizedDisplayName(): String =
    LocalizedNames.personSubject(this, LocalContentLanguage.current)

/** 制作人员职位: 中文界面用中文职位名, 其他语言用英文职位名. */
@Composable
fun PersonPosition.localizedName(): String? = LocalizedNames.personPosition(this, LocalContentLanguage.current)

/** 角色定位: 中文界面用中文定位名, 其他语言用英文定位名. */
@Composable
fun CharacterRole.localizedName(): String = LocalizedNames.characterRole(this, LocalContentLanguage.current)

/** 标签: 中文界面用 Bangumi 原文, 其他语言优先使用公共标签的英文译名. */
@Composable
fun Tag.localizedName(): String = LocalizedNames.tag(this, LocalContentLanguage.current)

/**
 * 同时持有中文名与原名时的显示名.
 *
 * 用户开启「显示原名」时显示 [originalTitle]; 否则中文界面显示 [chineseTitle], 其他语言显示 [originalTitle].
 * 一侧为空时回退另一侧.
 */
@Composable
fun localizedTitle(chineseTitle: String, originalTitle: String): String {
    if (LocalSubjectAppearanceSettings.current.useOriginalTitle) {
        return originalTitle.ifBlank { chineseTitle }
    }
    return when (LocalContentLanguage.current) {
        ContentLanguage.CHINESE -> chineseTitle.ifBlank { originalTitle }
        else -> originalTitle.ifBlank { chineseTitle }
    }
}
