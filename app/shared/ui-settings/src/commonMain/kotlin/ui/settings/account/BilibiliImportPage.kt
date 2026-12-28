/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.settings.account

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import me.him188.ani.app.data.repository.RepositoryUnknownException
import me.him188.ani.app.domain.bilibili.BilibiliClient
import me.him188.ani.app.domain.bilibili.BilibiliFollowStatus
import me.him188.ani.app.domain.bilibili.BilibiliImportEntry
import me.him188.ani.app.domain.bilibili.BilibiliImporter
import me.him188.ani.app.domain.bilibili.BilibiliLoginPollResult
import me.him188.ani.app.domain.bilibili.BilibiliLoginQrCode
import me.him188.ani.app.domain.bilibili.BilibiliSession
import me.him188.ani.app.domain.bilibili.createBilibiliHttpClient
import me.him188.ani.app.domain.bilibili.key
import me.him188.ani.app.domain.foundation.LoadError
import me.him188.ani.app.ui.foundation.AbstractViewModel
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.bilibili_import_bilibili_state
import me.him188.ani.app.ui.lang.bilibili_import_cancel
import me.him188.ani.app.ui.lang.bilibili_import_change_episodes
import me.him188.ani.app.ui.lang.bilibili_import_change_type
import me.him188.ani.app.ui.lang.bilibili_import_confirm
import me.him188.ani.app.ui.lang.bilibili_import_done
import me.him188.ani.app.ui.lang.bilibili_import_done_failed
import me.him188.ani.app.ui.lang.bilibili_import_error
import me.him188.ani.app.ui.lang.bilibili_import_fetching
import me.him188.ani.app.ui.lang.bilibili_import_importing
import me.him188.ani.app.ui.lang.bilibili_import_intro
import me.him188.ani.app.ui.lang.bilibili_import_limitations
import me.him188.ani.app.ui.lang.bilibili_import_matching
import me.him188.ani.app.ui.lang.bilibili_import_nothing
import me.him188.ani.app.ui.lang.bilibili_import_open_app
import me.him188.ani.app.ui.lang.bilibili_import_qr_content_description
import me.him188.ani.app.ui.lang.bilibili_import_qr_expired
import me.him188.ani.app.ui.lang.bilibili_import_qr_refresh
import me.him188.ani.app.ui.lang.bilibili_import_qr_scanned
import me.him188.ani.app.ui.lang.bilibili_import_qr_waiting
import me.him188.ani.app.ui.lang.bilibili_import_retry
import me.him188.ani.app.ui.lang.bilibili_import_section_ambiguous
import me.him188.ani.app.ui.lang.bilibili_import_section_changes
import me.him188.ani.app.ui.lang.bilibili_import_section_duplicate
import me.him188.ani.app.ui.lang.bilibili_import_section_failed
import me.him188.ani.app.ui.lang.bilibili_import_section_unmatched
import me.him188.ani.app.ui.lang.bilibili_import_section_up_to_date
import me.him188.ani.app.ui.lang.bilibili_import_start
import me.him188.ani.app.ui.lang.bilibili_import_summary
import me.him188.ani.app.ui.lang.subject_collection_doing
import me.him188.ani.app.ui.lang.subject_collection_done
import me.him188.ani.app.ui.lang.subject_collection_dropped
import me.him188.ani.app.ui.lang.subject_collection_on_hold
import me.him188.ani.app.ui.lang.subject_collection_uncollected
import me.him188.ani.app.ui.lang.subject_collection_wish
import me.him188.ani.app.ui.search.renderLoadErrorMessage
import me.him188.ani.datasources.api.topic.UnifiedCollectionType
import me.him188.ani.utils.logging.warn
import me.him188.ani.utils.platform.currentPlatform
import me.him188.ani.utils.platform.isMobile
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import qrcode.raw.QRCodeProcessor
import kotlin.math.floor
import kotlin.time.Duration.Companion.seconds

@Immutable
sealed interface BilibiliImportUiState {
    data object Intro : BilibiliImportUiState

    data class LoggingIn(
        /** 还没生成时为 `null`. */
        val qrCode: BilibiliLoginQrCode?,
        val status: QrStatus,
    ) : BilibiliImportUiState

    enum class QrStatus { WAITING_FOR_SCAN, WAITING_FOR_CONFIRMATION, EXPIRED }

    data class FetchingFollows(val loaded: Int, val total: Int) : BilibiliImportUiState

    data class Matching(val done: Int, val total: Int) : BilibiliImportUiState

    data class Preview(val entries: List<BilibiliImportEntry>) : BilibiliImportUiState {
        val changes = entries.filterIsInstance<BilibiliImportEntry.Matched>().filter { !it.change.isEmpty }
        val upToDate = entries.filterIsInstance<BilibiliImportEntry.Matched>().filter { it.change.isEmpty }
        val unmatched = entries.filterIsInstance<BilibiliImportEntry.Unmatched>()
        val ambiguous = entries.filterIsInstance<BilibiliImportEntry.Ambiguous>()
        val failed = entries.filterIsInstance<BilibiliImportEntry.Failed>()
        val duplicates = entries.filterIsInstance<BilibiliImportEntry.Duplicate>()
    }

    data class Importing(val done: Int, val total: Int) : BilibiliImportUiState

    data class Finished(val imported: Int, val failed: Int) : BilibiliImportUiState

    data class Error(val error: LoadError) : BilibiliImportUiState
}

class BilibiliImportViewModel : AbstractViewModel(), KoinComponent {
    private val importer: BilibiliImporter by inject()

    private val _state = MutableStateFlow<BilibiliImportUiState>(BilibiliImportUiState.Intro)
    val state: StateFlow<BilibiliImportUiState> = _state.asStateFlow()

    private var job: Job? = null

    /**
     * 当前步骤的编号. 被取消的步骤可能还会回调进度, 只有编号相同的步骤能修改 [state].
     */
    private var step = 0

    /**
     * 本次导入使用的哔哩哔哩客户端, 持有登录 Cookie. 读取完追番、重新开始或离开页面时关闭.
     */
    private var bilibiliClient: BilibiliClient? = null

    private fun closeBilibiliClient() {
        bilibiliClient?.close()
        bilibiliClient = null
    }

    private fun launchStep(initialState: BilibiliImportUiState, block: suspend StepScope.() -> Unit) {
        job?.cancel()
        val current = ++step
        _state.value = initialState
        val scope = StepScope(current)
        job = backgroundScope.launch {
            try {
                scope.block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn(e) { "Bilibili import failed" }
                scope.update(BilibiliImportUiState.Error(e.toImportError()))
            }
        }
    }

    private inner class StepScope(private val step: Int) {
        fun update(value: BilibiliImportUiState) {
            if (step == this@BilibiliImportViewModel.step) _state.value = value
        }
    }

    /**
     * 生成二维码并等待用户确认登录, 登录后读取追番并生成预览.
     */
    fun startLogin() = launchStep(BilibiliImportUiState.LoggingIn(null, BilibiliImportUiState.QrStatus.WAITING_FOR_SCAN)) {
        closeBilibiliClient()
        val client = BilibiliClient(createBilibiliHttpClient()).also { bilibiliClient = it }
        val qrCode = client.generateLoginQrCode()
        update(BilibiliImportUiState.LoggingIn(qrCode, BilibiliImportUiState.QrStatus.WAITING_FOR_SCAN))
        var failures = 0
        while (true) {
            delay(POLL_INTERVAL)
            val result = try {
                client.pollLoginQrCode(qrCode.key).also { failures = 0 }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 网络偶尔中断不影响扫码, 连续失败才放弃
                if (++failures >= MAX_POLL_FAILURES) throw e
                logger.warn(e) { "Failed to poll bilibili login, will retry" }
                continue
            }
            val status = when (result) {
                BilibiliLoginPollResult.WaitingForScan -> BilibiliImportUiState.QrStatus.WAITING_FOR_SCAN
                BilibiliLoginPollResult.WaitingForConfirmation -> BilibiliImportUiState.QrStatus.WAITING_FOR_CONFIRMATION
                BilibiliLoginPollResult.Expired -> BilibiliImportUiState.QrStatus.EXPIRED
                is BilibiliLoginPollResult.Confirmed -> {
                    loadPreview(client, result.session)
                    return@launchStep
                }
            }
            update(BilibiliImportUiState.LoggingIn(qrCode, status))
            if (status == BilibiliImportUiState.QrStatus.EXPIRED) {
                closeBilibiliClient()
                return@launchStep
            }
        }
    }

    private suspend fun StepScope.loadPreview(client: BilibiliClient, session: BilibiliSession) {
        update(BilibiliImportUiState.FetchingFollows(0, 0))
        val follows = try {
            importer.fetchFollows(client, session) { loaded, total ->
                update(BilibiliImportUiState.FetchingFollows(loaded, total))
            }
        } finally {
            closeBilibiliClient()
        }
        update(BilibiliImportUiState.Matching(0, 0))
        val entries = importer.preview(follows) { done, total ->
            update(BilibiliImportUiState.Matching(done, total))
        }
        update(BilibiliImportUiState.Preview(entries))
    }

    fun confirmImport() {
        val preview = _state.value as? BilibiliImportUiState.Preview ?: return
        val changes = preview.changes
        launchStep(BilibiliImportUiState.Importing(0, changes.size)) {
            val failed = importer.apply(changes) { done, total ->
                update(BilibiliImportUiState.Importing(done, total))
            }
            update(BilibiliImportUiState.Finished(changes.size - failed.size, failed.size))
        }
    }

    fun reset() {
        job?.cancel()
        step++
        closeBilibiliClient()
        _state.value = BilibiliImportUiState.Intro
    }

    override fun onCleared() {
        super.onCleared()
        closeBilibiliClient()
    }

    private companion object {
        val POLL_INTERVAL = 2.seconds
        const val MAX_POLL_FAILURES = 3
    }
}

@Composable
fun BilibiliImportPage(
    vm: BilibiliImportViewModel = viewModel<BilibiliImportViewModel> { BilibiliImportViewModel() },
    modifier: Modifier = Modifier,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    BilibiliImportPageImpl(
        state = state,
        onStartLogin = vm::startLogin,
        onConfirmImport = vm::confirmImport,
        onReset = vm::reset,
        modifier = modifier,
    )
}

@Composable
fun BilibiliImportPageImpl(
    state: BilibiliImportUiState,
    onStartLogin: () -> Unit,
    onConfirmImport: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
    canOpenBilibiliApp: Boolean = remember { currentPlatform().isMobile() },
) {
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (state) {
            BilibiliImportUiState.Intro -> item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(Lang.bilibili_import_intro))
                    Text(
                        stringResource(Lang.bilibili_import_limitations),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(onStartLogin, Modifier.testTag("bilibiliImportStart")) {
                        Text(stringResource(Lang.bilibili_import_start))
                    }
                }
            }

            is BilibiliImportUiState.LoggingIn -> item {
                LoginContent(state, canOpenBilibiliApp, onRefresh = onStartLogin, onCancel = onReset)
            }

            is BilibiliImportUiState.FetchingFollows -> item {
                ProgressContent(stringResource(Lang.bilibili_import_fetching, state.loaded, state.total), state.loaded, state.total)
            }

            is BilibiliImportUiState.Matching -> item {
                ProgressContent(stringResource(Lang.bilibili_import_matching, state.done, state.total), state.done, state.total)
            }

            is BilibiliImportUiState.Preview -> previewContent(state, onConfirmImport, onReset)

            is BilibiliImportUiState.Importing -> item {
                ProgressContent(stringResource(Lang.bilibili_import_importing, state.done, state.total), state.done, state.total)
            }

            is BilibiliImportUiState.Finished -> item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(Lang.bilibili_import_done, state.imported))
                    if (state.failed > 0) {
                        Text(stringResource(Lang.bilibili_import_done_failed, state.failed), color = MaterialTheme.colorScheme.error)
                    }
                    OutlinedButton(onReset) { Text(stringResource(Lang.bilibili_import_retry)) }
                }
            }

            is BilibiliImportUiState.Error -> item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        stringResource(Lang.bilibili_import_error, renderLoadErrorMessage(state.error)),
                        color = MaterialTheme.colorScheme.error,
                    )
                    OutlinedButton(onReset) { Text(stringResource(Lang.bilibili_import_retry)) }
                }
            }
        }
    }
}

@Composable
private fun LoginContent(
    state: BilibiliImportUiState.LoggingIn,
    canOpenBilibiliApp: Boolean,
    onRefresh: () -> Unit,
    onCancel: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val qrCode = state.qrCode
        if (qrCode == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            return@Column
        }
        if (state.status != BilibiliImportUiState.QrStatus.EXPIRED) {
            QrCode(
                qrCode.url,
                stringResource(Lang.bilibili_import_qr_content_description),
                Modifier.size(220.dp).testTag("bilibiliImportQrCode"),
            )
        }
        Text(
            when (state.status) {
                BilibiliImportUiState.QrStatus.WAITING_FOR_SCAN -> stringResource(Lang.bilibili_import_qr_waiting)
                BilibiliImportUiState.QrStatus.WAITING_FOR_CONFIRMATION -> stringResource(Lang.bilibili_import_qr_scanned)
                BilibiliImportUiState.QrStatus.EXPIRED -> stringResource(Lang.bilibili_import_qr_expired)
            },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.status == BilibiliImportUiState.QrStatus.EXPIRED) {
                Button(onRefresh) { Text(stringResource(Lang.bilibili_import_qr_refresh)) }
            } else if (canOpenBilibiliApp) {
                // 手机无法扫描自己屏幕上的二维码. 在已登录的哔哩哔哩 App 中打开二维码的地址, 同样会进入确认登录页.
                Button(
                    {
                        // 没有安装哔哩哔哩 App 时系统无法打开这个地址
                        try {
                            uriHandler.openUri("bilibili://browser?url=" + qrCode.url.encodeURLParameter())
                        } catch (_: Exception) {
                        }
                    },
                    Modifier.testTag("bilibiliImportOpenApp"),
                ) {
                    Text(stringResource(Lang.bilibili_import_open_app))
                }
            }
            TextButton(onCancel) { Text(stringResource(Lang.bilibili_import_cancel)) }
        }
    }
}

@Composable
private fun ProgressContent(text: String, done: Int, total: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text)
        if (total > 0) {
            LinearProgressIndicator({ done.toFloat() / total }, Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

private fun LazyListScope.previewContent(
    state: BilibiliImportUiState.Preview,
    onConfirmImport: () -> Unit,
    onCancel: () -> Unit,
) {
    item {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(
                    Lang.bilibili_import_summary,
                    state.changes.size,
                    state.upToDate.size,
                    state.unmatched.size + state.ambiguous.size + state.failed.size,
                ),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.changes.isEmpty()) {
                    Text(stringResource(Lang.bilibili_import_nothing), Modifier.align(Alignment.CenterVertically))
                } else {
                    Button(onConfirmImport, Modifier.testTag("bilibiliImportConfirm")) {
                        Text(stringResource(Lang.bilibili_import_confirm))
                    }
                }
                TextButton(onCancel) { Text(stringResource(Lang.bilibili_import_cancel)) }
            }
        }
    }
    section(Lang.bilibili_import_section_changes, state.changes) { entry ->
        val change = (entry as BilibiliImportEntry.Matched).change
        listOfNotNull(
            change.collectionType?.let { stringResource(Lang.bilibili_import_change_type, it.displayText()) },
            change.episodeIds.size.takeIf { it > 0 }?.let { stringResource(Lang.bilibili_import_change_episodes, it) },
        ).joinToString(" · ")
    }
    section(Lang.bilibili_import_section_unmatched, state.unmatched) { null }
    section(Lang.bilibili_import_section_ambiguous, state.ambiguous) { null }
    section(Lang.bilibili_import_section_failed, state.failed) { null }
    section(Lang.bilibili_import_section_duplicate, state.duplicates) { null }
    section(Lang.bilibili_import_section_up_to_date, state.upToDate) { null }
}

private fun LazyListScope.section(
    title: StringResource,
    entries: List<BilibiliImportEntry>,
    describeChange: @Composable (BilibiliImportEntry) -> String?,
) {
    if (entries.isEmpty()) return
    item {
        Text(
            stringResource(title) + " (${entries.size})",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
    items(entries, key = { it.key }) { entry ->
        val subjectName = (entry as? BilibiliImportEntry.Matched)?.subject?.subjectInfo?.displayName
        val bilibiliState = listOfNotNull(entry.follow.status.displayText(), entry.follow.progress.takeIf { it.isNotBlank() })
            .joinToString(" · ")
        // 用 headlineContent 的重载: 尾随 lambda 的重载会让桌面版 ProGuard 保留并优化 InteractiveListItem,
        // 生成的 ListItemKt 无法通过 JVM 校验, 加载任何 ListItem 都会抛出 VerifyError
        @Suppress("DEPRECATION")
        ListItem(
            headlineContent = { Text(entry.follow.title) },
            supportingContent = {
                Column {
                    if (subjectName != null && subjectName != entry.follow.title) Text(subjectName)
                    Text(stringResource(Lang.bilibili_import_bilibili_state, bilibiliState))
                    describeChange(entry)?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                }
            },
        )
    }
}

@Composable
private fun BilibiliFollowStatus.displayText(): String? = when (this) {
    BilibiliFollowStatus.WISH -> stringResource(Lang.subject_collection_wish)
    BilibiliFollowStatus.DOING -> stringResource(Lang.subject_collection_doing)
    BilibiliFollowStatus.DONE -> stringResource(Lang.subject_collection_done)
    BilibiliFollowStatus.UNKNOWN -> null
}

@Composable
private fun UnifiedCollectionType.displayText(): String = when (this) {
    UnifiedCollectionType.WISH -> stringResource(Lang.subject_collection_wish)
    UnifiedCollectionType.DOING -> stringResource(Lang.subject_collection_doing)
    UnifiedCollectionType.DONE -> stringResource(Lang.subject_collection_done)
    UnifiedCollectionType.ON_HOLD -> stringResource(Lang.subject_collection_on_hold)
    UnifiedCollectionType.DROPPED -> stringResource(Lang.subject_collection_dropped)
    UnifiedCollectionType.NOT_COLLECTED -> stringResource(Lang.subject_collection_uncollected)
}

/**
 * 用黑白方块画出 [content] 的二维码, 四周留出 4 格空白.
 */
@Composable
private fun QrCode(content: String, contentDescription: String, modifier: Modifier = Modifier) {
    val modules = remember(content) { encodeQrModules(content) }
    Canvas(modifier.semantics { this.contentDescription = contentDescription }) {
        drawRoundRect(Color.White, cornerRadius = CornerRadius(8.dp.toPx()))
        val count = modules.size
        val module = floor(size.minDimension / (count + QR_QUIET_ZONE_MODULES * 2))
        val offset = Offset(floor((size.width - module * count) / 2), floor((size.height - module * count) / 2))
        for (y in 0 until count) for (x in 0 until count) {
            if (modules[y][x]) drawRect(Color.Black, offset + Offset(x * module, y * module), Size(module, module))
        }
    }
}

private const val QR_QUIET_ZONE_MODULES = 4

/**
 * [content] 的二维码, 按行排列, `true` 为黑色.
 */
/**
 * 未分类的仓库异常没有自己的消息, 改用它的原因, 使界面能显示出具体的错误 (例如服务器返回的状态码).
 */
private fun Throwable.toImportError(): LoadError {
    val cause = cause
    if (this is RepositoryUnknownException && message == null && cause != null) {
        return LoadError.UnknownError(cause)
    }
    return LoadError.fromException(this)
}

internal fun encodeQrModules(content: String): List<BooleanArray> =
    QRCodeProcessor(content).encode().map { row -> BooleanArray(row.size) { row[it].dark } }
