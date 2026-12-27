/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.utils.httpdownloader

import kotlinx.coroutines.runBlocking
import org.openani.mediamp.ffmpeg.FFmpegKit
import java.io.File

/**
 * 用随应用分发的 FFmpeg 生成测试视频.
 */
internal object FfmpegSamples {
    private val runtime by lazy { FFmpegKit.useDefaultRuntimeLibraryDirectory() }

    /**
     * 让本进程可以执行 FFmpeg.
     */
    fun prepareRuntime() {
        runtime
    }

    /**
     * 生成 10 秒带音频的视频, 容器格式取决于 [name] 的扩展名.
     */
    fun generate(dir: File, name: String, vararg muxerOptions: String): ByteArray {
        prepareRuntime()
        val file = File(dir, name)
        val result = runBlocking {
            FFmpegKit().execute(
                listOf(
                    "-y", "-nostdin",
                    "-f", "lavfi", "-i", "testsrc2=size=320x240:rate=24",
                    "-f", "lavfi", "-i", "sine=frequency=440",
                    "-t", "10",
                    "-c:v", "mpeg4", "-b:v", "600k", "-c:a", "aac",
                    *muxerOptions,
                    file.absolutePath,
                ),
            )
        }
        check(result.isSuccess) { "Failed to generate $name: $result" }
        return file.readBytes()
    }
}
