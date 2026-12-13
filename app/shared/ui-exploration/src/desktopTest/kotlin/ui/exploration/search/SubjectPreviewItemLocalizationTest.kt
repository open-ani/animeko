/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.exploration.search

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import me.him188.ani.app.data.models.preference.NsfwMode
import me.him188.ani.app.data.models.preference.SubjectAppearanceSettings
import me.him188.ani.app.data.models.subject.ContentLanguage
import me.him188.ani.app.data.models.subject.RatingCounts
import me.him188.ani.app.data.models.subject.RatingInfo
import me.him188.ani.app.ui.foundation.LocalContentLanguage
import me.him188.ani.app.ui.foundation.LocalSubjectAppearanceSettings
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import kotlin.test.Test

/**
 * 搜索结果的条目名与榜单条目名由 [SubjectPreviewItem] 显示, 按界面语言与「显示原名」设置选择.
 */
class SubjectPreviewItemLocalizationTest {
    private val chineseTitle = "孤独摇滚！"
    private val originalTitle = "ぼっち・ざ・ろっく！"

    private val item = SubjectPreviewItemInfo(
        subjectId = 1,
        imageUrl = "",
        title = chineseTitle,
        tags = "2022 年 10 月 · 全 12 话",
        staff = null,
        actors = null,
        rating = RatingInfo(rank = 123, total = 100, count = RatingCounts.Zero, score = "6.7"),
        nsfw = false,
        nsfwMode = NsfwMode.DISPLAY,
        originalTitle = originalTitle,
    )

    @Test
    fun `English UI shows original title as the main title`() = runAniComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalContentLanguage provides ContentLanguage.ENGLISH) {
                ProvideCompositionLocalsForPreview {
                    SubjectPreviewItem(
                        selected = false,
                        onClick = {},
                        onPlay = {},
                        info = item,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        onNodeWithText(originalTitle, useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText(chineseTitle, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `Chinese UI keeps showing the Chinese title`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                SubjectPreviewItem(
                    selected = false,
                    onClick = {},
                    onPlay = {},
                    info = item,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        onNodeWithText(chineseTitle, useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText(originalTitle, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `use original title setting shows original title in Chinese UI`() = runAniComposeUiTest {
        setContent {
            CompositionLocalProvider(
                LocalSubjectAppearanceSettings provides SubjectAppearanceSettings(useOriginalTitle = true),
            ) {
                ProvideCompositionLocalsForPreview {
                    SubjectPreviewItem(
                        selected = false,
                        onClick = {},
                        onPlay = {},
                        info = item,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        onNodeWithText(originalTitle, useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText(chineseTitle, useUnmergedTree = true).assertDoesNotExist()
    }
}
