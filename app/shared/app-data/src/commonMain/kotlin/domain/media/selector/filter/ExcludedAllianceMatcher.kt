/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.selector.filter

import me.him188.ani.app.data.models.preference.MediaPreference

/**
 * 编译后的 [MediaPreference.excludedAlliancePatterns], 每次过滤创建一次.
 *
 * 每项按正则表达式不区分大小写地查找, 字幕组名称包含任一匹配即排除. 空白项忽略;
 * 不是合法正则的项 (设置页会提示, 但旧数据或导入的数据仍可能出现) 按字面匹配, 免得一条写错的规则让整个名单失效.
 */
class ExcludedAllianceMatcher private constructor(
    private val regexes: List<Regex>,
) {
    fun matches(alliance: String): Boolean {
        if (alliance.isBlank()) return false
        return regexes.any { it.containsMatchIn(alliance) }
    }

    companion object {
        val Empty = ExcludedAllianceMatcher(emptyList())

        fun create(patterns: List<String>?): ExcludedAllianceMatcher {
            if (patterns.isNullOrEmpty()) return Empty
            val regexes = patterns.mapNotNull { pattern ->
                val trimmed = pattern.trim()
                if (trimmed.isEmpty()) null
                else compileOrNull(trimmed) ?: Regex(Regex.escape(trimmed), RegexOption.IGNORE_CASE)
            }
            return if (regexes.isEmpty()) Empty else ExcludedAllianceMatcher(regexes)
        }

        /**
         * [pattern] 是否是合法的正则表达式. 供设置页校验输入.
         */
        fun isValidPattern(pattern: String): Boolean = compileOrNull(pattern) != null

        private fun compileOrNull(pattern: String): Regex? = try {
            Regex(pattern, RegexOption.IGNORE_CASE)
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
