/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 */

@file:OptIn(InternalMediampApi::class)

package me.him188.ani.app.videoplayer.subtitle

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.openani.mediamp.InternalMediampApi
import org.openani.mediamp.metadata.SubtitleTrack
import org.openani.mediamp.metadata.TrackLabel

class PreferredSubtitleTrackTest {
    @Test
    fun `recognizes regional script tags and track labels`() {
        assertEquals("CHS", track("1", "zh-Hans").preferredLanguageId())
        assertEquals("CHT", track("1", "zh_TW").preferredLanguageId())
        assertEquals("CHT", track("1", "chi", "繁日双语").preferredLanguageId())
        assertEquals("CHS", track("1", "und", "SC.CHS.ass").preferredLanguageId())
        assertEquals(UNSPECIFIED_CHINESE_SUBTITLE, track("1", "zh").preferredLanguageId())
        assertNull(track("1", "und", "1").preferredLanguageId())
    }

    @Test
    fun `uses script evidence and configured fallback order`() {
        val traditional = track("1", "zh-Hant")
        val unspecified = track("2", "zh")
        val english = track("3", "en")
        val tracks = listOf(traditional, unspecified, english)
        assertEquals(traditional, choosePreferredSubtitle(tracks, listOf("CHS", "CHT"), english))
        assertEquals(unspecified, choosePreferredSubtitle(tracks, listOf("CHS"), english))
        assertEquals(unspecified, choosePreferredSubtitle(tracks, listOf("CHS", "CHT"), english, mapOf("2" to "CHS")))
        assertNull(choosePreferredSubtitle(listOf(english), listOf("CHT"), english))
    }

    private fun track(id: String, language: String?, title: String? = null) =
        SubtitleTrack(id, id, language, title?.let { listOf(TrackLabel(null, it)) }.orEmpty())
}
