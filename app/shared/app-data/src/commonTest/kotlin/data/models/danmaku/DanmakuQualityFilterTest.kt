/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.models.danmaku

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class DanmakuQualityFilterTest {
    @Test
    fun `quality levels handle unrated and unknown scores`() {
        val scores = listOf(null, 0, 1, 2, -1, 3)
        assertEquals(scores, scores.filter(DanmakuQualityFilter.ALL::accepts))
        assertEquals(listOf(null, 1, 2, -1, 3), scores.filter(DanmakuQualityFilter.STANDARD::accepts))
        assertEquals(listOf<Int?>(2), scores.filter(DanmakuQualityFilter.HIGH_ONLY::accepts))
    }

    @Test
    fun `legacy settings default to standard and round trip independently of regex`() {
        val legacy = Json.decodeFromString<DanmakuFilterConfig>("""{"enableRegexFilter":false}""")
        assertFalse(legacy.enableRegexFilter)
        assertEquals(DanmakuQualityFilter.STANDARD, legacy.qualityFilter)
        assertEquals(DanmakuFilterConfig.Default, Json.decodeFromString<DanmakuFilterConfig>("{}"))
        for (filter in DanmakuQualityFilter.entries) {
            val config = legacy.copy(qualityFilter = filter)
            assertEquals(config, Json.decodeFromString<DanmakuFilterConfig>(Json.encodeToString(config)))
        }
    }
}
