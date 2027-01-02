/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.NativeClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.foundation.getClipEntryText
import me.him188.ani.app.ui.framework.doesNotExist
import me.him188.ani.app.ui.framework.exists
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.episode_player_unavailable_directory
import me.him188.ani.app.ui.lang.episode_player_unavailable_error_code
import me.him188.ani.app.ui.lang.episode_player_unavailable_exception
import me.him188.ani.app.ui.lang.episode_player_unavailable_failed_file
import me.him188.ani.app.ui.lang.episode_player_unavailable_failed_file_or_dependency
import me.him188.ani.app.ui.lang.episode_player_unavailable_missing_files
import me.him188.ani.app.videoplayer.player.PlayerRuntimeFailure
import me.him188.ani.app.videoplayer.player.MpvRuntimeStatus
import me.him188.ani.app.videoplayer.player.PlayerRuntimeState
import me.him188.ani.app.videoplayer.player.PlayerRuntimeStatus
import org.jetbrains.compose.resources.getString
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlayerRuntimeUnavailableScreenTest {
    private companion object {
        const val CONTENT = "player-content"
        const val BACK = "back"
    }

    private val failure = PlayerRuntimeFailure(
        runtimeDirectory = "D:\\Ani\\app",
        missingFiles = listOf("libass-9.dll"),
        failedFile = "libmpv-2.dll",
        systemErrorCode = 126,
        systemErrorMessage = "找不到指定的模块。",
        systemErrorMayBeCausedByDependency = false,
        exceptionMessage = "java.lang.UnsatisfiedLinkError: garbled",
        details = "mpv runtime failed to load\nMissing files (1): libass-9.dll",
    )

    @Test
    fun `unavailable runtime shows the cause instead of the player`() = runAniComposeUiTest {
        val failedFileText = runBlocking { getString(Lang.episode_player_unavailable_failed_file, "libmpv-2.dll") }
        val errorCodeText = runBlocking { getString(Lang.episode_player_unavailable_error_code, 126, "找不到指定的模块。") }
        val missingText = runBlocking { getString(Lang.episode_player_unavailable_missing_files, 1, "libass-9.dll") }
        val directoryText = runBlocking { getString(Lang.episode_player_unavailable_directory, "D:\\Ani\\app") }
        val exceptionText = runBlocking {
            getString(Lang.episode_player_unavailable_exception, "java.lang.UnsatisfiedLinkError: garbled")
        }
        setContent {
            ProvideCompositionLocalsForPreview {
                Box(Modifier.size(800.dp, 1200.dp)) {
                    PlayerRuntimeGate(state = PlayerRuntimeState.Unavailable(failure)) {
                        Text("player", Modifier.testTag(CONTENT))
                    }
                }
            }
        }

        assertTrue(onNodeWithTag(PlayerRuntimeUnavailableTestTags.PAGE).exists())
        assertTrue(onNodeWithTag(CONTENT).doesNotExist())
        assertTrue(onNodeWithText(failedFileText).exists())
        assertTrue(onNodeWithText(errorCodeText).exists())
        assertTrue(onNodeWithText(missingText).exists())
        assertTrue(onNodeWithText(directoryText).exists())
        // 缺失的文件是根本原因, 列在加载失败的文件前面
        assertTrue(
            onNodeWithText(missingText).getBoundsInRoot().top < onNodeWithText(failedFileText).getBoundsInRoot().top,
        )
        // 找到具体文件时不展示乱码的异常消息
        assertTrue(onNodeWithText(exceptionText).doesNotExist())
    }

    @Test
    fun `exception is shown when the diagnosis found no file`() = runAniComposeUiTest {
        val noDiagnosis = PlayerRuntimeFailure(
            runtimeDirectory = null,
            missingFiles = emptyList(),
            failedFile = null,
            systemErrorCode = null,
            systemErrorMessage = null,
            systemErrorMayBeCausedByDependency = false,
            exceptionMessage = "java.lang.IllegalStateException: mpv native runtime not found",
            details = "details",
        )
        val exceptionText = runBlocking {
            getString(Lang.episode_player_unavailable_exception, "java.lang.IllegalStateException: mpv native runtime not found")
        }
        setContent {
            ProvideCompositionLocalsForPreview {
                Box(Modifier.size(800.dp, 1200.dp)) {
                    PlayerRuntimeGate(state = PlayerRuntimeState.Unavailable(noDiagnosis)) {
                        Text("player", Modifier.testTag(CONTENT))
                    }
                }
            }
        }

        assertTrue(onNodeWithText(exceptionText).exists())
        assertTrue(onNodeWithTag(CONTENT).doesNotExist())
    }

    @Test
    fun `player is composed only after the runtime has loaded`() = runAniComposeUiTest {
        var state: PlayerRuntimeState by mutableStateOf(PlayerRuntimeState.Loading)
        var contentCompositions = 0
        setContent {
            ProvideCompositionLocalsForPreview {
                PlayerRuntimeGate(state = state) {
                    contentCompositions++
                    Text("player", Modifier.testTag(CONTENT))
                }
            }
        }

        assertTrue(onNodeWithTag(PlayerRuntimeUnavailableTestTags.LOADING).exists())
        assertTrue(onNodeWithTag(CONTENT).doesNotExist())
        assertEquals(0, contentCompositions)

        state = PlayerRuntimeState.Available
        waitForIdle()

        assertTrue(onNodeWithTag(CONTENT).exists())
        assertTrue(onNodeWithTag(PlayerRuntimeUnavailableTestTags.LOADING).doesNotExist())
        assertTrue(onNodeWithTag(PlayerRuntimeUnavailableTestTags.PAGE).doesNotExist())
    }

    @Test
    fun `windows error text names the failed file or a file it depends on`() = runAniComposeUiTest {
        fun bad(file: String, mayBeCausedByDependency: Boolean) = PlayerRuntimeFailure(
            runtimeDirectory = "D:\\Ani\\app",
            missingFiles = emptyList(),
            failedFile = file,
            systemErrorCode = 193,
            systemErrorMessage = "%1 不是有效的 Win32 应用程序。",
            systemErrorMayBeCausedByDependency = mayBeCausedByDependency,
            exceptionMessage = "java.lang.UnsatisfiedLinkError: garbled",
            details = "details",
        )

        var state: PlayerRuntimeState by mutableStateOf(
            PlayerRuntimeState.Unavailable(bad("libass-9.dll", mayBeCausedByDependency = false)),
        )
        setContent {
            ProvideCompositionLocalsForPreview {
                Box(Modifier.size(800.dp, 1200.dp)) {
                    PlayerRuntimeGate(state = state) {}
                }
            }
        }

        // libass-9.dll 自己不是 PE 文件: 说的就是它
        val ownText = runBlocking {
            getString(Lang.episode_player_unavailable_error_code, 193, "libass-9.dll 不是有效的 Win32 应用程序。")
        }
        assertTrue(onNodeWithText(ownText).exists())

        // libharfbuzz-0.dll 本身完好, 依赖的 libfreetype-6.dll 损坏时也得到 193
        state = PlayerRuntimeState.Unavailable(bad("libharfbuzz-0.dll", mayBeCausedByDependency = true))
        waitForIdle()
        val dependencyText = runBlocking {
            val subject = getString(Lang.episode_player_unavailable_failed_file_or_dependency, "libharfbuzz-0.dll")
            getString(Lang.episode_player_unavailable_error_code, 193, "$subject 不是有效的 Win32 应用程序。")
        }
        assertTrue(onNodeWithText(dependencyText).exists())
        assertTrue(onNodeWithText("%1", substring = true).doesNotExist())
    }

    @Test
    fun `loading page has the back button`() = runAniComposeUiTest {
        setContent {
            ProvideCompositionLocalsForPreview {
                PlayerRuntimeGate(
                    state = PlayerRuntimeState.Loading,
                    navigationIcon = { Text("back", Modifier.testTag(BACK)) },
                ) {
                    Text("player", Modifier.testTag(CONTENT))
                }
            }
        }

        assertTrue(onNodeWithTag(PlayerRuntimeUnavailableTestTags.LOADING).exists())
        // 加载一直没有结束时也能返回.
        // Windows 上顶栏外层的 WindowDragArea 带双击最大化的 clickable, 会合并子节点的语义, 所以查未合并的树.
        assertTrue(onNodeWithTag(BACK, useUnmergedTree = true).exists())
        assertTrue(onNodeWithTag(CONTENT).doesNotExist())
    }

    @Test
    fun `gate follows the runtime status that the desktop app binds in Koin`() {
        // 与 DesktopModules 一样绑定, AniDesktop 从 Koin 取 MpvRuntimeStatus 记下加载结果
        val koin = startKoin {
            modules(
                module {
                    single<MpvRuntimeStatus> { MpvRuntimeStatus() }
                    single<PlayerRuntimeStatus> { get<MpvRuntimeStatus>() }
                },
            )
        }.koin
        try {
            runAniComposeUiTest {
                var contentCompositions = 0
                setContent {
                    ProvideCompositionLocalsForPreview {
                        Box(Modifier.size(800.dp, 1200.dp)) {
                            PlayerRuntimeGate {
                                contentCompositions++
                                Text("player", Modifier.testTag(CONTENT))
                            }
                        }
                    }
                }

                assertTrue(onNodeWithTag(PlayerRuntimeUnavailableTestTags.LOADING).exists())
                assertTrue(onNodeWithTag(CONTENT).doesNotExist())

                koin.get<MpvRuntimeStatus>().markUnavailable(failure)
                waitUntil { onNodeWithTag(PlayerRuntimeUnavailableTestTags.PAGE).exists() }

                assertTrue(onNodeWithTag(PlayerRuntimeUnavailableTestTags.LOADING).doesNotExist())
                assertTrue(onNodeWithTag(CONTENT).doesNotExist())
                assertEquals(0, contentCompositions)
            }
        } finally {
            stopKoin()
        }
    }

    @Test
    fun `gate composes the player at once when no runtime status is bound`() {
        // Android 和 iOS 不提供 PlayerRuntimeStatus
        startKoin { }
        try {
            runAniComposeUiTest {
                setContent {
                    ProvideCompositionLocalsForPreview {
                        PlayerRuntimeGate {
                            Text("player", Modifier.testTag(CONTENT))
                        }
                    }
                }

                assertTrue(onNodeWithTag(CONTENT).exists())
                assertTrue(onNodeWithTag(PlayerRuntimeUnavailableTestTags.LOADING).doesNotExist())
                assertTrue(onNodeWithTag(PlayerRuntimeUnavailableTestTags.PAGE).doesNotExist())
            }
        } finally {
            stopKoin()
        }
    }

    @Test
    fun `copy button copies the full details`() = runAniComposeUiTest {
        val clipboard = RecordingClipboard()
        setContent {
            ProvideCompositionLocalsForPreview {
                CompositionLocalProvider(LocalClipboard provides clipboard) {
                    Box(Modifier.size(800.dp, 1200.dp)) {
                        PlayerRuntimeUnavailableScreen(failure)
                    }
                }
            }
        }

        onNodeWithTag(PlayerRuntimeUnavailableTestTags.COPY_BUTTON).performScrollTo().performClick()
        runOnIdle { waitUntil { clipboard.text() != null } }

        assertEquals(failure.details, clipboard.text())
    }

    @Test
    fun `long missing file lists are shortened`() {
        assertEquals("a, b", summarizeFileNames(listOf("a", "b")))
        assertEquals("1, 2, 3, 4, 5, …", summarizeFileNames(listOf("1", "2", "3", "4", "5", "6", "7")))
    }

    private class RecordingClipboard : Clipboard {
        var entry: ClipEntry? = null
        override suspend fun getClipEntry(): ClipEntry? = entry
        override suspend fun setClipEntry(clipEntry: ClipEntry?) {
            entry = clipEntry
        }

        override val nativeClipboard: NativeClipboard get() = error("not used")

        fun text(): String? = runBlocking { getClipEntryText() }
    }
}
