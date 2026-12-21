/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.danmaku.ui

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds

class FixedDanmakuTrackTest {
    @Test
    fun `top track restores danmaku until expiry`() = checkExpiry(fromBottom = false)

    @Test
    fun `bottom track restores danmaku until expiry`() = checkExpiry(fromBottom = true)

    private fun checkExpiry(fromBottom: Boolean) {
        val placedAt = 500.milliseconds.inWholeNanoseconds
        val duration = 1_200.milliseconds
        val frameTime = mutableLongStateOf(placedAt + duration.inWholeNanoseconds - 1)
        val track = FixedDanmakuTrack<SizeSpecifiedDanmaku>(
            trackIndex = 0,
            fromBottom = fromBottom,
            frameTimeNanosState = frameTime,
            trackHeight = mutableIntStateOf(20),
            hostHeight = mutableIntStateOf(100),
            durationMillis = mutableLongStateOf(duration.inWholeMilliseconds),
        )
        val item = object : SizeSpecifiedDanmaku {
            override val danmakuWidth = 50
            override val danmakuHeight = 20
        }

        assertNotNull(track.tryPlace(item, placedAt))
        track.tick()
        assertNotNull(track.currentDanmaku)

        frameTime.longValue++
        track.tick()
        assertNull(track.currentDanmaku)
        assertNull(track.tryPlace(item, placedAt))
    }
}
