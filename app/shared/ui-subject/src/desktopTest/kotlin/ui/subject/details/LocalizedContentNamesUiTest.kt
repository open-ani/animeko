/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.details

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import me.him188.ani.app.data.models.subject.CharacterInfo
import me.him188.ani.app.data.models.subject.CharacterRole
import me.him188.ani.app.data.models.subject.ContentLanguage
import me.him188.ani.app.data.models.subject.PersonInfo
import me.him188.ani.app.data.models.subject.PersonPosition
import me.him188.ani.app.data.models.subject.PersonType
import me.him188.ani.app.data.models.subject.RelatedCharacterInfo
import me.him188.ani.app.data.models.subject.RelatedPersonInfo
import me.him188.ani.app.data.models.subject.RelatedSubjectInfo
import me.him188.ani.app.data.models.subject.Tag
import me.him188.ani.app.data.models.subject.TestCoverImage
import me.him188.ani.app.data.models.subject.TestSubjectInfo
import me.him188.ani.app.ui.foundation.LocalContentLanguage
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.app.ui.subject.details.components.PersonCard
import me.him188.ani.app.ui.subject.details.components.RelatedSubjectCard
import me.him188.ani.app.ui.subject.details.components.SubjectDetailsHeader
import me.him188.ani.app.ui.subject.details.sections.EpisodeGridCell
import me.him188.ani.app.ui.subject.details.sections.SubjectTagsSection
import me.him188.ani.app.ui.subject.episode.list.createTestEpisodeListItem
import me.him188.ani.app.ui.subject.relations.SubjectRelationGraphScreen
import me.him188.ani.app.ui.subject.relations.SubjectRelationGraphUiState
import me.him188.ani.app.ui.subject.relations.TestSubjectRelationGraphs
import me.him188.ani.datasources.api.EpisodeSort
import me.him188.ani.datasources.api.topic.UnifiedCollectionType
import me.him188.ani.utils.platform.annotations.TestOnly
import kotlin.test.Test

/**
 * 条目详情/人物/剧集/关系图组件按界面语言显示内容名.
 *
 * 英文/其他语言显示原名 (条目再优先英文别名), Staff 职位/角色定位/公共标签显示英文;
 * 未提供 [LocalContentLanguage] 时保持中文界面行为.
 */
@OptIn(TestOnly::class)
class LocalizedContentNamesUiTest {
    // region English

    @Test
    fun `subject header shows english alias in english ui`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                CompositionLocalProvider(LocalContentLanguage provides ContentLanguage.ENGLISH) {
                    SubjectDetailsHeader(
                        info = TestSubjectInfo.copy(aliases = listOf("Bocchi the Rock!")),
                        coverImageUrl = TestCoverImage,
                        seasonTags = {},
                        collectionData = {},
                        collectionAction = {},
                        selectEpisodeButton = {},
                        rating = {},
                    )
                }
            }
        }

        onNodeWithText("Bocchi the Rock!", useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText("孤独摇滚！", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `person card shows english position and original person name in english ui`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                CompositionLocalProvider(LocalContentLanguage provides ContentLanguage.ENGLISH) {
                    PersonCard(
                        RelatedPersonInfo(
                            index = 0,
                            personInfo = testPerson,
                            position = PersonPosition.Director,
                        ),
                    )
                }
            }
        }

        onNodeWithText("Director", useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText("花江夏樹", useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText("导演", useUnmergedTree = true).assertDoesNotExist()
        onNodeWithText("花江夏树", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `character card shows english role and original character name in english ui`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                CompositionLocalProvider(LocalContentLanguage provides ContentLanguage.ENGLISH) {
                    PersonCard(
                        RelatedCharacterInfo(
                            index = 0,
                            character = testCharacter,
                            role = CharacterRole.MAIN,
                        ),
                    )
                }
            }
        }

        onNodeWithText("Main", useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText("竈門炭治郎", useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText("花江夏樹", useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText("主角", useUnmergedTree = true).assertDoesNotExist()
        onNodeWithText("灶门炭治郎", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `episode grid cell shows original episode name in english ui`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                CompositionLocalProvider(LocalContentLanguage provides ContentLanguage.ENGLISH) {
                    Column {
                        EpisodeGridCell(
                            item = testEpisode,
                            isPlaying = false,
                            onClick = {},
                            onLongClick = {},
                            modifier = Modifier,
                        )
                    }
                }
            }
        }

        onNodeWithText("Episode 13", useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText("第十三话", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `related subject card shows original subject name in english ui`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                CompositionLocalProvider(LocalContentLanguage provides ContentLanguage.ENGLISH) {
                    Column(Modifier.width(150.dp)) {
                        RelatedSubjectCard(testRelatedSubject, onClick = {})
                    }
                }
            }
        }

        onNodeWithText("鬼滅の刃", useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText("鬼灭之刃", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `tags show english canonical names in english ui`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                CompositionLocalProvider(LocalContentLanguage provides ContentLanguage.ENGLISH) {
                    SubjectTagsSection(listOf(Tag("百合", 500)), onClickTag = {})
                }
            }
        }

        onNodeWithText("Yuri", useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText("百合", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `relation graph shows original subject names in english ui`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                CompositionLocalProvider(LocalContentLanguage provides ContentLanguage.ENGLISH) {
                    SubjectRelationGraphScreen(
                        state = SubjectRelationGraphUiState(TestSubjectRelationGraphs.manyBranches(2), error = null),
                        onRetry = {},
                        onClickSubject = {},
                    )
                }
            }
        }

        onNodeWithText("OVA 2", useUnmergedTree = true).assertIsDisplayed()
        onAllNodesWithText("番外 2", useUnmergedTree = true).assertCountEquals(0)
    }

    // endregion

    // region Chinese (default)

    @Test
    fun `person card keeps chinese position and name by default`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                PersonCard(
                    RelatedPersonInfo(
                        index = 0,
                        personInfo = testPerson,
                        position = PersonPosition.Director,
                    ),
                )
            }
        }

        onNodeWithText("导演", useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText("花江夏树", useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText("Director", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `character card keeps chinese role and name by default`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                PersonCard(
                    RelatedCharacterInfo(
                        index = 0,
                        character = testCharacter,
                        role = CharacterRole.MAIN,
                    ),
                )
            }
        }

        onNodeWithText("主角", useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText("灶门炭治郎", useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText("花江夏树", useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText("Main", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `episode grid cell keeps chinese episode name by default`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                Column {
                    EpisodeGridCell(
                        item = testEpisode,
                        isPlaying = false,
                        onClick = {},
                        onLongClick = {},
                        modifier = Modifier,
                    )
                }
            }
        }

        onNodeWithText("第十三话", useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText("Episode 13", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `tags keep bangumi names by default`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                SubjectTagsSection(listOf(Tag("百合", 500)), onClickTag = {})
            }
        }

        onNodeWithText("百合", useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText("Yuri", useUnmergedTree = true).assertDoesNotExist()
    }

    // endregion

    private val testPerson: PersonInfo
        get() = PersonInfo(
            id = 1,
            name = "花江夏樹",
            type = PersonType.Individual,
            careers = emptyList(),
            imageLarge = "",
            imageMedium = "",
            summary = "",
            locked = false,
            nameCn = "花江夏树",
        )

    private val testCharacter: CharacterInfo
        get() = CharacterInfo(
            id = 2,
            name = "竈門炭治郎",
            nameCn = "灶门炭治郎",
            actors = listOf(testPerson),
            imageMedium = "",
            imageLarge = "",
        )

    private val testEpisode
        get() = createTestEpisodeListItem(
            sort = EpisodeSort(13),
            episodeId = 13,
            name = "Episode 13",
            nameCn = "第十三话",
            collectionType = UnifiedCollectionType.WISH,
            isBroadcast = true,
        )

    private val testRelatedSubject
        get() = RelatedSubjectInfo(
            subjectId = 3,
            relation = null,
            name = "鬼滅の刃",
            nameCn = "鬼灭之刃",
            image = null,
        )
}
