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
import java.io.EOFException
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.Locale

/**
 * 按 mediamp 打包的清单 (`mpv-natives-<os>-<arch>.txt`) 检查 mpv 运行时的原生库, 找出缺失的文件和第一个加载失败的库.
 *
 * 清单中的每个文件名都检查是否存在, 但每个库只加载一次. Linux 和 macOS 的包里, 一个库的几个版本名
 * (`libmpv.so.2.6.0`、`libmpv.so.2`、`libmpv.so`, 或 `libmpv.2.dylib`、`libmpv.dylib`) 是各自独立的拷贝, 不是符号链接.
 * 系统加载器把每份拷贝当成不同的库映射一次, macOS 上还会把同一个库里的 Objective-C 和 Swift 类定义两次.
 * 所以每个库只加载依赖它的库实际引用的那个文件: Linux 的 SONAME、macOS 上其他库的 `LC_LOAD_DYLIB` 引用的名字,
 * 都是只带主版本号的名字 (`libmpv.so.2`、`libmpv.2.dylib`). macOS 包里每份拷贝的 install name 都是它自己的文件名, 不能用来区分. 这个名字缺失时退而加载同一个库的其他版本名. 指向同一个文件的名字也只加载一次.
 *
 * 按清单顺序加载. Windows 的清单按 DLL 的依赖关系排序 (`libharfbuzz-0.dll` 和 `libfreetype-6.dll` 互相依赖, 前者在前),
 * JNI 入口 (`mediampv`) 排在最后. Linux 和 macOS 的清单不按依赖关系排序, 但打包的库从自己所在的目录解析打包的依赖
 * (`DT_RPATH` 的 `$ORIGIN`、`@loader_path`), 单独加载也能找到它们. Windows 上加载前用 `SetDllDirectoryW` 把运行时目录加入搜索路径.
 * 所以第一个加载失败的库和系统给出的说明能指出问题: 它自己损坏或被拦截, 或者它依赖的某个文件缺失
 * (缺失的文件同时出现在 [MpvRuntimeDiagnosis.missingFiles] 里) 或损坏, 或者缺少系统提供的库.
 *
 * 加载成功的库不会卸载. 诊断只在组件加载失败后和打包验证任务中运行, 加载的都是正常播放时也会加载的文件.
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
        val presentFiles = mutableListOf<Pair<String, File>>()
        for (entry in entries) {
            val file = locate(runtimeDirectory, entry)
            if (file == null) {
                missingFiles += entry
            } else {
                presentFiles += entry to file
            }
        }

        val filesToLoad = selectFilesToLoad(presentFiles.map { it.first }, platform).toSet()
        val loadedFiles = mutableListOf<File>()
        var loadFailure: NativeLibraryLoadFailure? = null
        for ((entry, file) in presentFiles) {
            if (entry !in filesToLoad) continue
            if (loadedFiles.any { isSameFile(it, file) }) continue
            val error = probe.load(file)
            if (error != null) {
                // 后面的库多半依赖它, 不再加载
                loadFailure = NativeLibraryLoadFailure(entry, error)
                break
            }
            loadedFiles += file
        }

        return MpvRuntimeDiagnosis(
            runtimeDirectory = runtimeDirectory,
            missingFiles = missingFiles,
            loadFailure = loadFailure,
        )
    }

    /**
     * 从存在的文件名 [presentEntries] (清单顺序) 中, 为每个库选出要加载的那一个, 保持清单顺序.
     */
    internal fun selectFilesToLoad(presentEntries: List<String>, platform: MpvRuntimePlatform): List<String> {
        val chosen = presentEntries
            .groupBy { VersionedLibraryName.parse(it, platform.os)?.library ?: it }
            .values
            .map { members ->
                members.firstOrNull { VersionedLibraryName.parse(it, platform.os)?.versionComponents == 1 }
                    ?: members.first()
            }
            .toSet()
        return presentEntries.filter { it in chosen }
    }

    private fun locate(runtimeDirectory: File, entry: String): File? {
        return listOf(runtimeDirectory, runtimeDirectory.resolve(ISOLATED_LIBRARY_DIR))
            .map { it.resolve(entry) }
            .firstOrNull { it.isFile }
    }

    private fun isSameFile(a: File, b: File): Boolean {
        return runCatching { Files.isSameFile(a.toPath(), b.toPath()) }.getOrDefault(false)
    }
}

/**
 * Linux 和 macOS 上带版本号的库文件名, 例如 `libavutil.so.60.8.100` 和 `libavutil.60.8.100.dylib` 的库都是 `libavutil`, 版本号有 3 段.
 */
internal class VersionedLibraryName(
    val library: String,
    val versionComponents: Int,
) {
    companion object {
        private val linuxName = Regex("""^(.+?)\.so((?:\.\d+)*)$""")
        private val macosName = Regex("""^(.+?)((?:\.\d+)*)\.dylib$""")

        /**
         * Windows 的 DLL 只有一个文件名, 返回 `null`; 不是库的文件名也返回 `null`.
         */
        fun parse(fileName: String, os: String): VersionedLibraryName? {
            val match = when (os) {
                "linux" -> linuxName.matchEntire(fileName)
                "macos" -> macosName.matchEntire(fileName)
                else -> null
            } ?: return null
            val version = match.groupValues[2]
            return VersionedLibraryName(
                library = match.groupValues[1],
                versionComponents = version.count { it == '.' },
            )
        }
    }
}

class MpvRuntimeDiagnosis(
    val runtimeDirectory: File,
    /**
     * 清单中列出, 但在运行时目录中找不到的文件. 找不到清单时也包括清单本身.
     */
    val missingFiles: List<String>,
    /**
     * 第一个加载失败的文件. 所有存在的库都能加载时为 `null`.
     */
    val loadFailure: NativeLibraryLoadFailure?,
) {
    val isHealthy: Boolean get() = missingFiles.isEmpty() && loadFailure == null
}

class NativeLibraryLoadFailure(
    val fileName: String,
    val error: NativeLibraryLoadError,
) {
    /**
     * 用于日志和复制的诊断信息的说明: [NativeLibraryLoadError.message] 中的 `%1` 换成 [fileName],
     * 错误可能来自依赖的文件时换成 "[fileName] or a file it depends on".
     */
    fun describeError(): String = error.message.replace(
        "%1",
        if (error.mayBeCausedByDependency) "$fileName or a file it depends on" else fileName,
    )
}

/**
 * @property code Windows 的 `GetLastError` 错误代码, 例如 126 (找不到依赖的模块), 193 (不是有效的 Win32 程序), 1114 (DLL 初始化失败).
 * 其他系统为 `null`.
 * @property message 系统给出的说明, Windows 上来自 `FormatMessageW`, 其他系统来自 `dlerror`.
 * Windows 的说明可能含有 `%1`, 指加载失败的模块, 展示前替换 (见 [NativeLibraryLoadFailure.describeError]).
 * @property mayBeCausedByDependency 文件本身是本机能加载的库, 系统说明里的 `%1` 可能指它依赖的文件. 只在 Windows 上判断,
 * 见 [SystemNativeLibraryProbe].
 */
class NativeLibraryLoadError(
    val code: Int?,
    val message: String,
    val mayBeCausedByDependency: Boolean = false,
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
 *   失败时取 `GetLastError` 的错误代码, 用 `FormatMessageW` 取说明. JDK 的 `UnsatisfiedLinkError` 消息在中文 Windows 上是乱码, 不使用它.
 *   说明中的 `%1` (例如 193: "%1 不是有效的 Win32 应用程序。") 指加载失败的模块, 可能是这个文件, 也可能是它依赖的某个文件,
 *   系统不说是哪一个. 文件自己的 PE 头有效且架构与本进程一致时, 出错的多半是它依赖的文件, 记为 [NativeLibraryLoadError.mayBeCausedByDependency].
 *   例如 `libharfbuzz-0.dll` 和 `libfreetype-6.dll` 互相依赖, 后者损坏时加载前者就得到 193.
 * - Linux 和 macOS: `System.load`, 也就是 `dlopen(path, RTLD_LAZY)`. 它抛出的 [UnsatisfiedLinkError] 带有 `dlerror` 的原文.
 *   `dlerror` 的字符串会在本线程下一次调用 `dlsym` 等函数时释放, 所以不通过 JNA 单独调用 `dlerror` 再读取它.
 */
object SystemNativeLibraryProbe : NativeLibraryProbe {
    private val isWindows = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT).contains("win")

    override fun load(file: File): NativeLibraryLoadError? {
        return if (isWindows) loadWindows(file.absoluteFile) else loadPosix(file.absolutePath)
    }

    private fun loadWindows(file: File): NativeLibraryLoadError? {
        val kernel32 = DllProbeKernel32.INSTANCE
        kernel32.SetDllDirectoryW(WString(file.parentFile.absolutePath))
        try {
            if (kernel32.LoadLibraryExW(WString(file.absolutePath), null, 0) != null) return null
            val code = Native.getLastError()
            val message = runCatching { Kernel32Util.formatMessage(code).trim() }.getOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?: "LoadLibraryExW failed"
            return NativeLibraryLoadError(
                code,
                message,
                mayBeCausedByDependency = "%1" in message && PeImage.isLoadableByCurrentProcess(file),
            )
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

/**
 * 读取 Windows PE 文件头, 判断文件本身是不是本进程能加载的 DLL.
 */
internal object PeImage {
    const val MACHINE_I386 = 0x014c
    const val MACHINE_AMD64 = 0x8664
    const val MACHINE_ARM64 = 0xAA64

    /**
     * 文件有 `MZ` 头, `e_lfanew` 处有 `PE\0\0` 签名, 且 COFF 头的 Machine 与 [osArch] 一致. [osArch] 未知时不比较架构.
     */
    fun isLoadableByCurrentProcess(file: File, osArch: String = System.getProperty("os.arch").orEmpty()): Boolean {
        val machine = readMachine(file) ?: return false
        val expected = machineOf(osArch) ?: return true
        return machine == expected
    }

    /**
     * COFF 头的 Machine 字段. 不是 PE 文件或读取失败时为 `null`.
     */
    fun readMachine(file: File): Int? {
        return try {
            RandomAccessFile(file, "r").use { input ->
                if (input.length() < 0x40) return null
                if (input.read() != 'M'.code || input.read() != 'Z'.code) return null
                input.seek(0x3C)
                val peOffset = input.readLittleEndian(4)
                if (peOffset + 6 > input.length()) return null
                input.seek(peOffset)
                if (input.readLittleEndian(4) != 0x00004550L) return null // "PE\0\0"
                input.readLittleEndian(2).toInt()
            }
        } catch (_: Exception) {
            null
        }
    }

    fun machineOf(osArch: String): Int? = when (osArch.lowercase(Locale.ROOT)) {
        "amd64", "x86_64" -> MACHINE_AMD64
        "aarch64", "arm64" -> MACHINE_ARM64
        "x86", "i386", "i486", "i586", "i686" -> MACHINE_I386
        else -> null
    }

    private fun RandomAccessFile.readLittleEndian(bytes: Int): Long {
        var value = 0L
        for (i in 0 until bytes) {
            val b = read()
            if (b < 0) throw EOFException()
            value = value or (b.toLong() shl (8 * i))
        }
        return value
    }
}
