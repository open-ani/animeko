/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 桌面端 mpv 运行时的加载结果. 应用启动时加载 mpv 后由 `AniDesktop` 写入, 播放页据此决定是否创建播放器.
 */
class MpvRuntimeStatus : PlayerRuntimeStatus {
    private val _state = MutableStateFlow<PlayerRuntimeState>(PlayerRuntimeState.Loading)
    override val state: StateFlow<PlayerRuntimeState> = _state.asStateFlow()

    fun markAvailable() {
        _state.value = PlayerRuntimeState.Available
    }

    fun markUnavailable(failure: PlayerRuntimeFailure) {
        _state.value = PlayerRuntimeState.Unavailable(failure)
    }
}

/**
 * 把加载 mpv 时抛出的 [cause] 和 [diagnosis] 合成展示给用户的 [PlayerRuntimeFailure].
 *
 * @param diagnosis 运行时目录未知时 (例如开发时从 classpath 解压) 没有诊断, 为 `null`.
 * @param appVersion 写进复制的诊断信息里.
 */
fun createMpvRuntimeFailure(
    cause: Throwable,
    diagnosis: MpvRuntimeDiagnosis?,
    appVersion: String,
    platform: MpvRuntimePlatform = MpvRuntimePlatform.current(),
): PlayerRuntimeFailure {
    val loadFailure = diagnosis?.loadFailure
    val details = buildString {
        appendLine("mpv runtime failed to load")
        appendLine("Ani: $appVersion")
        appendLine("Platform: ${platform.suffix} (${System.getProperty("os.name")} ${System.getProperty("os.version")})")
        if (diagnosis == null) {
            appendLine("Runtime directory: unknown, no diagnosis")
        } else {
            appendLine("Runtime directory: ${diagnosis.runtimeDirectory.absolutePath}")
            if (diagnosis.missingFiles.isEmpty()) {
                appendLine("Missing files: none")
            } else {
                appendLine("Missing files (${diagnosis.missingFiles.size}): ${diagnosis.missingFiles.joinToString(", ")}")
            }
            if (loadFailure == null) {
                appendLine("First load failure: none, every present file loads")
            } else {
                val code = loadFailure.error.code?.let { "error $it: " }.orEmpty()
                appendLine("First load failure: ${loadFailure.fileName}: $code${loadFailure.error.message}")
            }
        }
        appendLine("Exception:")
        append(cause.stackTraceToString().trimEnd())
    }
    return PlayerRuntimeFailure(
        runtimeDirectory = diagnosis?.runtimeDirectory?.absolutePath,
        missingFiles = diagnosis?.missingFiles.orEmpty(),
        failedFile = loadFailure?.fileName,
        systemErrorCode = loadFailure?.error?.code,
        systemErrorMessage = loadFailure?.error?.message,
        exceptionMessage = cause.toString(),
        details = details,
    )
}
