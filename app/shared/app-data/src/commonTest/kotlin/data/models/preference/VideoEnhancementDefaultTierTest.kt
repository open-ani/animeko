/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.models.preference

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import me.him188.ani.app.data.persistent.DataStoreJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class VideoEnhancementDefaultTierTest {
    @Test
    fun `settings written by 6_5_1 decode to the same tier`() {
        val empty = DataStoreJson.decodeFromString(VideoScaffoldConfig.serializer(), "{}")
        assertEquals(VideoEnhancementTier.OFF, empty.videoEnhancementDefaultTier)

        for ((stored, expected) in listOf(
            "OFF" to VideoEnhancementTier.OFF,
            "PERFORMANCE" to VideoEnhancementTier.PERFORMANCE,
            "QUALITY" to VideoEnhancementTier.QUALITY,
        )) {
            val config = DataStoreJson.decodeFromString(
                VideoScaffoldConfig.serializer(),
                """{"videoEnhancementDefaultMode":"$stored","autoPlayNext":false}""",
            )

            assertEquals(expected, config.videoEnhancementDefaultTier, stored)
            assertNull(config.videoEnhancementDefaultTierName)
            assertEquals(false, config.autoPlayNext)
        }
    }

    @Test
    fun `every tier survives serialization`() {
        for (tier in VideoEnhancementTier.entries) {
            val config = VideoScaffoldConfig.Default.withVideoEnhancementDefaultTier(tier)

            val decoded = DataStoreJson.decodeFromString(
                VideoScaffoldConfig.serializer(),
                DataStoreJson.encodeToString(VideoScaffoldConfig.serializer(), config),
            )

            assertEquals(tier, decoded.videoEnhancementDefaultTier)
            assertEquals(tier.legacyMode, decoded.videoEnhancementDefaultMode)
        }
    }

    @Test
    fun `balanced writes quality to the field older versions read`() {
        val config = VideoScaffoldConfig.Default.withVideoEnhancementDefaultTier(VideoEnhancementTier.BALANCED)

        assertEquals(VideoEnhancementDefaultMode.QUALITY, config.videoEnhancementDefaultMode)
        assertEquals("BALANCED", config.videoEnhancementDefaultTierName)
    }

    @Test
    fun `choosing another tier after balanced rewrites both fields`() {
        val config = VideoScaffoldConfig.Default
            .withVideoEnhancementDefaultTier(VideoEnhancementTier.BALANCED)
            .withVideoEnhancementDefaultTier(VideoEnhancementTier.PERFORMANCE)

        assertEquals(VideoEnhancementDefaultMode.PERFORMANCE, config.videoEnhancementDefaultMode)
        assertEquals("PERFORMANCE", config.videoEnhancementDefaultTierName)
        assertEquals(VideoEnhancementTier.PERFORMANCE, config.videoEnhancementDefaultTier)
    }

    @Test
    fun `a tier unknown to this version falls back to the legacy field`() {
        val config = DataStoreJson.decodeFromString(
            VideoScaffoldConfig.serializer(),
            """{"videoEnhancementDefaultMode":"PERFORMANCE","videoEnhancementDefaultTierName":"ULTRA","autoPlayNext":false}""",
        )

        assertEquals(VideoEnhancementTier.PERFORMANCE, config.videoEnhancementDefaultTier)
        assertEquals(false, config.autoPlayNext)
    }

    @Test
    fun `a tier that disagrees with the legacy field is ignored`() {
        val config = VideoScaffoldConfig.Default
            .withVideoEnhancementDefaultTier(VideoEnhancementTier.BALANCED)
            .copy(videoEnhancementDefaultMode = VideoEnhancementDefaultMode.OFF)

        assertEquals(VideoEnhancementTier.OFF, config.videoEnhancementDefaultTier)
    }

    @Test
    fun `a 6_5_1 client reads balanced as quality and keeps every other setting`() {
        val config = everyFieldChanged().withVideoEnhancementDefaultTier(VideoEnhancementTier.BALANCED)
        val written = DataStoreJson.encodeToString(VideoScaffoldConfig.serializer(), config)

        val released = Released651DataStoreJson.decodeFromString(Released651VideoScaffoldConfig.serializer(), written)

        assertEquals(Released651VideoEnhancementDefaultMode.QUALITY, released.videoEnhancementDefaultMode)
        val writtenFields = DataStoreJson.parseToJsonElement(written).jsonObject
        assertTrue(
            writtenFields.keys.containsAll(released651FieldNames),
            "the test must change every 6.5.1 field, missing: ${released651FieldNames - writtenFields.keys}",
        )
        assertEquals(
            JsonObject(writtenFields - "videoEnhancementDefaultTierName"),
            Released651DataStoreJson.encodeToJsonElement(Released651VideoScaffoldConfig.serializer(), released),
        )
    }

    @Test
    fun `the 6_5_1 client copy fails on an unknown legacy constant like the released client`() {
        assertFailsWith<SerializationException> {
            Released651DataStoreJson.decodeFromString(
                Released651VideoScaffoldConfig.serializer(),
                """{"videoEnhancementDefaultMode":"BALANCED"}""",
            )
        }
    }

    @Test
    fun `every field of the 6_5_1 copy still exists`() {
        val descriptor = VideoScaffoldConfig.serializer().descriptor
        val current = (0 until descriptor.elementsCount).map { descriptor.getElementName(it) }.toSet()

        assertTrue(current.containsAll(released651FieldNames), "missing: ${released651FieldNames - current}")
    }

    private fun everyFieldChanged() = VideoScaffoldConfig.Default.copy(
        fullscreenSwitchMode = FullscreenSwitchMode.ONLY_IN_CONTROLLER,
        enableFramePreview = false,
        pauseVideoOnEditDanmaku = false,
        autoMarkDone = false,
        hideSelectorOnSelect = true,
        autoFullscreenOnLandscapeMode = true,
        enableFoldableHoverMode = false,
        autoPlayNext = false,
        autoSkipOpEd = false,
        opEdSkipDuration = 90.seconds,
        autoSwitchMediaOnPlayerError = false,
        enableHighQualityAudioTimeStretch = false,
        enableHlsAdFiltering = false,
        hlsAdFilteringMode = HlsAdFilteringMode.ALL,
        displayModeId = 3,
        fastForwardSpeed = 3f,
        playbackSpeed = 1.5f,
        rememberPlaybackSpeed = false,
        minPlaybackSpeed = 0.75f,
        maxPlaybackSpeed = 3f,
        playerVolume = VideoScaffoldConfig.PlayerVolume(0.4f, true),
        backgroundBehavior = BackgroundBehavior.PAUSE,
        castAlwaysRelay = true,
        castDanmaku = true,
    )

    private val released651FieldNames = Released651VideoScaffoldConfig.serializer().descriptor.let { descriptor ->
        (0 until descriptor.elementsCount).map { descriptor.getElementName(it) }.toSet()
    }
}

/**
 * The `DataStoreJson` of 6.5.1, which decodes settings without `coerceInputValues`.
 */
private val Released651DataStoreJson = Json {
    ignoreUnknownKeys = true
    prettyPrint = false
    allowSpecialFloatingPointValues = true
}

/**
 * [VideoEnhancementDefaultMode] as released in 6.5.1.
 */
@Serializable
private enum class Released651VideoEnhancementDefaultMode {
    OFF,
    PERFORMANCE,
    QUALITY,
}

/**
 * [VideoScaffoldConfig] as released in 6.5.1. The types of the other fields have not changed since.
 */
@Serializable
private data class Released651VideoScaffoldConfig(
    val fullscreenSwitchMode: FullscreenSwitchMode = FullscreenSwitchMode.ALWAYS_SHOW_FLOATING,
    val enableFramePreview: Boolean = true,
    val videoEnhancementDefaultMode: Released651VideoEnhancementDefaultMode = Released651VideoEnhancementDefaultMode.OFF,
    val pauseVideoOnEditDanmaku: Boolean = true,
    val autoMarkDone: Boolean = true,
    val hideSelectorOnSelect: Boolean = false,
    val autoFullscreenOnLandscapeMode: Boolean = false,
    val enableFoldableHoverMode: Boolean = true,
    val autoPlayNext: Boolean = true,
    val autoSkipOpEd: Boolean = true,
    val opEdSkipDuration: Duration = 85.seconds,
    val autoSwitchMediaOnPlayerError: Boolean = true,
    val enableHighQualityAudioTimeStretch: Boolean = true,
    val enableHlsAdFiltering: Boolean = true,
    val hlsAdFilteringMode: HlsAdFilteringMode? = null,
    val displayModeId: Int = 0,
    val fastForwardSpeed: Float = 2.5f,
    val playbackSpeed: Float = 1f,
    val rememberPlaybackSpeed: Boolean = true,
    val minPlaybackSpeed: Float = 0.5f,
    val maxPlaybackSpeed: Float = 2.5f,
    val playerVolume: VideoScaffoldConfig.PlayerVolume = VideoScaffoldConfig.PlayerVolume(1f, false),
    val backgroundBehavior: BackgroundBehavior = BackgroundBehavior.AUTO_PICTURE_IN_PICTURE,
    val castAlwaysRelay: Boolean = false,
    val castDanmaku: Boolean = false,
)
