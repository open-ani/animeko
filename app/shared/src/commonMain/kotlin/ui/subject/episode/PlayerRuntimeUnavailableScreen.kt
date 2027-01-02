/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import me.him188.ani.app.platform.LocalContext
import me.him188.ani.app.platform.navigation.rememberAsyncBrowserNavigator
import me.him188.ani.app.ui.adaptive.AniTopAppBar
import me.him188.ani.app.ui.adaptive.AniTopAppBarDefaults
import me.him188.ani.app.ui.foundation.layout.AniWindowInsets
import me.him188.ani.app.ui.foundation.setClipEntryText
import me.him188.ani.app.ui.foundation.theme.AniThemeDefaults
import me.him188.ani.app.ui.foundation.widgets.LocalToaster
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.episode_player_unavailable_cause
import me.him188.ani.app.ui.lang.episode_player_unavailable_copied
import me.him188.ani.app.ui.lang.episode_player_unavailable_copy
import me.him188.ani.app.ui.lang.episode_player_unavailable_description
import me.him188.ani.app.ui.lang.episode_player_unavailable_directory
import me.him188.ani.app.ui.lang.episode_player_unavailable_error_code
import me.him188.ani.app.ui.lang.episode_player_unavailable_exception
import me.him188.ani.app.ui.lang.episode_player_unavailable_failed_file
import me.him188.ani.app.ui.lang.episode_player_unavailable_failed_file_or_dependency
import me.him188.ani.app.ui.lang.episode_player_unavailable_missing_files
import me.him188.ani.app.ui.lang.episode_player_unavailable_open_website
import me.him188.ani.app.ui.lang.episode_player_unavailable_solution_antivirus
import me.him188.ani.app.ui.lang.episode_player_unavailable_solution_feedback
import me.him188.ani.app.ui.lang.episode_player_unavailable_solution_path
import me.him188.ani.app.ui.lang.episode_player_unavailable_solution_reinstall
import me.him188.ani.app.ui.lang.episode_player_unavailable_solutions
import me.him188.ani.app.ui.lang.episode_player_unavailable_title
import me.him188.ani.app.ui.settings.tabs.AniHelperDestination
import me.him188.ani.app.videoplayer.player.PlayerRuntimeFailure
import me.him188.ani.app.videoplayer.player.PlayerRuntimeState
import me.him188.ani.app.videoplayer.player.PlayerRuntimeStatus
import me.him188.ani.app.videoplayer.player.formatSystemErrorMessage
import me.him188.ani.utils.logging.error
import me.him188.ani.utils.logging.logger
import org.jetbrains.compose.resources.stringResource
import org.koin.mp.KoinPlatform

private val logger = logger<PlayerRuntimeFailure>()

object PlayerRuntimeUnavailableTestTags {
    const val LOADING = "player-runtime-loading"
    const val PAGE = "player-runtime-unavailable"
    const val COPY_BUTTON = "player-runtime-unavailable-copy"
}

/**
 * 播放器原生组件可用时才组合 [content]; 不可用时显示 [PlayerRuntimeUnavailableScreen], 还在加载时显示进度.
 * 后两种页面的顶栏都显示 [navigationIcon].
 *
 * [content] 会创建播放器 (例如 [EpisodeViewModel]), 组件不可用时它不进入组合, 应用的其他页面照常使用.
 */
@Composable
fun PlayerRuntimeGate(
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    state: PlayerRuntimeState = collectPlayerRuntimeState(),
    content: @Composable () -> Unit,
) {
    when (state) {
        PlayerRuntimeState.Available -> content()

        PlayerRuntimeState.Loading -> {
            PlayerRuntimeLoadingScreen(modifier, navigationIcon = navigationIcon)
        }

        is PlayerRuntimeState.Unavailable -> {
            PlayerRuntimeUnavailableScreen(
                state.failure,
                modifier,
                navigationIcon = navigationIcon,
            )
        }
    }
}

/**
 * 应用启动后原生组件还没有加载完时代替播放页显示. 有返回按钮, 加载一直没有结束时也能离开.
 */
@Composable
private fun PlayerRuntimeLoadingScreen(
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
) {
    Scaffold(
        modifier = modifier.testTag(PlayerRuntimeUnavailableTestTags.LOADING),
        topBar = {
            AniTopAppBar(
                title = {},
                navigationIcon = navigationIcon,
                colors = AniThemeDefaults.topAppBarColors(),
                windowInsets = AniWindowInsets.forTopAppBarWithoutDesktopTitle(),
            )
        },
        containerColor = AniThemeDefaults.pageContentBackgroundColor,
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
    }
}

/**
 * 读取 Koin 中的 [PlayerRuntimeStatus]. 平台没有提供时, 播放器不依赖单独加载的原生组件, 总是可用.
 */
@Composable
private fun collectPlayerRuntimeState(): PlayerRuntimeState {
    val stateFlow = remember {
        KoinPlatform.getKoin().getOrNull<PlayerRuntimeStatus>()?.state
            ?: MutableStateFlow(PlayerRuntimeState.Available)
    }
    val state by stateFlow.collectAsStateWithLifecycle()
    return state
}

/**
 * 播放器原生组件加载失败时代替播放页显示: 失败的原因、解决办法, 以及复制诊断信息的按钮.
 */
@Composable
fun PlayerRuntimeUnavailableScreen(
    failure: PlayerRuntimeFailure,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    windowInsets: WindowInsets = AniWindowInsets.forPageContent(),
) {
    Scaffold(
        modifier = modifier.testTag(PlayerRuntimeUnavailableTestTags.PAGE),
        topBar = {
            AniTopAppBar(
                title = { AniTopAppBarDefaults.Title(stringResource(Lang.episode_player_unavailable_title)) },
                navigationIcon = navigationIcon,
                colors = AniThemeDefaults.topAppBarColors(),
                windowInsets = AniWindowInsets.forTopAppBarWithoutDesktopTitle(),
            )
        },
        containerColor = AniThemeDefaults.pageContentBackgroundColor,
        contentWindowInsets = windowInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
    ) { padding ->
        Box(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.ErrorOutline, null, tint = MaterialTheme.colorScheme.error)
                    Text(
                        stringResource(Lang.episode_player_unavailable_description),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }

                PlayerRuntimeFailureCause(failure)

                PlayerRuntimeFailureSolutions()

                PlayerRuntimeFailureActions(failure)
            }
        }
    }
}

@Composable
private fun PlayerRuntimeFailureCause(failure: PlayerRuntimeFailure) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
    ) {
        SelectionContainer {
            Column(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(Lang.episode_player_unavailable_cause),
                    style = MaterialTheme.typography.titleMedium,
                )
                // 缺失的文件是最常见的根本原因 (更新不完整、被杀毒软件隔离), 先列出它们, 再列出因此加载失败的文件
                if (failure.missingFiles.isNotEmpty()) {
                    Text(
                        stringResource(
                            Lang.episode_player_unavailable_missing_files,
                            failure.missingFiles.size,
                            summarizeFileNames(failure.missingFiles),
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                val failedFile = failure.failedFile
                if (failedFile != null) {
                    Text(
                        stringResource(Lang.episode_player_unavailable_failed_file, failedFile),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    // Windows 的说明里 %1 指加载失败的模块. 文件本身能加载时, 出错的可能是它依赖的文件
                    val subject = if (failure.systemErrorMayBeCausedByDependency) {
                        stringResource(Lang.episode_player_unavailable_failed_file_or_dependency, failedFile)
                    } else {
                        failedFile
                    }
                    val message = failure.formatSystemErrorMessage(subject).orEmpty()
                    val code = failure.systemErrorCode
                    Text(
                        if (code != null) {
                            stringResource(Lang.episode_player_unavailable_error_code, code, message)
                        } else {
                            message
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                if (failedFile == null && failure.missingFiles.isEmpty()) {
                    Text(
                        stringResource(Lang.episode_player_unavailable_exception, failure.exceptionMessage.orEmpty()),
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                failure.runtimeDirectory?.let { directory ->
                    Text(
                        stringResource(Lang.episode_player_unavailable_directory, directory),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun PlayerRuntimeFailureSolutions() {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(Lang.episode_player_unavailable_solutions),
            style = MaterialTheme.typography.titleMedium,
        )
        val solutions = listOf(
            stringResource(Lang.episode_player_unavailable_solution_reinstall, AniHelperDestination.ANI_WEBSITE),
            stringResource(Lang.episode_player_unavailable_solution_antivirus),
            stringResource(Lang.episode_player_unavailable_solution_path),
            stringResource(Lang.episode_player_unavailable_solution_feedback),
        )
        solutions.forEachIndexed { index, solution ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${index + 1}.", style = MaterialTheme.typography.bodyMedium)
                Text(solution, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun PlayerRuntimeFailureActions(failure: PlayerRuntimeFailure) {
    val clipboard = LocalClipboard.current
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()
    val copiedText = stringResource(Lang.episode_player_unavailable_copied)
    val browserNavigator = rememberAsyncBrowserNavigator()
    val context = LocalContext.current

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Button(
            {
                scope.launch {
                    try {
                        clipboard.setClipEntryText(failure.details)
                        toaster.toast(copiedText)
                    } catch (e: Exception) {
                        // 剪贴板被其他程序占用时会失败 (Windows)
                        logger.error(e) { "Failed to copy player runtime failure details" }
                    }
                }
            },
            Modifier.testTag(PlayerRuntimeUnavailableTestTags.COPY_BUTTON),
        ) {
            Icon(Icons.Rounded.ContentCopy, null, Modifier.padding(end = ButtonDefaults.IconSpacing))
            Text(stringResource(Lang.episode_player_unavailable_copy))
        }
        OutlinedButton({ browserNavigator.openBrowser(context, AniHelperDestination.ANI_WEBSITE) }) {
            Icon(Icons.Rounded.Public, null, Modifier.padding(end = ButtonDefaults.IconSpacing))
            Text(stringResource(Lang.episode_player_unavailable_open_website))
        }
    }
}

private const val MAX_LISTED_FILE_NAMES = 5

/**
 * 最多列出 [MAX_LISTED_FILE_NAMES] 个文件名, 更多的用省略号表示. 完整列表在复制的诊断信息里.
 */
internal fun summarizeFileNames(fileNames: List<String>): String {
    val listed = fileNames.take(MAX_LISTED_FILE_NAMES).joinToString(", ")
    return if (fileNames.size > MAX_LISTED_FILE_NAMES) "$listed, …" else listed
}
