/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.danmaku

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import me.him188.ani.app.data.models.danmaku.DanmakuFilterConfig
import me.him188.ani.app.data.models.danmaku.DanmakuQualityFilter
import me.him188.ani.app.data.models.preference.PlayerKernelConfig
import me.him188.ani.app.data.models.preference.VideoScaffoldConfig
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.SupportedLocales
import me.him188.ani.app.ui.lang.danmakuQualityDescription
import me.him188.ani.app.ui.lang.danmakuQualityText
import me.him188.ani.app.ui.lang.danmaku_quality
import me.him188.ani.app.ui.lang.settings_player_enable_regex_filter
import me.him188.ani.app.ui.settings.SettingsTab
import me.him188.ani.app.ui.settings.danmaku.createTestDanmakuRegexFilterState
import me.him188.ani.app.ui.settings.framework.rememberTestSettingsState
import me.him188.ani.app.ui.settings.tabs.app.PlayerGroup
import me.him188.ani.app.ui.subject.episode.video.settings.DanmakuQualityButtons
import me.him188.ani.app.ui.subject.episode.video.settings.EpisodeVideoSettings
import me.him188.ani.danmaku.ui.DanmakuConfig
import me.him188.ani.utils.platform.annotations.TestOnly
import org.jetbrains.compose.resources.stringResource
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(TestOnly::class)
class DanmakuQualitySettingsTest {
    @Test
    fun `player has one selected quality and supports keyboard selection`() = runAniComposeUiTest {
        var quality by mutableStateOf(DanmakuQualityFilter.STANDARD)
        lateinit var highOnlyDescription: String
        setContent {
            ProvideCompositionLocalsForPreview {
                highOnlyDescription = danmakuQualityDescription(DanmakuQualityFilter.HIGH_ONLY)
                DanmakuQualityButtons(
                    quality,
                    onSelect = { quality = it },
                    modifier = Modifier.width(300.dp),
                )
            }
        }
        val buttons = DanmakuQualityFilter.entries.map {
            onNodeWithTag("danmaku-quality-${it.name}").assertHeightIsAtLeast(48.dp)
        }
        val bounds = buttons.map { it.fetchSemanticsNode().boundsInRoot }
        assertTrue(bounds.zipWithNext().all { (a, b) -> a.right < b.left && a.top == b.top })
        buttons[0].assertIsNotSelected()
        buttons[1].assertIsSelected().performClick().assertIsSelected()
        buttons[1].requestFocus()
        buttons[1].performKeyInput { pressKey(Key.Tab) }
        buttons[2].assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        buttons[2].assertIsSelected()
        buttons[1].assertIsNotSelected()
        onNodeWithText(highOnlyDescription).assertIsDisplayed()
        runOnIdle { assertEquals(DanmakuQualityFilter.HIGH_ONLY, quality) }
    }

    @Test
    fun `player can select standard before loading and return to it before a write is observed`() = runAniComposeUiTest {
        var loaded by mutableStateOf<DanmakuQualityFilter?>(null)
        val selections = mutableListOf<DanmakuQualityFilter>()
        setContent {
            ProvideCompositionLocalsForPreview {
                EpisodeVideoSettings(
                    DanmakuConfig.Default, {}, null, {}, {},
                    qualityFilter = loaded,
                    onSetQuality = { selections.add(it) },
                )
            }
        }
        for (filter in DanmakuQualityFilter.entries) {
            onNodeWithTag("danmaku-quality-${filter.name}").assertIsNotSelected()
        }
        val standard = onNodeWithTag("danmaku-quality-STANDARD")
        standard.performClick()
        runOnIdle {
            assertEquals(DanmakuQualityFilter.STANDARD, selections.single())
            loaded = selections.single()
        }
        standard.assertIsSelected()
        onNodeWithTag("danmaku-quality-HIGH_ONLY").performClick()
        standard.performClick()
        runOnIdle {
            assertEquals(
                listOf(DanmakuQualityFilter.STANDARD, DanmakuQualityFilter.HIGH_ONLY, DanmakuQualityFilter.STANDARD),
                selections,
            )
        }
    }

    @Test
    fun `large text in narrow panel stacks whole buttons`() = runAniComposeUiTest {
        var quality by mutableStateOf(DanmakuQualityFilter.HIGH_ONLY)
        setContent {
            ProvideCompositionLocalsForPreview {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                    DanmakuQualityButtons(quality, { quality = it }, Modifier.width(240.dp))
                }
            }
        }
        val bounds = DanmakuQualityFilter.entries.map {
            onNodeWithTag("danmaku-quality-${it.name}").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
                .fetchSemanticsNode().boundsInRoot
        }
        assertTrue(bounds.zipWithNext().all { (a, b) -> a.bottom <= b.top && a.left == b.left })
        onNodeWithTag("danmaku-quality-ALL").performClick().assertIsSelected()
    }

    @Test
    fun `large localized quality selection leaves the full width for the description`() {
        val previous = Locale.getDefault()
        try {
            for (locale in SupportedLocales) {
                Locale.setDefault(Locale.forLanguageTag(locale.toLanguageTag()))
                runAniComposeUiTest {
                    val config = mutableStateOf(DanmakuFilterConfig.Default)
                    lateinit var title: String
                    lateinit var standard: String
                    lateinit var description: String
                    setContent {
                        ProvideCompositionLocalsForPreview {
                            val density = Density(LocalDensity.current.density, fontScale = 2f)
                            CompositionLocalProvider(LocalDensity provides density) {
                                title = stringResource(Lang.danmaku_quality)
                                standard = danmakuQualityText(DanmakuQualityFilter.STANDARD)
                                description = danmakuQualityDescription(DanmakuQualityFilter.STANDARD)
                                Box(Modifier.width(300.dp)) { GlobalSettings(config) }
                            }
                        }
                    }
                    onNodeWithText(title).performScrollTo()
                    val text = onNodeWithText(description, useUnmergedTree = true).assertIsDisplayed()
                    val value = onNodeWithText(standard, useUnmergedTree = true).assertIsDisplayed()
                    assertTrue(
                        text.fetchSemanticsNode().boundsInRoot.bottom <= value.fetchSemanticsNode().boundsInRoot.top,
                        "Selection crowds the description in $locale",
                    )
                }
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun `player and global dropdown share quality independently of regex`() = runAniComposeUiTest {
        val config = mutableStateOf(DanmakuFilterConfig.Default)
        var inPlayer by mutableStateOf(false)
        lateinit var title: String
        lateinit var highOnly: String
        lateinit var all: String
        lateinit var regex: String
        setContent {
            ProvideCompositionLocalsForPreview {
                title = stringResource(Lang.danmaku_quality)
                highOnly = danmakuQualityText(DanmakuQualityFilter.HIGH_ONLY)
                all = danmakuQualityText(DanmakuQualityFilter.ALL)
                regex = stringResource(Lang.settings_player_enable_regex_filter)
                Box(Modifier.width(400.dp)) {
                    if (inPlayer) {
                        EpisodeVideoSettings(
                            DanmakuConfig.Default, {}, config.value.enableRegexFilter, {}, {},
                            qualityFilter = config.value.qualityFilter,
                            onSetQuality = { config.value = config.value.copy(qualityFilter = it) },
                        )
                    } else {
                        GlobalSettings(config)
                    }
                }
            }
        }
        onNodeWithText(regex).performScrollTo().performClick()
        onNodeWithText(title).performScrollTo().performClick()
        onNodeWithText(highOnly).performClick()
        runOnIdle {
            assertEquals(false, config.value.enableRegexFilter)
            assertEquals(DanmakuQualityFilter.HIGH_ONLY, config.value.qualityFilter)
            inPlayer = true
        }
        onNodeWithTag("danmaku-quality-HIGH_ONLY").assertIsSelected()
        onNodeWithTag("danmaku-quality-ALL").performClick()
        runOnIdle { inPlayer = false }
        onNodeWithText(all).assertIsDisplayed()
        onNodeWithText(regex).performScrollTo().performClick()
        runOnIdle {
            assertEquals(true, config.value.enableRegexFilter)
            assertEquals(DanmakuQualityFilter.ALL, config.value.qualityFilter)
        }
    }

    @Composable
    private fun GlobalSettings(config: MutableState<DanmakuFilterConfig>) {
        SettingsTab(Modifier.verticalScroll(rememberScrollState())) {
            PlayerGroup(
                rememberTestSettingsState(VideoScaffoldConfig.Default),
                rememberTestSettingsState(PlayerKernelConfig.Default),
                config,
                { config.value = it(config.value) },
                createTestDanmakuRegexFilterState(),
                showDebug = false,
            )
        }
    }
}
