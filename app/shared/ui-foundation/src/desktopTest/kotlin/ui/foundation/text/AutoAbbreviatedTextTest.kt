/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.foundation.text

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 覆盖 [AutoAbbreviatedText] 的宽度判断: 窄宽度用短文案, 宽宽度与无界宽度保持完整文案.
 */
class AutoAbbreviatedTextTest {
    private val fullText = "Continue watching 02"
    private val compactText = "Resume 02"

    private fun ComposeUiTest.hasText(text: String): Boolean =
        onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `narrow width shows the compact text`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                Box(Modifier.width(120.dp)) {
                    AutoAbbreviatedText(fullText, compactText)
                }
            }
        }

        assertTrue(hasText(compactText), "the compact text should be shown when the width is narrow")
        assertFalse(hasText(fullText), "the full text does not fit and should not be composed")
    }

    @Test
    fun `wide width keeps the full text`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                Box(Modifier.width(640.dp)) {
                    AutoAbbreviatedText(fullText, compactText)
                }
            }
        }

        assertTrue(hasText(fullText), "the full text should be kept when the width is wide")
        assertFalse(hasText(compactText), "the compact text should not be used when the full text fits")
    }

    @Test
    fun `unbounded width keeps the full text`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                // 横向滚动容器给子项无界的 maxWidth, 此时无法判断是否放得下, 应保持完整文案.
                Box(Modifier.horizontalScroll(rememberScrollState())) {
                    AutoAbbreviatedText(fullText, compactText)
                }
            }
        }

        assertTrue(hasText(fullText), "the full text should be kept when the width is unbounded")
        assertFalse(hasText(compactText), "the compact text should not be used when the width is unbounded")
    }

    @Test
    fun `reserved width forces the compact text`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                Box(Modifier.width(200.dp)) {
                    AutoAbbreviatedText(fullText, compactText, reservedWidth = 200.dp)
                }
            }
        }

        assertTrue(hasText(compactText), "the reserved width should be counted when deciding whether the full text fits")
        assertFalse(hasText(fullText), "the full text should not be composed when the reserved width exceeds the constraints")
    }

    @Test
    fun `identical compact and full texts render exactly one text`() = runAniComposeUiTest {
        val chineseText = "开始观看"
        setContent {
            ProvideCompositionLocalsForPreview {
                Box(Modifier.width(24.dp)) {
                    AutoAbbreviatedText(chineseText, chineseText)
                }
            }
        }

        assertEquals(
            1,
            onAllNodesWithText(chineseText, substring = true).fetchSemanticsNodes().size,
            "identical full and compact texts should still compose a single text",
        )
    }
}
