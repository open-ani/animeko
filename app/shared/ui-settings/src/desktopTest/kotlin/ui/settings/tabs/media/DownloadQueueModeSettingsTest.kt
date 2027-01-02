/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.settings.tabs.media

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.runBlocking
import me.him188.ani.app.data.models.preference.MediaCacheSettings
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.settings_storage_download_queue_mode_description_sequential
import me.him188.ani.app.ui.lang.settings_storage_download_queue_mode_description_smart
import me.him188.ani.app.ui.lang.settings_storage_download_queue_mode_description_unlimited
import me.him188.ani.app.ui.lang.settings_storage_download_queue_mode_sequential
import me.him188.ani.app.ui.lang.settings_storage_download_queue_mode_smart
import me.him188.ani.app.ui.lang.settings_storage_download_queue_mode_title
import me.him188.ani.app.ui.lang.settings_storage_download_queue_mode_unlimited
import me.him188.ani.app.ui.settings.SettingsTab
import me.him188.ani.app.ui.settings.framework.SettingsState
import me.him188.ani.app.ui.settings.framework.rememberTestSettingsState
import me.him188.ani.utils.httpdownloader.DownloadQueueMode
import me.him188.ani.utils.platform.annotations.TestOnly
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(TestOnly::class)
class DownloadQueueModeSettingsTest {
    private fun ComposeUiTest.onNodeWithText(resource: StringResource) =
        onNodeWithText(runBlocking { getString(resource) })

    private fun ComposeUiTest.onLastNodeWithText(resource: StringResource) =
        onAllNodesWithText(runBlocking { getString(resource) }).onLast()

    @Test
    fun `selecting each download queue mode updates settings and description`() = runAniComposeUiTest {
        lateinit var state: SettingsState<MediaCacheSettings>
        setContent {
            ProvideCompositionLocalsForPreview {
                SettingsTab {
                    state = rememberTestSettingsState(MediaCacheSettings.Default)
                    DownloadQueueModeSettings(state)
                }
            }
        }

        onNodeWithText(Lang.settings_storage_download_queue_mode_title).assertIsDisplayed()
        onNodeWithText(Lang.settings_storage_download_queue_mode_smart).assertIsDisplayed()
        onNodeWithText(Lang.settings_storage_download_queue_mode_description_smart).assertIsDisplayed()
        assertEquals(DownloadQueueMode.SMART, state.value.downloadQueueMode)

        // 切换到严格按顺序.
        onNodeWithText(Lang.settings_storage_download_queue_mode_title).performClick()
        waitForIdle()
        onNodeWithText(Lang.settings_storage_download_queue_mode_sequential).performClick()
        waitUntil { state.value.downloadQueueMode == DownloadQueueMode.SEQUENTIAL }
        onNodeWithText(Lang.settings_storage_download_queue_mode_description_sequential).assertIsDisplayed()

        // 切换到不限制.
        onNodeWithText(Lang.settings_storage_download_queue_mode_title).performClick()
        waitForIdle()
        onNodeWithText(Lang.settings_storage_download_queue_mode_unlimited).performClick()
        waitUntil { state.value.downloadQueueMode == DownloadQueueMode.UNLIMITED }
        onNodeWithText(Lang.settings_storage_download_queue_mode_description_unlimited).assertIsDisplayed()

        // 切回智能.
        onNodeWithText(Lang.settings_storage_download_queue_mode_title).performClick()
        waitForIdle()
        onLastNodeWithText(Lang.settings_storage_download_queue_mode_smart).performClick()
        waitUntil { state.value.downloadQueueMode == DownloadQueueMode.SMART }
        onNodeWithText(Lang.settings_storage_download_queue_mode_description_smart).assertIsDisplayed()
    }
}
