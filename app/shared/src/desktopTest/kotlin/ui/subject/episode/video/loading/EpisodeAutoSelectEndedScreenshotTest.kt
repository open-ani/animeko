/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode.video.loading

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import me.him188.ani.app.data.models.preference.DarkMode
import me.him188.ani.app.domain.player.VideoLoadingState
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.mediaselect.summary.MediaSelectorSourceSummary
import me.him188.ani.app.ui.mediaselect.summary.MediaSelectorSummary
import me.him188.ani.app.ui.mediaselect.summary.MediaSelectorSummaryBanner
import me.him188.ani.app.ui.mediaselect.summary.MediaSelectorSummaryCard
import me.him188.ani.datasources.api.topic.FileSize
import me.him188.ani.utils.platform.annotations.TestOnly
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 确定性截图: 自动选源无结果结束后的播放器浮层、桌面/宽屏详情卡片与手机窄屏横幅.
 * 输出目录由系统属性 `ani.screenshot.out` 指定, 默认为模块 build/screenshots.
 */
@OptIn(TestOnly::class, ExperimentalTestApi::class)
class EpisodeAutoSelectEndedScreenshotTest {
    private val outDir: File =
        File(System.getProperty("ani.screenshot.out") ?: "build/screenshots").also { it.mkdirs() }

    private val searchedSources = listOf(
        MediaSelectorSourceSummary("樱花动漫", ""),
        MediaSelectorSourceSummary("Nyaa", ""),
        MediaSelectorSourceSummary("AGE 动漫", ""),
    )

    private fun capture(
        name: String,
        darkMode: DarkMode,
        width: Int,
        height: Int,
        content: @Composable () -> Unit,
        verify: SkikoComposeUiTest.() -> Unit,
    ) {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            runSkikoComposeUiTest(Size(width.toFloat(), height.toFloat()), density = Density(1f)) {
                setContent {
                    ProvideCompositionLocalsForPreview(darkMode = darkMode) {
                        CompositionLocalProvider(LocalDensity provides Density(1f)) {
                            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                                content()
                            }
                        }
                    }
                }
                waitForIdle()
                verify()
                val png = Image.makeFromBitmap(captureToImage().asSkiaBitmap())
                    .encodeToData(EncodedImageFormat.PNG)
                    ?.bytes
                    ?: error("Failed to encode screenshot $name")
                File(outDir, "$name.png").writeBytes(png)
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun overlayEndedDark() = capture(
        name = "auto-select-ended-overlay",
        darkMode = DarkMode.DARK,
        width = 960,
        height = 540,
        content = {
            Box(
                Modifier.fillMaxSize().background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                EpisodeVideoLoadingIndicator(
                    state = VideoLoadingState.Initial,
                    speedProvider = { FileSize.Unspecified },
                    optimizeForFullscreen = false,
                    autoSelectEnded = true,
                )
            }
        },
        verify = {
            assertTrue(
                onAllNodesWithText("没有找到可以自动播放的资源，请手动选择数据源")
                    .fetchSemanticsNodes()
                    .isNotEmpty(),
            )
        },
    )

    @Test
    fun overlayOnlyBtAvailableDark() = capture(
        name = "auto-select-only-bt-overlay",
        darkMode = DarkMode.DARK,
        width = 960,
        height = 540,
        content = {
            Box(
                Modifier.fillMaxSize().background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                EpisodeVideoLoadingIndicator(
                    state = VideoLoadingState.Initial,
                    speedProvider = { FileSize.Unspecified },
                    optimizeForFullscreen = false,
                    autoSelectEnded = false,
                    onlyBtAvailable = true,
                )
            }
        },
        verify = {
            mainClock.advanceTimeBy(15_000)
            waitForIdle()
            assertTrue(
                onAllNodesWithText("暂时只找到 BT 资源，可以现在手动选择，或继续等待在线资源")
                    .fetchSemanticsNodes()
                    .isNotEmpty(),
            )
        },
    )

    @Test
    fun summaryCardDark() = captureSummaryCard("auto-select-ended-summary-card-dark", DarkMode.DARK)

    @Test
    fun summaryCardLight() = captureSummaryCard("auto-select-ended-summary-card-light", DarkMode.LIGHT)

    private fun captureSummaryCard(name: String, darkMode: DarkMode) = capture(
        name = name,
        darkMode = darkMode,
        width = 420,
        height = 180,
        content = {
            Box(Modifier.padding(16.dp)) {
                MediaSelectorSummaryCard(
                    summary = MediaSelectorSummary.RequiresManualSelection(sources = searchedSources),
                    onClickManualSelect = {},
                    modifier = Modifier.width(388.dp),
                )
            }
        },
        verify = {
            assertTrue(onAllNodesWithText("请选择数据源").fetchSemanticsNodes().isNotEmpty())
        },
    )

    @Test
    fun summaryBannerDark() = captureSummaryBanner("auto-select-ended-summary-banner-dark", DarkMode.DARK)

    @Test
    fun summaryBannerLight() = captureSummaryBanner("auto-select-ended-summary-banner-light", DarkMode.LIGHT)

    private fun captureSummaryBanner(name: String, darkMode: DarkMode) = capture(
        name = name,
        darkMode = darkMode,
        width = 420,
        height = 96,
        content = {
            Box(Modifier.padding(16.dp)) {
                MediaSelectorSummaryBanner(
                    summary = MediaSelectorSummary.RequiresManualSelection(sources = searchedSources),
                    onClickSwitchSource = {},
                    modifier = Modifier.width(388.dp),
                )
            }
        },
        verify = {
            assertTrue(onAllNodesWithText("请选择数据源").fetchSemanticsNodes().isNotEmpty())
        },
    )
}
