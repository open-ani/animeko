/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.episode

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.him188.ani.app.domain.featureflag.FeatureFlagConfig
import me.him188.ani.app.domain.player.VideoLoadingState
import me.him188.ani.app.domain.player.extension.PlayerErrorTrigger
import me.him188.ani.app.domain.player.extension.PlayerLoadErrorHandler
import org.openani.mediamp.PlayerState
import org.openani.mediamp.source.UriMediaData
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class PlayerOpenDeadlineTest {
    @Test
    fun `http and https addresses are network media`() {
        assertTrue(PlayerOpenDeadline.isNetworkMediaData(UriMediaData("https://cdn.example.com/v.mp4")))
        assertTrue(PlayerOpenDeadline.isNetworkMediaData(UriMediaData("http://cdn.example.com/v.m3u8")))
        assertTrue(PlayerOpenDeadline.isNetworkMediaData(UriMediaData("HTTPS://cdn.example.com/v.mp4")))
        // 本机的 HLS 代理
        assertTrue(PlayerOpenDeadline.isNetworkMediaData(UriMediaData("http://127.0.0.1:18080/proxied.m3u8")))
    }

    @Test
    fun `local addresses are not network media`() {
        assertFalse(PlayerOpenDeadline.isNetworkMediaData(UriMediaData("file:///videos/episode-01.mkv")))
        assertFalse(PlayerOpenDeadline.isNetworkMediaData(UriMediaData("content://media/external/video/1")))
        assertFalse(PlayerOpenDeadline.isNetworkMediaData(UriMediaData("/videos/episode-01.mkv")))
        assertFalse(PlayerOpenDeadline.isNetworkMediaData(UriMediaData("C:\\videos\\http-episode.mkv")))
    }

    @Test
    fun `timeout defaults when the feature flag is not configured`() {
        assertEquals(PlayerOpenDeadline.DefaultTimeout, PlayerOpenDeadline.timeoutFrom(FeatureFlagConfig.Empty))
    }

    @Test
    fun `timeout follows the feature flag`() {
        assertEquals(20.seconds, PlayerOpenDeadline.timeoutFrom(config("seconds" to JsonPrimitive(20))))
    }

    @Test
    fun `non positive seconds disable the deadline`() {
        assertNull(PlayerOpenDeadline.timeoutFrom(config("seconds" to JsonPrimitive(0))))
        assertNull(PlayerOpenDeadline.timeoutFrom(config("seconds" to JsonPrimitive(-1))))
    }

    @Test
    fun `malformed seconds fall back to the default`() {
        assertEquals(
            PlayerOpenDeadline.DefaultTimeout,
            PlayerOpenDeadline.timeoutFrom(config("seconds" to JsonPrimitive("20"))),
        )
    }

    @Test
    fun `an open timeout triggers automatic switching`() {
        assertTrue(PlayerLoadErrorHandler.canRecoverBySwitching(VideoLoadingState.OpenTimedOut()))
        assertEquals(
            PlayerErrorTrigger.LOAD_FAILED,
            PlayerLoadErrorHandler.errorTrigger(VideoLoadingState.OpenTimedOut(), PlayerState.Initial),
        )
    }

    @Test
    fun `a slow open does not trigger automatic switching`() {
        assertNull(
            PlayerLoadErrorHandler.errorTrigger(
                VideoLoadingState.DecodingData(engineKey = null, slowOpen = true),
                PlayerState.Initial,
            ),
        )
    }

    private fun config(vararg properties: Pair<String, JsonPrimitive>) = FeatureFlagConfig(JsonObject(mapOf(*properties)))
}
