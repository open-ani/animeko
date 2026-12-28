/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.utils.httpdownloader

import org.openani.mediamp.ffmpeg.FFmpegLogMessage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * 除注明的以外, 日志取自 FFmpeg 8.0.1 对相应文件的实际输出, 只改了路径.
 */
class FfmpegReadClassifierTest {
    @Test
    fun `exit code 0 is readable even with error lines`() {
        // 被截断的 Matroska: demuxer 报错后把已有的部分读完, 命令成功.
        val result = classify(0, "[16] [matroska,webm @ 0x846a08000] File ended prematurely")

        assertEquals(FfmpegReadResult.Readable, result)
    }

    @Test
    fun `recognized container that cannot be opened is broken`() {
        val result = classify(
            INVALID_DATA_EXIT_CODE,
            "[16] [mov,mp4,m4a,3gp,3g2,mj2 @ 0x846a08000] moov atom not found",
            "[16] [in#0 @ 0x846d58000] Error opening input: Invalid data found when processing input",
            "[16] Error opening input file /downloads/video.mp4.",
            "[8] Error opening input files: Invalid data found when processing input",
        )

        assertEquals(
            "moov atom not found; Error opening input: Invalid data found when processing input",
            assertIs<FfmpegReadResult.Broken>(result).reason,
        )
    }

    @Test
    fun `recognized container whose header is cut off is broken`() {
        val result = classify(
            -541478725, // AVERROR_EOF
            "[24] [mov,mp4,m4a,3gp,3g2,mj2 @ 0x846a08000] reached eof, corrupted STTS atom",
            "[16] [mov,mp4,m4a,3gp,3g2,mj2 @ 0x846a08000] error reading header",
            "[16] [in#0 @ 0x846d58000] Error opening input: End of file",
            "[16] Error opening input file /downloads/video.mp4.",
            "[8] Error opening input files: End of file",
        )

        assertEquals(
            "error reading header; Error opening input: End of file",
            assertIs<FfmpegReadResult.Broken>(result).reason,
        )
    }

    @Test
    fun `format guessed from the extension is inconclusive`() {
        val result = classify(
            INVALID_DATA_EXIT_CODE,
            "[24] [mov,mp4,m4a,3gp,3g2,mj2 @ 0x846a08000] Format mov,mp4,m4a,3gp,3g2,mj2 detected only with low score of 1, misdetection possible!",
            "[16] [mov,mp4,m4a,3gp,3g2,mj2 @ 0x846a08000] moov atom not found",
            "[16] [in#0 @ 0x846d58000] Error opening input: Invalid data found when processing input",
            "[16] Error opening input file /downloads/video.mp4.",
            "[8] Error opening input files: Invalid data found when processing input",
        )

        assertEquals(FfmpegReadResult.Inconclusive, result)
    }

    @Test
    fun `content no demuxer was chosen for is inconclusive`() {
        val result = classify(
            INVALID_DATA_EXIT_CODE,
            "[16] [in#0 @ 0x846d58000] Error opening input: Invalid data found when processing input",
            "[16] Error opening input file /downloads/video.ts.",
            "[8] Error opening input files: Invalid data found when processing input",
        )

        assertEquals(FfmpegReadResult.Inconclusive, result)
    }

    @Test
    fun `mp4 whose data ends early is broken`() {
        val result = classify(
            INVALID_DATA_EXIT_CODE,
            "[24] [mov,mp4,m4a,3gp,3g2,mj2 @ 0x846a08000] Packet corrupt (stream = 0, dts = 211968).",
            "[8] [in#0/mov,mp4,m4a,3gp,3g2,mj2 @ 0x846d58000] corrupt input packet in stream 0",
            "[16] [in#0/mov,mp4,m4a,3gp,3g2,mj2 @ 0x846d58000] Task finished with error code: -1094995529 (Invalid data found when processing input)",
            "[16] [in#0/mov,mp4,m4a,3gp,3g2,mj2 @ 0x846d58000] Terminating thread with return code -1094995529 (Invalid data found when processing input)",
        )

        assertEquals(
            "corrupt input packet in stream 0; " +
                    "Task finished with error code: -1094995529 (Invalid data found when processing input)",
            assertIs<FfmpegReadResult.Broken>(result).reason,
        )
    }

    @Test
    fun `mp4 missing bytes in the middle is broken`() {
        // 缺口之后的数据全部错位, 各个流的 parser 为每个数据包报错, 直到末尾的数据包读不完整.
        // parser 的两行取自实际输出, 其余几行的数字是另写的.
        val result = classify(
            INVALID_DATA_EXIT_CODE,
            "[16] [h264 @ 0x846a0c000] Invalid NAL unit size (-117361343 > 3146).",
            "[16] [h264 @ 0x846a0c000] missing picture in access unit with size 3150",
            "[24] [mov,mp4,m4a,3gp,3g2,mj2 @ 0x846a08000] Packet corrupt (stream = 1, dts = 441344).",
            "[8] [in#0/mov,mp4,m4a,3gp,3g2,mj2 @ 0x846d58000] corrupt input packet in stream 1",
            "[16] [in#0/mov,mp4,m4a,3gp,3g2,mj2 @ 0x846d58000] Task finished with error code: -1094995529 (Invalid data found when processing input)",
        )

        assertEquals(
            "corrupt input packet in stream 1; " +
                    "Task finished with error code: -1094995529 (Invalid data found when processing input)",
            assertIs<FfmpegReadResult.Broken>(result).reason,
        )
    }

    @Test
    fun `corrupt packet in mpegts is inconclusive`() {
        val result = classify(
            INVALID_DATA_EXIT_CODE,
            "[24] [mpegts @ 0x846a08000] PES packet size mismatch",
            "[24] [mpegts @ 0x846a08000] Packet corrupt (stream = 1, dts = 1666180).",
            "[8] [in#0/mpegts @ 0x846d58000] corrupt input packet in stream 1",
            "[16] [in#0/mpegts @ 0x846d58000] Task finished with error code: -1094995529 (Invalid data found when processing input)",
            "[16] [in#0/mpegts @ 0x846d58000] Terminating thread with return code -1094995529 (Invalid data found when processing input)",
        )

        assertEquals(FfmpegReadResult.Inconclusive, result)
    }

    @Test
    fun `io error while reading mp4 is inconclusive`() {
        // 没有实际复现过, 按 fftools 报告读取错误的格式写的.
        val result = classify(
            -5,
            "[16] [in#0/mov,mp4,m4a,3gp,3g2,mj2 @ 0x846d58000] Error during demuxing: Input/output error",
            "[16] [in#0/mov,mp4,m4a,3gp,3g2,mj2 @ 0x846d58000] Task finished with error code: -5 (Input/output error)",
        )

        assertEquals(FfmpegReadResult.Inconclusive, result)
    }

    @Test
    fun `input that cannot be read from disk is inconclusive`() {
        val missing = classify(
            -2,
            "[16] [in#0 @ 0x846d58000] Error opening input: No such file or directory",
            "[16] Error opening input file /downloads/video.mp4.",
            "[8] Error opening input files: No such file or directory",
        )
        // Matroska 的文件头被截断时也是这个错误.
        val ioError = classify(
            -5,
            "[16] [matroska,webm @ 0x846a08000] File ended prematurely",
            "[16] [in#0 @ 0x846d58000] Error opening input: Input/output error",
            "[16] Error opening input file /downloads/video.mkv.",
            "[8] Error opening input files: Input/output error",
        )

        assertEquals(FfmpegReadResult.Inconclusive, missing)
        assertEquals(FfmpegReadResult.Inconclusive, ioError)
    }

    @Test
    fun `output failure is inconclusive`() {
        // 取自输出所在目录不存在时的输出, 路径换成了 Windows 的空设备.
        val cannotOpen = classify(
            -2,
            "[8] [out#0/matroska @ 0x846d58140] Error opening output NUL: No such file or directory",
            "[16] Error opening output file NUL.",
            "[8] Error opening output files: No such file or directory",
        )
        val noStreams = classify(
            -22,
            "[16] [out#0/matroska @ 0x846d58140] Output file does not contain any stream",
            "[16] Error opening output file /dev/null.",
            "[8] Error opening output files: Invalid argument",
        )
        val muxerRejects = classify(
            -22,
            "[16] [matroska @ 0x846a08000] sample rate not set",
            "[16] [out#0/matroska @ 0x846d58140] Could not write header (incorrect codec parameters ?): Invalid argument",
        )

        assertEquals(FfmpegReadResult.Inconclusive, cannotOpen)
        assertEquals(FfmpegReadResult.Inconclusive, noStreams)
        assertEquals(FfmpegReadResult.Inconclusive, muxerRejects)
    }

    @Test
    fun `failure without log is inconclusive`() {
        assertEquals(FfmpegReadResult.Inconclusive, classify(1))
        // iOS 的 FFmpegKit 在命令失败时追加的多行调试信息, 按它的源码写的.
        assertEquals(
            FfmpegReadResult.Inconclusive,
            classifyFfmpegRead(
                1,
                listOf(FFmpegLogMessage(16, "\n[FFmpegKit debug]\nbinarySource=apple-framework\ncommand=ffmpeg -i [in#0 @ x] y\nexitCode=1\n")),
            ),
        )
    }

    /**
     * @param lines 形如 `[16] message`, 方括号里是日志级别
     */
    private fun classify(exitCode: Int, vararg lines: String): FfmpegReadResult = classifyFfmpegRead(
        exitCode,
        lines.map { line ->
            FFmpegLogMessage(
                level = line.substringAfter('[').substringBefore(']').toInt(),
                line = line.substringAfter("] "),
            )
        },
    )

    private companion object {
        // AVERROR_INVALIDDATA
        const val INVALID_DATA_EXIT_CODE = -1094995529
    }
}
