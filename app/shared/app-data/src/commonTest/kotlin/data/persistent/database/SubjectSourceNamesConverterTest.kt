/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.persistent.database

import me.him188.ani.app.data.repository.subject.toSubjectSourceNames
import me.him188.ani.client.models.AniSubjectSourceName
import me.him188.ani.client.models.AniSubjectSourceNameEpisode
import me.him188.ani.client.models.AniSubjectSourceNames
import me.him188.ani.datasources.api.source.SubjectSourceNames
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 数据源名字从服务端响应到本地数据库再读出的过程. 专属页面 (`episodes` 为 `null`) 与共用页面 (有映射) 含义相反,
 * 任何一步把后者变成前者, 共用页面上别的条目的集就会被当成本条目的.
 */
class SubjectSourceNamesConverterTest {
    private val converter = ProtoConverters.SubjectSourceNamesConverter

    private fun roundTrip(value: SubjectSourceNames?): SubjectSourceNames? =
        converter.fromByteArray(converter.fromSubjectSourceNames(value))

    @Test
    fun `null stays null`() {
        assertNull(converter.fromSubjectSourceNames(null))
        assertNull(converter.fromByteArray(null))
    }

    @Test
    fun `dedicated and shared pages survive the database round trip as what they were`() {
        val value = SubjectSourceNames(
            searchKeywords = listOf("无限城"),
            names = listOf(
                SubjectSourceNames.SourceName("鬼灭之刃 剧场版 无限城篇"),
                SubjectSourceNames.SourceName(
                    "出包王女",
                    episodes = listOf(
                        SubjectSourceNames.EpisodeMapping("24106", listOf("OVA01", "OVA1")),
                        SubjectSourceNames.EpisodeMapping("24107", listOf("OVA02")),
                    ),
                ),
            ),
        )

        val restored = roundTrip(value)

        assertEquals(value, restored)
        assertNull(restored!!.names[0].episodes)
        assertEquals(2, restored.names[1].episodes!!.size)
    }

    @Test
    fun `data without keywords survives the round trip`() {
        val value = SubjectSourceNames(names = listOf(SubjectSourceNames.SourceName("页面")))
        assertEquals(value, roundTrip(value))
    }

    @Test
    fun `server response is mapped with episode ids as strings`() {
        val response = AniSubjectSourceNames(
            searchKeywords = listOf("出包王女"),
            names = listOf(
                AniSubjectSourceName(name = "出包王女 剧场版"),
                AniSubjectSourceName(
                    name = "出包王女",
                    episodes = listOf(AniSubjectSourceNameEpisode(episodeId = 24106, sorts = listOf("OVA01"))),
                ),
            ),
        )

        assertEquals(
            SubjectSourceNames(
                searchKeywords = listOf("出包王女"),
                names = listOf(
                    SubjectSourceNames.SourceName("出包王女 剧场版"),
                    SubjectSourceNames.SourceName(
                        "出包王女",
                        episodes = listOf(SubjectSourceNames.EpisodeMapping("24106", listOf("OVA01"))),
                    ),
                ),
            ),
            response.toSubjectSourceNames(),
        )
    }

    @Test
    fun `a shared page without any mapped episode is dropped instead of becoming a dedicated page`() {
        val response = AniSubjectSourceNames(
            searchKeywords = listOf(" ", "出包王女"),
            names = listOf(
                AniSubjectSourceName(name = "出包王女", episodes = emptyList()),
                AniSubjectSourceName(name = " "),
                AniSubjectSourceName(name = "出包王女 OVA"),
            ),
        )

        assertEquals(
            SubjectSourceNames(searchKeywords = listOf("出包王女"), names = listOf(SubjectSourceNames.SourceName("出包王女 OVA"))),
            response.toSubjectSourceNames(),
        )
    }

    @Test
    fun `a response with nothing usable is no data`() {
        assertNull(AniSubjectSourceNames(searchKeywords = listOf(""), names = listOf(AniSubjectSourceName(name = ""))).toSubjectSourceNames())
        assertNull(
            AniSubjectSourceNames(
                searchKeywords = emptyList(),
                names = listOf(AniSubjectSourceName(name = "出包王女", episodes = emptyList())),
            ).toSubjectSourceNames(),
        )
    }
}
