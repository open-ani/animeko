/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.selector.filter

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExcludedAllianceMatcherTest {
    @Test
    fun `null or blank patterns match nothing`() {
        assertFalse(ExcludedAllianceMatcher.create(null).matches("喵萌奶茶屋"))
        assertFalse(ExcludedAllianceMatcher.create(listOf("", " ")).matches("喵萌奶茶屋"))
    }

    @Test
    fun `blank alliance never matches`() {
        assertFalse(ExcludedAllianceMatcher.create(listOf(".*")).matches(""))
    }

    @Test
    fun `patterns are trimmed and searched case insensitively`() {
        val matcher = ExcludedAllianceMatcher.create(listOf(" lolihouse ", "^Raws$"))
        assertTrue(matcher.matches("LoliHouse"))
        assertTrue(matcher.matches("raws"))
        assertFalse(matcher.matches("Some-Raws"))
    }

    @Test
    fun `invalid regex matches literally`() {
        assertFalse(ExcludedAllianceMatcher.isValidPattern("[某组"))
        val matcher = ExcludedAllianceMatcher.create(listOf("[某组"))
        assertTrue(matcher.matches("[某组] 字幕"))
        assertFalse(matcher.matches("某组"))
    }
}
