/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.tv.ui.foundation.widgets

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text

@Composable
fun TvOptionRow(
    title: String,
    value: String = "",
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    checked: Boolean? = null,
    toggleRole: Role = Role.Switch,
    supportingText: String? = null,
    icon: ImageVector? = null,
    valueIcon: ImageVector? = null,
    adjustable: Boolean = false,
    filled: Boolean = false,
    compact: Boolean = false,
    leadingContent: (@Composable () -> Unit)? = null,
    trailingIcon: ImageVector? = null,
    showSelectionIndicator: Boolean = true,
    wrapValue: Boolean = false,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick, enabled = enabled,
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .fillMaxWidth()
            .semantics {
                this.selected = selected
                if (checked != null) {
                    role = toggleRole
                    toggleableState = if (checked) ToggleableState.On else ToggleableState.Off
                }
            },
        colors = tvOptionSurfaceColors(selected, filled, focused),
        shape = ClickableSurfaceDefaults.shape(TvOptionDefaults.ItemShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        BoxWithConstraints {
            val valueMaxWidth = maxWidth * .4f
            Row(
                Modifier
                    .heightIn(min = if (compact) 36.dp else 48.dp)
                    .padding(horizontal = 16.dp, vertical = if (compact) 8.dp else 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (leadingContent != null) leadingContent()
                else icon?.let { Icon(it, null, Modifier.size(20.dp)) }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    if (wrapValue) {
                        // 档位和箭头一起换行，说明可使用完整行宽。
                        FlowRow(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                title,
                                Modifier.align(Alignment.CenterVertically).padding(end = 12.dp),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            TvOptionValue(value, valueIcon, adjustable, Modifier.align(Alignment.CenterVertically))
                        }
                    } else {
                        Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    supportingText?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalContentColor.current.copy(alpha = .7f),
                        )
                    }
                }
                if (!wrapValue && (value.isNotEmpty() || adjustable || valueIcon != null)) {
                    TvOptionValue(value, valueIcon, adjustable, Modifier.widthIn(max = valueMaxWidth))
                }
                if (selected && checked == null && showSelectionIndicator) Icon(Icons.Rounded.Check, null, Modifier.size(20.dp))
                trailingIcon?.let { Icon(it, null, Modifier.size(20.dp)) }
                if (checked != null && toggleRole == Role.Checkbox) {
                    Icon(if (checked) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank, null, Modifier.size(24.dp))
                } else if (checked != null) {
                    val color = LocalContentColor.current
                    Canvas(Modifier.size(36.dp, 20.dp)) {
                        drawRoundRect(
                            color.copy(alpha = if (checked) .45f else .18f),
                            cornerRadius = CornerRadius(size.height / 2),
                        )
                        drawCircle(
                            color,
                            radius = size.height / 2 - 3.dp.toPx(),
                            center = Offset(
                                if (checked) size.width - size.height / 2 else size.height / 2,
                                size.height / 2,
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TvOptionValue(value: String, icon: ImageVector?, adjustable: Boolean, modifier: Modifier) {
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        icon?.let { Icon(it, null, Modifier.size(20.dp)) }
        if (adjustable) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, null, Modifier.size(16.dp))
        if (value.isNotEmpty()) Text(
            value, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        if (adjustable) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(16.dp))
    }
}
