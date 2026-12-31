/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode.video.loading

import androidx.compose.ui.test.onAllNodesWithText
import kotlinx.coroutines.runBlocking
import me.him188.ani.app.domain.player.VideoLoadingState
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.AniComposeUiTest
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.subject_episode_video_loading_cause_open_timed_out
import me.him188.ani.app.ui.lang.subject_episode_video_loading_decoding_data
import me.him188.ani.app.ui.lang.subject_episode_video_loading_decoding_data_slow
import me.him188.ani.app.ui.lang.subject_episode_video_loading_failed_prefix
import me.him188.ani.datasources.api.topic.FileSize
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 加载提示里与打开期限 ([me.him188.ani.app.domain.episode.PlayerOpenDeadline]) 有关的文案.
 */
class EpisodeVideoLoadingIndicatorOpenDeadlineTest {
    @Test
    fun `an open past the deadline shows that the connection is slow`() = runAniComposeUiTest {
        show(VideoLoadingState.DecodingData(engineKey = null, slowOpen = true))

        assertShown("${string(Lang.subject_episode_video_loading_decoding_data)}\n${string(Lang.subject_episode_video_loading_decoding_data_slow)}")
    }

    @Test
    fun `an open within the deadline shows no slow connection hint`() = runAniComposeUiTest {
        show(VideoLoadingState.DecodingData(engineKey = null))

        assertShown(string(Lang.subject_episode_video_loading_decoding_data))
        assertEquals(
            0,
            onAllNodesWithText(string(Lang.subject_episode_video_loading_decoding_data_slow), substring = true)
                .fetchSemanticsNodes().size,
        )
    }

    @Test
    fun `an open timeout is shown as the failure cause`() = runAniComposeUiTest {
        show(VideoLoadingState.OpenTimedOut())

        assertShown(
            string(Lang.subject_episode_video_loading_failed_prefix) +
                    string(Lang.subject_episode_video_loading_cause_open_timed_out),
        )
    }

    private fun AniComposeUiTest.show(state: VideoLoadingState) {
        setContent {
            ProvideCompositionLocalsForPreview {
                EpisodeVideoLoadingIndicator(
                    state,
                    speedProvider = { FileSize.Unspecified },
                    optimizeForFullscreen = false,
                )
            }
        }
    }

    /** 文字带描边, 同一段文字画两遍. */
    private fun AniComposeUiTest.assertShown(text: String) {
        assertTrue(onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty(), "Text not shown: $text")
    }

    private fun string(resource: StringResource): String = runBlocking { getString(resource) }
}
