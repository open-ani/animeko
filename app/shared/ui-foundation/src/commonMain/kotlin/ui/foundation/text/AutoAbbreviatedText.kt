/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.foundation.text

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 宽度不足时自动改用短文案的单行文本.
 *
 * 宽屏保持完整文案 [fullText], 只有实际放不下时才换成短文案 [compactText]. 是否放得下按实际排版宽度
 * (由 [rememberTextMeasurer] 测量) 与父布局给出的最大宽度比较, 而不是固定的宽度阈值, 因此宽屏上不会
 * 无谓地丢掉完整文案.
 *
 * [reservedWidth] 用于按钮内边距等无法从 constraints 得到的占用: 判断是否放得下时, 会在完整文本宽度
 * 之外额外预留这么多宽度.
 *
 * @param modifier 作用在容纳文本的容器上, 例如用它限制文本最大宽度或增加 padding
 * @param textModifier 作用在 [Text] 上
 * @param maxLines 文本最大行数, 默认单行
 * @param reservedWidth 除文本外还需预留的宽度, 见上文
 */
@Composable
fun AutoAbbreviatedText(
    fullText: String,
    compactText: String,
    modifier: Modifier = Modifier,
    textModifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    maxLines: Int = 1,
    softWrap: Boolean = false,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    reservedWidth: Dp = 0.dp,
) {
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current

    // 完整文本的宽度只取决于文案与字体, 与布局约束无关, 因此缓存起来.
    val fullTextWidth = remember(fullText, style, maxLines, softWrap, textMeasurer) {
        textMeasurer.measure(
            text = fullText,
            style = style,
            maxLines = maxLines,
            softWrap = softWrap,
        ).size.width
    }

    BoxWithConstraints(modifier) {
        // 父布局宽度无界 (例如在可滚动容器里) 时总是使用完整文案.
        val isCramped = constraints.maxWidth != Constraints.Infinity &&
                fullTextWidth + with(density) { reservedWidth.toPx() } > constraints.maxWidth

        Text(
            text = if (isCramped) compactText else fullText,
            modifier = textModifier,
            style = style,
            maxLines = maxLines,
            softWrap = softWrap,
            overflow = overflow,
        )
    }
}
