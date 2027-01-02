/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import me.him188.ani.app.ui.foundation.widgets.LocalToaster
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.media_selector_local_file_picker_unavailable
import org.jetbrains.compose.resources.stringResource

/**
 * 系统不认识的视频格式 (例如部分系统上的 mkv, rmvb) 会报告为 `application/octet-stream`, 也要能选.
 */
private val VIDEO_MIME_TYPES = arrayOf("video/*", "application/octet-stream")

/**
 * 系统文件选择器返回 `content://` URI, 直接交给播放器读取, 不复制文件.
 */
@Composable
actual fun rememberLocalVideoFilePicker(onResult: (LocalVideoFile?) -> Unit): (() -> Unit)? {
    val context = LocalContext.current
    val toaster = LocalToaster.current
    val unavailableText = stringResource(Lang.media_selector_local_file_picker_unavailable)
    val onResultUpdated by rememberUpdatedState(onResult)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        onResultUpdated(uri?.let { LocalVideoFile.Document(it.toString(), queryDisplayName(context, it)) })
    }
    return {
        try {
            launcher.launch(VIDEO_MIME_TYPES)
        } catch (_: ActivityNotFoundException) {
            // 部分精简系统没有文件选择器
            toaster.toast(unavailableText)
            onResultUpdated(null)
        }
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
}.getOrNull()
