/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

@file:OptIn(TestOnly::class)

package me.him188.ani.app.ui.exploration.followed

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.itemContentType
import androidx.paging.compose.itemKey
import me.him188.ani.app.data.models.preference.NsfwMode
import me.him188.ani.app.data.models.subject.FollowedSubjectInfo
import me.him188.ani.app.data.models.subject.ContentLanguage
import me.him188.ani.app.data.models.subject.TestFollowedSubjectInfos
import me.him188.ani.app.data.models.subject.listCoverUrl
import me.him188.ani.app.data.models.subject.hasNewEpisodeToPlay
import me.him188.ani.app.data.models.subject.subjectInfo
import me.him188.ani.app.ui.external.placeholder.placeholder
import me.him188.ani.app.ui.foundation.AsyncImage
import me.him188.ani.app.ui.foundation.LocalContentLanguage
import me.him188.ani.app.ui.foundation.localizedDisplayName
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.foundation.layout.BasicCarouselItem
import me.him188.ani.app.ui.foundation.layout.CarouselItemDefaults
import me.him188.ani.app.ui.foundation.layout.currentWindowAdaptiveInfo1
import me.him188.ani.app.ui.foundation.layout.isHeightAtLeastMedium
import me.him188.ani.app.ui.foundation.layout.isWidthAtLeastExpanded
import me.him188.ani.app.ui.foundation.layout.isWidthAtLeastMedium
import me.him188.ani.app.ui.foundation.layout.minimumHairlineSize
import me.him188.ani.app.ui.foundation.stateOf
import me.him188.ani.app.ui.foundation.text.AutoAbbreviatedText
import me.him188.ani.app.ui.foundation.widgets.NsfwMask
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.exploration_followed_collect_as_to_show_here
import me.him188.ani.app.ui.lang.subject_collection_doing
import me.him188.ani.app.ui.search.LoadErrorCard
import me.him188.ani.app.ui.search.LoadErrorCardLayout
import me.him188.ani.app.ui.search.LoadErrorCardRole
import me.him188.ani.app.ui.search.isFinishedAndEmpty
import me.him188.ani.app.ui.search.isLoadingFirstPage
import me.him188.ani.app.ui.search.rememberLoadErrorState
import me.him188.ani.app.ui.search.rememberTestLazyPagingItems
import me.him188.ani.app.ui.subject.SubjectProgressState
import me.him188.ani.app.ui.subject.rememberSubjectStatusStrings
import me.him188.ani.utils.platform.annotations.TestOnly
import org.jetbrains.compose.resources.stringResource

// https://www.figma.com/design/LET1n9mmDa6npDTIlUuJjU/Animeko?node-id=62-4581&node-type=frame&t=Evw0PwXZHXQNgEm3-0
@Composable
fun FollowedSubjectsLazyRow(
    items: LazyPagingItems<FollowedSubjectInfo>, // null means placeholder
//    items: List<FollowedSubjectInfo?>, // null means placeholder
    onClick: (FollowedSubjectInfo) -> Unit,
    onPlay: (FollowedSubjectInfo) -> Unit,
    modifier: Modifier = Modifier,
    layoutParameters: FollowedSubjectsLayoutParameters = FollowedSubjectsDefaults.layoutParameters(
        currentWindowAdaptiveInfo1(),
    ),
    lazyListState: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    verticalAlignment: Alignment.Vertical = Alignment.Top,
) {
    LazyRow(
        modifier,
        lazyListState,
        contentPadding,
        horizontalArrangement = layoutParameters.horizontalArrangement,
        verticalAlignment = verticalAlignment,
    ) {
//        itemsIndexed(
//            items,
//            key = { index, item -> item?.subjectInfo?.subjectId ?: -index },
//            contentType = { _, item -> item?.subjectProgressInfo?.hasNewEpisodeToPlay == true },
//        ) { _, item ->
        when {
            items.isLoadingFirstPage -> {
                // placeholders
                items(8) {
                    FollowedSubjectItem(
                        null,
                        onClick = { },
                        onPlay = { },
                        layoutParameters.imageSize,
                        layoutParameters.shape,
                    )
                }
            }

            items.loadState.hasError -> {
                item {
                    Box(Modifier.minimumHairlineSize()) {
                        val problem by items.rememberLoadErrorState()
                        LoadErrorCard(problem, { items.retry() })
                    }
                }
            }

            items.isFinishedAndEmpty -> {
                item {
                    val followedHintText = stringResource(
                        Lang.exploration_followed_collect_as_to_show_here,
                        stringResource(Lang.subject_collection_doing),
                    )
                    Box(Modifier.minimumHairlineSize()) {
                        LoadErrorCardLayout(
                            LoadErrorCardRole.Unimportant,
                            content = {
                                ListItem(
                                    headlineContent = { Text(followedHintText) },
                                    colors = listItemColors,
                                )
                            },
                        )
                    }
                }
            }
        }
        items(
            items.itemCount,
            key = items.itemKey { "FollowedSubjectsLazyRow-" + it.subjectInfo.subjectId },
            contentType = items.itemContentType { it.subjectProgressInfo.hasNewEpisodeToPlay },
        ) { index ->
            val item = items[index]
            var subjectNsfwType: NsfwMode by rememberSaveable(item) {
                mutableStateOf(
                    item?.nsfwMode ?: NsfwMode.DISPLAY, // null 表示 placeholder, 不应该 blur
                )
            }

            NsfwMask(
                subjectNsfwType,
                onTemporarilyDisplay = { subjectNsfwType = NsfwMode.DISPLAY },
                shape = layoutParameters.shape,
            ) {
                FollowedSubjectItem(
                    item,
                    onClick = { item?.let { onClick(it) } },
                    onPlay = { item?.let { onPlay(it) } },
                    layoutParameters.imageSize,
                    layoutParameters.shape,
                )
            }
        }
    }
}

@Composable
private fun FollowedSubjectItem(
    item: FollowedSubjectInfo?, // null for placeholder
    onClick: () -> Unit,
    onPlay: () -> Unit,
    imageSize: DpSize,
    shape: Shape,
    modifier: Modifier = Modifier,
) {
    val language = LocalContentLanguage.current
    // 英文界面只对主标题做细微调整, 其他语言保持原版式.
    val englishLayout = language == ContentLanguage.ENGLISH
    BasicCarouselItem(
        label = {
            if (englishLayout) {
                // 主标题略微上移, 避开右下角播放按钮; 副标题位置不变.
                Box(Modifier.offset(y = ContinueWatchingTitleOffset)) {
                    CarouselItemDefaults.Text(item?.subjectInfo?.localizedDisplayName() ?: "")
                }
            } else {
                CarouselItemDefaults.Text(item?.subjectInfo?.localizedDisplayName() ?: "")
            }
        },
        // 英文界面文字整体左移, 其他语言保持原内边距.
        contentPadding = if (englishLayout) {
            PaddingValues(start = 8.dp, top = 16.dp, end = 8.dp, bottom = 16.dp)
        } else {
            PaddingValues(16.dp)
        },
        modifier = modifier.placeholder(item == null, shape = shape),
        supportingText = {
            if (item != null) {
                val strings = rememberSubjectStatusStrings()
                val airingState = remember(item) {
                    SubjectProgressState(stateOf(item.subjectProgressInfo))
                }
                if (englishLayout) {
                    // 英文状态文案较宽, 放不下时使用短文案, 并为右下角播放按钮预留宽度.
                    AutoAbbreviatedText(
                        fullText = airingState.buttonText(strings),
                        compactText = airingState.buttonText(strings, compact = true),
                        modifier = if (item.subjectProgressInfo.hasNewEpisodeToPlay) {
                            Modifier.padding(end = 36.dp)
                        } else {
                            Modifier
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Text(
                        airingState.buttonText(strings),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        maskShape = shape,
        overlay = {
            if (item?.subjectProgressInfo?.hasNewEpisodeToPlay == true) {
                FilledTonalIconButton(
                    onClick = { onPlay() },
                    modifier = Modifier.align(Alignment.BottomEnd),
                ) {
                    Icon(Icons.Rounded.PlayArrow, null, Modifier.size(24.dp))
                }
            }
        },
    ) {
        if (item != null) {
            val image = @Composable {
                AsyncImage(
                    item.subjectInfo.listCoverUrl,
                    modifier = Modifier.size(imageSize),
                    contentDescription = item.subjectInfo.localizedDisplayName(),
                    contentScale = ContentScale.Crop,
                )
            }
            Surface({ onClick() }, content = image)
        } else {
            Box(Modifier.size(imageSize))
        }
    }
}

/** 英文界面 Continue Watching 卡片主标题相对基准位置上移的距离. */
private val ContinueWatchingTitleOffset = (-4).dp
@Immutable
data class FollowedSubjectsLayoutParameters(
    val imageSize: DpSize,
    val horizontalArrangement: Arrangement.Horizontal,
    val shape: Shape,
)

@Stable
object FollowedSubjectsDefaults {
    @Composable
    fun layoutParameters(windowAdaptiveInfo: WindowAdaptiveInfo = currentWindowAdaptiveInfo1()): FollowedSubjectsLayoutParameters {
        val windowSizeClass = windowAdaptiveInfo.windowSizeClass
        return FollowedSubjectsLayoutParameters(
            imageSize = imageSize(windowAdaptiveInfo),
            horizontalArrangement = when {
                windowSizeClass.isWidthAtLeastExpanded -> Arrangement.spacedBy(16.dp)
                windowSizeClass.isWidthAtLeastMedium -> Arrangement.spacedBy(12.dp)
                else -> Arrangement.spacedBy(8.dp)
            },
            shape = MaterialTheme.shapes.large,
        )
    }

    private fun imageSize(windowAdaptiveInfo: WindowAdaptiveInfo): DpSize {
        val windowSizeClass = windowAdaptiveInfo.windowSizeClass
        val baseSize = when {
            windowSizeClass.isHeightAtLeastMedium && windowSizeClass.isWidthAtLeastExpanded -> 160.dp
            windowSizeClass.isHeightAtLeastMedium && windowSizeClass.isWidthAtLeastMedium -> 140.dp
            else -> 120.dp
        }
        return DpSize(baseSize, (baseSize) / 9 * 16)
    }
}

@Composable
@PreviewLightDark
fun PreviewFollowedSubjectsLazyRow() = ProvideCompositionLocalsForPreview {
    Surface(color = MaterialTheme.colorScheme.surface) {
        FollowedSubjectsLazyRow(
            items = rememberTestLazyPagingItems(TestFollowedSubjectInfos),
            onClick = {},
            onPlay = {},
        )
    }
}
