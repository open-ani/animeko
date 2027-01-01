/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode.video.components

import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.emptyPreferences
import me.him188.ani.app.data.persistent.MemoryDataStore
import me.him188.ani.app.data.repository.player.DanmakuRegexFilterRepository
import me.him188.ani.app.data.repository.player.DanmakuRegexFilterRepositoryImpl
import me.him188.ani.app.data.repository.user.PreferencesRepositoryImpl
import me.him188.ani.app.data.repository.user.SettingsRepository
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.boundsInNormalAndUnboundedDialogLayers
import me.him188.ani.app.ui.framework.hasPaneTitle
import me.him188.ani.app.ui.settings.danmaku.createTestDanmakuRegexFilterState
import me.him188.ani.utils.platform.annotations.TestOnly
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DanmakuSettingsNavigatorSheetTest {
    @BeforeTest
    fun setUp() {
        // 弹幕设置页的 EpisodeVideoSettingsViewModel 从 Koin 取设置
        startKoin {
            modules(
                module {
                    single<SettingsRepository> { PreferencesRepositoryImpl(MemoryDataStore(emptyPreferences())) }
                    single<DanmakuRegexFilterRepository> { DanmakuRegexFilterRepositoryImpl(MemoryDataStore(emptyList())) }
                },
            )
        }
    }

    @AfterTest
    fun tearDown() {
        stopKoin()
    }

    /**
     * 竖屏时弹幕设置是底部弹窗. iOS 的弹窗图层有时用无限高度测量 sheet (#3724),
     * sheet 里 `fillMaxHeight(0.6f)` 不限制无限的高度, 设置页 (verticalScroll) 不能因此闪退, sheet 仍在原来的位置.
     */
    @OptIn(TestOnly::class)
    @Test
    fun `portrait danmaku settings sheet measures in an unbounded dialog layer`() {
        val (normal, unbounded) = boundsInNormalAndUnboundedDialogLayers(hasPaneTitle()) {
            ProvideCompositionLocalsForPreview {
                EpisodeVideoSideSheets.DanmakuSettingsNavigatorSheet(
                    expanded = false,
                    state = remember { createTestDanmakuRegexFilterState() },
                    onDismissRequest = {},
                    onNavigateToFilterSettings = {},
                )
            }
        }
        assertTrue(normal.top >= 0.dp && normal.top < 768.dp, "normal=$normal")
        assertEquals(normal, unbounded)
    }
}
