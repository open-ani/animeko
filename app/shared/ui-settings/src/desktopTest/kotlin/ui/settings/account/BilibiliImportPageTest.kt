/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.settings.account

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.google.zxing.BinaryBitmap
import com.google.zxing.LuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import me.him188.ani.app.data.models.subject.createTestSubjectCollection
import me.him188.ani.app.domain.bilibili.BilibiliFollow
import me.him188.ani.app.domain.bilibili.BilibiliFollowStatus
import me.him188.ani.app.domain.bilibili.BilibiliImportChange
import me.him188.ani.app.domain.bilibili.BilibiliImportEntry
import me.him188.ani.app.domain.bilibili.BilibiliLoginQrCode
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.AniComposeUiTest
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.datasources.api.topic.UnifiedCollectionType
import kotlin.test.Test
import kotlin.test.assertEquals

class BilibiliImportPageTest {
    private class Callbacks {
        var startLogin = 0
        var confirm = 0
        var reset = 0
    }

    private fun follow(mediaId: Long, title: String, status: BilibiliFollowStatus, progress: String = "") =
        BilibiliFollow(mediaId, mediaId, title, status, progress, null, null)

    private fun AniComposeUiTest.render(
        state: BilibiliImportUiState,
        callbacks: Callbacks,
        canOpenBilibiliApp: Boolean = false,
    ) {
        setContent {
            ProvideCompositionLocalsForPreview {
                BilibiliImportPageImpl(
                    state,
                    onStartLogin = { callbacks.startLogin++ },
                    onConfirmImport = { callbacks.confirm++ },
                    onReset = { callbacks.reset++ },
                    canOpenBilibiliApp = canOpenBilibiliApp,
                )
            }
        }
    }

    @Test
    fun `intro starts the login`() = runAniComposeUiTest {
        val callbacks = Callbacks()
        render(BilibiliImportUiState.Intro, callbacks)

        onNodeWithTag("bilibiliImportStart").assertIsDisplayed().performClick()
        waitForIdle()
        assertEquals(1, callbacks.startLogin)
    }

    @Test
    fun `login shows the qr code until it expires`() = runAniComposeUiTest {
        val callbacks = Callbacks()
        val qrCode = BilibiliLoginQrCode("https://account.bilibili.com/h5/account-h5/auth/scan-web?qrcode_key=k", "k")
        var state: BilibiliImportUiState by mutableStateOf(
            BilibiliImportUiState.LoggingIn(qrCode, BilibiliImportUiState.QrStatus.WAITING_FOR_SCAN),
        )
        setContent {
            ProvideCompositionLocalsForPreview {
                BilibiliImportPageImpl(state, { callbacks.startLogin++ }, {}, { callbacks.reset++ }, canOpenBilibiliApp = true)
            }
        }
        onNodeWithTag("bilibiliImportQrCode").assertIsDisplayed()
        onNodeWithTag("bilibiliImportOpenApp").assertIsDisplayed()

        state = BilibiliImportUiState.LoggingIn(qrCode, BilibiliImportUiState.QrStatus.EXPIRED)
        waitForIdle()
        onNodeWithTag("bilibiliImportQrCode").assertDoesNotExist()
        onNodeWithTag("bilibiliImportOpenApp").assertDoesNotExist()
    }

    @Test
    fun `preview lists the changes and confirms`() = runAniComposeUiTest {
        val callbacks = Callbacks()
        val subject = createTestSubjectCollection(1, emptyList(), UnifiedCollectionType.NOT_COLLECTED)
        render(
            BilibiliImportUiState.Preview(
                listOf(
                    BilibiliImportEntry.Matched(
                        follow(10, "番剧甲", BilibiliFollowStatus.DOING, "看到第3话"),
                        subject,
                        BilibiliImportChange(UnifiedCollectionType.DOING, listOf(1, 2)),
                    ),
                    BilibiliImportEntry.Matched(
                        follow(11, "番剧乙", BilibiliFollowStatus.WISH),
                        subject.copy(subjectInfo = subject.subjectInfo.copy(subjectId = 2)),
                        BilibiliImportChange.None,
                    ),
                    BilibiliImportEntry.Unmatched(follow(12, "番剧丙", BilibiliFollowStatus.DONE)),
                ),
            ),
            callbacks,
        )

        onNodeWithText("番剧甲", useUnmergedTree = true).assertExists()
        onNodeWithText("番剧丙", useUnmergedTree = true).assertExists()
        onNodeWithTag("bilibiliImportConfirm").assertIsDisplayed().performClick()
        waitForIdle()
        assertEquals(1, callbacks.confirm)
    }

    @Test
    fun `preview without changes cannot be confirmed`() = runAniComposeUiTest {
        val callbacks = Callbacks()
        render(
            BilibiliImportUiState.Preview(listOf(BilibiliImportEntry.Unmatched(follow(12, "番剧丙", BilibiliFollowStatus.DONE)))),
            callbacks,
        )
        onNodeWithTag("bilibiliImportConfirm").assertDoesNotExist()
    }

    @Test
    fun `qr code can be decoded`() {
        val content = "https://account.bilibili.com/h5/account-h5/auth/scan-web?navhide=1&callback=close&qrcode_key=0123456789abcdef0123456789abcdef&from="
        val modules = encodeQrModules(content)
        val scale = 4
        val quiet = 4
        val size = (modules.size + quiet * 2) * scale
        val pixels = ByteArray(size * size) { i ->
            val x = (i % size) / scale - quiet
            val y = (i / size) / scale - quiet
            val dark = x in modules.indices && y in modules.indices && modules[y][x]
            if (dark) 0 else 255.toByte()
        }
        val source = object : LuminanceSource(size, size) {
            override fun getRow(y: Int, row: ByteArray?): ByteArray = pixels.copyOfRange(y * size, (y + 1) * size)
            override fun getMatrix(): ByteArray = pixels
        }
        assertEquals(content, QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text)
    }
}
