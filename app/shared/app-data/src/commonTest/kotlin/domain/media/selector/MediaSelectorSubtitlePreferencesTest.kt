/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.selector

import me.him188.ani.app.domain.media.selector.SubtitleKindPreference.HIDE
import me.him188.ani.app.domain.media.selector.SubtitleKindPreference.NORMAL
import me.him188.ani.datasources.api.SubtitleKind
import me.him188.ani.utils.platform.Arch
import me.him188.ani.utils.platform.Platform
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 固定各平台的 [MediaSelectorSubtitlePreferences.forPlatform].
 */
class MediaSelectorSubtitlePreferencesTest {
    private fun preferencesOf(platform: Platform): Map<SubtitleKind, SubtitleKindPreference> =
        MediaSelectorSubtitlePreferences.forPlatform(platform).let { prefs ->
            SubtitleKind.entries.associateWith { prefs[it] }
        }

    /**
     * 桌面端 (mpv) 和 Android (ExoPlayer) 都用 libass 渲染内封字幕, 也支持数据源提供的外挂字幕,
     * 但都不会自行搜寻视频目录下的外挂字幕.
     */
    private val libassPlayer = mapOf(
        SubtitleKind.EMBEDDED to NORMAL,
        SubtitleKind.CLOSED to NORMAL,
        SubtitleKind.EXTERNAL_PROVIDED to NORMAL,
        SubtitleKind.EXTERNAL_DISCOVER to HIDE,
        SubtitleKind.CLOSED_OR_EXTERNAL_DISCOVER to NORMAL,
    )

    @Test
    fun `macOS supports CLOSED`() { // #2877
        assertEquals(libassPlayer, preferencesOf(Platform.MacOS(Arch.AARCH64)))
        assertEquals(libassPlayer, preferencesOf(Platform.MacOS(Arch.X86_64)))
    }

    @Test
    fun `Windows supports CLOSED`() {
        assertEquals(libassPlayer, preferencesOf(Platform.Windows(Arch.X86_64)))
        assertEquals(libassPlayer, preferencesOf(Platform.Windows(Arch.AARCH64)))
    }

    @Test
    fun `Linux supports CLOSED`() {
        assertEquals(libassPlayer, preferencesOf(Platform.Linux(Arch.X86_64)))
    }

    @Test
    fun `Android supports CLOSED`() {
        assertEquals(libassPlayer, preferencesOf(Platform.Android(Arch.ARMV8A)))
    }
}
