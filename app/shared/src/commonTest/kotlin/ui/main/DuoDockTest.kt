/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.main

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DuoDockTest {
    @Test fun outerAndInnerWindowsUseEndDock() {
        assertTrue(shouldUseIosEndDock(382.dp, 678.dp))
        assertTrue(shouldUseIosEndDock(594.dp, 466.dp))
        assertTrue(shouldUseIosEndDock(669.dp, 951.dp))
        assertTrue(shouldUseIosEndDock(867.dp, 669.dp))
    }

    @Test fun veryNarrowOrShortSplitViewUsesBottomBar() {
        assertFalse(shouldUseIosEndDock(320.dp, 669.dp))
        assertFalse(shouldUseIosEndDock(867.dp, 260.dp))
    }
}
