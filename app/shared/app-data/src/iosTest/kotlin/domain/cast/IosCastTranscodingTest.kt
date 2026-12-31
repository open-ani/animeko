/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import me.him188.ani.app.domain.cast.danmaku.CastDanmaku
import me.him188.ani.app.domain.cast.danmaku.CastDanmakuStyle
import me.him188.ani.app.domain.cast.transcode.CastTranscoder
import me.him188.ani.app.domain.cast.transcode.FFmpegKitCastFFmpeg
import me.him188.ani.app.domain.foundation.DefaultHttpClientProvider
import me.him188.ani.app.domain.media.hls.PlatformHlsPlaybackPreparer
import me.him188.ani.app.domain.media.hls.TsPacketReader
import me.him188.ani.app.domain.media.hls.rawHttpGet
import me.him188.ani.app.domain.media.player.data.AniSystemFileMediaData
import me.him188.ani.app.domain.settings.NoProxyProvider
import me.him188.ani.danmaku.api.DanmakuContent
import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.DanmakuLocation
import me.him188.ani.danmaku.api.DanmakuServiceId
import me.him188.ani.danmaku.ui.DanmakuConfig
import org.openani.mediamp.source.MediaExtraFiles
import org.openani.mediamp.source.SystemFileMediaData
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * 在 iOS 上用应用内置的 FFmpeg 把弹幕画进视频. 与别的平台不同的地方都在里面: 字体由 Core Text 按名字找,
 * 编码器是 VideoToolbox, FFmpeg 读的源由 Kotlin/Native 的 socket 转发.
 *
 * 转码的调度与各种媒体的处理由桌面端的测试覆盖; 这里只关注这条管线在 iOS 上走得通.
 */
class IosCastTranscodingTest {
    @Test
    fun `transcodes a local file with danmaku drawn in`() = runBlocking {
        val ffmpeg = FFmpegKitCastFFmpeg()
        val transcoder = CastTranscoder(ffmpeg)
        val support = transcoder.support()
        if (support == null) {
            println("Skipped: this device cannot draw danmaku into the video")
            return@runBlocking
        }

        val clip = Path(SystemTemporaryDirectory, "cast-transcoding-${Random.nextInt(0, Int.MAX_VALUE)}.mkv")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = DefaultHttpClientProvider(NoProxyProvider, scope)
        try {
            withTimeout(3.minutes) {
                val exitCode = ffmpeg.execute(
                    listOf(
                        "-hide_banner", "-nostdin", "-y", "-loglevel", "error",
                        "-f", "lavfi", "-i", "testsrc2=size=640x360:rate=24000/1001",
                        "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000",
                        "-t", "30", "-c:v", "mpeg4", "-q:v", "6", "-g", "48", "-c:a", "aac", clip.toString(),
                    ),
                )
                assertEquals(0, exitCode, "generating the clip")

                val danmaku = CastDanmaku(
                    List(60) { index ->
                        DanmakuInfo(
                            "id-$index", DanmakuServiceId.Animeko, "sender",
                            DanmakuContent(index * 500L, 0xFFFFFF, "弹幕 $index", DanmakuLocation.NORMAL),
                        )
                    },
                    CastDanmakuStyle.from(DanmakuConfig.Default),
                )
                val publisher = CastMediaPublisher(provider, PlatformHlsPlaybackPreparer(provider), transcoder)
                val media = publisher.publish(
                    AniSystemFileMediaData(SystemFileMediaData(clip, MediaExtraFiles.EMPTY)),
                    localAddress = "127.0.0.1",
                    options = CastMediaOptions(danmaku = flowOf(danmaku)),
                )
                try {
                    assertTrue(media.hasDanmaku, "the media should be transcoded")
                    val playlist = assertNotNull(rawHttpGet(media.uri)).body.decodeToString()
                    // 每片 96 帧即 4.004 秒; 30 秒是 7 片再加一截
                    assertEquals(8, playlist.lines().count { it.endsWith(".ts") }, playlist)

                    val base = media.uri.substringBeforeLast('/')
                    suspend fun videoPts(index: Int): Long {
                        val response = assertNotNull(rawHttpGet("$base/$index.ts"))
                        assertEquals(200, response.status, "segment $index")
                        return assertNotNull(TsPacketReader.firstPts(response.body), "no video in segment $index")
                    }

                    // 各次转码的分片在一条时间轴上: 先从头, 再跳到后面, 再跳回来
                    val first = videoPts(0)
                    assertEquals(first + 5 * SEGMENT_TICKS, videoPts(5))
                    assertEquals(first + 7 * SEGMENT_TICKS, videoPts(7))
                    assertEquals(first + 2 * SEGMENT_TICKS, videoPts(2))
                } finally {
                    media.close()
                }
            }
        } finally {
            provider.forceReleaseAll()
            scope.cancel()
            SystemFileSystem.delete(clip, mustExist = false)
        }
    }

    private companion object {
        /** 23.976 帧时一个分片的长度: 96 帧, 90kHz 刻度. */
        const val SEGMENT_TICKS = 96 * 90_000L * 1001 / 24_000
    }
}
