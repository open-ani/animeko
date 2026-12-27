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
import kotlinx.io.files.Path
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.TestInstance
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * 用随应用分发的 FFmpeg 验证各种完好与损坏的文件.
 *
 * [FfmpegMediaFileVerifier] 的判断依赖 FFmpeg 的日志格式与这个构建里有哪些 muxer,
 * 升级 FFmpeg 后这些行为有变化时由这里发现.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FfmpegMediaFileVerifierRealTest {
    private val dir: File = Files.createTempDirectory("ffmpeg-media-file-verifier-test").toFile()

    private val verifier = FfmpegMediaFileVerifier()

    private lateinit var fastStartMp4: ByteArray
    private lateinit var mp4: ByteArray
    private lateinit var mkv: ByteArray
    private lateinit var ts: ByteArray

    @BeforeAll
    fun generateSamples() {
        // moov 在文件开头, 在线视频常见的布局.
        fastStartMp4 = FfmpegSamples.generate(dir, "faststart.mp4", "-movflags", "+faststart")
        // moov 在文件末尾.
        mp4 = FfmpegSamples.generate(dir, "plain.mp4")
        mkv = FfmpegSamples.generate(dir, "sample.mkv")
        ts = FfmpegSamples.generate(dir, "sample.ts")
    }

    @AfterAll
    fun cleanup() {
        dir.deleteRecursively()
    }

    // ---- 完好的文件 ----

    @Test
    fun `intact files are read to the end`() {
        // 丢弃数据用的输出在这个系统上写不了时, 完好的文件得到的是 Inconclusive: 文件照样被接受, 而验证形同虚设.
        assertEquals(FfmpegReadResult.Readable, readThrough("a.mp4", fastStartMp4))
        assertEquals(FfmpegReadResult.Readable, readThrough("b.mp4", mp4))
        assertEquals(FfmpegReadResult.Readable, readThrough("c.mkv", mkv))
        assertEquals(FfmpegReadResult.Readable, readThrough("d.ts", ts))
    }

    @Test
    fun `intact files are accepted`() {
        assertAccepted("a.mp4", fastStartMp4)
        assertAccepted("b.mp4", mp4)
        assertAccepted("c.mkv", mkv)
        assertAccepted("d.ts", ts)
    }

    @Test
    fun `container that does not match the extension is accepted`() {
        assertAccepted("mkv-content.mp4", mkv)
        assertAccepted("mp4-content.mkv", fastStartMp4)
        assertAccepted("ts-content.mp4", ts)
    }

    @Test
    fun `mp4 followed by junk is accepted`() {
        assertAccepted("junk.mp4", fastStartMp4 + ByteArray(1500) { (it * 13 + 5).toByte() })
        assertAccepted("junk2.mp4", mp4 + ByteArray(1500) { (it * 13 + 5).toByte() })
    }

    @Test
    fun `file in a directory with non-ASCII name is read to the end`() {
        // 路径没能原样传给 FFmpeg 时它打不开文件, 文件照样被接受: 这里要的是真的读过.
        File(dir, "缓存 目录").mkdirs()
        assertEquals(FfmpegReadResult.Readable, readThrough("缓存 目录/视频.mp4", fastStartMp4))
    }

    // ---- 损坏的 MP4 ----

    @Test
    fun `truncated mp4 is unplayable`() {
        assertUnplayable("a.mp4", fastStartMp4.copyOf(fastStartMp4.size * 6 / 10))
        assertUnplayable("b.mp4", mp4.copyOf(mp4.size * 6 / 10))
        // 只少了最后 4KB.
        assertUnplayable("c.mp4", fastStartMp4.copyOf(fastStartMp4.size - 4096))
        assertUnplayable("d.mp4", mp4.copyOf(mp4.size - 4096))
    }

    @Test
    fun `mp4 missing bytes in the middle is unplayable`() {
        // 分片被截断后仍被拼接的结果: 缺口之后的内容全部错位.
        assertUnplayable("a.mp4", fastStartMp4.withoutBytes(at = fastStartMp4.size * 4 / 10, count = 64 * 1024))
        assertUnplayable("b.mp4", mp4.withoutBytes(at = mp4.size * 4 / 10, count = 64 * 1024))
    }

    @Test
    fun `mp4 with only its header is unplayable`() {
        val reason = assertUnplayable("a.mp4", fastStartMp4.copyOf(20))

        assertTrue("moov atom not found" in reason, reason)
    }

    // ---- 不是媒体的内容 ----

    @Test
    fun `text is unplayable`() {
        assertUnplayable("page.mp4", "<!DOCTYPE html><html><body>sign expired</body></html>".repeat(100).encodeToByteArray())
        assertUnplayable("error.mkv", """{"code": 403, "message": "forbidden"}""".encodeToByteArray())
        assertUnplayable(
            "playlist.mp4",
            "#EXTM3U\n#EXT-X-TARGETDURATION:5\n#EXTINF:4.0,\nhttps://example.com/a.ts\n#EXT-X-ENDLIST\n".encodeToByteArray(),
        )
    }

    @Test
    fun `empty file is unplayable`() {
        assertUnplayable("empty.mp4", ByteArray(0))
    }

    @Test
    fun `image is unplayable`() {
        val reason = assertUnplayable("placeholder.mp4", PNG_HEAD + ByteArray(50_000) { (it * 7).toByte() })

        assertEquals("The file is a PNG image instead of media", reason)
    }

    @Test
    fun `mpegts behind an image header is accepted`() {
        // 伪装成图片的分片: FFmpeg 跳过图片的文件头找到 MPEG-TS 的数据.
        assertAccepted("disguised.mp4", PNG_HEAD + ByteArray(200) { (it * 7).toByte() } + ts)
    }

    // ---- 判断不了的情况 ----

    @Test
    fun `binary content no demuxer recognizes is accepted`() {
        // FLV 的文件头. 这个 FFmpeg 构建没有 FLV demuxer, 而 Android 的播放器支持它.
        val flvLike = byteArrayOf('F'.code.toByte(), 'L'.code.toByte(), 'V'.code.toByte(), 1, 5, 0, 0, 0, 9, 0, 0, 0, 0) +
                ByteArray(100_000) { (it * 31 + it / 7).toByte() }

        assertAccepted("video.mp4", flvLike)
        assertAccepted("video.mkv", flvLike)
    }

    @Test
    fun `damaged matroska and mpegts are accepted`() {
        // demuxer 跳过损坏的数据, 把剩下的读完.
        assertAccepted("truncated.mkv", mkv.copyOf(mkv.size * 6 / 10))
        assertAccepted("hole.mkv", mkv.withoutBytes(at = mkv.size * 4 / 10, count = 64 * 1024))
        assertAccepted("hole.ts", ts.withoutBytes(at = ts.size * 4 / 10, count = 64 * 1024))
        // MPEG-TS 的损坏包对 FFmpeg 是致命错误 (-xerror), 对播放器不是.
        assertAccepted("truncated.ts", ts.copyOf(ts.size * 6 / 10))
    }

    private fun assertAccepted(name: String, content: ByteArray) {
        assertEquals(MediaFileVerdict.Accepted, verify(name, content), name)
    }

    /**
     * @return 判为无法播放的原因
     */
    private fun assertUnplayable(name: String, content: ByteArray): String =
        assertIs<MediaFileVerdict.Unplayable>(verify(name, content), name).reason

    private fun verify(name: String, content: ByteArray): MediaFileVerdict =
        runBlocking { verifier.verify(write(name, content)) }

    private fun readThrough(name: String, content: ByteArray): FfmpegReadResult =
        runBlocking { verifier.readThrough(write(name, content)) }

    private fun write(name: String, content: ByteArray): Path =
        Path(File(dir, name).apply { writeBytes(content) }.absolutePath)

    private fun ByteArray.withoutBytes(at: Int, count: Int): ByteArray =
        copyOfRange(0, at) + copyOfRange(at + count, size)

    private companion object {
        val PNG_HEAD = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10)
    }
}
