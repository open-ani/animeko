/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.persistent.database

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * AniDatabase 迁移测试 (infra#10, P0#18).
 *
 * 生产迁移链 (CommonKoinModule): 1..15 destructive, 16 起走
 * AutoMigration 16→17→18→19, 手动 [MIGRATION_19_20], AutoMigration 20→21→22→23→24→25→26→27→28→29→30→31→32.
 *
 * [MigrationTestHelper] 从 `schemas/<db fqn>/<version>.json` 建旧版本库,
 * runMigrationsAndValidate 会把迁移后的实际 schema 与目标版本 json 逐表逐列校验.
 */
class AniDatabaseMigrationTest {
    private fun createHelper(): MigrationTestHelper = MigrationTestHelper(
        schemaDirectoryPath = resolveSchemaDirectory(),
        databasePath = Files.createTempDirectory("ani-migration-test").resolve("test.db"),
        driver = BundledSQLiteDriver(),
        databaseClass = AniDatabase::class,
        databaseFactory = { AniDatabaseConstructor.initialize() },
    )

    @Test
    fun `MIG-01 v16建库经AutoMigration与手动19-20迁移到v21通过schema校验且关键表存在`() {
        val helper = createHelper()
        helper.createDatabase(16).use { connection ->
            connection.execSQL("INSERT INTO `search_history` (`content`) VALUES ('bocchi')")
        }
        helper.runMigrationsAndValidate(21, listOf(MIGRATION_19_20)).use { connection ->
            val tables = connection.tableNames()
            assertContains(tables, "subject_collection")
            assertContains(tables, "episode_collection")
            assertContains(tables, "episode_comment")
            assertContains(tables, "preferred_web_media_source")
            assertContains(tables, "playback_history_record")
            assertContains(tables, "playback_history_pending_op")

            connection.prepare("SELECT `content` FROM `search_history`").use { statement ->
                assertTrue(statement.step())
                assertEquals("bocchi", statement.getText(0))
                assertFalse(statement.step())
            }
        }
    }

    @Test
    fun `MIG-02 v19已有preferred_web_media_source行经手动19-20与AutoMigration到v21保留`() {
        val helper = createHelper()
        helper.createDatabase(19).use { connection ->
            connection.execSQL(
                "INSERT INTO `preferred_web_media_source` (`subjectId`, `mediaSourceId`) VALUES (42, 'web2')",
            )
            connection.execSQL(
                """
                INSERT INTO `episode_comment`
                    (`commentId`, `episodeId`, `parentCommentId`, `authorId`, `authorNickname`, `authorAvatarUrl`, `createdAt`, `content`)
                VALUES (1, 1, NULL, 1, 'nick', NULL, 0, 'stale')
                """.trimIndent(),
            )
        }
        helper.runMigrationsAndValidate(21, listOf(MIGRATION_19_20)).use { connection ->
            connection.prepare("SELECT `subjectId`, `mediaSourceId` FROM `preferred_web_media_source`").use { statement ->
                assertTrue(statement.step())
                assertEquals(42, statement.getInt(0))
                assertEquals("web2", statement.getText(1))
                assertFalse(statement.step())
            }
            // PINNED: MIG-02 手动迁移 19→20 DROP 重建 episode_comment, 旧评论数据全部丢弃
            connection.prepare("SELECT COUNT(*) FROM `episode_comment`").use { statement ->
                assertTrue(statement.step())
                assertEquals(0, statement.getInt(0))
            }
        }
    }

    @Test
    fun `MIG-03 v20到v21的AutoMigration增加播放记录表`() {
        val helper = createHelper()
        helper.createDatabase(20).use { connection ->
            assertFalse(connection.tableNames().contains("playback_history_record"))
        }
        helper.runMigrationsAndValidate(21, emptyList()).use { connection ->
            val tables = connection.tableNames()
            assertContains(tables, "playback_history_record")
            assertContains(tables, "playback_history_pending_op")
        }
    }

    @Test
    fun `MIG-05 v21到v22的AutoMigration删除旧web搜索缓存表并新建session缓存表`() {
        val helper = createHelper()
        helper.createDatabase(21).use { connection ->
            val tables = connection.tableNames()
            assertContains(tables, "web_search_subject")
            assertContains(tables, "web_search_episode")
        }
        helper.runMigrationsAndValidate(22, emptyList()).use { connection ->
            val tables = connection.tableNames()
            // PINNED: MIG-05 旧的两张表被 @DeleteTable 删除, 其中的数据 (会话级缓存) 全部丢弃
            assertFalse(tables.contains("web_search_subject"))
            assertFalse(tables.contains("web_search_episode"))
            assertContains(tables, "web_search_session_cache")
        }
    }

    @Test
    fun `MIG-06 v22到v23的AutoMigration为episode_collection增加剧照列且旧行为NULL`() {
        val helper = createHelper()
        helper.createDatabase(22).use { connection ->
            connection.execSQL(
                "INSERT INTO `subject_collection` (`subjectId`, `name`, `nameCn`, `summary`, `nsfw`, `imageLarge`, " +
                        "`totalEpisodes`, `airDate`, `aliases`, `tags`, `completeDate`, `collectionType`, " +
                        "`collection_stats_wish`, `collection_stats_doing`, `collection_stats_done`, `collection_stats_onHold`, " +
                        "`collection_stats_dropped`, `rating_rank`, `rating_total`, `rating_score`, `rating_count_s1`, " +
                        "`rating_count_s2`, `rating_count_s3`, `rating_count_s4`, `rating_count_s5`, `rating_count_s6`, " +
                        "`rating_count_s7`, `rating_count_s8`, `rating_count_s9`, `rating_count_s10`, `self_rating_score`, " +
                        "`self_rating_tags`, `self_rating_isPrivate`) VALUES (1, 'n', 'cn', '', 0, '', 12, 0, X'5B5D', X'5B5D', 0, " +
                        "'DOING', 0, 0, 0, 0, 0, 0, 0, '0', 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, X'5B5D', 0)",
            )
            connection.execSQL(
                "INSERT INTO `episode_collection` (`subjectId`, `episodeId`, `episodeType`, `name`, `nameCn`, `airDate`, " +
                        "`comment`, `desc`, `sort`, `sortNumber`, `ep`, `selfCollectionType`, `lastFetched`) " +
                        "VALUES (1, 10, NULL, 'ep', '第1集', 0, 0, '', '1', 1.0, NULL, 'WISH', 0)",
            )
        }
        helper.runMigrationsAndValidate(23, emptyList()).use { connection ->
            val columns = connection.columnNames("episode_collection")
            assertContains(columns, "imageMedium")
            assertContains(columns, "imageLarge")
            connection.prepare(
                "SELECT `imageMedium`, `imageLarge`, `nameCn` FROM `episode_collection` WHERE `episodeId` = 10",
            ).use { statement ->
                assertTrue(statement.step())
                // 旧行没有剧照, 新列为 NULL, 其余数据保留
                assertTrue(statement.isNull(0))
                assertTrue(statement.isNull(1))
                assertEquals("第1集", statement.getText(2))
            }
        }
    }

    @Test
    fun `MIG-07 v23到v24的AutoMigration新建torrent_cache_episode表且保留旧的torrent_cache行`() {
        val helper = createHelper()
        helper.createDatabase(23).use { connection ->
            connection.execSQL(
                "INSERT INTO `torrent_cache` (`mediaId`, `torrentData`, `relativeDir`, `completed`, `pathInTorrent`, " +
                        "`downloadSize`, `uploadSize`) VALUES ('dmhy.1', X'00', 'dir', 1, 'a.mkv', 100, 20)",
            )
        }
        helper.runMigrationsAndValidate(24, emptyList()).use { connection ->
            assertContains(connection.tableNames(), "torrent_cache_episode")
            val columns = connection.columnNames("torrent_cache_episode")
            assertEquals(
                setOf("mediaId", "episodeId", "completed", "pathInTorrent", "downloadSize", "uploadSize"),
                columns,
            )
            connection.prepare(
                "SELECT `relativeDir`, `completed`, `pathInTorrent`, `downloadSize` FROM `torrent_cache` WHERE `mediaId` = 'dmhy.1'",
            ).use { statement ->
                // 旧行保留, 其完成状态与文件路径供恢复时按记录的剧集迁移到剧集行
                assertTrue(statement.step())
                assertEquals("dir", statement.getText(0))
                assertEquals(1L, statement.getLong(1))
                assertEquals("a.mkv", statement.getText(2))
                assertEquals(100L, statement.getLong(3))
            }
            connection.prepare("SELECT COUNT(*) FROM `torrent_cache_episode`").use { statement ->
                assertTrue(statement.step())
                assertEquals(0L, statement.getLong(0))
            }
        }
    }

    @Test
    fun `MIG-08 v24到v25的AutoMigration为subject_collection增加tmdbArt列且旧行为NULL`() {
        val helper = createHelper()
        helper.createDatabase(24).use { connection ->
            connection.execSQL(
                "INSERT INTO `subject_collection` (`subjectId`, `name`, `nameCn`, `summary`, `nsfw`, `imageLarge`, " +
                        "`totalEpisodes`, `airDate`, `aliases`, `tags`, `completeDate`, `collectionType`, " +
                        "`collection_stats_wish`, `collection_stats_doing`, `collection_stats_done`, `collection_stats_onHold`, " +
                        "`collection_stats_dropped`, `rating_rank`, `rating_total`, `rating_score`, `rating_count_s1`, " +
                        "`rating_count_s2`, `rating_count_s3`, `rating_count_s4`, `rating_count_s5`, `rating_count_s6`, " +
                        "`rating_count_s7`, `rating_count_s8`, `rating_count_s9`, `rating_count_s10`, `self_rating_score`, " +
                        "`self_rating_tags`, `self_rating_isPrivate`) VALUES (1, 'n', 'cn', '', 0, '', 12, 0, X'5B5D', X'5B5D', 0, " +
                        "'DOING', 0, 0, 0, 0, 0, 0, 0, '0', 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, X'5B5D', 0)",
            )
        }
        helper.runMigrationsAndValidate(25, emptyList()).use { connection ->
            assertContains(connection.columnNames("subject_collection"), "tmdbArt")
            connection.prepare(
                "SELECT `tmdbArt`, `nameCn` FROM `subject_collection` WHERE `subjectId` = 1",
            ).use { statement ->
                assertTrue(statement.step())
                // 旧行没有 TMDB 图片, 新列为 NULL, 其余数据保留
                assertTrue(statement.isNull(0))
                assertEquals("cn", statement.getText(1))
            }
        }
    }

    @Test
    fun `MIG-09 v26到v27的AutoMigration新建episode_collection_pending_op表`() {
        val helper = createHelper()
        helper.createDatabase(26).use { connection ->
            assertFalse(connection.tableNames().contains("episode_collection_pending_op"))
        }
        helper.runMigrationsAndValidate(27, emptyList()).use { connection ->
            assertContains(connection.tableNames(), "episode_collection_pending_op")
        }
    }

    @Test
    fun `MIG-10 v28到v29的AutoMigration把subject_person主键扩成含position且保留旧行`() {
        val helper = createHelper()
        helper.createDatabase(28).use { connection ->
            connection.insertSubjectWithCachedRelations()
            connection.execSQL(
                "INSERT INTO `person` (`personId`, `name`, `nameCn`, `imageLarge`, `imageMedium`, `type`, `summary`) " +
                        "VALUES (100, 'p', '', '', '', 1, '')",
            )
            // 旧主键 (subjectId, personId) 下同一人只剩最后 upsert 的一个职位
            connection.execSQL(
                "INSERT INTO `subject_person` (`subjectId`, `index`, `personId`, `position`) VALUES (1, 67, 100, 20)",
            )
        }
        helper.runMigrationsAndValidate(29, emptyList()).use { connection ->
            // 旧行保留
            connection.prepare("SELECT `index`, `position` FROM `subject_person` WHERE `subjectId` = 1").use { statement ->
                assertTrue(statement.step())
                assertEquals(67, statement.getInt(0))
                assertEquals(20, statement.getInt(1))
                assertFalse(statement.step())
            }
            // position 进入主键, 同一人的另一个职位可以共存
            connection.execSQL(
                "INSERT INTO `subject_person` (`subjectId`, `index`, `personId`, `position`) VALUES (1, 1, 100, 2)",
            )
            connection.prepare("SELECT COUNT(*) FROM `subject_person` WHERE `subjectId` = 1 AND `personId` = 100")
                .use { statement ->
                    assertTrue(statement.step())
                    assertEquals(2, statement.getInt(0))
                }
            // 关系缓存标记为过期, 让旧行缺的职位在下次打开条目时补齐
            connection.prepare(
                "SELECT `cachedStaffUpdated`, `cachedCharactersUpdated` FROM `subject_collection` WHERE `subjectId` = 1",
            ).use { statement ->
                assertTrue(statement.step())
                assertEquals(0L, statement.getLong(0))
                assertEquals(0L, statement.getLong(1))
            }
        }
    }

    @Test
    fun `v29 to v30 creates empty filtered pool tables`() {
        val helper = createHelper()
        helper.createDatabase(29).use { connection ->
            assertFalse("filtered_danmaku_pool" in connection.tableNames())
        }
        helper.runMigrationsAndValidate(30, emptyList()).use { connection ->
            assertContains(connection.tableNames(), "filtered_danmaku_item")
            connection.prepare("SELECT COUNT(*) FROM filtered_danmaku_pool").use { statement ->
                assertTrue(statement.step())
                assertEquals(0L, statement.getLong(0))
            }
        }
    }

    @Test
    fun `v30 to v31 preserves unrated danmaku and existing pool mappings`() {
        val helper = createHelper()
        helper.createDatabase(30).use { connection ->
            connection.insertSubjectWithCachedRelations()
            connection.execSQL(
                "INSERT INTO episode_collection (subjectId, episodeId, name, nameCn, airDate, comment, `desc`, " +
                        "sort, selfCollectionType, lastFetched) VALUES (1, 10, 'ep', '', 0, 0, '', '1', 'WISH', 0)",
            )
            connection.execSQL(
                "INSERT INTO danmaku VALUES ('ani', 1, 10, 'Animeko', 'Animeko', 'u', 100, 0, 'ordinary', 'NORMAL')",
            )
            connection.execSQL(
                "INSERT INTO filtered_danmaku_pool VALUES (1, 10, 42, 1, 5), (1, 10, 43, 0, 6)",
            )
            connection.execSQL(
                "INSERT INTO filtered_danmaku_item VALUES (5, 'pool', 'Baha', 'u', 100, 0, 'filtered', 'NORMAL')",
            )
        }
        helper.runMigrationsAndValidate(31, emptyList()).use { connection ->
            connection.prepare("SELECT content_text, quality FROM danmaku WHERE id = 'ani'").use { row ->
                assertTrue(row.step())
                assertEquals("ordinary", row.getText(0))
                assertTrue(row.isNull(1))
            }
            connection.prepare(
                "SELECT dandanplayEpisodeId, isAutomatic, content_text, quality FROM filtered_danmaku_pool " +
                        "LEFT JOIN filtered_danmaku_item USING (snapshotId) ORDER BY snapshotId",
            ).use { row ->
                assertTrue(row.step())
                assertEquals(42L, row.getLong(0))
                assertEquals(1, row.getInt(1))
                assertEquals("filtered", row.getText(2))
                assertTrue(row.isNull(3))
                assertTrue(row.step())
                assertEquals(43L, row.getLong(0))
                assertEquals(0, row.getInt(1))
                assertTrue(row.isNull(2))
                assertFalse(row.step())
            }
        }
    }

    private fun SQLiteConnection.insertSubjectWithCachedRelations() {
        execSQL(
            "INSERT INTO `subject_collection` (`subjectId`, `name`, `nameCn`, `summary`, `nsfw`, `imageLarge`, " +
                    "`totalEpisodes`, `airDate`, `aliases`, `tags`, `completeDate`, `collectionType`, " +
                    "`collection_stats_wish`, `collection_stats_doing`, `collection_stats_done`, `collection_stats_onHold`, " +
                    "`collection_stats_dropped`, `rating_rank`, `rating_total`, `rating_score`, `rating_count_s1`, " +
                    "`rating_count_s2`, `rating_count_s3`, `rating_count_s4`, `rating_count_s5`, `rating_count_s6`, " +
                    "`rating_count_s7`, `rating_count_s8`, `rating_count_s9`, `rating_count_s10`, `self_rating_score`, " +
                    "`self_rating_tags`, `self_rating_isPrivate`, `cachedStaffUpdated`, `cachedCharactersUpdated`) " +
                    "VALUES (1, 'n', 'cn', '', 0, '', 12, 0, X'5B5D', X'5B5D', 0, " +
                    "'DOING', 0, 0, 0, 0, 0, 0, 0, '0', 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, X'5B5D', 0, 1000, 1000)",
        )
    }

    @Test
    fun `v31 to v32 adds a null sourceNames column to subject_collection and keeps old rows`() {
        val helper = createHelper()
        helper.createDatabase(31).use { connection ->
            connection.insertSubjectWithCachedRelations()
        }
        helper.runMigrationsAndValidate(32, emptyList()).use { connection ->
            assertContains(connection.columnNames("subject_collection"), "sourceNames")
            connection.prepare(
                "SELECT `sourceNames`, `nameCn` FROM `subject_collection` WHERE `subjectId` = 1",
            ).use { statement ->
                assertTrue(statement.step())
                // 旧行没有数据源名字, 新列为 NULL, 条目下次从服务器刷新时填上
                assertTrue(statement.isNull(0))
                assertEquals("cn", statement.getText(1))
            }
        }
    }

    @Test
    fun `v32 to v33 marks existing torrent episode records as unverified`() {
        val helper = createHelper()
        helper.createDatabase(32).use { connection ->
            connection.execSQL(
                "INSERT INTO `torrent_cache_episode` (`mediaId`, `episodeId`, `completed`, `pathInTorrent`, " +
                        "`downloadSize`, `uploadSize`) VALUES ('dmhy.1', '1', 1, 'a.mkv', 100, 20)",
            )
        }
        helper.runMigrationsAndValidate(33, emptyList()).use { connection ->
            connection.prepare(
                "SELECT `completed`, `completionVerified` FROM `torrent_cache_episode` WHERE `mediaId` = 'dmhy.1'",
            ).use { statement ->
                assertTrue(statement.step())
                assertEquals(1L, statement.getLong(0))
                assertEquals(0L, statement.getLong(1))
            }
        }
    }

    @Test
    fun `MIG-04 缺失手动19-20迁移时从v16迁移到v21失败`() {
        val helper = createHelper()
        helper.createDatabase(16).use {}
        val exception = assertFails {
            helper.runMigrationsAndValidate(21, emptyList())
        }
        assertContains(exception.message.orEmpty(), "A migration from 16 to 21 was required but not found")
    }

    private fun SQLiteConnection.columnNames(table: String): Set<String> =
        prepare("PRAGMA table_info(`$table`)").use { statement ->
            buildSet {
                while (statement.step()) {
                    add(statement.getText(1))
                }
            }
        }

    private fun SQLiteConnection.tableNames(): Set<String> =
        prepare("SELECT `name` FROM sqlite_master WHERE `type` = 'table'").use { statement ->
            buildSet {
                while (statement.step()) {
                    add(statement.getText(0))
                }
            }
        }

    private fun resolveSchemaDirectory(): Path {
        val candidates = listOf(
            Paths.get("schemas"),
            Paths.get("app/shared/app-data/schemas"),
        )
        return candidates.firstOrNull {
            Files.isDirectory(it.resolve(AniDatabase::class.qualifiedName!!))
        }?.toAbsolutePath()
            ?: error(
                "Cannot locate Room schema directory. Tried ${candidates.map { it.toAbsolutePath() }} " +
                        "from working directory ${Paths.get("").toAbsolutePath()}",
            )
    }
}
