/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.models.preference

import me.him188.ani.app.data.persistent.DataStoreJson
import me.him188.ani.utils.httpdownloader.DownloadQueueMode
import kotlin.test.Test
import kotlin.test.assertEquals

class MediaCacheSettingsTest {
    @Test
    fun `old json without downloadQueueMode loads as smart`() {
        val empty = DataStoreJson.decodeFromString(MediaCacheSettings.serializer(), "{}")
        assertEquals(DownloadQueueMode.SMART, empty.downloadQueueMode)

        val legacyJson = """{"enabled":true,"maxCountPerSubject":3,"saveDir":"/tmp/cache","danmakuCacheStrategy":"DON_NOT_CACHE"}"""
        val legacy = DataStoreJson.decodeFromString(MediaCacheSettings.serializer(), legacyJson)
        assertEquals(true, legacy.enabled)
        assertEquals(3, legacy.maxCountPerSubject)
        assertEquals("/tmp/cache", legacy.saveDir)
        assertEquals(DanmakuCacheStrategy.DON_NOT_CACHE, legacy.danmakuCacheStrategy)
        assertEquals(DownloadQueueMode.SMART, legacy.downloadQueueMode)
    }

    @Test
    fun `downloadQueueMode survives serialization round trip`() {
        for (mode in DownloadQueueMode.entries) {
            val settings = MediaCacheSettings.Default.copy(downloadQueueMode = mode)
            val encoded = DataStoreJson.encodeToString(MediaCacheSettings.serializer(), settings)
            val decoded = DataStoreJson.decodeFromString(MediaCacheSettings.serializer(), encoded)
            assertEquals(settings, decoded)
            assertEquals(mode, decoded.downloadQueueMode)
        }
    }
}
