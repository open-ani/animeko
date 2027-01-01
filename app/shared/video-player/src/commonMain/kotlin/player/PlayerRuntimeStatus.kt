/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.player

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.StateFlow

/**
 * 播放器原生组件的加载状态.
 *
 * 只有播放器依赖应用自己加载的原生组件时 (桌面端的 mpv), Koin 中才提供它. 没有提供时视为 [PlayerRuntimeState.Available].
 * 播放页在创建播放器之前读取它, 组件不可用时显示错误页, 不创建播放器.
 */
interface PlayerRuntimeStatus {
    val state: StateFlow<PlayerRuntimeState>
}

sealed interface PlayerRuntimeState {
    /**
     * 应用启动后还没有加载完原生组件.
     */
    data object Loading : PlayerRuntimeState

    data object Available : PlayerRuntimeState

    class Unavailable(
        val failure: PlayerRuntimeFailure,
    ) : PlayerRuntimeState
}

/**
 * 原生组件加载失败的诊断结果, 用于展示给用户.
 */
@Immutable
class PlayerRuntimeFailure(
    /**
     * 原生组件所在的目录, 未知时为 `null`.
     */
    val runtimeDirectory: String?,
    /**
     * 目录中缺少的文件名, 按清单顺序.
     */
    val missingFiles: List<String>,
    /**
     * 按清单顺序加载时第一个加载失败的文件名. 所有文件都能加载, 或没有诊断时为 `null`.
     */
    val failedFile: String?,
    /**
     * [failedFile] 的系统错误代码. Windows 上为 `GetLastError` 的值, 其他系统没有错误代码, 为 `null`.
     */
    val systemErrorCode: Int?,
    /**
     * [failedFile] 的系统错误说明. Windows 上为 `FormatMessageW` 的结果, 其他系统为 `dlerror` 的结果.
     * Windows 的说明可能含有 `%1`, 指加载失败的模块, 用 [formatSystemErrorMessage] 替换后展示.
     */
    val systemErrorMessage: String?,
    /**
     * [failedFile] 本身是本机能加载的库, [systemErrorMessage] 中的 `%1` 可能指它依赖的文件, 不能只写 [failedFile].
     * 例如 Windows 上 `libharfbuzz-0.dll` 依赖的 `libfreetype-6.dll` 损坏时, 加载 `libharfbuzz-0.dll` 得到错误 193.
     */
    val systemErrorMayBeCausedByDependency: Boolean,
    /**
     * 加载组件时抛出的异常的描述. 诊断没有找到具体原因时展示它.
     */
    val exceptionMessage: String?,
    /**
     * 完整的诊断信息, 包括异常栈, 供用户复制并反馈.
     */
    val details: String,
)

/**
 * 把 [PlayerRuntimeFailure.systemErrorMessage] 中的 `%1` 换成 [subject] (加载失败的文件名, 或 "文件名或它依赖的文件"). 没有说明时为 `null`.
 */
fun PlayerRuntimeFailure.formatSystemErrorMessage(subject: String): String? = systemErrorMessage?.replace("%1", subject)
