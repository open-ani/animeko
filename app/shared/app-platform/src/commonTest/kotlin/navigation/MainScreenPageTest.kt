/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.navigation

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [MainScreenPage.visibleEntries] 决定主界面导航栏的顺序. 播放记录是第四个主页面.
 */
class MainScreenPageTest {
    @Test
    fun `visible entries keep playback history as the fourth page`() {
        assertEquals(
            listOf(
                MainScreenPage.Exploration,
                MainScreenPage.Collection,
                MainScreenPage.CacheManagement,
                MainScreenPage.PlaybackHistory,
            ),
            MainScreenPage.visibleEntries,
        )
    }
}
