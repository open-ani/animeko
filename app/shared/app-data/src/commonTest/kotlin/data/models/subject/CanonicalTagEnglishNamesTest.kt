/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.models.subject

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 校验 Bangumi 公共标签的英文名称词表.
 */
class CanonicalTagEnglishNamesTest {
    /** Bangumi 定义的全部公共标签中文名. */
    private val canonicalTags: List<String> = CanonicalTagKind.entries.flatMap { kind -> kind.values }

    @Test
    fun `every canonical tag has an english name`() {
        for (tag in canonicalTags) {
            val englishName = assertNotNull(
                canonicalTagEnglishNames[tag],
                "missing english name for canonical tag $tag",
            )
            assertTrue(englishName.isNotBlank(), "blank english name for canonical tag $tag")
        }
    }

    @Test
    fun `canonical tag english names cover exactly all canonical tags`() {
        assertEquals(canonicalTags.toSet(), canonicalTagEnglishNames.keys)
    }

    @Test
    fun `all english names in the table are not blank`() {
        for ((tag, englishName) in canonicalTagEnglishNames) {
            assertTrue(englishName.isNotBlank(), "blank english name for canonical tag $tag")
        }
    }
}
