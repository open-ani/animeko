/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 */

package me.him188.ani.app.domain.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

class ChineseSubtitleScriptDetectorTest {
    @Test
    fun `classifies the same dialogue in both scripts`() = runTest {
        assertEquals("CHS", detectChineseSubtitleScript(listOf("请问这个地方还有什么问题")))
        assertEquals("CHT", detectChineseSubtitleScript(listOf("請問這個地方還有什麼問題")))
        assertEquals("CHS", detectChineseSubtitleScript(listOf("请问这个地方还有什么问题\nほかに質問はありますか？")))
    }

    @Test
    fun `abstains on shared Han characters and Japanese dialogue`() = runTest {
        assertNull(detectChineseSubtitleScript(listOf("你好", "我也好")))
        assertNull(detectChineseSubtitleScript(listOf("この国には図書館があります")))
        assertNull(detectChineseSubtitleScript(listOf("请问这个地方还有什么问题", "請問這個地方還有什麼問題")))
        assertNull(detectChineseSubtitleScript(emptyList()))
    }
}
