/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 */

package me.him188.ani.app.domain.media

import com.generalk1ng.sokkuri.Sokkuri
import com.generalk1ng.sokkuri.SokkuriConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.him188.ani.datasources.api.topic.SubtitleLanguage

private val simplified by lazy { runCatching { Sokkuri.create(SokkuriConfig.T2S) }.getOrNull() }
private val traditional by lazy { runCatching { Sokkuri.create(SokkuriConfig.S2T) }.getOrNull() }

/** Counts distinct Han characters that give one-way evidence of a script. */
suspend fun detectChineseSubtitleScript(lines: List<String>): String? = withContext(Dispatchers.Default) {
    val han = lines.asSequence()
        .flatMap { it.take(512).lineSequence() }
        .filterNot { line -> line.any { it in '\u3041'..'\u30fa' || it in '\uff66'..'\uff9d' } }
        .flatMap { it.asSequence() }
        .take(8_192)
        .filter { it in '\u3400'..'\u4dbf' || it in '\u4e00'..'\u9fff' }
        .toSet()
    if (han.size < 2) return@withContext null
    val toSimplified = simplified ?: return@withContext null
    val toTraditional = traditional ?: return@withContext null
    var simplifiedCount = 0
    var traditionalCount = 0
    for (character in han) {
        val text = character.toString()
        val changesToSimplified = toSimplified.convert(text) != text
        val changesToTraditional = toTraditional.convert(text) != text
        if (changesToSimplified && !changesToTraditional) traditionalCount++
        if (changesToTraditional && !changesToSimplified) simplifiedCount++
    }
    when {
        simplifiedCount >= 2 && simplifiedCount >= traditionalCount * 3 -> SubtitleLanguage.ChineseSimplified.id
        traditionalCount >= 2 && traditionalCount >= simplifiedCount * 3 -> SubtitleLanguage.ChineseTraditional.id
        else -> null
    }
}
