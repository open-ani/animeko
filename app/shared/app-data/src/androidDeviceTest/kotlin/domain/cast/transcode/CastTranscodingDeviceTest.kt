/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.transcode

import android.content.Context
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.files.Path
import me.him188.ani.app.domain.cast.CastMediaOptions
import me.him188.ani.app.domain.cast.CastMediaPublisher
import me.him188.ani.app.domain.cast.danmaku.CastDanmaku
import me.him188.ani.app.domain.cast.danmaku.CastDanmakuStyle
import me.him188.ani.app.domain.foundation.DefaultHttpClientProvider
import me.him188.ani.app.domain.media.hls.PlatformHlsPlaybackPreparer
import me.him188.ani.app.domain.media.hls.TsPacketReader
import me.him188.ani.app.domain.media.player.data.AniSystemFileMediaData
import me.him188.ani.app.domain.settings.NoProxyProvider
import me.him188.ani.danmaku.api.DanmakuContent
import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.DanmakuLocation
import me.him188.ani.danmaku.api.DanmakuServiceId
import me.him188.ani.danmaku.ui.DanmakuConfig
import org.junit.Assume.assumeTrue
import org.openani.mediamp.ffmpeg.FFmpegKit
import org.openani.mediamp.source.MediaExtraFiles
import org.openani.mediamp.source.SystemFileMediaData
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * 在 Android 上用应用内置的 FFmpeg 把弹幕画进视频, 再由 ExoPlayer 扮演投屏设备来播放转码的结果.
 *
 * 这一路在 Android 上与别的平台不同的地方都在里面: 字体是应用找到的系统字体文件, 编码器是 MediaCodec
 * (关键帧只能每隔整数秒一个), FFmpeg 经回环地址读应用转发的源. 设备的编码器不可用时跳过.
 */
class CastTranscodingDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext

    @Test
    fun exoplayerPlaysAVideoWithDanmakuDrawnInAndSeeks() = runBlocking {
        FFmpegKit.initialize(context)
        val ffmpeg = FFmpegKitCastFFmpeg()
        val transcoder = CastTranscoder(ffmpeg)
        val support = transcoder.support()
        assumeTrue("This device cannot draw danmaku into the video", support != null)
        log("support: ${support!!.encoder.name}, font ${support.font}")

        val directory = File(context.cacheDir, "cast-transcoding-test").apply {
            deleteRecursively()
            mkdirs()
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = DefaultHttpClientProvider(NoProxyProvider, scope)
        try {
            withTimeout(5.minutes) {
                // 23.976 帧的片段: 输出要变成 24 帧, 一个分片才是整数秒.
                // 四分钟长: 转码开头不限速, 短片段一口气就转完了, 之后的跳转都落在已有的分片上
                val clip = File(directory, "clip.mkv")
                val exitCode = ffmpeg.execute(
                    listOf(
                        "-hide_banner", "-nostdin", "-y", "-loglevel", "error",
                        "-f", "lavfi", "-i", "testsrc2=size=640x360:rate=24000/1001",
                        "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000",
                        "-t", "$CLIP_SECONDS", "-c:v", "mpeg4", "-q:v", "6", "-g", "48", "-c:a", "aac", clip.path,
                    ),
                ) { log("ffmpeg: $it") }
                assertEquals(0, exitCode, "generating the clip")

                val danmaku = CastDanmaku(
                    List(CLIP_SECONDS * 2) { index ->
                        DanmakuInfo(
                            "id-$index", DanmakuServiceId.Animeko, "sender",
                            DanmakuContent(index * 500L, 0xFFFFFF, "弹幕 $index", DanmakuLocation.NORMAL),
                        )
                    },
                    CastDanmakuStyle.from(DanmakuConfig.Default),
                )
                val publisher = CastMediaPublisher(provider, PlatformHlsPlaybackPreparer(provider), transcoder)
                val media = publisher.publish(
                    AniSystemFileMediaData(SystemFileMediaData(Path(clip.path), MediaExtraFiles.EMPTY)),
                    localAddress = "127.0.0.1",
                    CastMediaOptions(danmaku = flowOf(danmaku)),
                )
                try {
                    assertTrue(media.hasDanmaku, "the media should be transcoded")
                    log("transcoded address: ${media.uri}")

                    val harness = PlayerHarness()
                    try {
                        harness.open(media.uri)
                        harness.await("start playing") { it.state == Player.STATE_READY && it.positionMillis >= 1_000 }
                        val duration = harness.snapshot().durationMillis
                        val expectedDuration = CLIP_SECONDS * 1000L
                        assertTrue(
                            duration in expectedDuration - 1000..expectedDuration + 1000,
                            "the player should know the duration, was $duration",
                        )

                        // 往后跳到还没有转码的地方, 再跳回已经删掉的地方: 两次都要重新开始转码
                        harness.onMain { harness.player.seekTo(200_000) }
                        harness.await("playing after seeking forward") {
                            it.state == Player.STATE_READY && it.positionMillis >= 201_000
                        }
                        harness.onMain { harness.player.seekTo(6_000) }
                        harness.await("playing after seeking back") {
                            it.state == Player.STATE_READY && it.positionMillis in 7_000L..20_000L
                        }
                        log("ExoPlayer played the transcoded video, duration=$duration")
                    } finally {
                        harness.release()
                    }

                    // 24 帧时每个分片恰好四秒. 这三个分片出自三次转码, 仍在一条时间轴上
                    val base = media.uri.substringBeforeLast('/')
                    val first = videoPts(get("$base/0.ts"))
                    assertEquals(first + 50 * SEGMENT_TICKS, videoPts(get("$base/50.ts")))
                    assertEquals(first + 2 * SEGMENT_TICKS, videoPts(get("$base/2.ts")))
                } finally {
                    media.close()
                }
            }
        } finally {
            provider.forceReleaseAll()
            scope.cancel()
            directory.deleteRecursively()
        }
    }

    private fun get(url: String): ByteArray {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 5_000
        connection.readTimeout = 90_000
        try {
            assertEquals(200, connection.responseCode, url)
            return connection.inputStream.use { it.readBytes() }
        } finally {
            connection.disconnect()
        }
    }

    /** 分片里第一帧画面的时间, 90kHz 刻度. */
    private fun videoPts(segment: ByteArray): Long = assertNotNull(TsPacketReader.firstPts(segment), "no video in the segment")

    private fun log(message: String) {
        Log.i(TAG, message)
        println("[$TAG] $message")
    }

    private class Snapshot(val state: Int, val positionMillis: Long, val durationMillis: Long)

    /**
     * 在主线程上持有一个真实的 ExoPlayer. 不设置 Surface: 播放时钟由音频驱动, 足以验证加载与跳转.
     */
    private inner class PlayerHarness {
        @Volatile
        var error: PlaybackException? = null
        lateinit var player: ExoPlayer

        init {
            onMain {
                player = ExoPlayer.Builder(context).build()
                player.addListener(
                    object : Player.Listener {
                        override fun onPlayerError(e: PlaybackException) {
                            error = e
                        }
                    },
                )
            }
        }

        fun <T> onMain(block: () -> T): T {
            var result: Result<T>? = null
            instrumentation.runOnMainSync { result = runCatching(block) }
            return result!!.getOrThrow()
        }

        fun open(uri: String) = onMain {
            player.setMediaItem(MediaItem.fromUri(uri))
            player.playWhenReady = true
            player.prepare()
        }

        fun snapshot(): Snapshot = onMain {
            Snapshot(player.playbackState, player.currentPosition, player.duration)
        }

        fun await(what: String, timeoutMillis: Long = 90_000, predicate: (Snapshot) -> Boolean) {
            val deadline = System.currentTimeMillis() + timeoutMillis
            while (true) {
                error?.let { throw AssertionError("$what: player error", it) }
                val snapshot = snapshot()
                if (predicate(snapshot)) return
                if (System.currentTimeMillis() > deadline) {
                    throw AssertionError("$what: timed out, state=${snapshot.state} position=${snapshot.positionMillis}")
                }
                Thread.sleep(20)
            }
        }

        fun release() = onMain { player.release() }
    }

    private companion object {
        const val TAG = "CastTranscodingTest"
        const val CLIP_SECONDS = 240

        /** 24 帧时一个分片的长度: 四秒, 90kHz 刻度. */
        const val SEGMENT_TICKS = 4 * 90_000L
    }
}
