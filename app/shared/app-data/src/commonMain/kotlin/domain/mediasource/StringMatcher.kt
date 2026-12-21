/*
 * Copyright (C) 2024 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.mediasource

object StringMatcher {
    /**
     * Calculates the match rate between two strings (0..100).
     * Uses Levenshtein distance to measure the difference between them,
     * then converts it to a percentage of similarity.
     */
    fun calculateMatchRate(a: String, b: String): Int {
        if (a == b) {
            return 100
        }

        val distance = levenshteinDistance(a, b)
        // We scale similarity based on the longest string length
        val maxLen = maxOf(a.length, b.length)
        // Similarity is 1 - (distance / maxLen), then multiplied by 100
        val similarity = 1 - (distance.toDouble() / maxLen)
        return (similarity * 100).toInt().coerceIn(0, 100)
    }

    /**
     * Computes the Levenshtein distance between two strings.
     *
     * Levenshtein distance is the minimum number of single-character
     * edits (insertions, deletions, or substitutions) required to
     * change one word into the other.
     */
    private fun levenshteinDistance(s1: String, s2: String): Int {
        if (s1.length < s2.length) return levenshteinDistance(s2, s1)
        if (s2.isEmpty()) return s1.length

        // Store distances for prefixes of the shorter string. Each update overwrites the previous row.
        val row = IntArray(s2.length + 1) { it }
        for (i in s1.indices) {
            var diagonal = row[0]
            row[0] = i + 1
            for (j in s2.indices) {
                val above = row[j + 1]
                val cost = if (s1[i] == s2[j]) 0 else 1
                row[j + 1] = minOf(
                    above + 1,
                    row[j] + 1,
                    diagonal + cost,
                )
                diagonal = above
            }
        }
        return row.last()
    }
}