/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.collection.progress

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import me.him188.ani.app.data.models.subject.ContentLanguage
import me.him188.ani.app.ui.foundation.LocalContentLanguage
import me.him188.ani.app.ui.subject.SubjectProgressState
import me.him188.ani.app.ui.subject.rememberSubjectStatusStrings


/**
 * 显示条目的当前观看进度或推荐观看下一集.
 *
 * 在追番中的每个卡片的右下角.
 *
 * 按钮宽度不足时使用短文案, 宽屏保持完整文案. 内容内边距比 M3 默认值小, 让追番卡片底部
 * 的按钮在窄屏上也能完整显示进度文案.
 */
@Composable
fun SubjectProgressButton(
    state: SubjectProgressState,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = rememberSubjectStatusStrings()
    val textStyle = MaterialTheme.typography.labelLarge
    val textMeasurer = rememberTextMeasurer()
    val layoutDirection = LocalLayoutDirection.current
    val density = LocalDensity.current
    // 英文界面使用更小的内容内边距, 为窄卡片里的进度文案留出宽度; 其他语言保持 M3 默认值.
    val contentPadding = if (LocalContentLanguage.current == ContentLanguage.ENGLISH) {
        EnglishProgressButtonContentPadding
    } else {
        ButtonDefaults.ContentPadding
    }
    val fullText = state.buttonText(strings)
    val compactText = state.buttonText(strings, compact = true)

    // 完整文本的宽度只取决于文案与字体, 与布局约束无关, 因此缓存起来.
    val fullTextWidth = remember(fullText, textStyle, textMeasurer) {
        textMeasurer.measure(
            text = fullText,
            style = textStyle,
            maxLines = 1,
            softWrap = false,
        ).size.width
    }

    BoxWithConstraints {
        // Button 的内容区宽度 = 父布局给出的可用宽度 - Button 左右内容内边距.
        val horizontalContentPadding = contentPadding.run {
            calculateStartPadding(layoutDirection) + calculateEndPadding(layoutDirection)
        }
        val availableTextWidth = constraints.maxWidth - with(density) { horizontalContentPadding.toPx() }
        // 父约束无界时无法判断, 总是使用完整文案.
        val isCramped = constraints.maxWidth != Constraints.Infinity && fullTextWidth > availableTextWidth
        val text = if (isCramped) compactText else fullText

        Crossfade(state.buttonIsPrimary) { isPrimary ->
            val content: @Composable RowScope.() -> Unit = {
                Text(
                    text = text,
                    softWrap = false,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = textStyle,
                )
            }
            if (isPrimary) {
                Button(
                    onClick = onPlay,
                    modifier = modifier,
                    contentPadding = contentPadding,
                    content = content,
                )
            } else {
                FilledTonalButton(
                    onClick = onPlay,
                    modifier = modifier,
                    contentPadding = contentPadding,
                    content = content,
                )
            }
        }
    }
}

/** 英文界面的按钮内容内边距. 比 M3 默认的 24dp 小, 为窄卡片里的进度文案留出宽度. */
private val EnglishProgressButtonContentPadding = PaddingValues(horizontal = 12.dp)
