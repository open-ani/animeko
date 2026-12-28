/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 */
package me.him188.ani.tv.ui.settings

import android.net.Uri
import android.os.LocaleList
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.intl.Locale as ComposeLocale
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.math.abs
import kotlin.test.assertTrue
import me.him188.ani.app.data.models.danmaku.DanmakuQualityFilter
import me.him188.ani.app.data.models.danmaku.DanmakuRegexFilter
import me.him188.ani.app.data.models.preference.NsfwMode
import me.him188.ani.app.data.models.preference.ProxyAuthorization
import me.him188.ani.app.data.models.preference.ProxyConfig
import me.him188.ani.app.data.models.preference.ProxyMode
import me.him188.ani.app.platform.findActivity
import me.him188.ani.app.ui.framework.AniComposeUiTest
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.tv.ui.foundation.theme.TvApplicationTheme
import me.him188.ani.tv.ui.foundation.widgets.tvShellBackgroundColor

class TvSettingsUiTest {
    private var state by mutableStateOf(TvSettingsUiState(loaded = true))
    private val intents = mutableListOf<TvSettingsIntent>()
    private val openedUrls = mutableListOf<String>()

    private fun AniComposeUiTest.mount(language: String = "zh-CN", fontScale: Float = 1f) {
        val previous = LocaleList.getDefault()
        state = state.copy(appearance = state.appearance.copy(appLanguage = ComposeLocale(language)))
        setContent {
            val activity = LocalContext.current.findActivity()
            DisposableEffect(Unit) { onDispose { LocaleList.setDefault(previous) } }
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                TvApplicationTheme(state.theme.seedColor, state.appearance.appLanguage?.toLanguageTag()) {
                    val localizedActivity = LocalContext.current.findActivity()
                    SideEffect { assertEquals(activity, localizedActivity) }
                    Box(Modifier.fillMaxSize().background(tvShellBackgroundColor())) {
                        TvSettingsScreen(state, { intent ->
                            intents += intent
                            state = when (intent) {
                                is TvSettingsIntent.Appearance -> state.copy(appearance = intent.update(state.appearance))
                                is TvSettingsIntent.Theme -> state.copy(theme = intent.update(state.theme))
                                is TvSettingsIntent.Video -> state.copy(video = intent.update(state.video))
                                is TvSettingsIntent.Filter -> state.copy(filter = intent.update(state.filter))
                                is TvSettingsIntent.Preference -> state.copy(preference = intent.update(state.preference))
                                is TvSettingsIntent.Selector -> state.copy(selector = intent.update(state.selector))
                                is TvSettingsIntent.Resolver -> state.copy(resolver = intent.update(state.resolver))
                                is TvSettingsIntent.SaveProxy -> state.copy(proxy = state.proxy.copy(
                                    default = state.proxy.default.copy(mode = intent.mode, customConfig = intent.config),
                                ))
                                is TvSettingsIntent.SourceEnabled -> state.copy(sources = state.sources.map {
                                    if (it.id == intent.id) it.copy(enabled = intent.enabled) else it
                                })
                                is TvSettingsIntent.SubscriptionEnabled -> state.copy(
                                    subscriptions = state.subscriptions.map { if (it.id == intent.id) it.copy(enabled = intent.enabled) else it },
                                    sources = state.sources.map { if (it.subscription == intent.id) it.copy(enabled = intent.enabled) else it },
                                )
                                is TvSettingsIntent.SaveRegex -> state.copy(regexFilters = if (intent.isNew) {
                                    state.regexFilters + intent.filter
                                } else state.regexFilters.map { if (it.id == intent.filter.id) intent.filter else it })
                                is TvSettingsIntent.RemoveRegex -> state.copy(regexFilters = state.regexFilters - intent.filter)
                                else -> state
                            }
                        }, onOpenUrl = { openedUrls += it })
                    }
                }
            }
        }
        awaitFocus("tv-settings-section-Appearance")
    }

    @Test
    fun sectionFirstNavigationKeepsBothPanesStationaryAndReusesThePalette() = runAniComposeUiTest {
        mount()
        val screen = bounds("tv-settings")
        val sections = bounds("tv-settings-sections")
        val title = bounds("tv-settings-title")
        assertEquals(screen.height, sections.height)
        assertTrue(title.left >= sections.left && title.right <= sections.right)
        onNodeWithText("Animeko TV").assertDoesNotExist()
        val previewWidth = bounds("tv-settings-detail").width
        val sectionSize = bounds("tv-settings-section-Appearance").size
        key(Key.DirectionDown)
        awaitFocus("tv-settings-section-Theme")
        assertEquals(sectionSize, bounds("tv-settings-section-Appearance").size)
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-item-palette-5")
        mainClock.advanceTimeBy(400)
        assertEquals(previewWidth, bounds("tv-settings-detail").width)
        assertEquals(sections, bounds("tv-settings-sections"))
        assertTrue(abs(bounds("tv-settings-detail").left - sections.width) <= 1f)
        key(Key.DirectionLeft)
        awaitFocus("tv-settings-item-palette-4")
        key(Key.DirectionCenter)
        assertTrue(intents.last() is TvSettingsIntent.Theme)
        repeat(4) { key(Key.DirectionLeft) }
        awaitFocus("tv-settings-item-palette-0")
        key(Key.DirectionLeft)
        awaitFocus("tv-settings-section-Theme")
        mainClock.advanceTimeBy(400)
        assertEquals(previewWidth, bounds("tv-settings-detail").width)
    }

    @Test
    fun selectingNsfwAndWatchedFilterUpdatesOnlyTheChosenPreferences() = runAniComposeUiTest {
        mount()
        key(Key.DirectionRight)
        awaitFocus("tv-settings-item-language")
        key(Key.DirectionDown)
        awaitFocus("tv-settings-item-nsfw")
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-choice-1")
        key(Key.DirectionUp)
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-item-nsfw")
        assertEquals(NsfwMode.HIDE, state.appearance.searchSettings.nsfwMode)
        key(Key.DirectionDown)
        key(Key.DirectionCenter)
        onNodeWithTag("tv-settings-item-hide-watched").assertIsOn()
        assertTrue(state.appearance.searchSettings.ignoreDoneAndDroppedSubjects)
        assertEquals(NsfwMode.HIDE, state.appearance.searchSettings.nsfwMode)
        key(Key.Back)
        awaitFocus("tv-settings-section-Appearance")
        assertEquals(2, intents.size)
    }

    @Test
    fun quickBackCancelsDetailFocusAndDoesNotReopenIt() = runAniComposeUiTest {
        mount()
        mainClock.autoAdvance = false
        key(Key.DirectionRight)
        awaitFocus("tv-settings-item-language")
        mainClock.advanceTimeBy(64)
        key(Key.Back)
        mainClock.advanceTimeBy(500)
        mainClock.autoAdvance = true
        awaitFocus("tv-settings-section-Appearance")
        key(Key.DirectionDown)
        awaitFocus("tv-settings-section-Theme")
        mainClock.advanceTimeBy(500)
        onNodeWithTag("tv-settings-section-Theme").assertIsFocused()
    }

    @Test
    fun subscriptionsAndIndividualSourcesToggleWithoutOpeningSourceDialogs() = runAniComposeUiTest {
        state = state.copy(
            sources = listOf(TvSettingsSource("test", "Example source", "Source description", "https://example.com", false, "web-selector", "group")),
            subscriptions = listOf(TvSettingsSubscription("group", "example.com/sources.json", true)),
        )
        mount()
        repeat(3) { key(Key.DirectionDown) }
        awaitFocus("tv-settings-section-Sources")
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-item-subscriptions")
        key(Key.DirectionDown)
        awaitFocus("tv-settings-item-source-test")
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-item-source-test")
        onNodeWithTag("tv-settings-item-source-test").assertIsOn()
        onNodeWithTag("tv-settings-info").assertDoesNotExist()
        key(Key.DirectionUp)
        key(Key.DirectionRight)
        awaitFocus("tv-settings-item-subscription-group")
        assertTrue(bounds("tv-settings-item-subscriptions").right <= bounds("tv-settings-extra").left)
        key(Key.DirectionCenter)
        onNodeWithTag("tv-settings-item-subscription-group").assertIsOff()
        awaitFocus("tv-settings-item-subscription-group")
        assertEquals(false, state.sources.single().enabled)
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-item-subscription-group")
        onNodeWithTag("tv-settings-item-subscription-group").assertIsOn()
        assertEquals(true, state.sources.single().enabled)
        key(Key.DirectionLeft)
        awaitFocus("tv-settings-item-subscriptions")
        key(Key.DirectionDown)
        key(Key.DirectionCenter)
        onNodeWithTag("tv-settings-item-source-test").assertIsOff()
        assertEquals(true, state.subscriptions.single().enabled)
        key(Key.Back)
        awaitFocus("tv-settings-section-Sources")
    }

    @Test
    fun qualityChoiceRequiresConfirmationAndPreservesRegexAndVisibility() = runAniComposeUiTest {
        state = state.copy(danmakuEnabled = false, filter = state.filter.copy(enableRegexFilter = false))
        mount()
        repeat(2) { key(Key.DirectionDown) }
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-item-player-Playback")
        select("tv-settings-item-player-Danmaku")
        awaitFocus("tv-settings-item-danmaku")
        val row = "tv-settings-item-danmaku-quality"
        select(row)
        awaitFocus("tv-settings-choice-1")
        key(Key.DirectionUp)
        awaitFocus("tv-settings-choice-0")
        key(Key.Back)
        awaitFocus(row)
        assertTrue(intents.none { it is TvSettingsIntent.Filter })
        assertEquals(DanmakuQualityFilter.STANDARD, state.filter.qualityFilter)

        key(Key.DirectionCenter)
        awaitFocus("tv-settings-choice-1")
        key(Key.DirectionDown)
        awaitFocus("tv-settings-choice-2")
        assertEquals(DanmakuQualityFilter.STANDARD, state.filter.qualityFilter)
        key(Key.DirectionCenter)
        awaitFocus(row)
        assertEquals(DanmakuQualityFilter.HIGH_ONLY, state.filter.qualityFilter)
        assertFalse(state.filter.enableRegexFilter)
        assertFalse(state.danmakuEnabled)
        key(Key.DirectionDown)
        awaitFocus("tv-settings-item-regex-enabled")
        key(Key.DirectionCenter)
        assertTrue(state.filter.enableRegexFilter)
        assertEquals(DanmakuQualityFilter.HIGH_ONLY, state.filter.qualityFilter)
        key(Key.DirectionUp)
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-choice-2")
        key(Key.Back)
        awaitFocus(row)
    }

    @Test
    fun regexValidationEditingAndDeletionKeepPredictableFocus() = runAniComposeUiTest {
        state = state.copy(regexFilters = listOf(DanmakuRegexFilter("rule", "Rule", "spoiler")))
        mount()
        repeat(2) { key(Key.DirectionDown) }
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-item-player-Playback")
        select("tv-settings-item-player-Danmaku")
        awaitFocus("tv-settings-item-danmaku")
        select("tv-settings-item-regex-rule")
        awaitFocus("tv-settings-input")
        onNodeWithTag("tv-settings-input").performTextReplacement("[")
        onNodeWithTag("tv-settings-save").assertIsNotEnabled()
        onNodeWithTag("tv-settings-input").performTextReplacement("spoiler.*")
        select("tv-settings-save")
        awaitFocus("tv-settings-item-regex-rule")
        assertEquals("spoiler.*", state.regexFilters.single().regex)
        select("tv-settings-item-regex-rule")
        select("tv-settings-regex-delete")
        awaitFocus("tv-settings-delete-cancel")
        assertEquals(1, state.regexFilters.size)
        key(Key.Back)
        awaitFocus("tv-settings-regex-delete")
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-delete-cancel")
        key(Key.DirectionRight)
        awaitFocus("tv-settings-delete-confirm")
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-item-regex-add")
        assertTrue(state.regexFilters.isEmpty())
    }

    @Test
    fun subtitlePriorityCanBeReorderedAndDeselectedWithTheRemote() = runAniComposeUiTest {
        mount()
        repeat(4) { key(Key.DirectionDown) }
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-item-subtitles")
        val original = state.preference.fallbackSubtitleLanguageIds!!
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-order-${original.first()}")
        select("tv-settings-reorder")
        awaitFocus("tv-settings-order-${original.first()}")
        key(Key.DirectionCenter)
        key(Key.DirectionDown)
        awaitFocus("tv-settings-order-${original.first()}")
        assertTrue(bounds("tv-settings-order-${original.first()}").top > bounds("tv-settings-order-${original.last()}").top)
        // Back cancels only the active move; the editor remains open.
        key(Key.Back)
        awaitFocus("tv-settings-order-${original.first()}")
        assertTrue(bounds("tv-settings-order-${original.first()}").top < bounds("tv-settings-order-${original.last()}").top)
        key(Key.DirectionCenter)
        key(Key.DirectionDown)
        key(Key.DirectionCenter)
        key(Key.Back)
        awaitFocus("tv-settings-reorder")
        assertTrue(intents.isEmpty())
        select("tv-settings-save")
        awaitFocus("tv-settings-item-subtitles")
        assertEquals(original.reversed(), state.preference.fallbackSubtitleLanguageIds)
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-order-${original.last()}")
        key(Key.DirectionCenter)
        onNodeWithTag("tv-settings-order-${original.last()}").assertIsOff()
        select("tv-settings-save")
        awaitFocus("tv-settings-item-subtitles")
        assertEquals(listOf(original.first()), state.preference.fallbackSubtitleLanguageIds)
        onNodeWithTag("tv-settings-item-prefer-bt").assertDoesNotExist()
    }

    @Test
    fun aboutReturnsOneLevelAtATimeToTheOriginalEntry() = runAniComposeUiTest {
        state = state.copy(libraries = listOf(TvSettingsLibrary("lib", "Library", "1.0", null, "MIT", "Permission is hereby granted.")))
        mount()
        navigateTo("tv-settings-section-About")
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-item-version")
        select("tv-settings-item-developers")
        key(Key.Back)
        awaitFocus("tv-settings-item-developers")
        select("tv-settings-item-acknowledgements")
        awaitFocus("tv-settings-item-bangumi")
        select("tv-settings-item-licenses")
        awaitFocus("tv-settings-item-license-lib")
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-info")
        key(Key.Back)
        awaitFocus("tv-settings-item-license-lib")
        key(Key.Back)
        awaitFocus("tv-settings-item-licenses")
        key(Key.Back)
        awaitFocus("tv-settings-item-acknowledgements")
        key(Key.Back)
        awaitFocus("tv-settings-section-About")
    }

    @Test
    fun englishLargeTextKeepsSettingsWithinTheDetailPane() = runAniComposeUiTest {
        mount("en", 1.3f)
        repeat(2) { key(Key.DirectionDown) }
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-item-player-Playback")
        val pane = bounds("tv-settings-detail")
        val row = bounds("tv-settings-item-player-Playback")
        assertTrue(row.left >= pane.left && row.right <= pane.right)
        select("tv-settings-item-player-Advanced")
        awaitFocus("tv-settings-item-hls-filter")
        val parentEntry = onNodeWithTag("tv-settings-item-player-Advanced", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val parentViewport = onNodeWithTag("tv-settings-detail-items", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(parentEntry.top >= parentViewport.top && parentEntry.bottom <= parentViewport.bottom,
            "The selected parent menu must remain completely visible")
        select("tv-settings-item-preinit-effects")
        assertTrue(intents.last() is TvSettingsIntent.Kernel)
    }

    @Test
    fun extraPaneKeepsItsParentMenuVisibleAndLeftReturnsToItsEntry() = runAniComposeUiTest {
        mount()
        repeat(2) { key(Key.DirectionDown) }
        key(Key.DirectionCenter)
        select("tv-settings-item-player-Playback")
        awaitFocus("tv-settings-item-auto-next")
        assertTrue(bounds("tv-settings-item-player-Playback").right <= bounds("tv-settings-extra").left)
        assertTrue(bounds("tv-settings-item-auto-next").left >= bounds("tv-settings-extra").left)
        key(Key.DirectionLeft)
        awaitFocus("tv-settings-item-player-Playback")
        onNodeWithTag("tv-settings-extra").assertDoesNotExist()
        key(Key.DirectionRight)
        awaitFocus("tv-settings-item-auto-next")
        key(Key.Back)
        awaitFocus("tv-settings-item-player-Playback")
        key(Key.DirectionLeft)
        awaitFocus("tv-settings-section-Player")
    }

    @Test
    fun watchingAdvancedUsesAnExtraPaneWithTheWorkflowPreviewAndPreservesItsParent() = runAniComposeUiTest {
        mount("en")
        repeat(4) { key(Key.DirectionDown) }
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-item-subtitles")
        onNodeWithTag("tv-settings-item-fast-select").assertDoesNotExist()
        mainClock.autoAdvance = false
        select("tv-settings-item-watching-advanced")
        awaitFocus("tv-settings-item-fast-select")
        assertTrue(bounds("tv-settings-item-watching-advanced").right <= bounds("tv-settings-extra").left)
        val workflow = bounds("tv-settings-selector-workflow")
        val setting = bounds("tv-settings-item-fast-select")
        assertTrue(abs(workflow.width * 2 - setting.width) <= 2f)
        assertTrue(abs(workflow.center.x - setting.center.x) <= 2f)
        val fastSelect = state.selector.fastSelectWebKind
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-item-fast-select")
        assertEquals(!fastSelect, state.selector.fastSelectWebKind)
        if (!state.selector.fastSelectWebKind) key(Key.DirectionCenter)
        select("tv-settings-item-source-wait")
        navigateTo("tv-settings-choice-4", if (state.selector.fastSelectWebLowTierToleranceDuration.inWholeSeconds > 10) Key.DirectionUp else Key.DirectionDown)
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-item-source-wait")
        assertEquals(10, state.selector.fastSelectWebLowTierToleranceDuration.inWholeSeconds)
        key(Key.Back)
        mainClock.autoAdvance = true
        awaitFocus("tv-settings-item-watching-advanced")
        onNodeWithTag("tv-settings-extra").assertDoesNotExist()
    }

    @Test
    fun languageChangesImmediatelyAndKeepsTheCurrentSettingFocused() = runAniComposeUiTest {
        mount()
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-item-language")
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-choice-1")
        select("tv-settings-choice-4")
        awaitFocus("tv-settings-item-language")
        onNodeWithTag("tv-settings-item-language").assertTextContains("Language", substring = true)
        assertEquals("en", state.appearance.appLanguage?.toLanguageTag())
        key(Key.Back)
        awaitFocus("tv-settings-section-Appearance")
    }

    @Test
    fun loadedLicenseListReceivesFocusAndLongLicenseTextScrollsWithTheRemote() = runAniComposeUiTest {
        state = state.copy(librariesLoading = true)
        mount()
        navigateTo("tv-settings-section-About")
        key(Key.DirectionCenter)
        select("tv-settings-item-acknowledgements")
        select("tv-settings-item-licenses")
        awaitFocus("tv-settings-item-licenses-loading")
        runOnIdle {
            state = state.copy(
                librariesLoading = false,
                libraries = listOf(TvSettingsLibrary(
                    "lib", "Library", "1.0", null, "MIT",
                    (1..100).joinToString("\n") { "License paragraph $it. Permission is hereby granted." },
                )),
            )
        }
        awaitFocus("tv-settings-item-license-lib")
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-info")
        repeat(3) { key(Key.DirectionDown) }
        mainClock.advanceTimeBy(500)
        val scroll = onNodeWithTag("tv-settings-info").fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue(scroll.value() > 0f)
        key(Key.Back)
        awaitFocus("tv-settings-item-license-lib")
    }

    @Test
    fun returningToASectionKeepsTheLastSettingAndPaletteStartsOnTheAppliedColor() = runAniComposeUiTest {
        mount()
        key(Key.DirectionCenter)
        navigateTo("tv-settings-item-hide-watched")
        key(Key.Back)
        awaitFocus("tv-settings-section-Appearance")
        key(Key.DirectionDown)
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-item-palette-5")
        key(Key.DirectionLeft)
        key(Key.DirectionCenter)
        key(Key.Back)
        awaitFocus("tv-settings-section-Theme")
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-item-palette-4")
        key(Key.Back)
        key(Key.DirectionUp)
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-item-hide-watched")
    }

    @Test
    fun loadingCompletesWithoutLosingTheRemoteFocus() = runAniComposeUiTest {
        state = state.copy(loaded = false)
        mount()
        key(Key.DirectionRight)
        awaitFocus("tv-settings-item-loading")
        runOnIdle { state = state.copy(loaded = true) }
        awaitFocus("tv-settings-item-language")
        key(Key.DirectionDown)
        awaitFocus("tv-settings-item-nsfw")
    }

    @Test
    fun unsavedSelectionAndTextEditsAreDiscardedByBack() = runAniComposeUiTest {
        mount()
        repeat(4) { key(Key.DirectionDown) }
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-item-subtitles")
        val original = state.preference.fallbackSubtitleLanguageIds
        key(Key.DirectionCenter)
        key(Key.DirectionCenter)
        key(Key.Back)
        awaitFocus("tv-settings-item-subtitles")
        assertEquals(original, state.preference.fallbackSubtitleLanguageIds)
        select("tv-settings-item-alliance")
        awaitFocus("tv-settings-input")
        onNodeWithTag("tv-settings-input").performTextReplacement("Fansub.*")
        key(Key.Back)
        awaitFocus("tv-settings-item-alliance")
        assertTrue(intents.isEmpty())
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-input")
        onNodeWithTag("tv-settings-input").performTextReplacement("Fansub.*")
        key(Key.DirectionDown)
        awaitFocus("tv-settings-save")
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-item-alliance")
        assertEquals(listOf("Fansub.*"), state.preference.alliancePatterns)
    }

    @Test
    fun playerGroupsReturnToTheirEntryAndSpeedRangeOnlySavesOnConfirmation() = runAniComposeUiTest {
        mount()
        repeat(2) { key(Key.DirectionDown) }
        key(Key.DirectionCenter)
        select("tv-settings-item-player-Picture")
        awaitFocus("tv-settings-item-enhancement")
        select("tv-settings-item-speed-range")
        awaitFocus("tv-settings-speed-min")
        val original = state.video.minPlaybackSpeed
        key(Key.DirectionRight)
        key(Key.Back)
        awaitFocus("tv-settings-item-speed-range")
        assertEquals(original, state.video.minPlaybackSpeed)
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-speed-min")
        key(Key.DirectionRight)
        key(Key.DirectionDown)
        awaitFocus("tv-settings-speed-max")
        key(Key.DirectionDown)
        awaitFocus("tv-settings-save")
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-item-speed-range")
        assertEquals(original + .25f, state.video.minPlaybackSpeed)
        key(Key.Back)
        awaitFocus("tv-settings-item-player-Picture")
        key(Key.Back)
        awaitFocus("tv-settings-section-Player")
    }

    @Test
    fun proxyEditingValidatesAndSavesCredentialsWithTheRemote() = runAniComposeUiTest {
        mount("en", 1.3f)
        navigateTo("tv-settings-section-Network")
        key(Key.DirectionRight)
        awaitFocus("tv-settings-item-proxy")
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-proxy-mode-SYSTEM")
        select("tv-settings-proxy-mode-CUSTOM")
        key(Key.DirectionDown)
        awaitFocus("tv-settings-proxy-address")
        onNodeWithTag("tv-settings-proxy-address").performTextReplacement("invalid")
        onNodeWithTag("tv-settings-save").assertIsNotEnabled()
        onNodeWithText("Enter a valid HTTP(S) or SOCKS proxy address").assertIsDisplayed()
        onNodeWithTag("tv-settings-proxy-address").performTextReplacement("  http://192.168.1.2:7890  ")
        onNodeWithTag("tv-settings-save").assertIsEnabled()
        key(Key.DirectionDown)
        awaitFocus("tv-settings-proxy-username")
        onNodeWithTag("tv-settings-proxy-username").performTextReplacement("tv-user")
        key(Key.DirectionDown)
        awaitFocus("tv-settings-proxy-password")
        onNodeWithTag("tv-settings-proxy-password").performTextReplacement(" secret ")
        assertTrue(onNodeWithTag("tv-settings-proxy-password").fetchSemanticsNode().config.contains(SemanticsProperties.Password))
        assertTrue(intents.isEmpty())
        key(Key.DirectionDown)
        awaitFocus("tv-settings-save")
        key(Key.DirectionUp)
        awaitFocus("tv-settings-proxy-password")
        key(Key.DirectionDown)
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-item-proxy")
        assertEquals(ProxyMode.CUSTOM, state.proxy.default.mode)
        assertEquals(ProxyConfig("http://192.168.1.2:7890", ProxyAuthorization("tv-user", " secret ")), state.proxy.default.customConfig)
        assertEquals(1, intents.size)
        key(Key.Back)
        awaitFocus("tv-settings-section-Network")
    }

    @Test
    fun invalidProxyCanBeCancelledWithTheRemote() = runAniComposeUiTest {
        mount()
        navigateTo("tv-settings-section-Network")
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-item-proxy")
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-proxy-mode-SYSTEM")
        select("tv-settings-proxy-mode-CUSTOM")
        key(Key.DirectionDown)
        awaitFocus("tv-settings-proxy-address")
        onNodeWithTag("tv-settings-proxy-address").performTextReplacement("")
        onNodeWithTag("tv-settings-save").assertIsNotEnabled()
        navigateTo("tv-settings-cancel")
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-item-proxy")
        assertTrue(intents.isEmpty())
        assertEquals(ProxyMode.SYSTEM, state.proxy.default.mode)
    }

    @Test
    fun proxyModesKeepCustomSettingsAndBackDiscardsTheDraft() = runAniComposeUiTest {
        val config = ProxyConfig("socks5://192.168.1.2:1080", ProxyAuthorization("user", "password"))
        state = state.copy(proxy = state.proxy.copy(default = state.proxy.default.copy(mode = ProxyMode.CUSTOM, customConfig = config)))
        mount()
        navigateTo("tv-settings-section-Network")
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-item-proxy")
        key(Key.DirectionCenter)
        awaitFocus("tv-settings-proxy-mode-CUSTOM")
        key(Key.DirectionDown)
        onNodeWithTag("tv-settings-proxy-address").performTextReplacement("http://unsaved:8080")
        key(Key.Back)
        awaitFocus("tv-settings-item-proxy")
        assertTrue(intents.isEmpty())
        assertEquals(config, state.proxy.default.customConfig)

        for (mode in listOf(ProxyMode.DISABLED, ProxyMode.SYSTEM)) {
            key(Key.DirectionCenter)
            awaitFocus("tv-settings-proxy-mode-${state.proxy.default.mode}")
            navigateTo("tv-settings-proxy-mode-$mode", if (mode == ProxyMode.DISABLED) Key.DirectionUp else Key.DirectionDown)
            key(Key.DirectionCenter)
            onNodeWithTag("tv-settings-proxy-address").assertDoesNotExist()
            select("tv-settings-save")
            awaitFocus("tv-settings-item-proxy")
            assertEquals(mode, state.proxy.default.mode)
            assertEquals(config, state.proxy.default.customConfig)
        }

        key(Key.DirectionCenter)
        awaitFocus("tv-settings-proxy-mode-SYSTEM")
        select("tv-settings-proxy-mode-CUSTOM")
        key(Key.DirectionDown)
        awaitFocus("tv-settings-proxy-address")
        onNodeWithTag("tv-settings-proxy-address").assertTextContains(config.url)
        key(Key.DirectionDown)
        awaitFocus("tv-settings-proxy-username")
        onNodeWithTag("tv-settings-proxy-username").performTextReplacement("")
        key(Key.DirectionDown)
        awaitFocus("tv-settings-proxy-password")
        onNodeWithTag("tv-settings-proxy-password").performTextReplacement("")
        select("tv-settings-save")
        awaitFocus("tv-settings-item-proxy")
        assertEquals(ProxyMode.CUSTOM, state.proxy.default.mode)
        assertEquals(config.copy(authorization = null), state.proxy.default.customConfig)
    }

    @Test
    fun linksOfferAScannableCodeAndFocusTheActionInsteadOfTheUrlText() = runAniComposeUiTest {
        mount(fontScale = 1.3f)
        navigateTo("tv-settings-section-About")
        key(Key.DirectionCenter)
        onNodeWithTag("tv-settings-item-qq").assertDoesNotExist()
        listOf("website", "telegram").forEachIndexed { index, entry ->
            select("tv-settings-item-$entry")
            awaitFocus("tv-settings-open-link")
            onNodeWithTag("tv-settings-link-qr").assertIsDisplayed()
            key(Key.DirectionCenter)
            assertEquals(index + 1, openedUrls.size)
            onNodeWithText(checkNotNull(Uri.parse(openedUrls.last()).host)).assertIsDisplayed()
            key(Key.Back)
            awaitFocus("tv-settings-item-$entry")
        }
    }

    private fun AniComposeUiTest.navigateTo(tag: String, direction: Key = Key.DirectionDown) {
        repeat(60) {
            if (onAllNodes(hasTestTag(tag) and isFocused()).fetchSemanticsNodes().isNotEmpty()) return
            key(direction)
        }
        val focused = onAllNodes(isFocused()).fetchSemanticsNodes().map { it.config.getOrNull(SemanticsProperties.TestTag) }
        error("Unable to reach $tag with $direction; focused nodes: $focused")
    }

    private fun AniComposeUiTest.select(tag: String) {
        navigateTo(tag)
        key(Key.DirectionCenter)
    }
    private fun AniComposeUiTest.key(key: Key) {
        onAllNodes(isRoot() and hasAnyDescendant(isFocused())).onLast().performKeyInput { pressKey(key) }
        mainClock.advanceTimeByFrame()
    }

    private fun AniComposeUiTest.awaitFocus(tag: String) {
        try {
            waitUntil(timeoutMillis = 5_000) {
                mainClock.advanceTimeByFrame()
                onAllNodes(hasTestTag(tag) and isFocused()).fetchSemanticsNodes().isNotEmpty()
            }
        } catch (failure: Throwable) {
            val focused = onAllNodes(isFocused()).fetchSemanticsNodes().map { it.config.getOrNull(SemanticsProperties.TestTag) }
            throw AssertionError("Expected focus on $tag; actual: $focused", failure)
        }
        onNodeWithTag(tag).assertIsFocused()
    }

    private fun AniComposeUiTest.bounds(tag: String) = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
}
