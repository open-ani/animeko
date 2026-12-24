/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.exploration.schedule

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime
import me.him188.ani.app.data.models.preference.SubjectAppearanceSettings
import me.him188.ani.app.data.models.subject.ContentLanguage
import me.him188.ani.app.ui.foundation.LocalContentLanguage
import me.him188.ani.app.ui.foundation.LocalSubjectAppearanceSettings
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.datasources.api.EpisodeSort
import me.him188.ani.datasources.api.topic.UnifiedCollectionType
import kotlin.test.Test

/**
 * 新番时间表的条目名: 英文界面优先显示补全的英文名, 其余语言显示服务端下发的中文标题;
 * 「显示原名」设置优先于界面语言.
 */
class ScheduleDayColumnLocalizationTest {
    private val chineseSubjectTitle = "孤独摇滚！"
    private val originalSubjectTitle = "ぼっち・ざ・ろっく！"
    private val englishSubjectTitle = "Bocchi the Rock!"
    private val chineseEpisodeName = "第1话 孤独的转校生"
    private val originalEpisodeName = "第1話 ぼっち"

    private val item = AiringScheduleItemPresentation(
        subjectId = 1,
        subjectTitle = chineseSubjectTitle,
        subjectOriginalTitle = originalSubjectTitle,
        imageUrl = "",
        episodeId = 1,
        episodeSort = EpisodeSort(1),
        episodeEp = EpisodeSort(1),
        episodeName = chineseEpisodeName,
        episodeOriginalName = originalEpisodeName,
        subjectCollectionType = UnifiedCollectionType.NOT_COLLECTED,
        dayOfWeek = DayOfWeek.MONDAY,
        time = LocalTime(12, 0),
    )

    @Test
    fun `English UI shows the enriched English subject name`() = runAniComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalContentLanguage provides ContentLanguage.ENGLISH) {
                ProvideCompositionLocalsForPreview {
                    ScheduleDayColumn(
                        items = listOf(AiringScheduleColumnItem.Data(item = item, showTime = true)),
                        onClickItem = {},
                        dayOfWeek = {},
                        localizedNames = mapOf(1 to englishSubjectTitle),
                    )
                }
            }
        }

        onNodeWithText(englishSubjectTitle, useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText(chineseSubjectTitle, useUnmergedTree = true).assertDoesNotExist()
        onNodeWithText(originalSubjectTitle, useUnmergedTree = true).assertDoesNotExist()
        // 英文界面没有英文剧集名, 回退原名 (日文), 不显示中文.
        onNodeWithText(originalEpisodeName, substring = true, useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText(chineseEpisodeName, substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    /** 还没有补全结果时英文界面回退中文标题, 不显示日文原名. */
    @Test
    fun `English UI falls back to the Chinese subject name`() = runAniComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalContentLanguage provides ContentLanguage.ENGLISH) {
                ProvideCompositionLocalsForPreview {
                    ScheduleDayColumn(
                        items = listOf(AiringScheduleColumnItem.Data(item = item, showTime = true)),
                        onClickItem = {},
                        dayOfWeek = {},
                    )
                }
            }
        }

        onNodeWithText(chineseSubjectTitle, useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText(originalSubjectTitle, useUnmergedTree = true).assertDoesNotExist()
        onNodeWithText(originalEpisodeName, substring = true, useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText(chineseEpisodeName, substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `Chinese UI keeps showing Chinese subject and episode names`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                ScheduleDayColumn(
                    items = listOf(AiringScheduleColumnItem.Data(item = item, showTime = true)),
                    onClickItem = {},
                    dayOfWeek = {},
                    localizedNames = mapOf(1 to englishSubjectTitle),
                )
            }
        }

        onNodeWithText(chineseSubjectTitle, useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText(englishSubjectTitle, useUnmergedTree = true).assertDoesNotExist()
        onNodeWithText(chineseEpisodeName, substring = true, useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText(originalEpisodeName, substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `use original title setting shows original names`() = runAniComposeUiTest {
        setContent {
            CompositionLocalProvider(
                LocalSubjectAppearanceSettings provides SubjectAppearanceSettings(useOriginalTitle = true),
            ) {
                ProvideCompositionLocalsForPreview {
                    ScheduleDayColumn(
                        items = listOf(AiringScheduleColumnItem.Data(item = item, showTime = true)),
                        onClickItem = {},
                        dayOfWeek = {},
                        localizedNames = mapOf(1 to englishSubjectTitle),
                    )
                }
            }
        }

        onNodeWithText(originalSubjectTitle, useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText(originalEpisodeName, substring = true, useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText(chineseSubjectTitle, useUnmergedTree = true).assertDoesNotExist()
        onNodeWithText(englishSubjectTitle, useUnmergedTree = true).assertDoesNotExist()
    }
}
