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

class ContentLanguageTest {
    @Test
    fun `chinese language tags map to chinese`() {
        assertEquals(ContentLanguage.CHINESE, ContentLanguage.fromLanguageTag("zh"))
        assertEquals(ContentLanguage.CHINESE, ContentLanguage.fromLanguageTag("zh-CN"))
        assertEquals(ContentLanguage.CHINESE, ContentLanguage.fromLanguageTag("zh-Hant-TW"))
        assertEquals(ContentLanguage.CHINESE, ContentLanguage.fromLanguageTag("zh_TW"))
    }

    @Test
    fun `japanese language tags map to japanese`() {
        assertEquals(ContentLanguage.JAPANESE, ContentLanguage.fromLanguageTag("ja"))
        assertEquals(ContentLanguage.JAPANESE, ContentLanguage.fromLanguageTag("ja-JP"))
    }

    @Test
    fun `other languages fall back to english`() {
        assertEquals(ContentLanguage.ENGLISH, ContentLanguage.fromLanguageTag("en"))
        assertEquals(ContentLanguage.ENGLISH, ContentLanguage.fromLanguageTag("en-US"))
        assertEquals(ContentLanguage.ENGLISH, ContentLanguage.fromLanguageTag("ko"))
        assertEquals(ContentLanguage.ENGLISH, ContentLanguage.fromLanguageTag(""))
    }
}
