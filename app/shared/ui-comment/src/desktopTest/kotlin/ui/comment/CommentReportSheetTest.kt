/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.comment

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.hasText
import androidx.compose.ui.unit.dp
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.boundsInNormalAndUnboundedDialogLayers
import me.him188.ani.app.ui.framework.hasPaneTitle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * iOS 的弹窗图层有时用无限高度测量内容 (#3724). 举报弹层的内容是 verticalScroll 的 Column, 两种形态都不能因此闪退,
 * 并且与平常摆在同一个位置.
 */
class CommentReportSheetTest {
    @Composable
    private fun Sheet() {
        ProvideCompositionLocalsForPreview {
            CommentReportSheet(snapshotText = SNAPSHOT, onSubmit = { _, _ -> }, onDismissRequest = {})
        }
    }

    @Test
    fun `bottom sheet on compact width measures in an unbounded dialog layer`() {
        val (normal, unbounded) = boundsInNormalAndUnboundedDialogLayers(
            hasPaneTitle(),
            windowSize = Size(400f, 800f),
        ) { Sheet() }
        assertTrue(normal.top >= 0.dp && normal.top < 800.dp, "normal=$normal")
        assertEquals(normal, unbounded)
    }

    @Test
    fun `dialog on wide windows measures in an unbounded dialog layer`() {
        val (normal, unbounded) = boundsInNormalAndUnboundedDialogLayers(hasText(SNAPSHOT)) { Sheet() }
        assertEquals(normal, unbounded)
    }

    private companion object {
        const val SNAPSHOT = "Him188：这一集的作画真好"
    }
}
