/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode.video.loading

import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.subject_episode_video_loading_auto_select_ended
import me.him188.ani.app.ui.lang.subject_episode_video_loading_auto_selecting
import me.him188.ani.app.ui.lang.subject_episode_video_loading_only_bt_available
import kotlin.test.Test
import kotlin.test.assertEquals

class EpisodeVideoLoadingMessageTest {
    @Test
    fun `initial loading message switches when auto selection ends and returns when querying again`() {
        assertEquals(Lang.subject_episode_video_loading_auto_selecting, initialVideoLoadingMessage(autoSelectEnded = false))
        assertEquals(Lang.subject_episode_video_loading_auto_select_ended, initialVideoLoadingMessage(autoSelectEnded = true))
        assertEquals(Lang.subject_episode_video_loading_auto_selecting, initialVideoLoadingMessage(autoSelectEnded = false))
    }

    @Test
    fun `only bt hint is shown only while still searching`() {
        assertEquals(
            Lang.subject_episode_video_loading_only_bt_available,
            initialVideoLoadingMessage(autoSelectEnded = false, showOnlyBtHint = true),
        )
        assertEquals(
            Lang.subject_episode_video_loading_auto_select_ended,
            initialVideoLoadingMessage(autoSelectEnded = true, showOnlyBtHint = true),
        )
    }
}
