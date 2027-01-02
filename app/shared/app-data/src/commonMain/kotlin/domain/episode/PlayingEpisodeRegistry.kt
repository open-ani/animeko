/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.episode

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import me.him188.ani.datasources.api.MediaCacheMetadata

/**
 * 播放页正在播放的剧集, 与应用同生命周期.
 *
 * 后台删除缓存的任务据此避开播放器正在读取的缓存,
 * 见 [me.him188.ani.app.domain.media.cache.DeleteSubjectCachesWhenDoneUseCase].
 */
class PlayingEpisodeRegistry {
    private val _playing = MutableStateFlow<List<PlayingEpisode>>(emptyList())

    /**
     * 同一剧集同时在多个播放页播放时各占一项.
     */
    val playing: StateFlow<List<PlayingEpisode>> = _playing.asStateFlow()

    /**
     * 登记 [episode] 正在播放, 直到调用方协程被取消.
     */
    suspend fun trackPlaying(episode: PlayingEpisode): Nothing {
        _playing.update { it + episode }
        try {
            awaitCancellation()
        } finally {
            // minus 只移除第一个相等的元素, 其他播放页的登记保留
            _playing.update { it - episode }
        }
    }
}

data class PlayingEpisode(
    val subjectId: Int,
    val episodeId: Int,
) {
    fun matches(metadata: MediaCacheMetadata): Boolean =
        metadata.subjectId == subjectId.toString() && metadata.episodeId == episodeId.toString()
}
