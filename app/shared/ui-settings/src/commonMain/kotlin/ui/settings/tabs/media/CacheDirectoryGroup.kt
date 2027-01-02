/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.settings.tabs.media

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalClipboard
import me.him188.ani.app.data.models.preference.DanmakuCacheStrategy
import me.him188.ani.app.data.models.preference.MediaCacheSettings
import me.him188.ani.app.platform.PermissionManager
import me.him188.ani.app.ui.foundation.getClipEntryText
import me.him188.ani.app.ui.foundation.rememberAsyncHandler
import me.him188.ani.app.ui.foundation.setClipEntryText
import me.him188.ani.app.ui.foundation.widgets.LocalToaster
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.settings_danmaku_cancel
import me.him188.ani.app.ui.lang.settings_danmaku_confirm
import me.him188.ani.app.ui.lang.settings_mediasource_rss_copied_to_clipboard
import me.him188.ani.app.ui.lang.settings_storage_backup_op_backup_description
import me.him188.ani.app.ui.lang.settings_storage_backup_op_backup_error
import me.him188.ani.app.ui.lang.settings_storage_backup_op_backup_title
import me.him188.ani.app.ui.lang.settings_storage_backup_op_restore
import me.him188.ani.app.ui.lang.settings_storage_backup_op_restore_description
import me.him188.ani.app.ui.lang.settings_storage_backup_op_restore_error
import me.him188.ani.app.ui.lang.settings_storage_backup_op_restore_succees
import me.him188.ani.app.ui.lang.settings_storage_backup_op_restore_warning
import me.him188.ani.app.ui.lang.settings_storage_backup_title
import me.him188.ani.app.ui.lang.settings_storage_danmaku_cache_strategy_description_cache_on_collection_doing_media_play
import me.him188.ani.app.ui.lang.settings_storage_danmaku_cache_strategy_description_cache_on_media_cache
import me.him188.ani.app.ui.lang.settings_storage_danmaku_cache_strategy_description_do_not_cache
import me.him188.ani.app.ui.lang.settings_storage_danmaku_cache_strategy_title
import me.him188.ani.app.ui.lang.settings_storage_delete_caches_when_subject_done
import me.him188.ani.app.ui.lang.settings_storage_delete_caches_when_subject_done_description
import me.him188.ani.app.ui.lang.settings_storage_download_queue_mode_description_sequential
import me.him188.ani.app.ui.lang.settings_storage_download_queue_mode_description_smart
import me.him188.ani.app.ui.lang.settings_storage_download_queue_mode_description_unlimited
import me.him188.ani.app.ui.lang.settings_storage_download_queue_mode_sequential
import me.him188.ani.app.ui.lang.settings_storage_download_queue_mode_smart
import me.him188.ani.app.ui.lang.settings_storage_download_queue_mode_title
import me.him188.ani.app.ui.lang.settings_storage_download_queue_mode_unlimited
import me.him188.ani.app.ui.settings.framework.SettingsState
import me.him188.ani.app.ui.settings.framework.components.DropdownItem
import me.him188.ani.app.ui.settings.framework.components.SettingsScope
import me.him188.ani.app.ui.settings.framework.components.SwitchItem
import me.him188.ani.app.ui.settings.framework.components.TextItem
import me.him188.ani.utils.httpdownloader.DownloadQueueMode
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

@Stable
class CacheDirectoryGroupState(
    val mediaCacheSettingsState: SettingsState<MediaCacheSettings>,
    val permissionManager: PermissionManager,
    val onGetBackupData: suspend () -> String,
    val onRestoreSettings: suspend (String) -> Boolean,
)

@Composable
fun SettingsScope.BackupSettings(state: CacheDirectoryGroupState) {
    var showRestoreDialog by remember { mutableStateOf(false) }

    val scope = rememberAsyncHandler()
    val clipboard = LocalClipboard.current
    val toaster = LocalToaster.current

    Group({ Text(stringResource(Lang.settings_storage_backup_title)) }) {
        val backupErrorText = stringResource(Lang.settings_storage_backup_op_backup_error)

        TextItem(
            onClick = {
                scope.launch {
                    val data = state.onGetBackupData()
                    clipboard.setClipEntryText(data)
                    toaster.toast(getString(Lang.settings_mediasource_rss_copied_to_clipboard))
                }
            },
            title = { Text(stringResource(Lang.settings_storage_backup_op_backup_title)) },
            description = { Text(stringResource(Lang.settings_storage_backup_op_backup_description)) },
        )
        TextItem(
            onClick = { showRestoreDialog = true },
            title = { Text(stringResource(Lang.settings_storage_backup_op_restore)) },
            description = { Text(stringResource(Lang.settings_storage_backup_op_restore_description)) },
        )
    }

    if (showRestoreDialog) {
        val restoreSuccess = stringResource(Lang.settings_storage_backup_op_restore_succees)
        val restoreFailed = stringResource(Lang.settings_storage_backup_op_restore_error)

        AlertDialog(
            { showRestoreDialog = false },
            icon = { Icon(Icons.Rounded.ContentPaste, null, tint = MaterialTheme.colorScheme.error) },
            title = { Text(stringResource(Lang.settings_storage_backup_op_restore)) },
            text = { Text(stringResource(Lang.settings_storage_backup_op_restore_warning)) },
            confirmButton = {
                TextButton(
                    {
                        scope.launch {
                            val clipboardText = clipboard.getClipEntryText()
                                ?.takeIf { it.isNotBlank() && it.isNotEmpty() }
                            val result = clipboardText?.let { state.onRestoreSettings(it) } == true

                            toaster.toast(if (result) restoreSuccess else restoreFailed)
                            showRestoreDialog = false
                        }
                    },
                ) {
                    Text(stringResource(Lang.settings_danmaku_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton({ showRestoreDialog = false }) {
                    Text(stringResource(Lang.settings_danmaku_cancel))
                }
            },
        )
    }
}

@Composable
fun SettingsScope.DownloadQueueModeSettings(
    mediaCacheSettingsState: SettingsState<MediaCacheSettings>,
) {
    val mediaCacheSettings by mediaCacheSettingsState

    DropdownItem(
        title = { Text(stringResource(Lang.settings_storage_download_queue_mode_title)) },
        selected = { mediaCacheSettings.downloadQueueMode },
        values = { DownloadQueueMode.entries },
        description = {
            Text(
                when (mediaCacheSettings.downloadQueueMode) {
                    DownloadQueueMode.SMART ->
                        stringResource(Lang.settings_storage_download_queue_mode_description_smart)

                    DownloadQueueMode.SEQUENTIAL ->
                        stringResource(Lang.settings_storage_download_queue_mode_description_sequential)

                    DownloadQueueMode.UNLIMITED ->
                        stringResource(Lang.settings_storage_download_queue_mode_description_unlimited)
                },
            )
        },
        itemText = { mode ->
            Text(
                when (mode) {
                    DownloadQueueMode.SMART ->
                        stringResource(Lang.settings_storage_download_queue_mode_smart)

                    DownloadQueueMode.SEQUENTIAL ->
                        stringResource(Lang.settings_storage_download_queue_mode_sequential)

                    DownloadQueueMode.UNLIMITED ->
                        stringResource(Lang.settings_storage_download_queue_mode_unlimited)
                },
            )
        },
        onSelect = { newMode ->
            mediaCacheSettingsState.update(
                mediaCacheSettings.copy(downloadQueueMode = newMode),
            )
        },
    )
}

@Composable
fun SettingsScope.DanmakuCacheSettings(state: CacheDirectoryGroupState) {
    val mediaCacheSettings by state.mediaCacheSettingsState
    val tasker = rememberAsyncHandler()

    DropdownItem(
        title = { Text(stringResource(Lang.settings_storage_danmaku_cache_strategy_title)) },
        selected = { mediaCacheSettings.danmakuCacheStrategy },
        values = { DanmakuCacheStrategy.entries },
        description = {
            Text(
                when (mediaCacheSettings.danmakuCacheStrategy) {
                    DanmakuCacheStrategy.DON_NOT_CACHE ->
                        stringResource(Lang.settings_storage_danmaku_cache_strategy_description_do_not_cache)

                    DanmakuCacheStrategy.CACHE_ON_COLLECTION_DOING_MEDIA_PLAY ->
                        stringResource(Lang.settings_storage_danmaku_cache_strategy_description_cache_on_collection_doing_media_play)

                    DanmakuCacheStrategy.CACHE_ON_MEDIA_CACHE ->
                        stringResource(Lang.settings_storage_danmaku_cache_strategy_description_cache_on_media_cache)
                },
            )
        },
        itemText = { strategy ->
            Text(
                when (strategy) {
                    DanmakuCacheStrategy.DON_NOT_CACHE -> "NONE"
                    DanmakuCacheStrategy.CACHE_ON_MEDIA_CACHE -> "MEDIA"
                    DanmakuCacheStrategy.CACHE_ON_COLLECTION_DOING_MEDIA_PLAY -> "COLLECT"
                },
            )
        },
        onSelect = { newStrategy ->
            tasker.launch {
                state.mediaCacheSettingsState.updateSuspended(
                    mediaCacheSettings.copy(danmakuCacheStrategy = newStrategy),
                )
            }
        },
    )
}

/**
 * 「标记看过后删除缓存」开关, 见 [MediaCacheSettings.deleteCachesWhenSubjectDone].
 */
@Composable
fun SettingsScope.DeleteCachesWhenSubjectDoneItem(state: CacheDirectoryGroupState) {
    val mediaCacheSettings by state.mediaCacheSettingsState
    val tasker = rememberAsyncHandler()

    SwitchItem(
        checked = mediaCacheSettings.deleteCachesWhenSubjectDone,
        onCheckedChange = { checked ->
            tasker.launch {
                state.mediaCacheSettingsState.updateSuspended(
                    mediaCacheSettings.copy(deleteCachesWhenSubjectDone = checked),
                )
            }
        },
        title = { Text(stringResource(Lang.settings_storage_delete_caches_when_subject_done)) },
        description = { Text(stringResource(Lang.settings_storage_delete_caches_when_subject_done_description)) },
    )
}

@Composable
expect fun SettingsScope.CacheDirectoryGroup(
    state: CacheDirectoryGroupState,
)
