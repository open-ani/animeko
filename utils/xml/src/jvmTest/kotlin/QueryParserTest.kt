/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.utils.xml

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class QueryParserTest {
    @Test
    fun compiledSelectorExtractsSubjectLinks() {
        val document = Html.parse(
            """
            <ul class="results">
                <li><a href="/subject/1">First subject</a></li>
                <li class="advert"><a href="/ad">Advertisement</a></li>
                <li><a href="/subject/2">Second subject</a></li>
            </ul>
            """.trimIndent(),
            "https://example.com/search",
        )
        val evaluator = QueryParser.parseSelector(".results > li:not(.advert) > a[href^=/subject/]")

        val subjects = document.select(evaluator)

        assertEquals(listOf("First subject", "Second subject"), subjects.map { it.text() })
        assertEquals(
            listOf("https://example.com/subject/1", "https://example.com/subject/2"),
            subjects.map { it.absUrl("href") },
        )
    }

    @Test
    fun compiledSelectorCanBeReusedAcrossDocuments() {
        val evaluator = assertNotNull(QueryParser.parseSelectorOrNull(".episodes > a:nth-child(2)"))

        for (channel in listOf("Primary", "Backup")) {
            val document = Html.parse(
                """<div class="episodes"><a>$channel 1</a><a>$channel 2</a></div>""",
            )

            assertEquals(listOf("$channel 2"), document.select(evaluator).map { it.text() })
        }
    }

    @Test
    fun invalidSelectorThrowsIllegalStateException() {
        assertFailsWith<IllegalStateException> {
            QueryParser.parseSelector("a:unknown-pseudo")
        }
    }

    @Test
    fun invalidSelectorReturnsNull() {
        assertNull(QueryParser.parseSelectorOrNull("a:unknown-pseudo"))
        assertNull(QueryParser.parseSelectorOrNull("a["))
    }

    @Test
    fun blankSelectorReturnsNull() {
        assertNull(QueryParser.parseSelectorOrNull(""))
        assertNull(QueryParser.parseSelectorOrNull(" \t\n"))
    }
}
