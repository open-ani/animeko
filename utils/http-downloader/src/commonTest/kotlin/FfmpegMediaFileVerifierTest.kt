/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.utils.httpdownloader

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import me.him188.ani.utils.io.deleteRecursively
import me.him188.ani.utils.io.resolve
import org.openani.mediamp.ffmpeg.FFmpegLogMessage
import org.openani.mediamp.ffmpeg.FFmpegResult
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock

/**
 * [FfmpegMediaFileVerifier] 如何对待文件内容与 FFmpeg 的结果. FFmpeg 的执行是假的,
 * 真实 FFmpeg 对各种损坏文件的反应见 desktopTest 的 `FfmpegMediaFileVerifierRealTest`.
 */
class FfmpegMediaFileVerifierTest {
    private val dir = SystemTemporaryDirectory.resolve("test-media-verifier-${Clock.System.now().toEpochMilliseconds()}")
    private val executedArgs = mutableListOf<List<String>>()

    @BeforeTest
    fun setup() {
        SystemFileSystem.createDirectories(dir)
    }

    @AfterTest
    fun cleanup() {
        SystemFileSystem.deleteRecursively(dir)
    }

    @Test
    fun `file FFmpeg reads to the end is accepted`() = runTest {
        val file = file("video.mp4", BINARY_HEAD)

        val verdict = verifier(exitCode = 0).verify(file)

        assertEquals(MediaFileVerdict.Accepted, verdict)
        val args = executedArgs.single()
        assertTrue("-xerror" in args, args.toString())
        assertTrue(args[args.indexOf("-i") + 1].endsWith("video.mp4"), args.toString())
        assertTrue(args.last() == "/dev/null" || args.last() == "NUL", args.toString())
    }

    @Test
    fun `file FFmpeg reads to the end is accepted whatever it starts with`() = runTest {
        // 伪装成图片的视频: 图片的文件头之后是 FFmpeg 读得出的数据.
        assertEquals(MediaFileVerdict.Accepted, verifier(exitCode = 0).verify(file("disguised.mp4", PNG_HEAD)))
        assertEquals(MediaFileVerdict.Accepted, verifier(exitCode = 0).verify(file("text.mp4", HTML.encodeToByteArray())))
    }

    @Test
    fun `file FFmpeg reports as broken is unplayable`() = runTest {
        val verdict = verifier(
            exitCode = -1094995529,
            FFmpegLogMessage(16, "[mov,mp4,m4a,3gp,3g2,mj2 @ 0x846a08000] moov atom not found"),
            FFmpegLogMessage(16, "[in#0 @ 0x846d58000] Error opening input: Invalid data found when processing input"),
        ).verify(file("video.mp4", BINARY_HEAD))

        assertEquals(
            MediaFileVerdict.Unplayable("moov atom not found; Error opening input: Invalid data found when processing input"),
            verdict,
        )
    }

    @Test
    fun `binary file FFmpeg cannot judge is accepted`() = runTest {
        val verdict = verifier(exitCode = -1094995529, *UNRECOGNIZED_LOG).verify(file("video.mp4", BINARY_HEAD))

        assertEquals(MediaFileVerdict.Accepted, verdict)
    }

    @Test
    fun `empty file FFmpeg cannot judge is unplayable`() = runTest {
        val verdict = verifier(exitCode = -1094995529, *UNRECOGNIZED_LOG).verify(file("empty.mp4", ByteArray(0)))

        assertEquals(MediaFileVerdict.Unplayable("The file is empty"), verdict)
    }

    @Test
    fun `text file FFmpeg cannot judge is unplayable`() = runTest {
        val verdict = verifier(exitCode = -1094995529, *UNRECOGNIZED_LOG).verify(file("page.mp4", HTML.encodeToByteArray()))

        val reason = assertIs<MediaFileVerdict.Unplayable>(verdict).reason
        assertTrue(reason.startsWith("The file is text instead of media: <!DOCTYPE html> <html> <body>签名已过期"), reason)
    }

    @Test
    fun `image file FFmpeg cannot judge is unplayable`() = runTest {
        fun verdictOf(name: String, head: ByteArray) = runBlocking {
            verifier(exitCode = -1094995529, *UNRECOGNIZED_LOG).verify(file(name, head + ByteArray(2048) { it.toByte() }))
        }

        assertEquals(MediaFileVerdict.Unplayable("The file is a PNG image instead of media"), verdictOf("a.mp4", PNG_HEAD))
        assertEquals(
            MediaFileVerdict.Unplayable("The file is a JPEG image instead of media"),
            verdictOf("b.mp4", byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())),
        )
        assertEquals(
            MediaFileVerdict.Unplayable("The file is a GIF image instead of media"),
            verdictOf("c.mp4", "GIF89a".encodeToByteArray() + byteArrayOf(1, 0, 1, 0)),
        )
        assertEquals(
            MediaFileVerdict.Unplayable("The file is a WebP image instead of media"),
            verdictOf("d.mp4", "RIFF".encodeToByteArray() + byteArrayOf(0x24, 0, 0, 0) + "WEBPVP8 ".encodeToByteArray()),
        )
        // 同样以 RIFF 开头的 AVI.
        assertEquals(
            MediaFileVerdict.Accepted,
            verdictOf("e.mp4", "RIFF".encodeToByteArray() + byteArrayOf(0x24, 0, 0, 0) + "AVI LIST".encodeToByteArray()),
        )
    }

    @Test
    fun `non-media file is unplayable when FFmpeg cannot run`() = runTest {
        val verifier = FfmpegMediaFileVerifier(SystemFileSystem, Dispatchers.Default) { _, _ ->
            throw IllegalStateException("FFmpeg runtime is not available")
        }

        assertEquals(MediaFileVerdict.Accepted, verifier.verify(file("video.mp4", BINARY_HEAD)))
        assertEquals(MediaFileVerdict.Unplayable("The file is empty"), verifier.verify(file("empty.mp4", ByteArray(0))))
    }

    private fun verifier(exitCode: Int = 0, vararg log: FFmpegLogMessage) =
        FfmpegMediaFileVerifier(SystemFileSystem, Dispatchers.Default) { args, onLog ->
            executedArgs += args
            log.forEach(onLog)
            FFmpegResult(exitCode)
        }

    private fun file(name: String, content: ByteArray): Path = dir.resolve(name).also { path ->
        SystemFileSystem.sink(path).buffered().use { it.write(content) }
    }

    private companion object {
        // MP4 的开头: 一个 ftyp box.
        val BINARY_HEAD = byteArrayOf(0, 0, 0, 0x18) + "ftypisom".encodeToByteArray() + ByteArray(1024)
        val PNG_HEAD = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10)
        val HTML = "<!DOCTYPE html>\n<html>\n  <body>签名已过期 sign expired</body>\n</html>\n".repeat(50)

        // 没有 demuxer 认出内容, 格式是按扩展名猜的.
        val UNRECOGNIZED_LOG = arrayOf(
            FFmpegLogMessage(
                24,
                "[mov,mp4,m4a,3gp,3g2,mj2 @ 0x846a08000] Format mov,mp4,m4a,3gp,3g2,mj2 detected only with low score of 1, misdetection possible!",
            ),
            FFmpegLogMessage(16, "[mov,mp4,m4a,3gp,3g2,mj2 @ 0x846a08000] moov atom not found"),
            FFmpegLogMessage(16, "[in#0 @ 0x846d58000] Error opening input: Invalid data found when processing input"),
        )
    }
}
