/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 * https://github.com/open-ani/animeko/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.subtitle

import io.ktor.client.plugins.BrowserUserAgent
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.Url
import io.ktor.http.decodeURLPart
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.io.Buffer
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.readByteArray
import me.him188.ani.app.domain.media.resolver.exportMatroskaSubtitleAsAss
import me.him188.ani.utils.io.SystemPaths
import me.him188.ani.utils.io.absolutePath
import me.him188.ani.utils.io.createTempDirectory
import me.him188.ani.utils.io.delete
import me.him188.ani.utils.io.inSystem
import me.him188.ani.utils.io.resolve
import me.him188.ani.utils.io.source
import me.him188.ani.utils.ktor.createDefaultHttpClient
import org.openani.mediamp.ffmpeg.FFmpegKit

private const val maxAssBytes = 16 * 1024 * 1024L
internal val mpvAssCodecs = setOf("ass", "ssa")

internal data class MpvAssSource(
    val locator: String,
    /** FFmpeg stream index for an ASS track stored in the media container. */
    val streamIndex: Int? = null,
) {
    suspend fun read(): String? = withContext(Dispatchers.IO) {
        try {
            val isNetwork = locator.startsWith("http://", true) || locator.startsWith("https://", true)
            val path = if (locator.startsWith("file:", true)) {
                Url(locator).encodedPath.decodeURLPart().let { if (it.matches(windowsUriPath)) it.drop(1) else it }
            } else locator
            val bytes = when {
                streamIndex != null -> exportAssStream(path, streamIndex)
                isNetwork -> createDefaultHttpClient(bare = true) { BrowserUserAgent() }.use { client ->
                    client.prepareGet(locator).execute { response ->
                        response.bodyAsChannel().readRemaining(maxAssBytes + 1).readByteArray()
                    }
                }
                else -> readLocalAss(path)
            }
            bytes?.takeIf { it.size in 1..maxAssBytes.toInt() }
                ?.let(::decodeAss)
                ?.takeIf { it.contains("[Events]", ignoreCase = true) && !it.contains('\u0000') }
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            null
        }
    }
}

private val windowsUriPath = Regex("^/[A-Za-z]:/.*")

private fun readLocalAss(path: String): ByteArray =
    Path(path).inSystem.source().buffered().use { source ->
        require(!source.request(maxAssBytes + 1))
        source.readByteArray()
    }

private suspend fun exportAssStream(path: String, index: Int): ByteArray? {
    val target = SystemPaths.createTempDirectory("ani-ass-")
    val output = target.resolve("track.mks")
    try {
        val result = FFmpegKit().execute(listOf(
            "-nostdin", "-loglevel", "quiet", "-protocol_whitelist", "file,http,https,tcp,tls",
            "-format_whitelist", "matroska,webm,mov,mp4,m4a,3gp,3g2,mj2",
            "-rw_timeout", "8000000", "-copyts", "-start_at_zero", "-i", path,
            "-map", "0:$index", "-c:s", "copy", "-f", "matroska", "-avoid_negative_ts", "disabled",
            "-fs", (maxAssBytes + 1).toString(), output.absolutePath,
        ))
        if (!result.isSuccess) return null
        val script = Buffer()
        output.source().buffered().use { source ->
            require(!source.request(maxAssBytes + 1))
            exportMatroskaSubtitleAsAss(source, script)
        }
        return script.readByteArray()
    } finally {
        output.delete()
        target.delete()
    }
}

internal fun decodeAss(bytes: ByteArray): String {
    if (bytes.size >= 2) {
        val first = bytes[0].toInt() and 255
        val second = bytes[1].toInt() and 255
        if ((first == 255 && second == 254) || (first == 254 && second == 255)) {
            return buildString {
                for (index in 2 until bytes.lastIndex step 2) {
                    val a = bytes[index].toInt() and 255
                    val b = bytes[index + 1].toInt() and 255
                    append((if (first == 255) a or (b shl 8) else (a shl 8) or b).toChar())
                }
            }
        }
    }
    return bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
}
