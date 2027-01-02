/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode.video.loading

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onAllNodesWithText
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.him188.ani.app.data.models.preference.MediaSelectorSettings
import me.him188.ani.app.domain.media.TestMediaList
import me.him188.ani.app.domain.media.fetch.MediaSourceFetchState
import me.him188.ani.app.domain.media.selector.MatchMetadata
import me.him188.ani.app.domain.media.selector.MaybeExcludedMedia
import me.him188.ani.app.domain.player.VideoLoadingState
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.AniComposeUiTest
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.subject_episode_video_loading_auto_select_ended
import me.him188.ani.app.ui.lang.subject_episode_video_loading_auto_selecting
import me.him188.ani.app.ui.lang.subject_episode_video_loading_cause_network_error
import me.him188.ani.app.ui.lang.subject_episode_video_loading_failed_prefix
import me.him188.ani.app.ui.lang.subject_episode_video_loading_only_bt_available
import me.him188.ani.app.ui.lang.subject_episode_video_loading_player_error
import me.him188.ani.app.ui.lang.subject_episode_video_loading_resolving_source
import me.him188.ani.app.ui.mediafetch.MediaSourceResultListPresentation
import me.him188.ani.app.ui.mediafetch.MediaSourceResultPresentation
import me.him188.ani.app.ui.mediaselect.summary.MediaSelectorSummary
import me.him188.ani.app.ui.mediaselect.summary.MediaSelectorSummaryStateProducer
import me.him188.ani.app.ui.subject.episode.hasOnlyBtCandidatesWhileSearching
import me.him188.ani.app.ui.subject.episode.holdLoadingEnded
import me.him188.ani.datasources.api.source.MediaSourceInfo
import me.him188.ani.datasources.api.source.MediaSourceKind
import me.him188.ani.datasources.api.topic.FileSize
import me.him188.ani.utils.platform.annotations.TestOnly
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.openani.mediamp.test.TestMediampPlayer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * 播放器加载浮层在自动选源进行中、无结果结束、重新查询及选中资源之间的文案切换.
 */
class EpisodeVideoLoadingIndicatorAutoSelectTest {
    @Test
    fun `overlay follows selecting ended querying again and selected`() = runAniComposeUiTest {
        val player = TestMediampPlayer()
        var loadingState by mutableStateOf<VideoLoadingState>(VideoLoadingState.Initial)
        var autoSelectEnded by mutableStateOf(false)

        setContent {
            ProvideCompositionLocalsForPreview {
                EpisodeVideoLoadingIndicator(
                    playerState = player,
                    videoLoadingState = loadingState,
                    optimizeForFullscreen = false,
                    autoSelectEnded = autoSelectEnded,
                )
            }
        }

        val autoSelecting = string(Lang.subject_episode_video_loading_auto_selecting)
        val endedText = string(Lang.subject_episode_video_loading_auto_select_ended)
        val resolvingText = string(Lang.subject_episode_video_loading_resolving_source)

        // 1. 正在自动选源
        assertShown(autoSelecting)
        assertNotShown(endedText)

        // 2. 全部源查询结束且未选中资源
        runOnIdle { autoSelectEnded = true }
        assertShown(endedText)
        assertNotShown(autoSelecting)

        // 3. 重新开始查询 (例如用户刷新或限流源自动重试)
        runOnIdle { autoSelectEnded = false }
        assertShown(autoSelecting)
        assertNotShown(endedText)

        // 4. 选中资源后回到正常加载流程, 并在加载成功后隐藏
        runOnIdle {
            autoSelectEnded = false
            loadingState = VideoLoadingState.ResolvingSource
        }
        assertShown(resolvingText)
        assertNotShown(endedText)

        runOnIdle { loadingState = VideoLoadingState.Succeed(engineKey = null) }
        assertNotShown(resolvingText)
        assertNotShown(endedText)
        assertNotShown(autoSelecting)
    }

    @Test
    fun `non-initial states and player errors ignore autoSelectEnded`() = runAniComposeUiTest {
        var state by mutableStateOf<VideoLoadingState>(VideoLoadingState.ResolvingSource)
        var playerError by mutableStateOf(false)

        setContent {
            ProvideCompositionLocalsForPreview {
                EpisodeVideoLoadingIndicator(
                    state = state,
                    speedProvider = { FileSize.Unspecified },
                    optimizeForFullscreen = false,
                    playerError = playerError,
                    autoSelectEnded = true,
                )
            }
        }

        val endedText = string(Lang.subject_episode_video_loading_auto_select_ended)

        assertShown(string(Lang.subject_episode_video_loading_resolving_source))
        assertNotShown(endedText)

        runOnIdle { state = VideoLoadingState.NetworkError }
        assertShown(
            string(Lang.subject_episode_video_loading_failed_prefix) +
                    string(Lang.subject_episode_video_loading_cause_network_error),
        )
        assertNotShown(endedText)

        runOnIdle {
            state = VideoLoadingState.Initial
            playerError = true
        }
        assertShown(string(Lang.subject_episode_video_loading_player_error))
        assertNotShown(endedText)
    }

    @Test
    fun `only bt hint appears after 15 seconds and clears when web arrives or search ends`() = runAniComposeUiTest {
        mainClock.autoAdvance = false
        val player = TestMediampPlayer()
        var autoSelectEnded by mutableStateOf(false)
        var onlyBtAvailable by mutableStateOf(true)
        var timerKey by mutableStateOf(1)

        setContent {
            ProvideCompositionLocalsForPreview {
                EpisodeVideoLoadingIndicator(
                    playerState = player,
                    videoLoadingState = VideoLoadingState.Initial,
                    optimizeForFullscreen = false,
                    autoSelectEnded = autoSelectEnded,
                    onlyBtAvailable = onlyBtAvailable,
                    autoSelectTimerKey = timerKey,
                )
            }
        }
        mainClock.advanceTimeByFrame()

        val autoSelecting = string(Lang.subject_episode_video_loading_auto_selecting)
        val onlyBtText = string(Lang.subject_episode_video_loading_only_bt_available)
        val endedText = string(Lang.subject_episode_video_loading_auto_select_ended)

        // 15 秒前: 即使已有 BT 资源仍保持“正在自动选择”
        mainClock.advanceTimeBy(14_000)
        assertShown(autoSelecting)
        assertNotShown(onlyBtText)

        // 到达 15 秒后: 显示仅有 BT 资源提示
        mainClock.advanceTimeBy(1_000)
        assertShown(onlyBtText)
        assertNotShown(autoSelecting)

        // 在线资源到达后: 立即回到“正在自动选择”
        onlyBtAvailable = false
        mainClock.advanceTimeByFrame()
        assertShown(autoSelecting)
        assertNotShown(onlyBtText)

        // 在线资源不可用且全部源查询结束后: 显示无结果结束提示
        onlyBtAvailable = true
        mainClock.advanceTimeByFrame()
        assertShown(onlyBtText)

        autoSelectEnded = true
        mainClock.advanceTimeByFrame()
        assertShown(endedText)
        assertNotShown(onlyBtText)

        // 切集 / 新搜索会话重置 15 秒计时
        autoSelectEnded = false
        timerKey = 2
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeBy(14_000)
        assertShown(autoSelecting)
        assertNotShown(onlyBtText)

        mainClock.advanceTimeBy(1_000)
        assertShown(onlyBtText)
    }

    @Test
    fun `hasOnlyBtCandidatesWhileSearching checks usable bt no usable web and active web query`() {
        fun source(id: String, kind: MediaSourceKind, state: MediaSourceFetchState, count: Int) =
            MediaSourceResultPresentation(
                instanceId = id,
                mediaSourceId = id,
                state = state,
                info = MediaSourceInfo(displayName = id),
                kind = kind,
                totalCount = count,
                isPreferred = false,
            )

        val btReadyWebWorking = MediaSourceResultListPresentation(
            listOf(
                source("web-1", MediaSourceKind.WEB, MediaSourceFetchState.Working, count = 0),
                source("bt-1", MediaSourceKind.BitTorrent, MediaSourceFetchState.Succeed(0), count = 3),
            ),
        )
        assertTrue(hasOnlyBtCandidatesWhileSearching(btReadyWebWorking, hasSelected = false))
        assertFalse(hasOnlyBtCandidatesWhileSearching(btReadyWebWorking, hasSelected = true))

        // 在线源返回可用资源后立即为 false
        val webArrived = MediaSourceResultListPresentation(
            listOf(
                source("web-1", MediaSourceKind.WEB, MediaSourceFetchState.Working, count = 1),
                source("bt-1", MediaSourceKind.BitTorrent, MediaSourceFetchState.Succeed(0), count = 3),
            ),
        )
        assertFalse(hasOnlyBtCandidatesWhileSearching(webArrived, hasSelected = false))

        // 所有在线源均已结束时不再提示“继续等待在线资源”
        val allWebDone = MediaSourceResultListPresentation(
            listOf(
                source("web-1", MediaSourceKind.WEB, MediaSourceFetchState.Succeed(0), count = 0),
                source("bt-1", MediaSourceKind.BitTorrent, MediaSourceFetchState.Working, count = 3),
            ),
        )
        assertFalse(hasOnlyBtCandidatesWhileSearching(allWebDone, hasSelected = false))

        // 尚无可用 BT 资源时为 false
        val noBt = MediaSourceResultListPresentation(
            listOf(
                source("web-1", MediaSourceKind.WEB, MediaSourceFetchState.Working, count = 0),
                source("bt-1", MediaSourceKind.BitTorrent, MediaSourceFetchState.Working, count = 0),
            ),
        )
        assertFalse(hasOnlyBtCandidatesWhileSearching(noBt, hasSelected = false))
    }

    @OptIn(ExperimentalCoroutinesApi::class, TestOnly::class)
    @Test
    fun `completed then selected within 1 second never flashes ended state`() = runTest {
        val rawLoading = MutableStateFlow(true)
        val selected = MutableStateFlow<MaybeExcludedMedia?>(null)
        val heldLoading = rawLoading.holdLoadingEnded()
            .shareIn(backgroundScope, SharingStarted.Eagerly, replay = 1)
        val autoSelectEnded = combine(heldLoading, selected) { loading, current ->
            !loading && current == null
        }.distinctUntilChanged()
        val summaryProducer = MediaSelectorSummaryStateProducer(
            selectedMaybeExcludedMediaFlow = selected,
            mediaSourceResultsFlow = flowOf(emptyList()),
            mediaSelectorSettingsFlow = flowOf(MediaSelectorSettings.Default.copy(preferKind = MediaSourceKind.WEB)),
            mediaSources = flowOf(emptyList()),
            mediaSourceLoadingFlow = heldLoading,
            localFileSourceName = { "本地文件" },
        )

        val endedHistory = mutableListOf<Boolean>()
        val summaryHistory = mutableListOf<MediaSelectorSummary>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            autoSelectEnded.collect { endedHistory.add(it) }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            summaryProducer.flow.collect { summaryHistory.add(it) }
        }
        runCurrent()

        assertEquals(listOf(false), endedHistory)
        assertIs<MediaSelectorSummary.AutoSelecting>(summaryHistory.last())

        // 所有源结束, 但 1 秒内自动选源写回选中结果 (例如最后一个在线源结束并回退到 BT)
        rawLoading.value = false
        advanceTimeBy(500)
        runCurrent()
        assertEquals(listOf(false), endedHistory)
        assertIs<MediaSelectorSummary.AutoSelecting>(summaryHistory.last())

        selected.value = MaybeExcludedMedia.Included(
            result = TestMediaList.first(),
            metadata = MatchMetadata(
                subjectMatchKind = MatchMetadata.SubjectMatchKind.EXACT,
                episodeMatchKind = MatchMetadata.EpisodeMatchKind.EP,
                similarity = 100,
            ),
        )
        advanceTimeBy(2_000)
        runCurrent()

        assertEquals(listOf(false), endedHistory)
        assertTrue(summaryHistory.none { it is MediaSelectorSummary.RequiresManualSelection })
        assertIs<MediaSelectorSummary.Selected>(summaryHistory.last())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `completed without selection waits 1 second and retry restores immediately`() = runTest {
        val rawLoading = MutableStateFlow(true)
        val heldLoading = rawLoading.holdLoadingEnded()
        val states = mutableListOf<Boolean>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            heldLoading.collect { states.add(it) }
        }
        runCurrent()
        assertEquals(listOf(true), states)

        rawLoading.value = false
        advanceTimeBy(999)
        runCurrent()
        assertEquals(listOf(true), states)

        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(true, false), states)

        // 重试立即回到 loading = true, 不等待
        rawLoading.value = true
        runCurrent()
        assertEquals(listOf(true, false, true), states)
    }

    @Test
    fun `overlay keeps auto selecting text when completed and selected within 1 second`() = runAniComposeUiTest {
        mainClock.autoAdvance = false
        val player = TestMediampPlayer()
        val rawLoading = MutableStateFlow(true)
        var selected by mutableStateOf(false)

        setContent {
            val loading by remember { rawLoading.holdLoadingEnded() }.collectAsState(initial = true)
            ProvideCompositionLocalsForPreview {
                EpisodeVideoLoadingIndicator(
                    playerState = player,
                    videoLoadingState = VideoLoadingState.Initial,
                    optimizeForFullscreen = false,
                    autoSelectEnded = !loading && !selected,
                )
            }
        }
        mainClock.advanceTimeByFrame()

        val autoSelecting = string(Lang.subject_episode_video_loading_auto_selecting)
        val endedText = string(Lang.subject_episode_video_loading_auto_select_ended)

        assertShown(autoSelecting)
        rawLoading.value = false
        mainClock.advanceTimeBy(500)
        assertShown(autoSelecting)
        assertNotShown(endedText)

        selected = true
        mainClock.advanceTimeBy(1_500)
        assertShown(autoSelecting)
        assertNotShown(endedText)
    }

    /** 文字带描边, 同一段文字画两遍. */
    private fun AniComposeUiTest.assertShown(text: String) {
        assertTrue(onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty(), "Text not shown: $text")
    }

    private fun AniComposeUiTest.assertNotShown(text: String) {
        assertEquals(0, onAllNodesWithText(text).fetchSemanticsNodes().size, "Unexpected text shown: $text")
    }

    private fun string(resource: StringResource): String = runBlocking { getString(resource) }
}
