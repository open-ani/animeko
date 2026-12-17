/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 */

package me.him188.ani.app.videoplayer.subtitle

import org.openani.mediamp.metadata.SubtitleTrack

internal const val UNSPECIFIED_CHINESE_SUBTITLE = "ZH"

private val simplified = Regex(
    """(?i)(?:\b(?:chs|hans|gbk|gb2312|zh[-_]cn|zh[-_]sg|simplified)\b|简体|簡體|简中|簡中|简日|簡日|简英|簡英)""",
)
private val traditional = Regex(
    """(?i)(?:\b(?:cht|hant|big[ -]?5|zh[-_](?:tw|hk|mo)|traditional)\b|繁體|繁体|繁中|繁日|繁英)""",
)
private val cantonese = Regex("""(?i)\b(?:chc|yue|cantonese)\b|粤|粵""")
private val chinese = Regex("""(?i)\b(?:zh|chi|zho|cmn|chinese|mandarin)\b|中文|中字|国语|國語""")
private val japanese = Regex("""(?i)\b(?:ja|jpn|jp|japanese)\b|日语|日語|日文""")
private val english = Regex("""(?i)\b(?:en|eng|english)\b|英语|英語|英文""")

private fun languageId(text: String): String? {
    val normalized = text.replace('_', '-')
    val isSimplified = simplified.containsMatchIn(normalized)
    val isTraditional = traditional.containsMatchIn(normalized)
    return when {
        cantonese.containsMatchIn(text) -> "CHC"
        isSimplified && isTraditional -> UNSPECIFIED_CHINESE_SUBTITLE
        isSimplified -> "CHS"
        isTraditional -> "CHT"
        chinese.containsMatchIn(text) -> UNSPECIFIED_CHINESE_SUBTITLE
        japanese.containsMatchIn(text) -> "JPN"
        english.containsMatchIn(text) -> "ENG"
        else -> null
    }
}

internal interface SubtitleSampleSource {
    suspend fun sampleSubtitle(track: SubtitleTrack): List<String>
}

internal fun SubtitleTrack.preferredLanguageId(): String? {
    val metadata = language?.let(::languageId)
    if (metadata != null && metadata != UNSPECIFIED_CHINESE_SUBTITLE) return metadata
    val labels = labels.mapNotNull { languageId(it.value) }.distinct()
    return labels.filterNot { it == UNSPECIFIED_CHINESE_SUBTITLE }.singleOrNull()
        ?: (metadata ?: labels.singleOrNull())
}

internal fun choosePreferredSubtitle(
    tracks: List<SubtitleTrack>,
    preferences: List<String>,
    selected: SubtitleTrack?,
    detected: Map<String, String> = emptyMap(),
): SubtitleTrack? {
    fun language(track: SubtitleTrack) = detected[track.id] ?: track.preferredLanguageId()
    for (preference in preferences) {
        if (selected != null && selected in tracks && language(selected) == preference) return selected
        tracks.firstOrNull { language(it) == preference }?.let { return it }
    }
    if ("CHS" in preferences || "CHT" in preferences) {
        if (selected != null && selected in tracks && language(selected) == UNSPECIFIED_CHINESE_SUBTITLE) return selected
        return tracks.firstOrNull { language(it) == UNSPECIFIED_CHINESE_SUBTITLE }
    }
    return null
}
