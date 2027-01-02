/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode

import androidx.compose.runtime.Composable
import me.him188.ani.utils.io.SystemPath

/**
 * 用户在播放页选择的本地视频文件.
 */
sealed interface LocalVideoFile {
    /**
     * 可以直接按路径读取的本地文件, 例如桌面端文件选择器或拖入窗口的文件.
     */
    data class File(val path: SystemPath) : LocalVideoFile

    /**
     * Android SAF 返回的文档 URI (`content://`). 播放器通过 ContentResolver 读取, 不需要复制文件.
     *
     * @param displayName 系统文件选择器提供的文件名, 仅用于展示; null 时从 URI 推断.
     */
    data class Document(
        val uri: String,
        val displayName: String? = null,
    ) : LocalVideoFile
}

/**
 * 播放页对「使用本地视频文件」的处理.
 */
interface LocalVideoFilePickerHost {
    /** 即将打开系统文件选择器. 它在 Android 上盖住整个应用, 正在播放的视频应暂停, 否则声音和进度会继续走. */
    fun onLocalFilePickerOpen()

    /** 用户没有选文件就关闭了选择器, 或选择器打不开. */
    fun onLocalFilePickerCancelled()

    fun onLocalFilePicked(file: LocalVideoFile)
}

/**
 * 打开系统文件选择器, 并把选中的文件交给 [host]. 之后调用 [onPicked], 用于关闭所在的容器.
 *
 * @see rememberLocalVideoFilePicker
 */
@Composable
fun rememberLocalVideoFilePicker(host: LocalVideoFilePickerHost, onPicked: () -> Unit): (() -> Unit)? {
    val launch = rememberLocalVideoFilePicker { file ->
        if (file == null) {
            host.onLocalFilePickerCancelled()
        } else {
            host.onLocalFilePicked(file)
            onPicked()
        }
    } ?: return null
    return {
        host.onLocalFilePickerOpen()
        launch()
    }
}

/**
 * 「使用本地视频文件」的文件选择器. 返回的函数用于打开系统文件选择器; 当前平台没有可用的选择器时返回 `null`.
 *
 * 每次打开都会回调一次 [onResult]: 用户选择的视频文件, 或 `null` (用户取消, 或系统没有文件选择器).
 */
@Composable
expect fun rememberLocalVideoFilePicker(onResult: (LocalVideoFile?) -> Unit): (() -> Unit)?
