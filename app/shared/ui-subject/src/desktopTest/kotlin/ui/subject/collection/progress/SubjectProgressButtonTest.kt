/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.collection.progress

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import me.him188.ani.app.data.models.subject.ContinueWatchingStatus
import me.him188.ani.app.data.models.subject.SubjectProgressInfo
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.subject_progress_continue_watching
import me.him188.ani.app.ui.lang.subject_progress_continue_watching_short
import me.him188.ani.app.ui.lang.subject_progress_start_watching
import me.him188.ani.app.ui.lang.subject_progress_start_watching_short
import me.him188.ani.app.ui.subject.SubjectProgressState
import me.him188.ani.datasources.api.EpisodeSort
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 覆盖 [SubjectProgressButton] 的宽度判断: 窄宽度用短文案, 宽宽度保持完整文案.
 */
class SubjectProgressButtonTest {
    private val startWatchingText = runBlocking { getString(Lang.subject_progress_start_watching) }
    private val startWatchingCompactText = runBlocking { getString(Lang.subject_progress_start_watching_short) }
    private val continueWatchingText = runBlocking { getString(Lang.subject_progress_continue_watching, "02") }
    private val continueWatchingCompactText =
        runBlocking { getString(Lang.subject_progress_continue_watching_short, "02") }

    private val startState = SubjectProgressState(
        SubjectProgressInfo(ContinueWatchingStatus.Start, nextEpisodeIdToPlay = null),
    )
    private val continueState = SubjectProgressState(
        SubjectProgressInfo(
            ContinueWatchingStatus.Continue(
                episodeEp = EpisodeSort(2),
                episodeSort = EpisodeSort(2),
                watchedEpisodeEp = EpisodeSort(1),
                watchedEpisodeSort = EpisodeSort(1),
            ),
            nextEpisodeIdToPlay = null,
        ),
    )

    private fun ComposeUiTest.hasText(text: String): Boolean =
        onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.showButton(width: Dp, state: SubjectProgressState) {
        setContent {
            ProvideCompositionLocalsForPreview {
                Box(Modifier.width(width)) {
                    SubjectProgressButton(state, onPlay = {})
                }
            }
        }
    }

    @Test
    fun `wide container keeps the full start watching text`() = runAniComposeUiTest {
        showButton(320.dp, startState)

        assertTrue(hasText(startWatchingText), "the full text should be kept when the button is wide")
        if (startWatchingCompactText != startWatchingText) {
            assertFalse(hasText(startWatchingCompactText), "the compact text should not be used when it fits")
        }
    }

    @Test
    fun `narrow container shows the compact start watching text`() = runAniComposeUiTest {
        showButton(90.dp, startState)

        assertTrue(hasText(startWatchingCompactText), "the compact text should be used when the button is narrow")
        if (startWatchingCompactText != startWatchingText) {
            assertFalse(hasText(startWatchingText), "the full text does not fit and should not be composed")
        }
    }

    @Test
    fun `wide container keeps the full continue watching text`() = runAniComposeUiTest {
        showButton(320.dp, continueState)

        assertTrue(hasText(continueWatchingText), "the full text should be kept when the button is wide")
        if (continueWatchingCompactText != continueWatchingText) {
            assertFalse(hasText(continueWatchingCompactText), "the compact text should not be used when it fits")
        }
    }

    @Test
    fun `narrow container shows the compact continue watching text`() = runAniComposeUiTest {
        showButton(120.dp, continueState)

        assertTrue(hasText(continueWatchingCompactText), "the compact text should be used when the button is narrow")
        if (continueWatchingCompactText != continueWatchingText) {
            assertFalse(hasText(continueWatchingText), "the full text does not fit and should not be composed")
        }
    }
}
