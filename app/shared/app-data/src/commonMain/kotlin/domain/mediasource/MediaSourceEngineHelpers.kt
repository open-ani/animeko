/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.mediasource

import io.ktor.http.URLBuilder
import io.ktor.http.appendPathSegments
import kotlinx.io.Buffer
import kotlinx.io.writeString
import me.him188.ani.utils.io.DigestAlgorithm
import me.him188.ani.utils.io.readAndDigest
import me.him188.ani.utils.logging.Logger
import me.him188.ani.utils.logging.warn
import me.him188.ani.utils.platform.Platform
import me.him188.ani.utils.platform.currentPlatform

object MediaSourceEngineHelpers {
    /** 运行记录只保存配置摘要，避免把请求头或凭据复制进资源元数据。 */
    fun playbackConfigurationId(serializedConfig: String): String =
        Buffer().apply { writeString(serializedConfig) }.readAndDigest(DigestAlgorithm.SHA256).toHexString()

    fun encodeUrlSegment(value: String) =
        URLBuilder().appendPathSegments(value).encodedPathSegments.first()

    /**
     * 配置声明了只支持某些播放器 ([onlySupportsPlayers], 值为 `mpv`, `vlc`, `exoplayer`, `avkit`) 时,
     * 当前平台的播放器是否在其中. 为空表示不限制. 不在则记录日志, 自动匹配不发起任何请求.
     */
    fun isSupportedByPlatformPlayer(onlySupportsPlayers: List<String>, sourceName: String, logger: Logger): Boolean {
        if (onlySupportsPlayers.isEmpty()) return true
        val currentPlayerNames = when (currentPlatform()) {
            // 桌面端已迁移至 mpv, 但许多现有订阅仍声明 "vlc", 暂时保持兼容
            is Platform.Desktop -> listOf("mpv", "vlc")
            is Platform.Android -> listOf("exoplayer")
            Platform.Ios -> listOf("avkit")
        }
        if (currentPlayerNames.any { it in onlySupportsPlayers }) return true
        logger.warn {
            val supports = onlySupportsPlayers.joinToString(prefix = "[", postfix = "]")
            "MediaSource '$sourceName' is not supported by the platform player. " +
                    "Declared supported players: $supports, current players: $currentPlayerNames"
        }
        return false
    }

    /**
     * 一个条目名在站点上搜索时使用的关键字.
     *
     * 站点的搜索大多只做子串匹配, 而站点给条目起的名字与条目名往往只有开头一段相同: 季度的叫法, 副标题的译法, 标点的写法都各不相同.
     * 所以 [useOnlyFirstWord] 时只取开头最可能原样出现在站点名字里的一段, 宁可搜出整个系列, 也不带上站点可能没有的字:
     *
     * - 通常是第一个词, 即第一个空格或标点之前的部分 ("葬送的芙莉莲 第二季" 取 "葬送的芙莉莲").
     * - 开头的单个字 (汉字, 假名等) 不算一个词, 取它后面的 ("新 吊带袜天使" 取 "吊带袜天使"): 它多半是 "新" "续" 这样的前缀,
     *   单搜它列出的是全站带这个字的条目, 而前缀与正文之间站点未必留空格. 后面没有可取的词时仍取它 ("鹬").
     * - 开头不足 [MIN_LATIN_WORD_LENGTH] 个字母的英文词同样区分不出条目 ("The" "On" "New" 是无数名字的子串),
     *   把它后面连续的英文词一并取上 ("NEW GAME!!" 取 "NEW GAME"), 到说明季度或载体的词为止 ("MF Ghost 2nd Season" 取 "MF Ghost").
     *   更长的英文词只取它自己 ("Code Geass 反叛的鲁路修" 取 "Code"): 站点可能把词连写 ("LoveLive!"),
     *   或者只在别名里收录英文名, 多取一个词就搜不到了.
     *
     * [removeSpecial] 为 `false` 时条目名不做任何处理, 只按空格分词.
     *
     * @see MediaListFilters.splitForSearch
     */
    fun getSearchKeyword(subjectName: String, removeSpecial: Boolean, useOnlyFirstWord: Boolean): String {
        if (!removeSpecial) {
            return if (useOnlyFirstWord) getFirstWord(listOf(subjectName)) else subjectName
        }
        val segments = MediaListFilters.splitForSearch(subjectName)
        return if (useOnlyFirstWord) getFirstWord(segments) else segments.joinToString(" ")
    }

    /**
     * @param segments 条目名的各个片段, 见 [MediaListFilters.splitForSearch].
     */
    private fun getFirstWord(segments: List<String>): String {
        // 开头的单个字, 只在它后面没有可取的词时使用
        var prefix: String? = null
        for (segment in segments) {
            val words = segment.split(' ', '\t', '\u3000').filter { it.isNotEmpty() }
            for ((index, word) in words.withIndex()) {
                // "恋 第二季": 后面只有后缀词, 没有可取的
                if (prefix != null && (word.length < MIN_WORD_LENGTH || word.isSuffixWord())) return prefix
                if (word.isLatinWord()) return if (word.length < MIN_LATIN_WORD_LENGTH) latinRun(words, index) else word
                if (word.length >= MIN_WORD_LENGTH) return word
                prefix = word
            }
        }
        return prefix.orEmpty()
    }

    /**
     * 从 [start] 开始的连续英文单词, 到 [isSuffixWord] 为止.
     */
    private fun latinRun(words: List<String>, start: Int): String {
        var end = start + 1
        while (end < words.size && words[end].isLatinWord() && !words[end].isSuffixWord()) end++
        // "ARIA The ANIMATION": 冠词跟着被截掉的后缀词走
        val stoppedBySuffix = end < words.size && words[end].isLatinWord()
        if (stoppedBySuffix && end - start > 1 && words[end - 1].equals("the", ignoreCase = true)) end--
        return words.subList(start, end).joinToString(" ")
    }

    private fun String.isLatinWord(): Boolean = all { it.isLatinLetterOrDigit() }

    private fun Char.isLatinLetterOrDigit(): Boolean =
        this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9' || (this in '\u00C0'..'\u024F' && isLetter())

    /**
     * 只说明是第几季, 第几部分或哪种载体的后缀词: 序数 ("2", "2nd", "II", "S2", "第二季"), "Season" "Part" "Movie" 等.
     * 站点对它们的叫法各不相同, 关键字不能带.
     */
    private fun String.isSuffixWord(): Boolean = suffixWordRegex.matches(this)

    private val suffixWordRegex = Regex(
        """\d+(st|nd|rd|th)?|I{2,3}|IV|VI{0,3}|IX|S\d+|season\d*|part\d*|vol|volume|movie|animation|第.{1,3}[季期部章]分?""",
        RegexOption.IGNORE_CASE,
    )

    /** 短于这个长度的非英文词区分不出条目. */
    private const val MIN_WORD_LENGTH = 2

    /** 短于这个长度的英文词区分不出条目. */
    private const val MIN_LATIN_WORD_LENGTH = 4
}
