/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.models.subject

/**
 * 条目内容的显示语言.
 *
 * Bangumi 提供条目原名 ([SubjectInfo.name], 通常为日文)、简体中文名 ([SubjectInfo.nameCn]),
 * 部分条目的英文名以别名形式提供. 本枚举决定界面从这些已有字段里选择哪一个显示, 不改变数据本身.
 *
 * 中文与日文以外的语言都使用 [ENGLISH]: 条目内容没有其他语言的本地化数据,
 * 拉丁字母名称至少对使用其他语言的读者可读.
 */
enum class ContentLanguage {
    CHINESE,
    JAPANESE,
    ENGLISH;

    companion object {
        /**
         * 按 BCP 47 语言标签 (例如 `zh-CN`, `en`, `ja-JP`) 判断内容语言.
         *
         * 无法识别或没有对应内容数据的语言按 [ENGLISH] 处理.
         */
        fun fromLanguageTag(languageTag: String): ContentLanguage =
            when (languageTag.substringBefore('-').substringBefore('_').lowercase()) {
                "zh", "chi", "zho" -> CHINESE
                "ja", "jpn" -> JAPANESE
                else -> ENGLISH
            }
    }
}
