/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.ui.gesture

import kotlin.test.Test
import kotlin.test.assertEquals

class DoubleTapSeekTest {
    @Test
    fun `left third seeks backward`() {
        assertEquals(-DOUBLE_TAP_SEEK_SECONDS, doubleTapSeekOffsetSeconds(0f))
        assertEquals(-DOUBLE_TAP_SEEK_SECONDS, doubleTapSeekOffsetSeconds(0.3f))
    }

    @Test
    fun `right third seeks forward`() {
        assertEquals(DOUBLE_TAP_SEEK_SECONDS, doubleTapSeekOffsetSeconds(0.7f))
        assertEquals(DOUBLE_TAP_SEEK_SECONDS, doubleTapSeekOffsetSeconds(1f))
    }

    @Test
    fun `middle third does not seek`() {
        assertEquals(0, doubleTapSeekOffsetSeconds(0.34f))
        assertEquals(0, doubleTapSeekOffsetSeconds(0.5f))
        assertEquals(0, doubleTapSeekOffsetSeconds(0.66f))
    }
}
