/*
 * Copyright (C) 2024-2025 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.models.subject

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import me.him188.ani.app.domain.search.SubjectType
import me.him188.ani.app.navigation.SubjectDetailPlaceholder
import me.him188.ani.datasources.api.PackedDate
import me.him188.ani.utils.platform.annotations.TestOnly

/**
 * 条目本身的信息
 */
@Immutable
data class SubjectInfo(
    /**
     * Bangumi 条目 ID
     */
    val subjectId: Int,
    val subjectType: SubjectType,
    /**
     * 条目原名
     * @see displayName
     * @see aliases
     */
    val name: String,
    /**
     * 简体中文名称
     * @see displayName
     * @see aliases
     */
    val nameCn: String,
    /**
     * 简介, 可能为空. 当条目解析出错时, 此字段可能包含错误原因 (堆栈).
     */
    val summary: String,
    val nsfw: Boolean,
    val imageLarge: String,
    /**
     * 列表用封面地址, 服务端下发的缩略图. 只有来自条目收藏接口的数据才有, 其他来源为空; 展示时用 [listCoverUrl].
     */
    val imageThumb: String = "",
    /**
     * 总集数, 0 表示未知.
     */
    @Deprecated("This includes all MainStory/OVA/SP while the app only supports MainStory")
    val totalEpisodes: Int,
    /**
     * 放送开始日期. 时区为条目所在地区的时区, 即一般为 UTC+9.
     * @sample me.him188.ani.app.ui.subject.renderSubjectSeason
     */
    val airDate: PackedDate,

    /**
     * 标签列表, 可能为空. 标签可能是由维基人指定的 [公共标签][Tag.isCanonical], 也可能是用户自定义的标签. See [Tag].
     */
    val tags: List<Tag>,
    /**
     * 别名列表, 可能为空. 每个元素不可能为空.
     * @see allNames
     */
    val aliases: List<String>,
    /**
     * 评分信息, 包含评分人数, 评分分数, 评分人数等
     */
    val ratingInfo: RatingInfo,
    /**
     * 全站收藏统计
     */
    val collectionStats: SubjectCollectionStats,

    // 以下为来自 infoxbox 的信息
    /**
     * 完成日期. 时区为条目所在地区的时区, 即一般为 UTC+9.
     */
    @Deprecated("Removed, because we always have episodes now")
    val completeDate: PackedDate,
    /**
     * TMDB 的横幅、海报与标题 Logo. 条目没有映射到 TMDB 或图片尚未同步时为 `null`.
     */
    val tmdbArt: SubjectTmdbArt? = null,
) {
    override fun toString(): String {
        return "SubjectInfo(subjectId=$subjectId, nameCn='$nameCn')"
    }

    /**
     * 主要显示名称
     */
    val displayName: String get() = nameCn.takeIf { it.isNotBlank() } ?: name

    /**
     * 主中文名, 主日文名, 以及所有别名
     */
    val allNames by lazy(LazyThreadSafetyMode.PUBLICATION) {
        buildList {
            // name2 千万不能改名叫 name, 否则 Kotlin 会错误地编译这份代码. `name` 他不会使用 local variable, 而是总是使用 [SubjectInfo.name]
            fun addIfNotBlank(name2: String) {
                if (name2.isNotBlank()) add(name2)
            }
            addIfNotBlank(nameCn) // name cn 需要是第一个, SelectorMediaSource 依赖这个性质
            addIfNotBlank(name)
            aliases.forEach { addIfNotBlank(it) }
        }
    }

    companion object {
        @Stable
        val Empty = SubjectInfo(
            subjectId = 0,
            subjectType = SubjectType.ANIME,
            name = "",
            nameCn = "",
            summary = "",
            nsfw = false,
            imageLarge = "",
            totalEpisodes = 0,
            airDate = PackedDate.Invalid,
            tags = emptyList(),
            aliases = emptyList(),
            ratingInfo = RatingInfo.Empty,
            collectionStats = SubjectCollectionStats.Zero,
            completeDate = PackedDate.Invalid,
        )

        /**
         * 创建一个最小可以显示 subject 大概信息的 subject.
         * 仅包含[封面图][SubjectInfo.imageLarge]和[名称][SubjectInfo.name].
         */
        fun createPlaceholder(subjectId: Int, name: String, image: String, nameCn: String = ""): SubjectInfo {
            return SubjectInfo(
                subjectId = subjectId,
                subjectType = SubjectType.ANIME,
                name = name,
                nameCn = nameCn,
                summary = "",
                nsfw = false,
                imageLarge = image,
                totalEpisodes = 0,
                airDate = PackedDate.Invalid,
                tags = emptyList(),
                aliases = emptyList(),
                ratingInfo = RatingInfo.Empty,
                collectionStats = SubjectCollectionStats.Zero,
                completeDate = PackedDate.Invalid,
            )
        }
    }
}

@Stable
val SubjectInfo.nameCnOrName get() = nameCn.takeIf { it.isNotBlank() } ?: name

/**
 * 别名中的拉丁字母名称, 用作英文显示名.
 *
 * Bangumi 没有单独的英文字段, 英文名位于 `infobox` 的「别名」里, 与罗马字混排, 无法区分,
 * 因此取第一个只含 ASCII 字符的别名: 官方译名通常由别名编辑排在前面. 没有这样的别名时为 `null`.
 */
val SubjectInfo.englishAlternateName: String?
    get() = aliases.firstEnglishAliasOrNull()

/** 别名列表里第一个只含 ASCII 字符的名称, 即英文界面优先使用的名称. */
internal fun List<String>.firstEnglishAliasOrNull(): String? = firstOrNull { it.isAsciiAliasName() }

/**
 * 英文界面下条目的显示名: 别名里的英文名, 没有时用原名, 原名也为空时回退中文名.
 *
 * 用于只有中文名与原名、没有别名字段的列表接口 (趋势、推荐、搜索) 补全英文显示名.
 */
fun englishDisplayNameOrOriginal(aliases: List<String>, name: String, nameCn: String): String =
    aliases.firstEnglishAliasOrNull() ?: name.ifBlank { nameCn }

private fun String.isAsciiAliasName(): Boolean =
    isNotBlank() &&
            all { it.code in 0x20..0x7E } &&
            any { it in 'a'..'z' || it in 'A'..'Z' }

/**
 * 按 [language] 选择的显示名.
 *
 * - [ContentLanguage.CHINESE]: 与 [SubjectInfo.displayName] 相同;
 * - [ContentLanguage.JAPANESE]: 原名 [SubjectInfo.name];
 * - [ContentLanguage.ENGLISH]: [SubjectInfo.englishAlternateName], 没有时回退原名.
 *
 * 英文名缺失时不回退中文名: 英文界面显示日文原名比显示中文名更可读.
 */
fun SubjectInfo.displayNameIn(language: ContentLanguage): String = when (language) {
    ContentLanguage.CHINESE -> displayName
    ContentLanguage.JAPANESE -> nameOrNameCn
    ContentLanguage.ENGLISH -> englishAlternateName ?: nameOrNameCn
}

/**
 * 根据用户偏好与内容语言选择的显示名.
 *
 * @param useOriginalTitle 为 `true` 时总是显示原名 ([name]), 覆盖 [language].
 */
fun SubjectInfo.preferredDisplayName(useOriginalTitle: Boolean, language: ContentLanguage): String =
    if (useOriginalTitle) nameOrNameCn else displayNameIn(language)

/**
 * 列表和卡片里显示的封面: 优先缩略图, 没有时用原图.
 */
@Stable
val SubjectInfo.listCoverUrl: String get() = imageThumb.ifEmpty { imageLarge }

@Stable
val SubjectInfo.nameOrNameCn get() = name.ifBlank { nameCn }

/**
 * 根据用户偏好选择的显示名称.
 * @param useOriginalTitle 为 `true` 时优先显示原名 ([name]), 为 `false` 时行为与 [displayName] 一致.
 */
fun SubjectInfo.preferredDisplayName(useOriginalTitle: Boolean): String =
    if (useOriginalTitle) nameOrNameCn else displayName

/**
 * 导航到详情页时的占位. 封面取列表正在显示的那张 ([listCoverUrl]), 详情页能直接复用内存里的解码结果, 不必先等原图.
 */
fun SubjectInfo.toNavPlaceholder(): SubjectDetailPlaceholder {
    return SubjectDetailPlaceholder(subjectId, name, nameCn, listCoverUrl)
}

@TestOnly
val TestSubjectInfo
    get() = SubjectInfo.Empty.copy(
        nameCn = "孤独摇滚！",
        name = "ぼっち・ざ・ろっく！",
        airDate = PackedDate(2023, 10, 1),
        summary = """
        作为网络吉他手“吉他英雄”而广受好评的后藤一里，在现实中却是个什么都不会的沟通障碍者。一里有着组建乐队的梦想，但因为不敢向人主动搭话而一直没有成功，直到一天在公园中被伊地知虹夏发现并邀请进入缺少吉他手的“结束乐队”。可是，完全没有和他人合作经历的一里，在人前完全发挥不出原本的实力。为了努力克服沟通障碍，一里与“结束乐队”的成员们一同开始努力……
    """.trimIndent(),
        tags = listOf(
            Tag("芳文社", 7098),
            Tag("音乐", 5000),
            Tag("CloverWorks", 5000),
            Tag("轻百合", 4000),
            Tag("日常", 3758),
        ),
        ratingInfo = TestRatingInfo,
        collectionStats = TestCollectionStats,
    )


@TestOnly
val TestRatingInfo
    get() = RatingInfo(
        rank = 123,
        total = 100,
        count = RatingCounts(IntArray(10) { it * 10 }),
        score = "6.7",
    )

@TestOnly
val TestCollectionStats
    get() = SubjectCollectionStats(
        wish = 100,
        doing = 200,
        done = 300,
        onHold = 400,
        dropped = 500,
    )

@TestOnly
const val TestCoverImage = "https://ui-avatars.com/api/?name=John+Doe"
