/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.danmaku

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import me.him188.ani.app.data.models.danmaku.DanmakuQualityFilter
import me.him188.ani.app.data.models.preference.DarkMode
import me.him188.ani.app.ui.episode.danmaku.DanmakuSourceItem
import me.him188.ani.app.ui.episode.danmaku.DanmakuTextConversionSettingsDialog
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.subject_episode_danmaku_match_fuzzy
import me.him188.ani.app.ui.lang.subject_episode_danmaku_match_none
import me.him188.ani.app.ui.lang.subject_episode_danmaku_match_semi_fuzzy
import me.him188.ani.app.ui.lang.subject_episode_video_settings_font_size
import me.him188.ani.app.ui.lang.subject_episode_video_settings_manage_regex_filter
import me.him188.ani.app.ui.subject.episode.details.DanmakuListContent
import me.him188.ani.app.ui.subject.episode.details.DanmakuListState
import me.him188.ani.app.ui.subject.episode.video.components.DanmakuSettingsSheet
import me.him188.ani.app.ui.subject.episode.video.components.EpisodeVideoSideSheets
import me.him188.ani.app.ui.subject.episode.video.settings.DanmakuSourceSettings
import me.him188.ani.app.ui.subject.episode.video.settings.EpisodeVideoSettings
import me.him188.ani.danmaku.api.DanmakuServiceId
import me.him188.ani.danmaku.api.provider.DanmakuMatchMethod
import me.him188.ani.danmaku.ui.DanmakuConfig
import me.him188.ani.danmaku.ui.DanmakuTextConversion
import org.jetbrains.compose.resources.stringResource
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DanmakuSourceSettingsTest {
    private val ani = DanmakuServiceId.Animeko
    private val dandan = DanmakuServiceId.Dandanplay

    private fun sources() = listOf(
        DanmakuSourceItem(ani, true, DanmakuMatchMethod.ExactId(1, 1), 0, 176),
        DanmakuSourceItem(dandan, true, DanmakuMatchMethod.ExactId(1, 1), 2500, 4439),
    )

    @Test
    fun `settings and list share source enable state`() = runAniComposeUiTest {
        var sources by mutableStateOf(sources())
        val onEnable: (DanmakuServiceId, Boolean) -> Unit = { id, enabled ->
            sources = sources.map { if (it.serviceId == id) it.copy(enabled = enabled) else it }
        }
        setContent {
            ProvideCompositionLocalsForPreview {
                Column(Modifier.width(400.dp)) {
                    DanmakuSourceSettings(sources, false, onEnable, {}, { _, _ -> })
                    DanmakuListContent(
                        DanmakuListState(emptyList(), sources, isLoading = false, isEmpty = true),
                        onEnable, {}, {}, Modifier.testTag("list"),
                    )
                }
            }
        }
        val sourceTag = "danmaku-source-${dandan.value}"
        onNode(hasTestTag(sourceTag) and hasAnyAncestor(hasTestTag("danmaku-source-settings"))).performClick()
        onNodeWithTag("danmaku-source-toggle").performClick()
        onNode(hasTestTag(sourceTag) and hasAnyAncestor(hasTestTag("list"))).assertIsNotSelected().performClick()
        onNode(hasTestTag(sourceTag) and hasAnyAncestor(hasTestTag("danmaku-source-settings"))).assertIsDisplayed()
        runOnIdle { assertEquals(true, sources.first { it.serviceId == dandan }.enabled) }
    }

    @Test
    fun `calibration commits only selected source and cancel leaves values intact`() = runAniComposeUiTest {
        var sources by mutableStateOf(sources())
        setContent {
            ProvideCompositionLocalsForPreview {
                DanmakuSourceSettings(
                    sources, false, { _, _ -> }, {},
                    onAdjustShift = { id, shift ->
                        sources = sources.map { if (it.serviceId == id) it.copy(shiftMillis = shift) else it }
                    },
                    modifier = Modifier.width(400.dp),
                )
            }
        }
        onNodeWithTag("danmaku-source-${dandan.value}").performClick()
        onNodeWithTag("danmaku-source-shift").performClick()
        onNodeWithTag("danmaku-shift-increase").performClick()
        onNodeWithTag("danmaku-shift-confirm").performClick()
        runOnIdle {
            assertEquals(3000L, sources.first { it.serviceId == dandan }.shiftMillis)
            assertEquals(0L, sources.first { it.serviceId == ani }.shiftMillis)
        }
        onNodeWithTag("danmaku-source-${ani.value}").performClick()
        onNodeWithTag("danmaku-source-shift").performClick()
        onNodeWithTag("danmaku-shift-increase").performClick()
        onNodeWithTag("danmaku-shift-cancel").performClick()
        onNodeWithTag("danmaku-time-shift-dialog").assertDoesNotExist()
        runOnIdle { assertEquals(0L, sources.first { it.serviceId == ani }.shiftMillis) }
    }

    @Test
    fun `rematch targets provider backed source and keeps settings available`() = runAniComposeUiTest {
        var rematched: DanmakuServiceId? = null
        setContent {
            ProvideCompositionLocalsForPreview {
                DanmakuSourceSettings(sources(), false, { _, _ -> }, { rematched = it }, { _, _ -> })
            }
        }
        onNodeWithTag("danmaku-source-${dandan.value}").performClick()
        onNodeWithTag("danmaku-source-rematch").performClick()
        runOnIdle { assertEquals(dandan, rematched) }
        onNodeWithTag("danmaku-source-settings").assertIsDisplayed()
        onNodeWithTag("danmaku-source-${ani.value}").performClick()
        onNodeWithTag("danmaku-source-rematch").assertDoesNotExist()
    }

    @Test
    fun `sources appear before display settings at narrow width`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                Box(Modifier.width(320.dp)) {
                    EpisodeVideoSettings(
                        DanmakuConfig.Default, {}, false, {}, {},
                        sources = { SourceSection() },
                    )
                }
            }
        }
        onNodeWithTag("danmaku-source-${dandan.value}").assertIsDisplayed().performClick()
        onNodeWithTag("danmaku-source-shift").assertIsDisplayed().performClick()
        onNodeWithTag("danmaku-time-shift-dialog").assertIsDisplayed()
    }

    @Test
    fun `loading is replaced by sources and disabled sources remain manageable`() = runAniComposeUiTest {
        var loading by mutableStateOf(true)
        var sources by mutableStateOf(emptyList<DanmakuSourceItem>())
        setContent {
            ProvideCompositionLocalsForPreview {
                DanmakuSourceSettings(sources, loading, { _, _ -> }, {}, { _, _ -> })
            }
        }
        onNodeWithTag("danmaku-sources-loading").assertIsDisplayed()
        runOnIdle {
            loading = false
            sources = this@DanmakuSourceSettingsTest.sources().map { it.copy(enabled = false) }
        }
        onNodeWithTag("danmaku-sources-loading").assertDoesNotExist()
        onNodeWithTag("danmaku-source-${dandan.value}").assertIsDisplayed().performClick()
        onNodeWithTag("danmaku-source-toggle").assertIsDisplayed()
    }

    @Test
    fun `fullscreen sheet exposes source actions without dismissing settings`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                Box(Modifier.width(900.dp).height(440.dp)) {
                    EpisodeVideoSideSheets.DanmakuSettingsSheet(
                        DanmakuConfig.Default, {}, false, {}, {},
                        onDismissRequest = { error("Source actions must keep settings open") },
                        sources = { SourceSection() },
                    )
                }
            }
        }
        onNodeWithTag("danmaku-source-${dandan.value}").assertIsDisplayed().performClick()
        onNodeWithTag("danmaku-source-shift").performClick()
        onNodeWithTag("danmaku-shift-cancel").performClick()
        onNodeWithTag("danmaku-source-${dandan.value}").assertIsDisplayed()
    }

    @Test
    fun `fuzzy source uses an explicit text status`() = runAniComposeUiTest {
        lateinit var fuzzy: String
        setContent {
            ProvideCompositionLocalsForPreview {
                fuzzy = stringResource(Lang.subject_episode_danmaku_match_fuzzy)
                DanmakuSourceSettings(
                    sources().map { it.copy(matchMethod = DanmakuMatchMethod.Fuzzy("Subject", "Episode")) },
                    false, { _, _ -> }, {}, { _, _ -> },
                    modifier = Modifier.width(320.dp),
                )
            }
        }
        onNodeWithTag("danmaku-source-${dandan.value}")
            .assertTextContains(fuzzy, substring = true)
            .performClick()
        onNodeWithTag("danmaku-source-rematch").assertIsDisplayed()
    }

    @Test
    fun `unmatched and semi fuzzy sources retain distinct statuses`() = runAniComposeUiTest {
        var method by mutableStateOf<DanmakuMatchMethod>(DanmakuMatchMethod.NoMatch)
        lateinit var noMatch: String
        lateinit var semiFuzzy: String
        setContent {
            ProvideCompositionLocalsForPreview {
                noMatch = stringResource(Lang.subject_episode_danmaku_match_none)
                semiFuzzy = stringResource(Lang.subject_episode_danmaku_match_semi_fuzzy)
                DanmakuSourceSettings(
                    sources().map { it.copy(matchMethod = method) },
                    false, { _, _ -> }, {}, { _, _ -> },
                    modifier = Modifier.width(320.dp),
                )
            }
        }
        onNodeWithTag("danmaku-source-${dandan.value}").assertTextContains(noMatch, substring = true)
        runOnIdle { method = DanmakuMatchMethod.ExactSubjectFuzzyEpisode("Subject", "Episode") }
        onNodeWithTag("danmaku-source-${dandan.value}").assertTextContains(semiFuzzy, substring = true)
    }

    @Test
    fun `source rows fit narrow width and retain touch targets`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview(darkMode = DarkMode.LIGHT) {
                Surface(Modifier.width(320.dp), color = MaterialTheme.colorScheme.surface) {
                    SourceSection()
                }
            }
        }
        val section = onNodeWithTag("danmaku-source-settings").fetchSemanticsNode().boundsInRoot
        val rows = sources().map { source ->
            onNodeWithTag("danmaku-source-${source.serviceId.value}")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .fetchSemanticsNode().boundsInRoot
        }
        rows.forEach { row ->
            assertTrue(row.left >= section.left && row.right <= section.right)
            assertTrue(row.top >= section.top && row.bottom <= section.bottom)
        }
        assertTrue(rows[0].bottom <= rows[1].top)
    }

    @Test
    fun `dark panel keeps display settings reachable below sources`() = runAniComposeUiTest {
        lateinit var fontSize: String
        lateinit var manageRegex: String
        setContent {
            ProvideCompositionLocalsForPreview(darkMode = DarkMode.DARK) {
                fontSize = stringResource(Lang.subject_episode_video_settings_font_size)
                manageRegex = stringResource(Lang.subject_episode_video_settings_manage_regex_filter)
                Surface(
                    Modifier.width(400.dp).height(720.dp).testTag("settings-panel"),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    EpisodeVideoSettings(
                        DanmakuConfig.Default, {}, false, {}, {},
                        sources = { SourceSection() },
                    )
                }
            }
        }
        onNodeWithTag("danmaku-source-${ani.value}").assertIsDisplayed()
        onNodeWithTag("danmaku-source-${dandan.value}").assertIsDisplayed()
        val sourcesBounds = onNodeWithTag("danmaku-source-settings").fetchSemanticsNode().boundsInRoot
        val fontSizeBounds = onNodeWithText(fontSize).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        for (quality in DanmakuQualityFilter.entries) {
            val bounds = onNodeWithTag("danmaku-quality-${quality.name}")
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue(sourcesBounds.bottom <= bounds.top && bounds.bottom <= fontSizeBounds.top)
        }
        onNodeWithText(manageRegex).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `text conversion dialog selects override and follow global resets it`() = runAniComposeUiTest {
        var sources by mutableStateOf(sources())
        var conversion: Pair<DanmakuServiceId, DanmakuTextConversion?>? = null
        setContent {
            ProvideCompositionLocalsForPreview {
                DanmakuSourceSettings(
                    sources, false, { _, _ -> }, {},
                    onAdjustShift = { _, _ -> },
                    globalTextConversion = DanmakuTextConversion.ORIGINAL,
                    onSetTextConversion = { id, target -> conversion = id to target },
                )
            }
        }
        onNodeWithTag("danmaku-source-${dandan.value}").performClick()
        onNodeWithTag("danmaku-source-text-conversion").assertIsDisplayed().performClick()
        onNodeWithTag("danmaku-text-conversion-dialog").assertIsDisplayed()

        // 单个来源: 选择具体目标, 立即生效但对话框保持打开
        onNodeWithTag("danmaku-text-conversion-source-${dandan.value}").performClick()
        onNodeWithTag("danmaku-text-conversion-option-${dandan.value}-TRADITIONAL").performClick()
        runOnIdle { assertEquals(dandan to DanmakuTextConversion.TRADITIONAL, conversion) }
        onNodeWithTag("danmaku-text-conversion-dialog").assertIsDisplayed()

        // 切回跟随全局
        onNodeWithTag("danmaku-text-conversion-source-${dandan.value}").performClick()
        onNodeWithTag("danmaku-text-conversion-option-${dandan.value}-follow_global").performClick()
        runOnIdle { assertEquals(dandan to null, conversion) }
        onNodeWithTag("danmaku-text-conversion-dialog").assertIsDisplayed()

        // 确认按钮关闭对话框, 其他来源不受影响
        onNodeWithTag("danmaku-text-conversion-close").performClick()
        onNodeWithTag("danmaku-text-conversion-dialog").assertDoesNotExist()
        onNodeWithTag("danmaku-source-${ani.value}").assertIsDisplayed()
    }

    @Test
    fun `text conversion row opens unified dialog switching global and resetting overrides`() = runAniComposeUiTest {
        var config by mutableStateOf(DanmakuConfig.Default)
        var global: DanmakuTextConversion? = null
        var resetCount = 0
        setContent {
            ProvideCompositionLocalsForPreview {
                Box(Modifier.width(400.dp)) {
                    EpisodeVideoSettings(
                        config,
                        setDanmakuConfig = { transform -> config = transform(config) },
                        false, {}, {},
                        textConversionOverrides = mapOf(DanmakuServiceId.Baha to DanmakuTextConversion.TAIWAN),
                        onSetTextConversionGlobal = { global = it },
                        onResetTextConversionOverrides = { resetCount++ },
                    )
                }
            }
        }
        onNodeWithTag("danmaku-text-conversion").assertIsDisplayed()
        onNodeWithTag("danmaku-text-conversion-dialog").assertDoesNotExist()
        onNodeWithTag("danmaku-text-conversion").performClick()
        onNodeWithTag("danmaku-text-conversion-dialog").assertIsDisplayed()

        // 有单独设置时展示重置按钮
        onNodeWithTag("danmaku-text-conversion-reset").assertIsDisplayed().performClick()
        runOnIdle { assertEquals(1, resetCount) }

        // 全局 chips 切换目标
        onNodeWithTag("danmaku-text-conversion-global-TAIWAN").performClick()
        runOnIdle { assertEquals(DanmakuTextConversion.TAIWAN, global) }
        onNodeWithTag("danmaku-text-conversion-global-ORIGINAL").performClick()
        runOnIdle { assertEquals(DanmakuTextConversion.ORIGINAL, global) }
    }

    @Test
    fun `text conversion reset hidden while no overrides`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                Box(Modifier.width(400.dp)) {
                    EpisodeVideoSettings(
                        DanmakuConfig.Default, {}, false, {}, {},
                    )
                }
            }
        }
        onNodeWithTag("danmaku-text-conversion").performClick()
        onNodeWithTag("danmaku-text-conversion-dialog").assertIsDisplayed()
        onNodeWithTag("danmaku-text-conversion-reset").assertDoesNotExist()
    }

    @Test
    fun `text conversion dialog keeps source names readable on a phone width dialog`() {
        val previous = Locale.getDefault()
        // 英文的 "Follow global · Traditional" 很长, 和来源名挤在一行时会把来源名压成竖排
        Locale.setDefault(Locale.ENGLISH)
        try {
            runAniComposeUiTest {
                setContent {
                    ProvideCompositionLocalsForPreview {
                        DanmakuTextConversionSettingsDialog(
                            sources = listOf(ani, dandan),
                            global = DanmakuTextConversion.TRADITIONAL,
                            overrides = mapOf(ani to DanmakuTextConversion.HONG_KONG),
                            onSetGlobal = {},
                            onSetOverride = { _, _ -> },
                            onResetOverrides = {},
                            onDismissRequest = {},
                            modifier = Modifier.width(320.dp),
                        )
                    }
                }
                for ((id, name) in listOf(ani to "Animeko", dandan to "Dandanplay")) {
                    val rowTag = "danmaku-text-conversion-source-${id.value}"
                    val nameNode = onNode(
                        hasText(name) and hasAnyAncestor(hasTestTag(rowTag)),
                        useUnmergedTree = true,
                    )
                    assertEquals(1, nameNode.lineCount(), "$name wraps")
                    val row = onNodeWithTag(rowTag).fetchSemanticsNode().boundsInRoot
                    assertTrue(row.height <= 64f, "$name row is ${row.height}px tall")
                }
                // 示例在后台加载词典后才出现; 一行放不下时整段换行, 转换结果不被拆开
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithTag("danmaku-text-conversion-preview").fetchSemanticsNodes().isNotEmpty()
                }
                assertEquals(1, onNodeWithTag("danmaku-text-conversion-preview").lineCount(), "preview wraps")
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    private fun SemanticsNodeInteraction.lineCount(): Int {
        val layouts = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.single().lineCount
    }

    @Composable
    private fun SourceSection() {
        DanmakuSourceSettings(sources(), false, { _, _ -> }, {}, { _, _ -> })
    }
}
