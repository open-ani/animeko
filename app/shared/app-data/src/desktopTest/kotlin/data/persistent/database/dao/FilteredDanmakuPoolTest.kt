/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.persistent.database.dao

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.him188.ani.app.data.models.subject.RatingInfo
import me.him188.ani.app.data.models.subject.SelfRatingInfo
import me.him188.ani.app.data.models.subject.SubjectCollectionStats
import me.him188.ani.app.data.models.subject.TestSubjectCollections
import me.him188.ani.app.data.persistent.database.createTestAniDatabase
import me.him188.ani.app.data.repository.episode.toEntity
import me.him188.ani.danmaku.api.DanmakuContent
import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.DanmakuLocation
import me.him188.ani.danmaku.api.DanmakuServiceId
import me.him188.ani.danmaku.api.provider.DanmakuFetchResult
import me.him188.ani.danmaku.api.provider.DanmakuMatchInfo
import me.him188.ani.danmaku.api.provider.DanmakuMatchMethod
import me.him188.ani.danmaku.api.provider.DanmakuProviderId
import me.him188.ani.datasources.api.PackedDate
import me.him188.ani.datasources.api.topic.UnifiedCollectionType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FilteredDanmakuPoolTest {
    private val content = DanmakuContent(1000, 0xFFFFFF, "test", DanmakuLocation.NORMAL)

    private fun withDao(block: suspend (DanmakuDao) -> Unit) = runBlocking {
        val database = createTestAniDatabase()
        try {
            database.subjectCollection().upsert(subjectCollection(1))
            val episode = TestSubjectCollections.first().episodes.first().toEntity(1)
            database.episodeCollection().upsert(episode.copy(episodeId = 2))
            block(database.danmakuDao())
        } finally {
            database.close()
        }
    }

    private fun ready(dandanplayId: Long, vararg ids: String): List<DanmakuFetchResult> {
        val origin = DanmakuServiceId.Baha
        val match = DanmakuMatchInfo(origin, ids.size, DanmakuMatchMethod.ExactId(1, 2))
        return listOf(
            DanmakuFetchResult(
                DanmakuProviderId.Dandanplay, match, ids.map { DanmakuInfo(it, origin, "user", content) }, dandanplayId,
            ),
        )
    }

    @Test
    fun `ordinary and filtered caches preserve scores on refresh with unchanged ids`() = withDao { dao ->
        val cache = LocalDanmakuProvider(dao)
        val ani = DanmakuServiceId.Animeko
        val origin = DanmakuServiceId.Baha
        val scores = listOf(null, 0, 1, 2, 7)
        for (values in listOf(scores, scores.reversed())) {
            val ordinary = values.mapIndexed { index, quality ->
                DanmakuEntity("ani-$index", 1, 2, ani, ani, "user", content, quality)
            }
            dao.replaceSources(1, 2, setOf(ani), ordinary)
            val items = values.mapIndexed { index, quality ->
                DanmakuInfo("pool-$index", origin, "user", content, quality)
            }
            for ((id, automatic) in listOf(10L to true, 20L to false)) {
                val pool = DanmakuFetchResult(
                    DanmakuProviderId.Dandanplay,
                    DanmakuMatchInfo(origin, items.size, DanmakuMatchMethod.ExactId(1, 2)),
                    items,
                    filteredDandanplayEpisodeId = id,
                )
                cache.saveFilteredDandanplay(1, 2, listOf(pool), isAutomatic = automatic)
                assertEquals(items.toSet(), cache.getFilteredDandanplayById(id)!!.flatMap { it.list }.toSet())
            }
            val offline = dao.getLocalResults(1, 2)
            val aniItems = offline.single { it.matchInfo.serviceId == ani }.list
            assertEquals(ordinary.associate { it.id to it.quality }, aniItems.associate { it.id to it.quality })
            assertEquals(items.toSet(), offline.single { it.matchInfo.serviceId == origin }.list.toSet())
            assertEquals(2 * values.size, dao.countBySubjectAndEpisode(1, 2).first())
        }
    }

    @Test
    fun `empty READY replaces ordinary entries and survives late direct fetch`() = withDao { dao ->
        val cache = LocalDanmakuProvider(dao)
        val origin = DanmakuServiceId.Baha
        val legacy = DanmakuEntity("old", 1, 2, DanmakuServiceId.Dandanplay, origin, "user", content)
        val ani = DanmakuEntity("ani", 1, 2, DanmakuServiceId.Animeko, DanmakuServiceId.Animeko, "user", content)
        dao.upsertAll(listOf(legacy, ani))
        assertNull(cache.getFilteredDandanplay(1, 2))
        assertNull(cache.getFilteredDandanplayById(100))
        assertEquals(setOf("old", "ani"), dao.getLocalResults(1, 2).flatMap { it.list }.map { it.id }.toSet())

        cache.saveFilteredDandanplay(1, 2, ready(100, "filtered"), isAutomatic = true)
        assertEquals(
            listOf("filtered"),
            cache.getFilteredDandanplay(1, 2)!!.flatMap { it.list }.map { it.id },
        )
        cache.saveFilteredDandanplay(1, 2, ready(100), isAutomatic = true)
        dao.replaceSources(1, 2, setOf(origin), listOf(legacy))
        val empty = cache.getFilteredDandanplay(1, 2)!!.single()
        assertEquals(100L, empty.filteredDandanplayEpisodeId)
        assertEquals(DanmakuProviderId.Local, empty.providerId)
        assertEquals(emptyList(), empty.list)
        assertEquals(listOf("ani"), dao.getDanmaku(1, 2).map { it.id })
        assertEquals(1, dao.countBySubjectAndEpisode(1, 2).first())
        val offline = dao.getLocalResults(1, 2)
        assertEquals(listOf("ani"), offline.flatMap { it.list }.map { it.id })
        assertEquals(100L, offline.single { it.matchInfo.serviceId == DanmakuServiceId.Dandanplay }.filteredDandanplayEpisodeId)
    }

    @Test
    fun `revoking a stale mapping preserves manual access and protects newer mappings`() = withDao { dao ->
        val cache = LocalDanmakuProvider(dao)
        cache.saveFilteredDandanplay(1, 2, ready(99, "stale"), isAutomatic = true)
        dao.clearAutomaticMapping(1, 2, 99)
        assertNull(cache.getFilteredDandanplay(1, 2))
        assertEquals("stale", cache.getFilteredDandanplayById(99)!!.flatMap { it.list }.single().id)
        assertEquals(emptyList(), dao.getLocalResults(1, 2))

        val origin = DanmakuServiceId.Baha
        val corrected = DanmakuEntity("direct", 1, 2, DanmakuServiceId.Dandanplay, origin, "user", content)
        dao.replaceSources(1, 2, setOf(origin), listOf(corrected))
        assertEquals("direct", dao.getLocalResults(1, 2).single().list.single().id)
        cache.saveFilteredDandanplay(1, 2, ready(42, "fresh"), isAutomatic = true)
        dao.clearAutomaticMapping(1, 2, 99)
        assertEquals("fresh", dao.getLocalResults(1, 2).flatMap { it.list }.single().id)
    }

    @Test
    fun `origins with identical ids and text survive a round trip`() = withDao { dao ->
        val groups = listOf(DanmakuServiceId.Baha, DanmakuServiceId.Bilibili).map { origin ->
            DanmakuFetchResult(
                DanmakuProviderId.Dandanplay,
                DanmakuMatchInfo(origin, 1, DanmakuMatchMethod.ExactId(1, 2)),
                listOf(DanmakuInfo("shared-id", origin, "user", content)),
                filteredDandanplayEpisodeId = 100,
            )
        }
        val cache = LocalDanmakuProvider(dao)
        cache.saveFilteredDandanplay(1, 2, groups, isAutomatic = true)
        val items = cache.getFilteredDandanplayById(100)!!.flatMap { it.list }
        assertEquals(setOf(DanmakuServiceId.Baha, DanmakuServiceId.Bilibili), items.map { it.serviceId }.toSet())
        assertEquals(2, items.size)
        dao.deleteBySubject(1)
        assertNull(cache.getFilteredDandanplayById(100))
    }

    @Test
    fun `manual selection and changed automatic mappings stay scoped to their episode`() = withDao { dao ->
        val cache = LocalDanmakuProvider(dao)
        cache.saveFilteredDandanplay(1, 2, ready(10, "manual"), isAutomatic = false)
        assertNull(cache.getFilteredDandanplay(1, 2))
        cache.saveFilteredDandanplay(1, 2, ready(20, "auto"), isAutomatic = true)
        cache.saveFilteredDandanplay(1, 2, ready(10, "new manual"), isAutomatic = false)
        assertEquals(listOf("auto"), cache.getFilteredDandanplay(1, 2)!!.flatMap { it.list }.map { it.id })
        assertEquals(listOf("new manual"), cache.getFilteredDandanplayById(10)!!.flatMap { it.list }.map { it.id })

        cache.saveFilteredDandanplay(1, 2, ready(10), isAutomatic = true)
        cache.saveFilteredDandanplay(1, 2, ready(20, "other"), isAutomatic = false)
        assertEquals(10L, cache.getFilteredDandanplay(1, 2)!!.single().filteredDandanplayEpisodeId)
        assertNull(cache.getFilteredDandanplay(1, 3))
        dao.deleteBySubjectAndEpisode(1, 2)
        assertNull(cache.getFilteredDandanplay(1, 2))
        assertNull(cache.getFilteredDandanplayById(20))
    }

    private fun subjectCollection(subjectId: Int) = SubjectCollectionEntity(
        subjectId = subjectId,
        name = "test",
        nameCn = "测试",
        summary = "",
        nsfw = false,
        imageLarge = "",
        totalEpisodes = 12,
        airDate = PackedDate.Invalid,
        aliases = emptyList(),
        tags = emptyList(),
        collectionStats = SubjectCollectionStats.Zero,
        ratingInfo = RatingInfo.Empty,
        completeDate = PackedDate.Invalid,
        selfRatingInfo = SelfRatingInfo.Empty,
        collectionType = UnifiedCollectionType.DOING,
        recurrence = null,
        lastUpdated = 0,
        lastFetched = 0,
        cachedStaffUpdated = 0,
        cachedCharactersUpdated = 0,
    )
}
