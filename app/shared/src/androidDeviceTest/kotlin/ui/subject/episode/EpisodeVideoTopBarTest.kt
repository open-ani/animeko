/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.app.ui.subject.episode.video.topbar.EpisodePlayerTitle
import me.him188.ani.app.videoplayer.ui.ControllerVisibility
import me.him188.ani.app.videoplayer.ui.PlayerControllerState
import me.him188.ani.app.videoplayer.ui.VideoScaffold
import me.him188.ani.app.videoplayer.ui.top.PlayerTopBar
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EpisodeVideoTopBarTest {
    @Test
    fun longTitleAndCenteredClockDoNotOverlap() = runAniComposeUiTest {
        val subject = "異世界の長い作品名が狭い画面で時計に重ならないことを確認するための長いタイトル"
        val episode = "第一話 長いエピソード名"
        setContent {
            TopBarFixture(subject, episode, showClock = true, onAction = {})
        }

        val subjectBounds = textBounds(subject)
        val episodeBounds = textBounds("01  $episode")
        val clock = onNodeWithTag(CLOCK_TAG).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val scaffold = onNodeWithTag(SCAFFOLD_TAG).fetchSemanticsNode().boundsInRoot

        assertTrue(subjectBounds.width > 0 && subjectBounds.height > 0)
        assertTrue(episodeBounds.width > 0 && episodeBounds.height > 0)
        assertTrue(!subjectBounds.overlaps(clock), "Subject title $subjectBounds overlaps clock $clock")
        assertTrue(!episodeBounds.overlaps(clock), "Episode title $episodeBounds overlaps clock $clock")
        assertEquals(scaffold.center.x, clock.center.x, absoluteTolerance = 1f)
        assertTrue(clock.top >= scaffold.top && clock.bottom <= scaffold.bottom)
    }

    @Test
    fun shortTitleAndActionsKeepTheirBoundsWhenClockIsHidden() = runAniComposeUiTest {
        val subject = "短い作品名"
        val episode = "第一話"
        var showClock by mutableStateOf(true)
        var actionClicks = 0
        setContent {
            TopBarFixture(subject, episode, showClock, onAction = { actionClicks++ })
        }

        val subjectBounds = textBounds(subject)
        val episodeBounds = textBounds("01  $episode")
        val action = onNodeWithTag(ACTION_TAG).assertIsDisplayed()
        val actionBounds = action.fetchSemanticsNode().boundsInRoot
        val clock = onNodeWithTag(CLOCK_TAG).assertIsDisplayed()
        assertTrue(!subjectBounds.overlaps(clock.fetchSemanticsNode().boundsInRoot))
        action.performTouchInput { click() }

        runOnIdle { showClock = false }

        clock.assertDoesNotExist()
        assertEquals(subjectBounds, textBounds(subject))
        assertEquals(episodeBounds, textBounds("01  $episode"))
        assertEquals(actionBounds, action.fetchSemanticsNode().boundsInRoot)
        action.performTouchInput { click() }
        runOnIdle { assertEquals(2, actionClicks) }
    }

    @Composable
    private fun TopBarFixture(subject: String, episode: String, showClock: Boolean, onAction: () -> Unit) {
        ProvideCompositionLocalsForPreview {
            Box(Modifier.size(width = 320.dp, height = 200.dp).testTag(SCAFFOLD_TAG)) {
                VideoScaffold(
                    expanded = true,
                    modifier = Modifier.fillMaxSize(),
                    contentWindowInsets = WindowInsets(0.dp),
                    controllerState = remember { PlayerControllerState(ControllerVisibility.Visible) },
                    topBar = {
                        PlayerTopBar(
                            title = { EpisodePlayerTitle("01", episode, subject) },
                            actions = {
                                IconButton(onClick = onAction, modifier = Modifier.testTag(ACTION_TAG)) {
                                    Text("⋮")
                                }
                            },
                            windowInsets = WindowInsets(0.dp),
                        )
                    },
                    centerOverlay = {
                        if (showClock) {
                            Text("12:34", Modifier.testTag(CLOCK_TAG), style = MaterialTheme.typography.bodyMedium)
                        }
                    },
                )
            }
        }
    }

    private fun SemanticsNodeInteractionsProvider.textBounds(text: String) =
        onAllNodesWithText(text).fetchSemanticsNodes().map { it.boundsInRoot }.distinct().single()

    private companion object {
        const val CLOCK_TAG = "player-clock"
        const val ACTION_TAG = "player-action"
        const val SCAFFOLD_TAG = "video-scaffold"
    }
}
