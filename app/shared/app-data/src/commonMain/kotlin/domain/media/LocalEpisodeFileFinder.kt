/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media

/**
 * 用户用本地文件看了一集后换集时, 按文件名在同一文件夹里找新一集的文件.
 *
 * 只在有把握时返回结果: 播错一集比退回在线数据源更糟.
 */
internal object LocalEpisodeFileFinder {
    /**
     * 找 [siblings] 中与 [currentName] 命名相同、集号从 [from] 变成 [to] 的文件名.
     *
     * 在 [currentName] 里从后往前找等于 [from] 的数字, 新文件在这个数字之前的部分必须与它完全相同, 数字必须等于 [to].
     * 数字之后的部分不比较: 那里常有每集不同的校验码和标题.
     *
     * 如果还有其他文件在这个位置的数字也等于 [from], 说明它不是集号 (例如 `S1 - 01`, `S1 - 02` 里的季度), 跳过这个数字.
     */
    fun find(currentName: String, siblings: List<String>, from: Int, to: Int): String? {
        if (from == to) return null
        for (number in numbersIn(currentName).toList().asReversed()) {
            if (number.value != from || number.isSeasonIn(currentName)) continue
            val prefix = currentName.substring(0, number.start)
            val valueToNames = siblings
                .filter { it != currentName && it.startsWith(prefix) }
                .groupBy { name -> numbersIn(name).firstOrNull { it.start == prefix.length }?.value }
            if (valueToNames[from] != null) continue
            val candidates = valueToNames[to] ?: continue
            return candidates.maxByOrNull { it.commonSuffixWith(currentName).length }
        }
        return null
    }

    /**
     * @property value 小数 (如 `12.5`) 或过长的数字为 `null`, 不会等于任何集号.
     */
    private class NumberToken(val start: Int, val endExclusive: Int, val value: Int?) {
        /** `S01E02` 里的 `01`. */
        fun isSeasonIn(name: String): Boolean =
            name.getOrNull(endExclusive)?.lowercaseChar() == 'e' && name.getOrNull(endExclusive + 1)?.isDigit() == true
    }

    private fun numbersIn(name: String): Sequence<NumberToken> = NUMBER_REGEX.findAll(name).map { match ->
        val isHalfEpisode = HALF_EPISODE_SUFFIX_REGEX.matchesAt(name, match.range.last + 1)
        NumberToken(
            start = match.range.first,
            endExclusive = match.range.last + 1,
            value = match.value.takeUnless { isHalfEpisode }?.toIntOrNull(),
        )
    }

    private val NUMBER_REGEX = Regex("[0-9]+")
    private val HALF_EPISODE_SUFFIX_REGEX = Regex("""\.5(?![0-9])""")
}
