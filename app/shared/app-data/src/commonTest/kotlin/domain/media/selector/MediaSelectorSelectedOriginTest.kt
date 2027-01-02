/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.selector

import me.him188.ani.app.domain.media.selector.testFramework.runSimpleMediaSelectorTestSuite
import me.him188.ani.test.TestContainer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * @see MediaSelector.selectedOriginOf
 */
@TestContainer
class MediaSelectorSelectedOriginTest {
    @Test
    fun `origin of a manual selection is MANUAL`() = runSimpleMediaSelectorTestSuite {
        val a = media(alliance = "A")
        mediaApi.addMedia(a)

        selector.select(a, SelectTrigger.MANUAL_AUTO_PAGE)

        assertEquals(SelectOrigin.MANUAL, selector.selectedOriginOf(a))
    }

    @Test
    fun `origin of an automatic selection is AUTOMATIC`() = runSimpleMediaSelectorTestSuite {
        val a = media(alliance = "A")
        val b = media(alliance = "B")
        mediaApi.addMedia(a, b)

        selector.selectAutomatically(a, expectedSelection = null, SelectTrigger.AUTO_STARTUP)
        assertEquals(SelectOrigin.AUTOMATIC, selector.selectedOriginOf(a))

        selector.selectAutomatically(b, expectedSelection = a, SelectTrigger.AUTO_ERROR_SWITCH)
        assertEquals(SelectOrigin.AUTOMATIC, selector.selectedOriginOf(b))
    }

    @Test
    fun `origin of a default selection is AUTOMATIC`() = runSimpleMediaSelectorTestSuite {
        mediaApi.addMedia(media(alliance = "A"))

        val selected = assertNotNull(selector.trySelectDefault())

        assertEquals(SelectOrigin.AUTOMATIC, selector.selectedOriginOf(selected))
    }

    @Test
    fun `origin of a browse memory replay is BROWSE_MEMORY`() = runSimpleMediaSelectorTestSuite {
        val a = media(alliance = "A")
        mediaApi.addMedia(a)

        selector.select(a, SelectTrigger.BROWSE_MEMORY_REPLAY)

        assertEquals(SelectOrigin.BROWSE_MEMORY, selector.selectedOriginOf(a))
    }

    @Test
    fun `a manual selection replaces the origin of an automatic one`() = runSimpleMediaSelectorTestSuite {
        val a = media(alliance = "A")
        val b = media(alliance = "B")
        mediaApi.addMedia(a, b)
        selector.selectAutomatically(a, expectedSelection = null, SelectTrigger.AUTO_STARTUP)

        selector.select(b, SelectTrigger.MANUAL_AUTO_PAGE)

        assertEquals(SelectOrigin.MANUAL, selector.selectedOriginOf(b))
        assertNull(selector.selectedOriginOf(a))
    }

    @Test
    fun `a rejected automatic selection keeps the current origin`() = runSimpleMediaSelectorTestSuite {
        val a = media(alliance = "A")
        val b = media(alliance = "B")
        mediaApi.addMedia(a, b)
        selector.select(a, SelectTrigger.MANUAL_AUTO_PAGE)

        // 自动选择开始后用户已经选了 a, 自动选择不能覆盖
        assertNull(selector.selectAutomatically(b, expectedSelection = null, SelectTrigger.AUTO_STARTUP))

        assertEquals(a, selector.selected.value)
        assertEquals(SelectOrigin.MANUAL, selector.selectedOriginOf(a))
        assertNull(selector.selectedOriginOf(b))
    }

    @Test
    fun `media that is not selected has no origin`() = runSimpleMediaSelectorTestSuite {
        val a = media(alliance = "A")
        mediaApi.addMedia(a)
        assertNull(selector.selectedOriginOf(a))

        selector.select(a, SelectTrigger.MANUAL_AUTO_PAGE)
        selector.unselect()

        assertNull(selector.selectedOriginOf(a))
    }
}
