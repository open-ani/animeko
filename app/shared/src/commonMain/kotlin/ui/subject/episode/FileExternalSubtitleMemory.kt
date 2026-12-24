/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 */

package me.him188.ani.app.ui.subject.episode

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.Buffer
import kotlinx.io.buffered
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.him188.ani.app.videoplayer.subtitle.ExternalSubtitleMemory
import me.him188.ani.app.videoplayer.subtitle.RememberedSubtitle
import me.him188.ani.app.videoplayer.subtitle.RememberedSubtitles
import me.him188.ani.utils.coroutines.IO_
import me.him188.ani.utils.io.DigestAlgorithm
import me.him188.ani.utils.io.SystemPath
import me.him188.ani.utils.io.createDirectories
import me.him188.ani.utils.io.exists
import me.him188.ani.utils.io.readAndDigest
import me.him188.ani.utils.io.resolve
import kotlin.io.encoding.Base64

internal class FileExternalSubtitleMemory(private val directory: SystemPath) : ExternalSubtitleMemory {
    private companion object {
        // Reopening a video must wait for a pending save from the previous page.
        val access = Mutex()
    }

    @Serializable
    private data class FileEntry(val name: String, val content: String, val offsetMillis: Long)

    @Serializable
    private data class Record(val files: List<FileEntry>, val selectedName: String?)

    private fun filename(key: String): String =
        Buffer().apply { writeString(key) }.readAndDigest(DigestAlgorithm.SHA256).toHexString() + ".json"

    override suspend fun load(key: String): RememberedSubtitles? = access.withLock {
        withContext(Dispatchers.IO_) {
            val file = directory.resolve(filename(key))
            if (!file.exists()) return@withContext null
            val record = SystemFileSystem.source(file.path).buffered().use { Json.decodeFromString<Record>(it.readString()) }
            RememberedSubtitles(record.files.map { RememberedSubtitle(it.name, Base64.decode(it.content), it.offsetMillis) }, record.selectedName)
        }
    }

    override suspend fun save(key: String, subtitles: RememberedSubtitles) = withContext(NonCancellable) {
        access.withLock {
            withContext(Dispatchers.IO_) {
                val name = filename(key)
                directory.createDirectories()
                val temp = directory.resolve("$name.tmp").path
                try {
                    val record = Record(
                        subtitles.files.map { FileEntry(it.name, Base64.encode(it.bytes), it.offsetMillis) },
                        subtitles.selectedName,
                    )
                    SystemFileSystem.sink(temp).buffered().use { it.writeString(Json.encodeToString(record)) }
                    SystemFileSystem.atomicMove(temp, directory.resolve(name).path)
                } finally {
                    SystemFileSystem.delete(temp, mustExist = false)
                }
            }
        }
    }
}
