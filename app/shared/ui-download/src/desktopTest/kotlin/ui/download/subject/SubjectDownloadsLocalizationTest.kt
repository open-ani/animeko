/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.download.subject

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.onNodeWithText
import kotlin.test.Test
import kotlinx.coroutines.runBlocking
import me.him188.ani.app.data.models.preference.SubjectAppearanceSettings
import me.him188.ani.app.data.models.subject.ContentLanguage
import me.him188.ani.app.data.models.subject.SubjectInfo
import me.him188.ani.app.ui.download.components.rememberDownloadSelectionState
import me.him188.ani.app.ui.foundation.LocalContentLanguage
import me.him188.ani.app.ui.foundation.LocalSubjectAppearanceSettings
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.cache_management_episode_label
import me.him188.ani.app.ui.mediafetch.createTestMediaSourceInfoProvider
import me.him188.ani.datasources.api.EpisodeSort
import me.him188.ani.datasources.api.topic.UnifiedCollectionType
import me.him188.ani.utils.platform.annotations.TestOnly
import org.jetbrains.compose.resources.getString

@OptIn(TestOnly::class)
class SubjectDownloadsLocalizationTest {
    private val episode = EpisodeDownloadItem(
        episodeId = 1,
        sort = EpisodeSort(1),
        title = "启程的早晨",
        watchStatus = UnifiedCollectionType.DOING,
        hasPublished = true,
        originalTitle = "旅立ちの朝",
    )

    private val subjectInfo = SubjectInfo.createPlaceholder(
        subjectId = 1,
        name = "葬送のフリーレン",
        image = "",
        nameCn = "葬送的芙莉莲",
    ).copy(aliases = listOf("Frieren: Beyond Journey's End"))

    private fun state() = SubjectDownloadsUiState(
        title = "葬送的芙莉莲",
        items = buildSubjectDownloadItems(listOf(episode), emptyList()),
        downloads = emptyList(),
        totalEpisodes = 1,
        episodesLoading = false,
        downloadsLoading = false,
        subjectInfo = subjectInfo,
    )

    @Test
    fun `english interface shows the english subject name and the original episode name`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                CompositionLocalProvider(LocalContentLanguage provides ContentLanguage.ENGLISH) {
                    SubjectDownloadsPage(
                        state = state(),
                        selection = rememberDownloadSelectionState(),
                        actions = SubjectDownloadActions.None,
                        sourceInfoProvider = createTestMediaSourceInfoProvider(),
                        onPlay = {},
                        onViewDetail = null,
                    )
                }
            }
        }
        onNodeWithText("Frieren: Beyond Journey's End").assertExists()
        onNodeWithText(
            runBlocking { getString(Lang.cache_management_episode_label, episode.sort, "旅立ちの朝") },
        ).assertExists()
    }

    @Test
    fun `chinese interface keeps the chinese subject name and episode name`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                SubjectDownloadsPage(
                    state = state(),
                    selection = rememberDownloadSelectionState(),
                    actions = SubjectDownloadActions.None,
                    sourceInfoProvider = createTestMediaSourceInfoProvider(),
                    onPlay = {},
                    onViewDetail = null,
                )
            }
        }
        onNodeWithText("葬送的芙莉莲").assertExists()
        onNodeWithText(
            runBlocking { getString(Lang.cache_management_episode_label, episode.sort, "启程的早晨") },
        ).assertExists()
    }

    @Test
    fun `original title setting shows the original names in chinese interface`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                CompositionLocalProvider(
                    LocalSubjectAppearanceSettings provides SubjectAppearanceSettings(useOriginalTitle = true),
                ) {
                    SubjectDownloadsPage(
                        state = state(),
                        selection = rememberDownloadSelectionState(),
                        actions = SubjectDownloadActions.None,
                        sourceInfoProvider = createTestMediaSourceInfoProvider(),
                        onPlay = {},
                        onViewDetail = null,
                    )
                }
            }
        }
        onNodeWithText("葬送のフリーレン").assertExists()
        onNodeWithText(
            runBlocking { getString(Lang.cache_management_episode_label, episode.sort, "旅立ちの朝") },
        ).assertExists()
    }
}
