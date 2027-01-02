/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.mediaselect.summary

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import me.him188.ani.app.data.models.preference.MediaSelectorSettings
import me.him188.ani.app.domain.media.TestMediaList
import me.him188.ani.app.domain.media.fetch.MediaSourceFetchResult
import me.him188.ani.app.domain.media.fetch.MediaSourceFetchState
import me.him188.ani.app.domain.media.fetch.MediaSourceInfoWithId
import me.him188.ani.app.domain.media.selector.MatchMetadata
import me.him188.ani.app.domain.media.selector.MaybeExcludedMedia
import me.him188.ani.datasources.api.Media
import me.him188.ani.datasources.api.source.MediaSourceInfo
import me.him188.ani.datasources.api.source.MediaSourceKind
import me.him188.ani.utils.platform.annotations.TestOnly
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

@OptIn(TestOnly::class)
class MediaSelectorSummaryStateProducerTest {
    @Test
    fun `web preference moves from AutoSelecting to RequiresManualSelection and back on retry or selection`() =
        runTest {
            val webSource = FakeSourceResult(
                instanceId = "web-1",
                mediaSourceId = "web-1",
                sourceInfo = MediaSourceInfo(displayName = "Web Source 1", iconUrl = "https://example.com/1.png"),
                kind = MediaSourceKind.WEB,
                initialState = MediaSourceFetchState.Working,
            )
            val selectedFlow = MutableStateFlow<MaybeExcludedMedia?>(null)
            val resultsFlow = MutableStateFlow<List<MediaSourceFetchResult>>(listOf(webSource))
            val settingsFlow = MutableStateFlow(MediaSelectorSettings.Default.copy(preferKind = MediaSourceKind.WEB))
            val sourcesFlow = MutableStateFlow(
                listOf(MediaSourceInfoWithId(webSource.instanceId, webSource.mediaSourceId, webSource.sourceInfo)),
            )
            val loadingFlow = MutableStateFlow(true)

            val producer = MediaSelectorSummaryStateProducer(
                selectedMaybeExcludedMediaFlow = selectedFlow,
                mediaSourceResultsFlow = resultsFlow,
                mediaSelectorSettingsFlow = settingsFlow,
                mediaSources = sourcesFlow,
                mediaSourceLoadingFlow = loadingFlow,
                localFileSourceName = { "本地文件" },
            )

            // 查询中且未选中 -> AutoSelecting
            val selecting = assertIs<MediaSelectorSummary.AutoSelecting>(producer.flow.first())
            assertEquals(emptyList(), selecting.sources)

            // 全部源结束且未选中 -> RequiresManualSelection, 保留已查完的源图标
            webSource.state.value = MediaSourceFetchState.Succeed(id = 0)
            loadingFlow.value = false
            val ended = assertIs<MediaSelectorSummary.RequiresManualSelection>(producer.flow.first())
            assertEquals(
                listOf(MediaSelectorSourceSummary("Web Source 1", "https://example.com/1.png")),
                ended.sources,
            )

            // 源重新开始查询 (用户刷新 / 限流重试) -> 回到 AutoSelecting
            webSource.state.value = MediaSourceFetchState.Working
            loadingFlow.value = true
            val queryingAgain = assertIs<MediaSelectorSummary.AutoSelecting>(producer.flow.first())
            assertEquals(emptyList(), queryingAgain.sources)

            // 选中资源 (即使所有源已结束) -> Selected
            val media = TestMediaList.first().copy(mediaSourceId = webSource.mediaSourceId)
            webSource.state.value = MediaSourceFetchState.Succeed(id = 1)
            loadingFlow.value = false
            selectedFlow.value = MaybeExcludedMedia.Included(
                result = media,
                metadata = MatchMetadata(
                    subjectMatchKind = MatchMetadata.SubjectMatchKind.EXACT,
                    episodeMatchKind = MatchMetadata.EpisodeMatchKind.EP,
                    similarity = 100,
                ),
            )
            val selected = assertIs<MediaSelectorSummary.Selected>(producer.flow.first())
            assertEquals("Web Source 1", selected.source.sourceName)
            assertEquals(media.originalTitle, selected.mediaTitle)
        }

    @Test
    fun `empty source results stay AutoSelecting while loading and switch to RequiresManualSelection once ended`() =
        runTest {
            val selectedFlow = MutableStateFlow<MaybeExcludedMedia?>(null)
            val resultsFlow = MutableStateFlow<List<MediaSourceFetchResult>>(emptyList())
            val settingsFlow = MutableStateFlow(MediaSelectorSettings.Default.copy(preferKind = MediaSourceKind.WEB))
            val sourcesFlow = MutableStateFlow<List<MediaSourceInfoWithId>>(emptyList())
            val loadingFlow = MutableStateFlow(true)

            val producer = MediaSelectorSummaryStateProducer(
                selectedMaybeExcludedMediaFlow = selectedFlow,
                mediaSourceResultsFlow = resultsFlow,
                mediaSelectorSettingsFlow = settingsFlow,
                mediaSources = sourcesFlow,
                mediaSourceLoadingFlow = loadingFlow,
                localFileSourceName = { "本地文件" },
            )

            // 页面刚打开、剧集信息尚未返回时 results 为空但 loading = true, 不应闪现 RequiresManualSelection
            assertIs<MediaSelectorSummary.AutoSelecting>(producer.flow.first())

            // 没有启用的数据源或剧集信息加载失败后 loading = false -> RequiresManualSelection
            loadingFlow.value = false
            val ended = assertIs<MediaSelectorSummary.RequiresManualSelection>(producer.flow.first())
            assertEquals(emptyList(), ended.sources)
        }

    @Test
    fun `non-WEB preference stays RequiresManualSelection while nothing is selected`() = runTest {
        val btSource = FakeSourceResult(
            instanceId = "bt-1",
            mediaSourceId = "bt-1",
            sourceInfo = MediaSourceInfo(displayName = "BT Source 1"),
            kind = MediaSourceKind.BitTorrent,
            initialState = MediaSourceFetchState.Working,
        )
        val selectedFlow = MutableStateFlow<MaybeExcludedMedia?>(null)
        val resultsFlow = MutableStateFlow<List<MediaSourceFetchResult>>(listOf(btSource))
        val settingsFlow = MutableStateFlow(MediaSelectorSettings.Default.copy(preferKind = MediaSourceKind.BitTorrent))
        val sourcesFlow = MutableStateFlow(
            listOf(MediaSourceInfoWithId(btSource.instanceId, btSource.mediaSourceId, btSource.sourceInfo)),
        )
        val loadingFlow = MutableStateFlow(true)

        val producer = MediaSelectorSummaryStateProducer(
            selectedMaybeExcludedMediaFlow = selectedFlow,
            mediaSourceResultsFlow = resultsFlow,
            mediaSelectorSettingsFlow = settingsFlow,
            mediaSources = sourcesFlow,
            mediaSourceLoadingFlow = loadingFlow,
            localFileSourceName = { "本地文件" },
        )

        assertIs<MediaSelectorSummary.RequiresManualSelection>(producer.flow.first())

        loadingFlow.value = false
        assertIs<MediaSelectorSummary.RequiresManualSelection>(producer.flow.first())
    }
}

private class FakeSourceResult(
    override val instanceId: String,
    override val mediaSourceId: String,
    override val sourceInfo: MediaSourceInfo,
    override val kind: MediaSourceKind,
    initialState: MediaSourceFetchState,
) : MediaSourceFetchResult {
    override val state = MutableStateFlow(initialState)
    override val results: Flow<List<Media>> = MutableStateFlow(emptyList())

    override fun restart() {
        state.value = MediaSourceFetchState.Working
    }

    override fun enable() {
        if (state.value is MediaSourceFetchState.Disabled) {
            state.value = MediaSourceFetchState.Idle
        }
    }
}
