/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DuoPlayerLayoutTest {
    @Test fun outerPortraitUsesSingleColumn() {
        assertFalse(shouldShowIosExpandedUi(400.dp, 680.dp))
    }

    @Test fun innerLandscapeUsesTwoColumns() {
        assertTrue(shouldShowIosExpandedUi(867.dp, 669.dp))
        assertTrue(episodeSidebarWidth(867.dp, true) in 360.dp..480.dp)
    }

    @Test fun innerPortraitAndSplitViewUseSingleColumn() {
        assertFalse(shouldShowIosExpandedUi(669.dp, 951.dp))
        assertFalse(shouldShowIosExpandedUi(420.dp, 669.dp))
    }

    @Test fun outerLandscapeDoesNotCrushVideo() {
        assertFalse(shouldShowIosExpandedUi(594.dp, 466.dp))
    }

    @Test fun bothDuoLandscapeDisplaysUseFullCenteredVideo() {
        assertTrue(isDuoFullscreenLandscape(678.dp, 466.dp))
        assertFalse(isDuoFullscreenLandscape(466.dp, 678.dp))
        assertTrue(isDuoFullscreenLandscape(951.dp, 669.dp))
        assertFalse(isDuoFullscreenLandscape(844.dp, 390.dp))
    }

    @Test fun innerDuoEntryRecognizesBothOrientations() {
        assertTrue(isDuoInnerScreen(669.dp, 951.dp))
        assertTrue(isDuoInnerScreen(951.dp, 669.dp))
        assertFalse(isDuoInnerScreen(466.dp, 678.dp))
        assertFalse(isDuoInnerScreen(844.dp, 390.dp))
    }

    @Test fun desktopKeepsExistingSidebarWidth() {
        assertEquals(340.dp, episodeSidebarWidth(1000.dp, false))
    }
}
