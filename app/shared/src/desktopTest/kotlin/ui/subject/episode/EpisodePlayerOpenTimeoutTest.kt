/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.him188.ani.app.domain.episode.PlayerOpenDeadline
import me.him188.ani.app.domain.featureflag.FeatureFlagConfig
import org.openani.mediamp.test.TestMediampPlayer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

/**
 * 播放页只为 mpv 设打开期限: [playerOpenTimeoutFor].
 *
 * 真正的 mpv 播放器要加载 libmpv, 这里的测试环境没有, 所以 "是 mpv" 的一半用 `isMpv = true` 测;
 * `isMpv()` 本身只是 `is MpvMediampPlayer` (桌面端), Android 和 iOS 上恒为 `false`.
 */
class EpisodePlayerOpenTimeoutTest {
    private val thirtySeconds = FeatureFlagConfig(JsonObject(mapOf("seconds" to JsonPrimitive(30))))

    @Test
    fun `players other than mpv get no open deadline even when the flag sets one`() {
        val timeout = playerOpenTimeoutFor(TestMediampPlayer()) { thirtySeconds }
        assertNull(timeout())
    }

    @Test
    fun `mpv gets the default deadline when the flag is not configured`() {
        val timeout = playerOpenTimeoutFor(isMpv = true) { FeatureFlagConfig.Empty }
        assertEquals(PlayerOpenDeadline.DefaultTimeout, timeout())
        assertEquals(60.seconds, timeout())
    }

    @Test
    fun `mpv reads the flag on every load`() {
        var config = FeatureFlagConfig.Empty
        val timeout = playerOpenTimeoutFor(isMpv = true) { config }
        assertEquals(60.seconds, timeout())

        config = thirtySeconds
        assertEquals(30.seconds, timeout())

        config = FeatureFlagConfig(JsonObject(mapOf("seconds" to JsonPrimitive(0))))
        assertNull(timeout())
    }
}
