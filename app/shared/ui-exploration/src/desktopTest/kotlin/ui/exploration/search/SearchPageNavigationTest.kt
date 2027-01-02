/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.exploration.search

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.PaneScaffoldDirective
import androidx.compose.material3.adaptive.layout.ThreePaneScaffoldDestinationItem
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.paging.PagingData
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.foundation.navigation.BackDispatcher
import me.him188.ani.app.ui.foundation.navigation.BackHandler
import me.him188.ani.app.ui.foundation.navigation.LocalBackDispatcher
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.app.ui.search.TestSearchState
import kotlin.test.Test
import kotlin.test.assertEquals

class SearchPageNavigationTest {
    @Test
    fun `back clears the selected detail before leaving a two pane search`() = runAniComposeUiTest {
        lateinit var dispatcher: BackDispatcher
        var pageBacks = 0
        val results = createTestSearchPageState(
            searchState = TestSearchState(MutableStateFlow(flowOf(PagingData.empty()))),
        )
        var state by mutableStateOf(results.copy(selectedItemIndex = 0))
        setContent {
            ProvideCompositionLocalsForPreview {
                dispatcher = LocalBackDispatcher.current
                BackHandler { pageBacks++ }
                val navigator = rememberListDetailPaneScaffoldNavigator<Nothing?>(
                    scaffoldDirective = PaneScaffoldDirective.Default.copy(maxHorizontalPartitions = 2),
                    initialDestinationHistory = listOf(
                        ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.List),
                        ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.Detail),
                    ),
                )
                SearchPage(
                    state = state,
                    onIntent = {
                        if (it == SearchPageIntent.ClearSelection) state = state.copy(selectedItemIndex = -1)
                    },
                    suggestionsPager = { flowOf(PagingData.empty()) },
                    detailContent = {},
                    navigator = navigator,
                    contentWindowInsets = WindowInsets(0),
                )
            }
        }

        runOnIdle { dispatcher.onBackPressed() }
        runOnIdle {
            assertEquals(results, state)
            assertEquals(0, pageBacks)
            dispatcher.onBackPressed()
        }
        runOnIdle { assertEquals(1, pageBacks) }
    }
}
