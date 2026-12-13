/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.danmaku

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import me.him188.ani.app.data.models.danmaku.DanmakuQualityFilter
import me.him188.ani.app.domain.danmaku.DanmakuLoadingState
import me.him188.ani.app.domain.danmaku.DanmakuTextConversionSettings
import me.him188.ani.app.domain.episode.DanmakuDisplaySnapshot
import me.him188.ani.app.domain.episode.createTestDanmakuFetchResultWithConfig
import me.him188.ani.app.ui.episode.danmaku.DanmakuSourceItem
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.danmakuQualityText
import me.him188.ani.app.ui.lang.danmaku_load_failed
import me.him188.ani.app.ui.lang.danmaku_quality_empty
import me.him188.ani.app.ui.lang.danmaku_quality_switch
import me.him188.ani.app.ui.lang.danmaku_sources_disabled
import me.him188.ani.app.ui.lang.subject_episode_danmaku_list_empty
import me.him188.ani.app.ui.subject.episode.details.DanmakuListContent
import me.him188.ani.app.ui.subject.episode.details.DanmakuListState
import me.him188.ani.app.ui.subject.episode.details.DanmakuListStateProducer
import me.him188.ani.danmaku.api.DanmakuContent
import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.DanmakuLocation
import me.him188.ani.danmaku.api.DanmakuServiceId
import me.him188.ani.danmaku.api.DanmakuTimeline
import me.him188.ani.danmaku.api.provider.DanmakuMatchMethod
import me.him188.ani.utils.platform.annotations.TestOnly
import org.jetbrains.compose.resources.stringResource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DanmakuQualityListTest {
    @Test
    fun `loading failure and successful empty results are distinct list states`() = runTest {
        suspend fun listState(loading: DanmakuLoadingState): DanmakuListState {
            val snapshot = DanmakuDisplaySnapshot(
                DanmakuTimeline(emptyList()), emptyList(), DanmakuTextConversionSettings.Default,
                DanmakuQualityFilter.STANDARD, recoveryFilter = null, loadingState = loading,
            )
            return DanmakuListStateProducer(flowOf(snapshot), flowOf(null)).stateFlow.first()
        }
        val loading = DanmakuListState.Loading
        assertEquals(loading, listState(DanmakuLoadingState.Idle))
        assertEquals(loading, listState(DanmakuLoadingState.Loading))
        assertEquals(loading.copy(isLoading = false, isEmpty = true), listState(DanmakuLoadingState.Success))
        assertEquals(
            loading.copy(isLoading = false, loadFailed = true),
            listState(DanmakuLoadingState.Failed(IllegalStateException())),
        )
    }

    @Test
    fun `failed list shows a danmaku load error`() = runAniComposeUiTest {
        lateinit var error: String
        setContent {
            ProvideCompositionLocalsForPreview {
                error = stringResource(Lang.danmaku_load_failed)
                val failed = DanmakuListState.Loading.copy(isLoading = false, loadFailed = true)
                DanmakuListContent(failed, { _, _ -> }, {}, {}, Modifier.width(300.dp))
            }
        }
        onNodeWithText(error).assertIsDisplayed()
    }

    @OptIn(TestOnly::class)
    @Test
    fun `list counts and order reflect the same filtered snapshot`() = runTest {
        val source = DanmakuServiceId.Animeko
        val sources = listOf(source, DanmakuServiceId.Dandanplay).map { createTestDanmakuFetchResultWithConfig(it.value) }
        val items = listOf(200L, 100L).map {
            DanmakuInfo("$it", source, "me", DanmakuContent(it, 0, "text", DanmakuLocation.NORMAL), quality = 2)
        }
        val snapshot = DanmakuDisplaySnapshot(
            DanmakuTimeline(items), sources, DanmakuTextConversionSettings.Default,
            DanmakuQualityFilter.HIGH_ONLY, recoveryFilter = null, loadingState = DanmakuLoadingState.Success,
        )
        val state = DanmakuListStateProducer(
            flowOf(snapshot), flowOf("me"),
        ).stateFlow.first()
        assertEquals(listOf(2, 0), state.sourceItems.map { it.count })
        assertEquals(listOf(100L, 200L), state.danmakuItems.map { it.timeMillis })
        assertTrue(state.danmakuItems.all { it.isSelf })
        assertEquals(DanmakuQualityFilter.HIGH_ONLY, state.qualityFilter)
    }

    @Test
    fun `only a quality filtered empty list offers to switch levels`() = runAniComposeUiTest {
        val source = DanmakuSourceItem(DanmakuServiceId.Animeko, true, DanmakuMatchMethod.ExactId(1, 2), 0, 0)
        var state by mutableStateOf(
            DanmakuListState(
                emptyList(), listOf(source), isLoading = false, isEmpty = true,
                qualityFilter = DanmakuQualityFilter.HIGH_ONLY, recoveryFilter = DanmakuQualityFilter.STANDARD,
            ),
        )
        var selected: DanmakuQualityFilter? = null
        lateinit var switch: String
        lateinit var filtered: String
        lateinit var empty: String
        lateinit var disabled: String
        setContent {
            ProvideCompositionLocalsForPreview {
                switch = stringResource(Lang.danmaku_quality_switch, danmakuQualityText(DanmakuQualityFilter.STANDARD))
                filtered = stringResource(Lang.danmaku_quality_empty)
                empty = stringResource(Lang.subject_episode_danmaku_list_empty)
                disabled = stringResource(Lang.danmaku_sources_disabled)
                DanmakuListContent(state, { _, _ -> }, {}, {}, Modifier.width(300.dp), onSetQuality = { selected = it })
            }
        }
        onNodeWithText(filtered).assertIsDisplayed()
        onNodeWithText(switch).performClick()
        runOnIdle {
            assertEquals(DanmakuQualityFilter.STANDARD, selected)
            state = state.copy(recoveryFilter = null)
        }
        onNodeWithText(empty).assertIsDisplayed()
        onNodeWithText(switch).assertDoesNotExist()
        runOnIdle { state = state.copy(sourceItems = listOf(source.copy(enabled = false))) }
        onNodeWithText(disabled).assertIsDisplayed()
        onNodeWithText(switch).assertDoesNotExist()
        val unmatched = source.copy(serviceId = DanmakuServiceId.Dandanplay, matchMethod = DanmakuMatchMethod.NoMatch)
        runOnIdle { state = state.copy(sourceItems = listOf(source.copy(enabled = false), unmatched)) }
        onNodeWithText(disabled).assertIsDisplayed()
        runOnIdle { state = state.copy(sourceItems = listOf(unmatched)) }
        onNodeWithText(empty).assertIsDisplayed()
    }
}
