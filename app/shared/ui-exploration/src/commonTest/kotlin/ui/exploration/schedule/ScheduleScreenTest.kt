/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.exploration.schedule

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.exploration_schedule_only_followed
import me.him188.ani.app.ui.lang.exploration_schedule_no_followed
import me.him188.ani.utils.platform.annotations.TestOnly
import org.jetbrains.compose.resources.stringResource
import kotlin.test.Test

@OptIn(TestOnly::class)
class ScheduleScreenTest {
    @Test
    fun `compact schedule filter toggles and shows empty day`() = checkFilter(ScheduleScreenLayoutParams.Compact)

    @Test
    fun `wide schedule filter toggles and shows empty day`() = checkFilter(ScheduleScreenLayoutParams.Medium)

    private fun checkFilter(layout: ScheduleScreenLayoutParams) = runAniComposeUiTest {
        val sample = createTestSchedulePagePresentation()
        val day = sample.days.first()
        val all = sample.copy(days = listOf(day), airingSchedules = emptyList())
        var presentation by mutableStateOf(all)
        var filterLabel = ""
        var emptyMessage = ""
        setContent {
            ProvideCompositionLocalsForPreview {
                filterLabel = stringResource(Lang.exploration_schedule_only_followed)
                emptyMessage = stringResource(Lang.exploration_schedule_no_followed)
                Box(Modifier.size(400.dp, 700.dp)) {
                    ScheduleScreen(
                        presentation = presentation,
                        onRetry = {},
                        onClickItem = {},
                        onOnlyFollowedChange = { presentation = all.copy(onlyFollowed = it) },
                        layoutParams = layout,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        waitForIdle()
        onNodeWithText(filterLabel).assertIsNotSelected().performClick()
        onNodeWithText(filterLabel).assertIsSelected()
        onNodeWithText(emptyMessage).assertExists()
        onNodeWithText(filterLabel).performClick().assertIsNotSelected()
        onNodeWithText(emptyMessage).assertDoesNotExist()
    }
}
