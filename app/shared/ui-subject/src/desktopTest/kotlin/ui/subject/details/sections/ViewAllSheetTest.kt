/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.details.sections

import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.paging.compose.collectAsLazyPagingItems
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.boundsInNormalAndUnboundedDialogLayers
import me.him188.ani.app.ui.framework.hasPaneTitle
import me.him188.ani.app.ui.search.createTestPager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ViewAllSheetTest {
    /**
     * iOS 的弹窗图层有时用无限高度测量 sheet (#3724). "查看全部" 的网格是 LazyVerticalGrid, 不能因此闪退, sheet 仍在原来的位置.
     */
    @Test
    fun `sheet measures in an unbounded dialog layer`() {
        for (itemCount in listOf(3, 100)) {
            val (normal, unbounded) = boundsInNormalAndUnboundedDialogLayers(hasPaneTitle()) {
                ProvideCompositionLocalsForPreview {
                    ViewAllSheet(
                        title = "角色",
                        items = remember { createTestPager(List(itemCount) { "item $it" }) }.collectAsLazyPagingItems(),
                        onDismissRequest = {},
                    ) {
                        Text(it, Modifier.height(56.dp))
                    }
                }
            }
            assertTrue(normal.top >= 0.dp && normal.top < 768.dp, "itemCount=$itemCount normal=$normal")
            assertEquals(normal, unbounded, "itemCount=$itemCount")
        }
    }
}
