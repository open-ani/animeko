/*
 * Copyright (C) 2024-2025 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.persistent.database

import androidx.room.TypeConverter
import kotlinx.serialization.Serializable
import me.him188.ani.app.data.models.subject.SplitSeason
import me.him188.ani.app.data.models.subject.SubjectTmdbArt
import me.him188.ani.datasources.api.source.SubjectSourceNames
import me.him188.ani.app.data.models.subject.Tag
import me.him188.ani.datasources.api.EpisodeSort
import me.him188.ani.utils.serialization.DatabaseProtoBuf

interface ProtoConverter<T> {
    @TypeConverter
    fun fromByteArray(value: ByteArray): T

    @TypeConverter
    fun fromList(list: T): ByteArray
}

object ProtoConverters {
    class StringList {
        @Serializable
        private class Node(val value: List<String>)

        @TypeConverter
        fun fromByteArray(value: ByteArray): List<String> {
            return DatabaseProtoBuf.decodeFromByteArray(Node.serializer(), value).value
        }

        @TypeConverter
        fun fromList(list: List<String>): ByteArray {
            return DatabaseProtoBuf.encodeToByteArray(Node.serializer(), Node(list))
        }
    }

    object IntList : ProtoConverter<List<Int>> {
        @Serializable
        private class Node(val value: List<Int>)


        @TypeConverter
        override fun fromByteArray(value: ByteArray): List<Int> {
            return DatabaseProtoBuf.decodeFromByteArray(Node.serializer(), value).value
        }

        @TypeConverter
        override fun fromList(list: List<Int>): ByteArray {
            return DatabaseProtoBuf.encodeToByteArray(Node.serializer(), Node(list))
        }
    }

    object TagList : ProtoConverter<List<Tag>> {
        @Serializable
        private class Node(val value: List<Tag>)

        @TypeConverter
        override fun fromByteArray(value: ByteArray): List<Tag> {
            return DatabaseProtoBuf.decodeFromByteArray(Node.serializer(), value).value
        }

        @TypeConverter
        override fun fromList(list: List<Tag>): ByteArray {
            return DatabaseProtoBuf.encodeToByteArray(Node.serializer(), Node(list))
        }
    }

    object SplitSeasonConverter {
        @TypeConverter
        fun fromByteArray(value: ByteArray?): SplitSeason? {
            return value?.let { DatabaseProtoBuf.decodeFromByteArray(SplitSeason.serializer(), it) }
        }

        @TypeConverter
        fun toByteArray(value: SplitSeason?): ByteArray? {
            return value?.let { DatabaseProtoBuf.encodeToByteArray(SplitSeason.serializer(), it) }
        }
    }

    object SubjectTmdbArtConverter {
        @TypeConverter
        fun fromByteArray(value: ByteArray?): SubjectTmdbArt? {
            return value?.let { DatabaseProtoBuf.decodeFromByteArray(SubjectTmdbArt.serializer(), it) }
        }

        @TypeConverter
        fun fromSubjectTmdbArt(art: SubjectTmdbArt?): ByteArray? {
            return art?.let { DatabaseProtoBuf.encodeToByteArray(SubjectTmdbArt.serializer(), it) }
        }
    }

    object SubjectSourceNamesConverter {
        @TypeConverter
        fun fromByteArray(value: ByteArray?): SubjectSourceNames? {
            return value?.let { DatabaseProtoBuf.decodeFromByteArray(SubjectSourceNames.serializer(), it) }
        }

        @TypeConverter
        fun fromSubjectSourceNames(sourceNames: SubjectSourceNames?): ByteArray? {
            return sourceNames?.let { DatabaseProtoBuf.encodeToByteArray(SubjectSourceNames.serializer(), it) }
        }
    }

    object IntArrayConverter : ProtoConverter<IntArray> {
        @Serializable
        private class Node(val value: IntArray)

        @TypeConverter
        override fun fromByteArray(value: ByteArray): IntArray {
            return DatabaseProtoBuf.decodeFromByteArray(Node.serializer(), value).value
        }

        @TypeConverter
        override fun fromList(list: IntArray): ByteArray {
            return DatabaseProtoBuf.encodeToByteArray(Node.serializer(), Node(list))
        }
    }
}

class EpisodeSortConverter {
    @TypeConverter
    fun fromString(value: String): EpisodeSort {
        return EpisodeSort(value)
    }

    @TypeConverter
    fun fromEpisodeSort(sort: EpisodeSort): String {
        return sort.toString()
    }
}

class DanmakuServiceIdConverter {
    @TypeConverter
    fun fromString(value: String): me.him188.ani.danmaku.api.DanmakuServiceId {
        return me.him188.ani.danmaku.api.DanmakuServiceId(value)
    }

    @TypeConverter
    fun fromDanmakuServiceId(id: me.him188.ani.danmaku.api.DanmakuServiceId): String {
        return id.value
    }
}