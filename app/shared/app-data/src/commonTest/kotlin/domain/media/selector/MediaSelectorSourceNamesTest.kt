/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.selector

import kotlinx.coroutines.flow.first
import me.him188.ani.app.domain.media.selector.testFramework.SimpleMediaSelectorTestSuite
import me.him188.ani.app.domain.media.selector.testFramework.runSimpleMediaSelectorTestSuite
import me.him188.ani.datasources.api.EpisodeSort
import me.him188.ani.datasources.api.EpisodeType
import me.him188.ani.datasources.api.source.SubjectSourceNames
import me.him188.ani.datasources.api.source.SubjectSourceNames.EpisodeMapping
import me.him188.ani.datasources.api.source.SubjectSourceNames.SourceName
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 服务端下发的站点页名 ([me.him188.ani.app.data.models.subject.SubjectInfo.sourceNames]) 对过滤的影响.
 */
class MediaSelectorSourceNamesTest {
    private fun SimpleMediaSelectorTestSuite.setSourceNames(vararg names: SourceName) {
        val context = preferenceApi.mediaSelectorContext.value
        preferenceApi.mediaSelectorContext.value = context.copy(
            subjectInfo = context.subjectInfo!!.copy(sourceNames = SubjectSourceNames(names = names.toList())),
        )
    }

    /**
     * 每个资源的 `页名 集号` 及其排除原因的类名, 未排除为 `null`. 候选列表的顺序与添加顺序无关, 所以按资源索引.
     */
    @OptIn(UnsafeOriginalMediaAccess::class)
    private suspend fun SimpleMediaSelectorTestSuite.exclusions(): Map<String, String?> =
        selector.filteredCandidates.first().associate { maybe ->
            val media = maybe.original
            val reason = maybe.exclusionReason
            "${media.properties.subjectName} ${media.episodeRange?.knownSorts?.joinToString()}" to reason?.let { it::class.simpleName }
        }

    private suspend fun SimpleMediaSelectorTestSuite.matchKinds(): List<MatchMetadata.SubjectMatchKind> =
        selector.filteredCandidates.first().filterIsInstance<MaybeExcludedMedia.Included>().map { it.metadata.subjectMatchKind }

    @Test
    fun `a page whose name is a source name is an exact match`() = runSimpleMediaSelectorTestSuite(
        buildTest = {
            initSubject("剧场版 链锯人 蕾塞篇")
            setSourceNames(SourceName("链锯人 剧场版：蕾塞篇"))
            mediaApi.addSimpleWebMedia("链锯人 剧场版：蕾塞篇", EpisodeSort(1))
        },
    ) {
        assertEquals(mapOf<String, String?>("链锯人 剧场版：蕾塞篇 01" to null), exclusions())
        assertEquals(listOf(MatchMetadata.SubjectMatchKind.EXACT), matchKinds())
    }

    @Test
    fun `the same page is excluded without source names`() = runSimpleMediaSelectorTestSuite(
        buildTest = {
            initSubject("剧场版 链锯人 蕾塞篇")
            mediaApi.addSimpleWebMedia("链锯人 剧场版：蕾塞篇", EpisodeSort(1))
        },
    ) {
        assertEquals(mapOf<String, String?>("链锯人 剧场版：蕾塞篇 01" to "SubjectNameMismatch"), exclusions())
    }

    @Test
    fun `a source name does not accept the pages that merely contain it`() = runSimpleMediaSelectorTestSuite(
        buildTest = {
            // 站点直接用系列名称呼这部剧场版
            initSubject("剧场版 链锯人 蕾塞篇")
            setSourceNames(SourceName("链锯人"))
            mediaApi.addSimpleWebMedia("链锯人", EpisodeSort(1))
            mediaApi.addSimpleWebMedia("链锯人 第二季", EpisodeSort(1))
            mediaApi.addSimpleWebMedia("链锯人 总集篇", EpisodeSort(1))
        },
    ) {
        assertEquals(
            mapOf(
                "链锯人 01" to null,
                "链锯人 第二季 01" to "SubjectNameMismatch",
                "链锯人 总集篇 01" to "SubjectNameMismatch",
            ),
            exclusions(),
        )
    }

    @Test
    fun `a source name that is also the name of another season is not excluded as that season`() = runSimpleMediaSelectorTestSuite(
        buildTest = {
            initSubject("出包王女 OVA") {
                seriesInfo(seasonSort = 1) { series("出包王女", "出包王女 第二季") }
            }
            setSourceNames(SourceName("出包王女", listOf(EpisodeMapping("1", listOf("OVA1")))))
            // 数据源已经按映射把页面上的 OVA1 对到了条目的第 1 集
            mediaApi.addSimpleWebMedia("出包王女", EpisodeSort(1))
            mediaApi.addSimpleWebMedia("出包王女 第二季", EpisodeSort(1))
        },
    ) {
        assertEquals(mapOf("出包王女 01" to null, "出包王女 第二季 01" to "FromSeriesSeason"), exclusions())
    }

    @Test
    fun `a shared page matches by sort only`() = runSimpleMediaSelectorTestSuite(
        buildTest = {
            // 第二集: sort 为 2, 但 ep 为 1 的条目 (前面有一集序章)
            initSubject("出包王女 OVA") {
                episodeSort = EpisodeSort(2)
                episodeEp = EpisodeSort(1)
            }
            setSourceNames(SourceName("出包王女", listOf(EpisodeMapping("1", listOf("OVA1")), EpisodeMapping("2", listOf("OVA2")))))
            mediaApi.addSimpleWebMedia("出包王女", EpisodeSort(1))
            mediaApi.addSimpleWebMedia("出包王女", EpisodeSort(2))
            // 没有被数据源对到条目剧集上的特别篇, 不按同号放宽
            mediaApi.addSimpleWebMedia("出包王女", EpisodeSort(2, EpisodeType.SP))
        },
    ) {
        assertEquals(
            mapOf("出包王女 01" to "EpisodeMismatch", "出包王女 02" to null, "出包王女 SP02" to "EpisodeMismatch"),
            exclusions(),
        )
    }

    @Test
    fun `a dedicated page still matches by ep`() = runSimpleMediaSelectorTestSuite(
        buildTest = {
            initSubject("辉夜大小姐想让我告白-初吻不会结束-") {
                episodeSort = EpisodeSort(14)
                episodeEp = EpisodeSort(2)
            }
            setSourceNames(SourceName("辉夜大小姐想让我告白：初吻不会结束"))
            mediaApi.addSimpleWebMedia("辉夜大小姐想让我告白：初吻不会结束", EpisodeSort(2))
        },
    ) {
        assertEquals(mapOf<String, String?>("辉夜大小姐想让我告白：初吻不会结束 02" to null), exclusions())
    }
}
