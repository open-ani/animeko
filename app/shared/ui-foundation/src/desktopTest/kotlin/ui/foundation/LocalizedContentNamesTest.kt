/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.foundation

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import me.him188.ani.app.data.models.preference.SubjectAppearanceSettings
import me.him188.ani.app.data.models.subject.CharacterRole
import me.him188.ani.app.data.models.subject.ContentLanguage
import me.him188.ani.app.data.models.subject.PersonPosition
import me.him188.ani.app.data.models.subject.RatingInfo
import me.him188.ani.app.data.models.subject.SubjectCollectionStats
import me.him188.ani.app.data.models.subject.SubjectInfo
import me.him188.ani.app.data.models.subject.Tag
import me.him188.ani.app.domain.search.SubjectType
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.datasources.api.PackedDate
import kotlin.test.Test

/**
 * 覆盖界面显示名按内容语言选择: 英文界面使用英文别名/英文职位, 中文界面保持原文.
 */
class LocalizedContentNamesTest {
    private val subject = SubjectInfo(
        subjectId = 400602,
        subjectType = SubjectType.ANIME,
        name = "葬送のフリーレン",
        nameCn = "葬送的芙莉莲",
        summary = "",
        nsfw = false,
        imageLarge = "",
        totalEpisodes = 0,
        airDate = PackedDate.Invalid,
        tags = emptyList(),
        aliases = listOf("Frieren: Beyond Journey's End", "Sousou no Frieren"),
        ratingInfo = RatingInfo.Empty,
        collectionStats = SubjectCollectionStats.Zero,
        completeDate = PackedDate.Invalid,
    )

    @Test
    fun `english content language shows the english alias`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                CompositionLocalProvider(LocalContentLanguage provides ContentLanguage.ENGLISH) {
                    Text(subject.localizedDisplayName())
                }
            }
        }
        onNodeWithText("Frieren: Beyond Journey's End").assertIsDisplayed()
    }

    @Test
    fun `chinese content language shows the chinese title`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                CompositionLocalProvider(LocalContentLanguage provides ContentLanguage.CHINESE) {
                    Text(subject.localizedDisplayName())
                }
            }
        }
        onNodeWithText("葬送的芙莉莲").assertIsDisplayed()
    }

    /** 用户开启「显示原名」时, 中文界面也显示原名. */
    @Test
    fun `show original title setting wins over the content language`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                CompositionLocalProvider(
                    LocalContentLanguage provides ContentLanguage.CHINESE,
                    LocalSubjectAppearanceSettings provides SubjectAppearanceSettings(useOriginalTitle = true),
                ) {
                    Text(subject.localizedDisplayName())
                }
            }
        }
        onNodeWithText("葬送のフリーレン").assertIsDisplayed()
    }

    @Test
    fun `english content language localizes staff positions and character roles`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                CompositionLocalProvider(LocalContentLanguage provides ContentLanguage.ENGLISH) {
                    Text(PersonPosition.AnimationWork.localizedName().orEmpty())
                    Text(CharacterRole.MAIN.localizedName())
                    Text(Tag("日常", 100).localizedName())
                }
            }
        }
        onNodeWithText("Animation Work").assertIsDisplayed()
        onNodeWithText("Main").assertIsDisplayed()
        onNodeWithText("Slice of Life").assertIsDisplayed()
    }
}
