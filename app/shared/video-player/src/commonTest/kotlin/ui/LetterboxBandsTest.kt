/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.ui

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LetterboxBandsTest {
    @Test fun outerLandscapeKeepsFullVideoWidth() {
        val bands = assertNotNull(calculateLetterboxBands(594.dp, 466.dp, 16f / 9f))
        assertTrue(bands.top >= 56.dp)
        assertTrue(bands.bottom >= 88.dp)
        assertTrue(bands.videoHeight <= 335.dp)
    }

    @Test fun innerLandscapeUtilizesBothBands() {
        val bands = assertNotNull(calculateLetterboxBands(867.dp, 669.dp, 16f / 9f))
        assertTrue(bands.top >= 56.dp)
        assertTrue(bands.bottom >= 88.dp)
    }

    @Test fun conventionalWideScreenFallsBackToOverlay() {
        assertNull(calculateLetterboxBands(800.dp, 450.dp, 16f / 9f))
        assertNull(calculateLetterboxBands(600.dp, 450.dp, Float.NaN))
    }

    @Test fun asymmetricSystemInsetsAreRespected() {
        val bands = assertNotNull(calculateLetterboxBands(867.dp, 669.dp, 16f / 9f, 24.dp, 20.dp))
        assertTrue(bands.top >= 80.dp)
        assertTrue(bands.bottom >= 108.dp)
    }
    @Test fun duoFourByThreeStillReservesControls() {
        val bands = assertNotNull(calculateLetterboxBands(594.dp, 466.dp, 4f / 3f))
        assertTrue(bands.top >= 56.dp && bands.bottom >= 88.dp)
        assertTrue(bands.videoWidth <= 594.dp)
        assertTrue(bands.videoHeight <= 322.dp)
    }

}
