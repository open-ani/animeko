/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode.video.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.him188.ani.app.data.models.danmaku.DanmakuQualityFilter
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.danmakuQualityDescription
import me.him188.ani.app.ui.lang.danmakuQualityText
import me.him188.ani.app.ui.lang.danmaku_quality
import me.him188.ani.app.ui.lang.danmaku_quality_scope
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun DanmakuQualityButtons(
    selected: DanmakuQualityFilter?,
    onSelect: (DanmakuQualityFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    val labels = DanmakuQualityFilter.entries.map { danmakuQualityText(it) }
    val textStyle = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp)
    val measurer = rememberTextMeasurer()
    val colors = MaterialTheme.colorScheme
    val spacing = 6.dp
    val iconSize = 16.dp
    val iconGap = 4.dp
    val inset = 6.dp
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(Lang.danmaku_quality), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(Lang.danmaku_quality_scope),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterVertically),
            )
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // 每个档位均为勾选图标留出宽度，切换选项时布局保持稳定。
            val widths = with(LocalDensity.current) {
                labels.map { label ->
                    val textWidth = measurer.measure(label, textStyle).size.width.toDp()
                    (textWidth + iconSize + iconGap + inset * 2).coerceAtLeast(48.dp)
                }
            }
            val available = maxWidth - spacing * (labels.size - 1)
            val remaining = available - widths.reduce { a, b -> a + b }
            val fits = remaining >= 0.dp
            val equalWidth = widths.max() * labels.size <= available
            FlowRow(
                Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(spacing),
                maxItemsInEachRow = if (fits) labels.size else 1,
            ) {
                DanmakuQualityFilter.entries.forEachIndexed { index, filter ->
                    val checked = selected == filter
                    val weight = if (!fits || equalWidth) 1f else (widths[index] + remaining / labels.size).value
                    Box(
                        Modifier.weight(weight)
                            .heightIn(min = 48.dp)
                            .testTag("danmaku-quality-${filter.name}")
                            // 已勾选的档位可能仍是上次写入的回显，用户可以在新值到达前切回它。
                            .selectable(checked, role = Role.RadioButton) { onSelect(filter) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (checked) colors.primary else colors.surfaceContainerHighest,
                            contentColor = if (checked) colors.onPrimary else colors.onSurfaceVariant,
                        ) {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 32.dp).padding(horizontal = inset),
                                horizontalArrangement = Arrangement.spacedBy(iconGap, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (checked) Icon(Icons.Rounded.Check, contentDescription = null, Modifier.size(iconSize))
                                Text(labels[index], style = textStyle)
                            }
                        }
                    }
                }
            }
        }
        if (selected != null) {
            Text(
                danmakuQualityDescription(selected),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}
