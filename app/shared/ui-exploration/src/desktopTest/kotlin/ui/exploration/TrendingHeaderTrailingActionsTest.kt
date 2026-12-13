/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.exploration

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.exploration_schedule
import me.him188.ani.app.ui.lang.exploration_schedule_short
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 覆盖首页 Trending 区块头右侧操作按钮的宽度判断: 窄宽度显示短文案, 宽宽度保持完整文案.
 */
class TrendingHeaderTrailingActionsTest {
    private val fullText = runBlocking { getString(Lang.exploration_schedule) }
    private val compactText = runBlocking { getString(Lang.exploration_schedule_short) }

    private fun ComposeUiTest.hasText(text: String): Boolean =
        onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.showActions(width: Dp) {
        setContent {
            ProvideCompositionLocalsForPreview {
                Box(Modifier.width(width)) {
                    TrendingHeaderTrailingActions(
                        onNavigateSchedule = {},
                        onNavigateTrendingRanking = {},
                    )
                }
            }
        }
    }

    @Test
    fun `narrow header shows the compact schedule label`() = runAniComposeUiTest {
        showActions(160.dp)

        assertTrue(hasText(compactText), "the compact label should be shown when the header is narrow")
        if (compactText != fullText) {
            assertFalse(hasText(fullText), "the full label does not fit and should not be composed")
        }
    }

    @Test
    fun `wide header keeps the full schedule label`() = runAniComposeUiTest {
        showActions(600.dp)

        assertTrue(hasText(fullText), "the full label should be kept when the header is wide")
        if (compactText != fullText) {
            assertFalse(hasText(compactText), "the compact label should not be used when the full label fits")
        }
    }
}
