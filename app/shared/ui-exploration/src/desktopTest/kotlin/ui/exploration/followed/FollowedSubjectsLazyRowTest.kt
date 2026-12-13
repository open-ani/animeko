/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.exploration.followed

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import me.him188.ani.app.data.models.subject.TestFollowedSubjectInfos
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.subject_progress_continue_watching
import me.him188.ani.app.ui.lang.subject_progress_continue_watching_short
import me.him188.ani.app.ui.search.rememberTestLazyPagingItems
import me.him188.ani.utils.platform.annotations.TestOnly
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 覆盖 [FollowedSubjectsLazyRow] 卡片底部状态文字的宽度判断: 窄卡片显示短文案, 宽卡片保持完整文案.
 *
 * 测试用条目是继续观看第 2 集, 卡片右下角会有播放按钮, 状态文字需要为它让出宽度.
 */
@OptIn(TestOnly::class)
class FollowedSubjectsLazyRowTest {
    private val continueWatchingText = runBlocking { getString(Lang.subject_progress_continue_watching, "02") }
    private val continueWatchingCompactText =
        runBlocking { getString(Lang.subject_progress_continue_watching_short, "02") }

    private fun ComposeUiTest.hasText(text: String): Boolean =
        onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.showRow(imageSize: DpSize) {
        setContent {
            ProvideCompositionLocalsForPreview {
                FollowedSubjectsLazyRow(
                    items = rememberTestLazyPagingItems(listOf(TestFollowedSubjectInfos.first())),
                    onClick = {},
                    onPlay = {},
                    layoutParameters = FollowedSubjectsLayoutParameters(
                        imageSize = imageSize,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        shape = MaterialTheme.shapes.large,
                    ),
                )
            }
        }
    }

    @Test
    fun `narrow card shows the compact progress text`() = runAniComposeUiTest {
        showRow(DpSize(120.dp, 213.dp))

        waitUntil(timeoutMillis = 5_000) { hasText(continueWatchingCompactText) }
        if (continueWatchingCompactText != continueWatchingText) {
            assertFalse(hasText(continueWatchingText), "the full text does not fit in the narrow card")
        }
    }

    @Test
    fun `wide card keeps the full progress text`() = runAniComposeUiTest {
        showRow(DpSize(240.dp, 427.dp))

        waitUntil(timeoutMillis = 5_000) { hasText(continueWatchingText) }
        if (continueWatchingCompactText != continueWatchingText) {
            assertFalse(hasText(continueWatchingCompactText), "the compact text should not be used when it fits")
        }
    }
}
