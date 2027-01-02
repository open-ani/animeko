/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.danmaku

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.him188.ani.app.domain.danmaku.DanmakuLoadingState
import me.him188.ani.danmaku.api.DanmakuContent
import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.DanmakuLocation
import me.him188.ani.danmaku.api.DanmakuServiceId
import me.him188.ani.danmaku.ui.DanmakuConfig
import me.him188.ani.danmaku.ui.DanmakuStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CastDanmakuTest {
    private fun danmaku(id: String, text: String) = DanmakuInfo(
        id, DanmakuServiceId.Animeko, "sender", DanmakuContent(1_000, 0xFFFFFF, text, DanmakuLocation.NORMAL),
    )

    @Test
    fun `loaded danmaku leave out the ones matching a filter`() = runTest {
        val result = castDanmakuFlow(
            allDanmaku = flowOf(listOf(danmaku("1", "名场面"), danmaku("2", "剧透: 他死了"), danmaku("3", "哈哈哈"))),
            regexFilters = flowOf(listOf("剧透")),
            config = flowOf(DanmakuConfig.Default),
            loadingState = flowOf(DanmakuLoadingState.Success),
        ).first()

        assertEquals(listOf("名场面", "哈哈哈"), result?.items?.map { it.text })
        assertEquals(CastDanmakuStyle.from(DanmakuConfig.Default), result?.style)
    }

    @Test
    fun `danmaku are unknown while they are loading`() = runTest {
        // 换到下一集时, 列表里还留着上一集的弹幕
        val all = MutableStateFlow(listOf(danmaku("old", "上一集的弹幕")))
        val state = MutableStateFlow<DanmakuLoadingState>(DanmakuLoadingState.Success)
        val emitted = ArrayList<CastDanmaku?>()
        val job = backgroundScope.launch {
            castDanmakuFlow(all, flowOf(emptyList()), flowOf(DanmakuConfig.Default), state).toList(emitted)
        }
        runCurrent()
        assertEquals(listOf("上一集的弹幕"), emitted.single()?.items?.map { it.text })

        state.value = DanmakuLoadingState.Loading
        runCurrent()
        assertNull(emitted.last())

        all.value = listOf(danmaku("new", "这一集的弹幕"))
        runCurrent()
        assertNull(emitted.last(), "still loading")

        state.value = DanmakuLoadingState.Success
        runCurrent()
        assertEquals(listOf("这一集的弹幕"), emitted.last()?.items?.map { it.text })
        job.cancel()
    }

    @Test
    fun `danmaku that failed to load are an empty list`() = runTest {
        val result = castDanmakuFlow(
            flowOf(emptyList()), flowOf(emptyList()), flowOf(DanmakuConfig.Default),
            flowOf(DanmakuLoadingState.Failed(IllegalStateException("offline"))),
        ).first()
        assertEquals(emptyList(), result?.items)
    }

    @Test
    fun `lengths are relative to a player as tall as a phone in landscape`() {
        val style = CastDanmakuStyle.from(
            DanmakuConfig.Default.copy(
                style = DanmakuStyle.Default.copy(fontSize = 20.sp, strokeWidth = 4f, fontWeight = FontWeight.W600, alpha = 0.6f),
                speed = 100f,
                safeSeparation = 40.dp,
                displayArea = 0.5f,
            ),
        )
        // 400 dp 高的播放器: 20 sp 的字占 5%
        assertEquals(0.05f, style.fontSize, 1e-6f)
        assertEquals(0.25f, style.speed, 1e-6f)
        assertEquals(0.1f, style.safeSeparation, 1e-6f)
        // 描边 4 px 是相对 1080 高的画面说的, 露在字外面的只有一半
        assertEquals(2f / 1080, style.strokeWidth, 1e-6f)
        assertTrue(style.bold)
        assertEquals(0.6f, style.alpha)
        assertEquals(0.5f, style.displayArea)
    }

    @Test
    fun `kinds and colors follow the settings`() {
        val style = CastDanmakuStyle.from(
            DanmakuConfig.Default.copy(
                style = DanmakuStyle.Default.copy(fontWeight = FontWeight.W400),
                enableColor = false, enableTop = false, enableFloating = true, enableBottom = true,
            ),
        )
        assertFalse(style.bold)
        assertFalse(style.enableColor)
        assertFalse(style.enableTop)
        assertTrue(style.enableFloating)
        assertTrue(style.enableBottom)
    }
}
