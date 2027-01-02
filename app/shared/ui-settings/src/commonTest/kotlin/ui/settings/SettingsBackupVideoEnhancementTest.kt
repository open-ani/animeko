/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.settings

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import me.him188.ani.app.data.models.preference.VideoEnhancementTier
import me.him188.ani.app.data.models.preference.VideoScaffoldConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SettingsBackupVideoEnhancementTest {
    private val videoScaffoldConfig = VideoScaffoldConfig.Default
        .copy(autoPlayNext = false, playbackSpeed = 1.5f)
        .withVideoEnhancementDefaultTier(VideoEnhancementTier.BALANCED)

    private val exported = SettingsBackupJson.encodeToString(
        SettingsBackup.serializer(),
        SettingsBackup(
            danmakuEnabled = false,
            danmakuConfig = null,
            danmakuFilterConfig = null,
            mediaSelectorSettings = null,
            defaultMediaPreference = null,
            profileSettings = null,
            proxySettings = null,
            mediaCacheSettings = null,
            danmakuSettings = null,
            uiSettings = null,
            themeSettings = null,
            updateSettings = null,
            videoScaffoldConfig = videoScaffoldConfig,
            videoResolverSettings = null,
            anitorrentConfig = null,
            torrentPeerConfig = null,
            oneshotActionConfig = null,
            analyticsSettings = null,
            debugSettings = null,
            tokenStore = null,
        ),
    )

    @Test
    fun `backup with balanced restores balanced`() {
        val restored = SettingsBackupJson.decodeFromString(SettingsBackup.serializer(), exported)

        assertEquals(videoScaffoldConfig, restored.videoScaffoldConfig)
        assertEquals(VideoEnhancementTier.BALANCED, restored.videoScaffoldConfig?.videoEnhancementDefaultTier)
    }

    @Test
    fun `backup with balanced restores on a 6_5_1 client as quality`() {
        val restored = Released651SettingsBackupJson.decodeFromString(Released651SettingsBackup.serializer(), exported)

        assertEquals(false, restored.danmakuEnabled)
        assertEquals(
            Released651VideoScaffoldConfig(
                videoEnhancementDefaultMode = Released651VideoEnhancementDefaultMode.QUALITY,
                autoPlayNext = false,
                playbackSpeed = 1.5f,
            ),
            restored.videoScaffoldConfig,
        )
    }

    @Test
    fun `the 6_5_1 client copy fails on an unknown legacy constant like the released client`() {
        assertFailsWith<SerializationException> {
            Released651SettingsBackupJson.decodeFromString(
                Released651SettingsBackup.serializer(),
                """{"danmakuEnabled":null,"videoScaffoldConfig":{"videoEnhancementDefaultMode":"BALANCED"}}""",
            )
        }
    }
}

/**
 * The settings backup [Json] of 6.5.1.
 */
private val Released651SettingsBackupJson = Json {
    ignoreUnknownKeys = true
}

@Serializable
private enum class Released651VideoEnhancementDefaultMode {
    OFF,
    PERFORMANCE,
    QUALITY,
}

/**
 * The part of the 6.5.1 `VideoScaffoldConfig` this test reads; the other keys are ignored the same way.
 */
@Serializable
private data class Released651VideoScaffoldConfig(
    val videoEnhancementDefaultMode: Released651VideoEnhancementDefaultMode = Released651VideoEnhancementDefaultMode.OFF,
    val autoPlayNext: Boolean = true,
    val playbackSpeed: Float = 1f,
)

/**
 * The part of the 6.5.1 `SettingsBackup` this test reads. The video enhancement change does not touch the other sections.
 */
@Serializable
private data class Released651SettingsBackup(
    val danmakuEnabled: Boolean?,
    val videoScaffoldConfig: Released651VideoScaffoldConfig?,
)
