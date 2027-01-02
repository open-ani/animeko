/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.settings.tabs.network

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import me.him188.ani.app.data.models.preference.ProxyConfig
import me.him188.ani.app.data.models.preference.ProxySettings
import me.him188.ani.app.domain.settings.ProxyResolution
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.settings_media_source_edit
import me.him188.ani.app.ui.lang.settings_network_proxy_custom
import me.him188.ani.app.ui.lang.settings_network_proxy_detecting
import me.him188.ani.app.ui.lang.settings_network_proxy_not_detected
import me.him188.ani.app.ui.lang.settings_network_proxy_overall_failed_system
import me.him188.ani.app.ui.lang.settings_network_proxy_save_and_test
import me.him188.ani.app.ui.lang.settings_network_proxy_system
import me.him188.ani.app.ui.lang.settings_network_proxy_system_unavailable
import me.him188.ani.app.ui.settings.SettingsTab
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals

class ConfigureProxyGroupTest {
    private val detected = MutableSharedFlow<ProxyResolution>(replay = 1)
    private val saved = MutableStateFlow(ConfigureProxyUIState(ProxySettings.Disabled.toUIConfig(), ProxyTestState.Default))
    private var retests = 0

    private fun ComposeUiTest.onNodeWithText(resource: StringResource) =
        onNodeWithText(runBlocking { getString(resource) })

    private fun ComposeUiTest.editProxy() {
        val state = ConfigureProxyState(
            state = saved,
            systemProxy = detected,
            onUpdateConfig = { saved.value = ConfigureProxyUIState(it, ProxyTestState.Default) },
            onRequestReTest = { retests++ },
        )
        setContent {
            ProvideCompositionLocalsForPreview {
                SettingsTab { ConfigureProxyGroup(state, onStartProxyTestLoop = {}) }
            }
        }
        onNodeWithText(Lang.settings_media_source_edit).performClick()
        waitForIdle()
        assertEquals(0, detected.subscriptionCount.value)
    }

    @Test
    fun `selecting system previews the address before saving`() = runAniComposeUiTest {
        editProxy()
        onNodeWithText(Lang.settings_network_proxy_system).performClick()
        onNodeWithText(Lang.settings_network_proxy_detecting).assertIsDisplayed()
        onNodeWithText(Lang.settings_network_proxy_not_detected).assertDoesNotExist()

        val proxy = ProxyConfig("http://127.0.0.1:7897")
        detected.tryEmit(ProxyResolution.Ready(proxy))
        onNodeWithText(proxy.url).assertIsDisplayed()
        assertEquals(ProxyUIMode.DISABLED, saved.value.config.mode)
        assertEquals(0, retests)

        onNodeWithText(Lang.settings_network_proxy_save_and_test).performClick()
        onNodeWithText(proxy.url).assertIsDisplayed()
        assertEquals(ProxyUIMode.SYSTEM, saved.value.config.mode)
        assertEquals(0, retests)

        onNodeWithText(Lang.settings_media_source_edit).performClick()
        onNodeWithText(proxy.url).assertIsDisplayed()
    }

    @Test
    fun `saving during detection retests if the connection stays direct`() = runAniComposeUiTest {
        editProxy()
        onNodeWithText(Lang.settings_network_proxy_system).performClick()
        onNodeWithText(Lang.settings_network_proxy_detecting).assertIsDisplayed()
        onNodeWithText(Lang.settings_network_proxy_save_and_test).performClick()
        waitForIdle()
        assertEquals(ProxyUIMode.SYSTEM, saved.value.config.mode)
        assertEquals(0, retests)

        detected.tryEmit(ProxyResolution.Ready(null))
        onNodeWithText(Lang.settings_network_proxy_not_detected).assertIsDisplayed()
        assertEquals(1, retests)
    }

    @Test
    fun `custom address stays saved when previewing and leaving system mode`() = runAniComposeUiTest {
        val custom = saved.value.config.copy(mode = ProxyUIMode.CUSTOM, manualUrl = "http://localhost:9090")
        saved.value = ConfigureProxyUIState(custom, ProxyTestState.Default)
        editProxy()
        onNodeWithText(Lang.settings_network_proxy_system).performClick()
        onNodeWithText(Lang.settings_network_proxy_detecting).assertIsDisplayed()
        onNodeWithText(custom.manualUrl).assertDoesNotExist()
        detected.tryEmit(ProxyResolution.Ready(null))
        onNodeWithText(Lang.settings_network_proxy_not_detected).assertIsDisplayed()

        onNodeWithText(Lang.settings_network_proxy_custom).performClick()
        onNodeWithText(custom.manualUrl).assertIsDisplayed()
        assertEquals(0, detected.subscriptionCount.value)
        assertEquals(custom, saved.value.config)
        assertEquals(0, retests)
    }

    @Test
    fun `read failures and failed connections have distinct messages`() = runAniComposeUiTest {
        editProxy()
        onNodeWithText(Lang.settings_network_proxy_system).performClick()
        detected.tryEmit(ProxyResolution.Unavailable)
        onNodeWithText(Lang.settings_network_proxy_system_unavailable).assertIsDisplayed()
        onNodeWithText(Lang.settings_network_proxy_not_detected).assertDoesNotExist()
        val proxy = ProxyConfig("http://localhost:7890")
        detected.tryEmit(ProxyResolution.Ready(proxy))
        onNodeWithText(proxy.url).assertIsDisplayed()
        onNodeWithText(Lang.settings_network_proxy_save_and_test).performClick()
        waitForIdle()
        saved.value = ConfigureProxyUIState(
            saved.value.config,
            ProxyTestState(false, listOf(ProxyTestItem(ProxyTestCase.AniDanmakuApi, ProxyTestCaseState.FAILED))),
        )
        onNodeWithText(Lang.settings_network_proxy_overall_failed_system).assertIsDisplayed()
        onNodeWithText(proxy.url).assertIsDisplayed()
    }
}
