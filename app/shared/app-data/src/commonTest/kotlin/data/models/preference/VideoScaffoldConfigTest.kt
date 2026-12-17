/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.models.preference

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.seconds
import me.him188.ani.app.data.persistent.DataStoreJson

class VideoScaffoldConfigTest {
    @Test
    fun `subtitle appearance defaults and all controls survive serialization`() {
        assertEquals(SubtitleStyle.Default, DataStoreJson.decodeFromString(VideoScaffoldConfig.serializer(), "{}").subtitleStyle)
        assertEquals(true, DataStoreJson.decodeFromString(SubtitleStyle.serializer(), """{"overrideEmbeddedStyle":true}""").preserveAssLayout)
        assertEquals(false, DataStoreJson.decodeFromString(SubtitleStyle.serializer(), """{"preserveAssLayout":false}""").preserveAssEffects)
        val config = VideoScaffoldConfig.Default.copy(subtitleStyle = SubtitleStyle(
            verticalPosition = 1f, overrideVerticalPosition = true, textColor = 0xFFFFFF00, outlineColor = 0xFF123456, outlineWidth = 4f,
            backgroundEnabled = true, backgroundColor = 0xFF654321, backgroundOpacity = 0.8f, overrideEmbeddedStyle = true,
            preserveAssLayout = false, preserveAssEffects = true, bold = true,
        ))
        assertEquals(config, DataStoreJson.decodeFromString(VideoScaffoldConfig.serializer(), DataStoreJson.encodeToString(VideoScaffoldConfig.serializer(), config)))
        assertEquals(SubtitleStyle.Default, SubtitleStyle(verticalPosition = Float.NaN, outlineWidth = Float.NaN, backgroundOpacity = Float.NaN).normalized())
        val bounded = SubtitleStyle(verticalPosition = -1f, outlineWidth = 99f, backgroundOpacity = 99f, textColor = 0x123456).normalized()
        assertEquals(0f, bounded.verticalPosition)
        assertEquals(8f, bounded.outlineWidth)
        assertEquals(1f, bounded.backgroundOpacity)
        assertEquals(0xFF123456, bounded.textColor)
    }

    @Test
    fun `subtitle conversion defaults to original and persists independently of font size`() {
        assertEquals(SubtitleTextConversion.ORIGINAL, DataStoreJson.decodeFromString(VideoScaffoldConfig.serializer(), "{}").subtitleTextConversion)
        val config = VideoScaffoldConfig.Default.copy(subtitleTextConversion = SubtitleTextConversion.TRADITIONAL, subtitleFontScale = 0.5f)
        assertEquals(config, DataStoreJson.decodeFromString(VideoScaffoldConfig.serializer(), DataStoreJson.encodeToString(VideoScaffoldConfig.serializer(), config)))
    }

    @Test
    fun `subtitle size defaults to normal and survives settings serialization`() {
        assertEquals(1f, DataStoreJson.decodeFromString(VideoScaffoldConfig.serializer(), "{}").subtitleFontScale)
        val config = VideoScaffoldConfig.Default.copy(subtitleFontScale = 1.75f)
        val decoded = DataStoreJson.decodeFromString(VideoScaffoldConfig.serializer(),
            DataStoreJson.encodeToString(VideoScaffoldConfig.serializer(), config))
        assertEquals(1.75f, decoded.subtitleFontScale)
    }

    @Test
    fun `foldable hover mode defaults to enabled and survives serialization`() {
        val defaultConfig = DataStoreJson.decodeFromString(VideoScaffoldConfig.serializer(), "{}")
        assertEquals(true, defaultConfig.enableFoldableHoverMode)

        val disabledConfig = VideoScaffoldConfig.Default.copy(enableFoldableHoverMode = false)
        val decoded = DataStoreJson.decodeFromString(
            VideoScaffoldConfig.serializer(),
            DataStoreJson.encodeToString(VideoScaffoldConfig.serializer(), disabledConfig),
        )

        assertEquals(false, decoded.enableFoldableHoverMode)
    }

    @Test
    fun `missing video enhancement default uses performance`() {
        val config = DataStoreJson.decodeFromString(VideoScaffoldConfig.serializer(), "{}")

        assertEquals(VideoEnhancementDefaultMode.OFF, config.videoEnhancementDefaultMode)
    }

    @Test
    fun `video enhancement default survives serialization`() {
        val config = VideoScaffoldConfig.Default.copy(
            videoEnhancementDefaultMode = VideoEnhancementDefaultMode.QUALITY,
        )

        val decoded = DataStoreJson.decodeFromString(
            VideoScaffoldConfig.serializer(),
            DataStoreJson.encodeToString(VideoScaffoldConfig.serializer(), config),
        )

        assertEquals(VideoEnhancementDefaultMode.QUALITY, decoded.videoEnhancementDefaultMode)
    }

    @Test
    fun `HLS ad filtering defaults to smart`() {
        val config = DataStoreJson.decodeFromString(VideoScaffoldConfig.serializer(), "{}")

        assertEquals(HlsAdFilteringMode.SMART, config.effectiveHlsAdFilteringMode)
    }

    @Test
    fun `HLS ad filtering turned off in 6_2 stays off`() {
        val config = DataStoreJson.decodeFromString(VideoScaffoldConfig.serializer(), """{"enableHlsAdFiltering":false}""")

        assertEquals(HlsAdFilteringMode.OFF, config.effectiveHlsAdFilteringMode)
    }

    @Test
    fun `chosen HLS ad filtering mode overrides the 6_2 switch`() {
        val config = DataStoreJson.decodeFromString(VideoScaffoldConfig.serializer(), """{"enableHlsAdFiltering":false}""")
            .copy(hlsAdFilteringMode = HlsAdFilteringMode.ALL)

        val decoded = DataStoreJson.decodeFromString(
            VideoScaffoldConfig.serializer(),
            DataStoreJson.encodeToString(VideoScaffoldConfig.serializer(), config),
        )

        assertEquals(HlsAdFilteringMode.ALL, decoded.effectiveHlsAdFilteringMode)
    }

    @Test
    fun `missing OP ED skip duration uses 85 seconds`() {
        val config = DataStoreJson.decodeFromString(VideoScaffoldConfig.serializer(), "{}")

        assertEquals(85.seconds, config.opEdSkipDuration)
    }

    @Test
    fun `OP ED skip duration survives serialization`() {
        for (duration in listOf(80.seconds, 85.seconds, 90.seconds)) {
            val encoded = DataStoreJson.encodeToString(
                VideoScaffoldConfig.serializer(),
                VideoScaffoldConfig.Default.copy(opEdSkipDuration = duration),
            )

            val decoded = DataStoreJson.decodeFromString(VideoScaffoldConfig.serializer(), encoded)

            assertEquals(duration, decoded.opEdSkipDuration)
        }
    }

    @Test
    fun `missing playback speed fields use compatible defaults`() {
        val config = DataStoreJson.decodeFromString(VideoScaffoldConfig.serializer(), "{}")

        assertEquals(1f, config.playbackSpeed)
        assertEquals(0.5f, config.minPlaybackSpeed)
        assertEquals(2.5f, config.maxPlaybackSpeed)
        // 升级到 6.0 的用户保持原有的全局常驻倍速行为
        assertEquals(true, config.rememberPlaybackSpeed)
    }

    @Test
    fun `playback speed fields survive serialization`() {
        val config = VideoScaffoldConfig.Default.copy(
            playbackSpeed = 1.75f,
            minPlaybackSpeed = 1f,
            maxPlaybackSpeed = 2f,
        )

        val decoded = DataStoreJson.decodeFromString(
            VideoScaffoldConfig.serializer(),
            DataStoreJson.encodeToString(VideoScaffoldConfig.serializer(), config),
        )

        assertEquals(config, decoded)
    }

    @Test
    fun `changing playback speed range clamps dependent speeds`() {
        val config = VideoScaffoldConfig.Default.copy(playbackSpeed = 2f, fastForwardSpeed = 3f)

        val updated = config.withPlaybackSpeedRange(0.5f..1.5f)

        assertEquals(0.5f, updated.minPlaybackSpeed)
        assertEquals(1.5f, updated.maxPlaybackSpeed)
        assertEquals(1.5f, updated.playbackSpeed)
        assertEquals(1.5f, updated.fastForwardSpeed)
    }

    @Test
    fun `playback speed range must span at least one step`() {
        assertFailsWith<IllegalArgumentException> {
            VideoScaffoldConfig.Default.withPlaybackSpeedRange(1f..1f)
        }

        assertEquals(1f..1.25f, VideoScaffoldConfig.normalizePlaybackSpeedRange(1f..1f))
        assertEquals(3.75f..4f, VideoScaffoldConfig.normalizePlaybackSpeedRange(4f..4f))
    }

    @Test
    fun `colliding slider thumbs keep the stationary endpoint fixed`() {
        val previous = 1f..1.25f

        assertEquals(
            1f..1.25f,
            VideoScaffoldConfig.normalizePlaybackSpeedRange(1.25f..1.25f, previous),
        )
        assertEquals(
            1f..1.25f,
            VideoScaffoldConfig.normalizePlaybackSpeedRange(1f..1f, previous),
        )
    }
}
