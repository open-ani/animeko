/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.lang

import androidx.compose.runtime.Composable
import me.him188.ani.app.data.models.danmaku.DanmakuQualityFilter
import org.jetbrains.compose.resources.stringResource

@Composable
fun danmakuQualityText(filter: DanmakuQualityFilter): String = stringResource(
    when (filter) {
        DanmakuQualityFilter.ALL -> Lang.danmaku_quality_all
        DanmakuQualityFilter.STANDARD -> Lang.danmaku_quality_standard
        DanmakuQualityFilter.HIGH_ONLY -> Lang.danmaku_quality_high_only
    },
)

@Composable
fun danmakuQualityDescription(filter: DanmakuQualityFilter): String = stringResource(
    when (filter) {
        DanmakuQualityFilter.ALL -> Lang.danmaku_quality_all_description
        DanmakuQualityFilter.STANDARD -> Lang.danmaku_quality_standard_description
        DanmakuQualityFilter.HIGH_ONLY -> Lang.danmaku_quality_high_only_description
    },
)
