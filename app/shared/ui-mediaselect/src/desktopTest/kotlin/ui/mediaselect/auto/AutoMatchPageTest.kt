/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.mediaselect.auto

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.app.ui.mediafetch.rememberTestMediaSelectorState
import me.him188.ani.utils.platform.annotations.TestOnly
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(TestOnly::class)
class AutoMatchPageTest {
    /**
     * iOS 的弹窗图层有时用无限高度测量 ModalBottomSheet, sheet 里的 Column 把无限的最大高度传给自动匹配页 (#3724).
     * 这里用 `wrapContentHeight(unbounded = true)` 给出同样的约束, 结构与播放页选源 sheet 相同: Column { 顶栏; AutoMatchPage }.
     */
    @Test
    fun `scrollable page measures when the parent gives unbounded height`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                Column(Modifier.fillMaxWidth().wrapContentHeight(unbounded = true)) {
                    AutoMatchPage(
                        rememberTestMediaSelectorState(),
                        onClickItem = {},
                        onRestartSource = {},
                        onRequestManualSearch = {},
                        modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth(),
                        scrollable = true,
                    )
                }
            }
        }

        // 滚动区域以窗口高度为上限, 大小的细节见 LimitUnboundedSizeToWindowTest.
        val page = onNodeWithTag(AutoMatchPageTestTags.ROOT).getUnclippedBoundsInRoot()
        val window = onRoot().getUnclippedBoundsInRoot()
        assertTrue(page.height > 0.dp, "page=$page window=$window")
    }
}
