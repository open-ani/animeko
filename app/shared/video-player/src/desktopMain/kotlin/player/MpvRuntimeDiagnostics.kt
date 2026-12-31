/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.player

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Kernel32Util
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import java.io.File
import java.util.Locale

/**
 * 按 mediamp 打包的清单 (`mpv-natives-<os>-<arch>.txt`) 逐个加载 mpv 运行时的原生库, 找出缺失的文件和第一个加载失败的文件.
 *
 * 清单把被依赖的库排在前面, JNI 入口 (`mediampv`) 排在最后 (Windows 按 DLL 的依赖关系排序, Linux 和 macOS 按 FFmpeg、libass、libmpv 的顺序).
 * 每个库从自己所在的目录解析打包的依赖, 所以第一个加载失败的库和系统给出的说明能指出问题: 它自己损坏或被拦截,
 * 或者它依赖的某个文件缺失 (缺失的文件同时出现在 [MpvRuntimeDiagnosis.missingFiles] 里), 或者缺少系统提供的库.
 *
 * 加载成功的库不会卸载. 诊断只在组件加载失败后和打包验证任务中运行, 加载的都是正常播放时也会加载的库.
 */
object MpvRuntimeDiagnostics {
    /**
     * Linux 打包时把 JNI 入口以外的库移到这个子目录 (见 build-logic 的 `isolateLinuxBundledLibraries`).
     */
    private const val ISOLATED_LIBRARY_DIR = "native"

    private const val LEGACY_MANIFEST_FILE_NAME = "mpv-natives.txt"

    fun diagnose(
        runtimeDirectory: File,
        probe: NativeLibraryProbe = SystemNativeLibraryProbe,
        platform: MpvRuntimePlatform = MpvRuntimePlatform.current(),
    ): MpvRuntimeDiagnosis {
        val manifestFile = listOf(platform.manifestFileName, LEGACY_MANIFEST_FILE_NAME)
            .map { runtimeDirectory.resolve(it) }
            .firstOrNull { it.isFile }
        val entries = manifestFile?.readLines()
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?: listOf(platform.wrapperFileName)

        val missingFiles = mutableListOf<String>()
        if (manifestFile == null) {
            missingFiles += platform.manifestFileName
        }
        var loadFailure: NativeLibraryLoadFailure? = null
        for (entry in entries) {
            val file = locate(runtimeDirectory, entry)
            if (file == null) {
                missingFiles += entry
                continue
            }
            if (loadFailure != null) continue
            val error = probe.load(file)
            if (error != null) {
                loadFailure = NativeLibraryLoadFailure(entry, error)
            }
        }

        return MpvRuntimeDiagnosis(
            runtimeDirectory = runtimeDirectory,
            missingFiles = missingFiles,
            loadFailure = loadFailure,
        )
    }

    private fun locate(runtimeDirectory: File, entry: String): File? {
        return listOf(runtimeDirectory, runtimeDirectory.resolve(ISOLATED_LIBRARY_DIR))
            .map { it.resolve(entry) }
            .firstOrNull { it.isFile }
    }
}

class MpvRuntimeDiagnosis(
    val runtimeDirectory: File,
    /**
     * 清单中列出, 但在运行时目录中找不到的文件. 找不到清单时也包括清单本身.
     */
    val missingFiles: List<String>,
    /**
     * 第一个加载失败的文件. 所有存在的文件都能加载时为 `null`.
     */
    val loadFailure: NativeLibraryLoadFailure?,
) {
    val isHealthy: Boolean get() = missingFiles.isEmpty() && loadFailure == null
}

class NativeLibraryLoadFailure(
    val fileName: String,
    val error: NativeLibraryLoadError,
)

/**
 * @property code Windows 的 `GetLastError` 错误代码, 例如 126 (找不到依赖的模块), 193 (不是有效的 Win32 程序), 1114 (DLL 初始化失败).
 * 其他系统为 `null`.
 * @property message 系统给出的说明, Windows 上来自 `FormatMessageW`, 其他系统来自 `dlerror`.
 */
class NativeLibraryLoadError(
    val code: Int?,
    val message: String,
)

fun interface NativeLibraryProbe {
    /**
     * 加载 [file]. 成功时返回 `null`.
     */
    fun load(file: File): NativeLibraryLoadError?
}

/**
 * mpv 运行时的平台, 与 mediamp 运行时工件的后缀一致, 例如 `windows-x64`.
 */
class MpvRuntimePlatform(
    val os: String,
    val arch: String,
) {
    val suffix: String get() = "$os-$arch"
    val manifestFileName: String get() = "mpv-natives-$suffix.txt"
    val wrapperFileName: String
        get() = when (os) {
            "windows" -> "mediampv.dll"
            "macos" -> "libmediampv.dylib"
            else -> "libmediampv.so"
        }

    companion object {
        fun current(): MpvRuntimePlatform = of(
            osName = System.getProperty("os.name").orEmpty(),
            osArch = System.getProperty("os.arch").orEmpty(),
        )

        fun of(osName: String, osArch: String): MpvRuntimePlatform {
            val name = osName.lowercase(Locale.ROOT)
            val os = when {
                name.contains("win") -> "windows"
                name.contains("mac") -> "macos"
                else -> "linux"
            }
            val arch = when (osArch.lowercase(Locale.ROOT)) {
                "aarch64", "arm64" -> "arm64"
                else -> "x64"
            }
            return MpvRuntimePlatform(os, arch)
        }
    }
}

/**
 * 用操作系统的动态库加载器加载文件, 返回系统自己的错误信息.
 *
 * - Windows: 与 mediamp 加载 `mediampv.dll` 时一样, 先用 `SetDllDirectoryW` 把文件所在目录加入依赖搜索路径, 再 `LoadLibraryExW`.
 *   失败时取 `GetLastError` 的错误代码, 用 `FormatMessageW` 取说明, 说明中的 `%1` 换成文件名.
 *   JDK 的 `UnsatisfiedLinkError` 消息在中文 Windows 上是乱码, 不使用它.
 * - Linux 和 macOS: `System.load`, 也就是 `dlopen(path, RTLD_LAZY)`. 它抛出的 [UnsatisfiedLinkError] 带有 `dlerror` 的原文.
 *   `dlerror` 的字符串会在本线程下一次调用 `dlsym` 等函数时释放, 所以不通过 JNA 单独调用 `dlerror` 再读取它.
 */
object SystemNativeLibraryProbe : NativeLibraryProbe {
    private val isWindows = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT).contains("win")

    override fun load(file: File): NativeLibraryLoadError? {
        val path = file.absolutePath
        return if (isWindows) loadWindows(path, file.absoluteFile.parentFile.absolutePath, file.name) else loadPosix(path)
    }

    private fun loadWindows(path: String, directory: String, fileName: String): NativeLibraryLoadError? {
        val kernel32 = DllProbeKernel32.INSTANCE
        kernel32.SetDllDirectoryW(WString(directory))
        try {
            if (kernel32.LoadLibraryExW(WString(path), null, 0) != null) return null
            val code = Native.getLastError()
            // 例如 193: "%1 不是有效的 Win32 应用程序。"
            val message = runCatching { Kernel32Util.formatMessage(code).trim().replace("%1", fileName) }.getOrNull()
            return NativeLibraryLoadError(code, message?.takeIf { it.isNotEmpty() } ?: "LoadLibraryExW failed")
        } finally {
            kernel32.SetDllDirectoryW(null)
        }
    }

    @Suppress("UnsafeDynamicallyLoadedCode")
    private fun loadPosix(path: String): NativeLibraryLoadError? {
        return try {
            System.load(path)
            null
        } catch (e: UnsatisfiedLinkError) {
            NativeLibraryLoadError(null, e.message?.takeIf { it.isNotBlank() } ?: e.toString())
        }
    }

    @Suppress("FunctionName")
    private interface DllProbeKernel32 : StdCallLibrary {
        fun SetDllDirectoryW(pathName: WString?): Boolean
        fun LoadLibraryExW(fileName: WString, file: Pointer?, flags: Int): Pointer?

        companion object {
            val INSTANCE: DllProbeKernel32 by lazy {
                Native.load("kernel32", DllProbeKernel32::class.java, W32APIOptions.DEFAULT_OPTIONS)
            }
        }
    }
}
