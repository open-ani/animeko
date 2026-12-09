/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

@file:OptIn(InternalMediampApi::class, InternalForInheritanceMediampApi::class)

package me.him188.ani.app.videoplayer.subtitle

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openani.mediamp.InternalForInheritanceMediampApi
import org.openani.mediamp.InternalMediampApi
import org.openani.mediamp.MediampPlayer
import org.openani.mediamp.features.subtitleTracks
import org.openani.mediamp.metadata.SubtitleTrack
import org.openani.mediamp.metadata.TrackGroup
import org.openani.mediamp.metadata.TrackLabel
import org.openani.mediamp.source.MediaData

data class ExternalSubtitle(
    val name: String,
    val timeline: SubtitleCueTimeline,
    internal val media: MediaData,
    val track: SubtitleTrack,
    internal val bytes: ByteArray,
)

/** 外挂文本字幕按媒体会话隔离，播放器的位置流同时驱动播放、暂停与 seek 后的对白。 */
class ExternalSubtitleController(
    private val player: MediampPlayer,
    scope: CoroutineScope,
    private val memory: ExternalSubtitleMemory? = null,
    binding: Flow<ExternalSubtitleBinding?> = flowOf(null),
    private val parseDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val mainScope = CoroutineScope(scope.coroutineContext + player.mainDispatcher)
    private val nativeTracks = player.subtitleTracks
    private val nativeCandidates = (nativeTracks?.candidates ?: flowOf(emptyList()))
        .stateIn(mainScope, SharingStarted.Eagerly, emptyList())
    private val imported = MutableStateFlow<List<ExternalSubtitle>>(emptyList())
    private var nextId = 0L
    private val _selected = MutableStateFlow<ExternalSubtitle?>(null)
    val selected = _selected.asStateFlow()
    val offsetMillis = MutableStateFlow(0L)
    private val trackOffsets = mutableMapOf<String, Long>()
    private var offsetTrackId: String? = nativeTracks?.selected?.value?.id
    private var memoryKey: String? = null
    private var memoryMedia: MediaData? = null
    private var selectionRevision = 0L

    private fun selectOffset(trackId: String?) {
        offsetTrackId?.let { trackOffsets[it] = offsetMillis.value.coerceIn(-600_000, 600_000) }
        offsetTrackId = trackId
        offsetMillis.value = trackId?.let { trackOffsets[it] } ?: 0L
    }
    private val _text = MutableStateFlow("")
    val text = _text.asStateFlow()

    /** 内封轨道和本次媒体导入的字幕共用选择、关闭与再次开启入口。 */
    val tracks: TrackGroup<SubtitleTrack> = object : TrackGroup<SubtitleTrack> {
        override val candidates = combine(nativeCandidates, imported) { native, external ->
            native + external.map { it.track }
        }
        override val selected = combine(nativeTracks?.selected ?: flowOf(null), this@ExternalSubtitleController.selected) { native, external ->
            external?.track ?: native
        }.stateIn(mainScope, SharingStarted.Eagerly, nativeTracks?.selected?.value)

        override fun select(track: SubtitleTrack?): Boolean {
            val external = track?.let { candidate -> imported.value.find { it.track.id == candidate.id } }
            if (external != null) {
                if (external.media !== player.mediaData.value) return false
                selectOffset(track.id)
                nativeTracks?.select(null)
                _selected.value = external
                rememberSelection()
                return true
            }
            if (track?.id?.startsWith("ani-external-") == true) return false
            val previous = _selected.value
            _selected.value = null
            if (track != null && nativeTracks?.select(track) != true) {
                _selected.value = previous
                return false
            }
            selectOffset(track?.id)
            if (track == null) nativeTracks?.select(null)
            clear()
            return true
        }
    }

    init {
        scope.launch(player.mainDispatcher) {
            var previous: MediaData? = null
            combine(player.mediaData, binding) { current, bound ->
                current to bound?.takeIf { it.media === current }?.key
            }.collectLatest { (current, key) ->
                if (previous !== current) {
                    previous = current
                    memoryKey = null
                    memoryMedia = null
                    imported.value = emptyList()
                    clearSelection()
                    trackOffsets.clear()
                    offsetTrackId = nativeTracks?.selected?.value?.id
                    offsetMillis.value = 0
                }
                if (current == null || key == null || memoryKey == key || memory == null) return@collectLatest
                memoryKey = key
                memoryMedia = current
                if (imported.value.isNotEmpty()) {
                    rememberSelection()
                    return@collectLatest
                }
                val revision = selectionRevision
                val saved = try {
                    memory.load(key)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                } ?: return@collectLatest
                val restored = withContext(parseDispatcher) {
                    saved.files.mapNotNull { file ->
                        val cues = runCatching { parseExternalSubtitle(file.bytes) }.getOrNull().orEmpty()
                        if (cues.isEmpty()) null else file to cues
                    }
                }
                if (player.mediaData.value !== current || revision != selectionRevision) return@collectLatest
                imported.value = restored.map { (file, cues) ->
                    createSubtitle(file.name, file.bytes, cues, current).also {
                        trackOffsets[it.track.id] = file.offsetMillis.coerceIn(-600_000, 600_000)
                    }
                }
                imported.value.find { it.name == saved.selectedName }?.let {
                    nativeTracks?.select(null)
                    selectOffset(it.track.id)
                    _selected.value = it
                }
            }
        }
        combine(player.currentPositionMillis, selected, offsetMillis, player.mediaData) { position, subtitle, offset, current ->
            if (current === subtitle?.media) subtitle?.timeline?.textAt(position - offset).orEmpty() else ""
        }.distinctUntilChanged().onEach { _text.value = it }
            .launchIn(mainScope)
        scope.launch(player.mainDispatcher) {
            player.subtitleTracks?.selected?.collect {
                if (it != null) {
                    val external = _selected.value
                    if (external != null && external.media === player.mediaData.value) {
                        nativeTracks?.select(null)
                        return@collect
                    }
                    if (offsetTrackId != it.id) selectOffset(it.id)
                }
            }
        }
    }

    /** 只允许发起读取时的媒体安装字幕，异步导入完成时视频可能已被切换。 */
    suspend fun select(name: String, bytes: ByteArray, expectedMedia: MediaData): Boolean {
        if (player.mediaData.value !== expectedMedia) return false
        val cues = withContext(parseDispatcher) { parseExternalSubtitle(bytes) }
        require(cues.isNotEmpty()) { "No readable subtitle cues" }
        return withContext(player.mainDispatcher) {
            if (player.mediaData.value !== expectedMedia) return@withContext false
            nativeTracks?.select(null)
            val subtitle = createSubtitle(name, bytes, cues, expectedMedia)
            selectOffset(subtitle.track.id)
            imported.value = imported.value.filterNot { it.name == name } + subtitle
            _selected.value = subtitle
            rememberSelection()
            true
        }
    }

    fun clear() {
        clearSelection()
        rememberSelection()
    }

    private fun clearSelection() {
        _selected.value = null
        _text.value = ""
    }

    private fun createSubtitle(name: String, bytes: ByteArray, cues: List<SubtitleCue>, media: MediaData): ExternalSubtitle {
        val id = "ani-external-${nextId++}"
        return ExternalSubtitle(name, SubtitleCueTimeline(cues), media, SubtitleTrack(id, id, null, listOf(TrackLabel(null, name))), bytes)
    }

    fun setOffsetMillis(value: Long) {
        offsetMillis.value = value.coerceIn(-600_000, 600_000)
        rememberSelection()
    }

    private fun rememberSelection() {
        selectionRevision++
        val store = memory ?: return
        val key = memoryKey ?: return
        val current = player.mediaData.value ?: return
        if (current !== memoryMedia) return
        val files = imported.value.filter { it.media === current }.map {
            val delay = if (offsetTrackId == it.track.id) offsetMillis.value else trackOffsets[it.track.id] ?: 0L
            RememberedSubtitle(it.name, it.bytes, delay)
        }
        if (files.isEmpty()) return
        val saved = RememberedSubtitles(files, _selected.value?.name)
        mainScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                store.save(key, saved)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The attached subtitle remains usable if the device cannot save it.
            }
        }
    }
}

/** UTF-8 或带 BOM 的 UTF-16；ASS/SSA 读取对白与时间，样式标签不进入文本层。 */
fun parseExternalSubtitle(bytes: ByteArray): List<SubtitleCue> {
    require(bytes.size <= 16 * 1024 * 1024) { "Subtitle file is too large" }
    val text = if (bytes.size >= 2 &&
        ((bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) ||
                (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()))
    ) {
        val littleEndian = bytes[0] == 0xFF.toByte()
        buildString {
            var index = 2
            while (index + 1 < bytes.size) {
                val a = bytes[index].toInt() and 255
                val b = bytes[index + 1].toInt() and 255
                append((if (littleEndian) a or (b shl 8) else (a shl 8) or b).toChar())
                index += 2
            }
        }
    } else bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
    if (!text.contains("[Events]", ignoreCase = true)) return parseSubtitleCues(text)
    var inEvents = false
    var format = listOf("layer", "start", "end", "style", "name", "marginl", "marginr", "marginv", "effect", "text")
    return text.lineSequence().mapNotNull { raw ->
        val line = raw.trim()
        if (line.startsWith('[')) inEvents = line.equals("[Events]", ignoreCase = true)
        if (!inEvents) return@mapNotNull null
        if (line.startsWith("Format:", ignoreCase = true)) {
            format = line.substringAfter(':').split(',').map { it.trim().lowercase() }
        }
        if (!line.startsWith("Dialogue:", ignoreCase = true)) return@mapNotNull null
        val parts = line.substringAfter(':').trimStart().split(',', limit = format.size)
        fun field(name: String) = parts.getOrNull(format.indexOf(name)) ?: ""
        if (Regex("""\\p[1-9]""").containsMatchIn(field("text"))) return@mapNotNull null
        val content = field("text").replace(Regex("\\{[^}]*\\}"), "")
            .replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ")
        parseSubtitleCues("${field("start")} --> ${field("end")}\n$content").firstOrNull()
    }.sortedBy { it.startMillis }.toList()
}
