/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.cache

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import me.him188.ani.app.data.models.preference.MediaCacheSettings
import me.him188.ani.app.data.repository.user.Settings
import me.him188.ani.app.domain.episode.PlayingEpisodeRegistry
import me.him188.ani.app.domain.media.download.DownloadOperation
import me.him188.ani.app.domain.media.download.DownloadOperations
import me.him188.ani.app.domain.media.download.MediaDownloadManager
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger

/**
 * 用户手动把条目标记为看过后, 删除该条目在本机的全部缓存 (包括下载中的).
 * 由 [MediaCacheSettings.deleteCachesWhenSubjectDone] 控制, 默认关闭.
 *
 * @see me.him188.ani.app.data.repository.subject.SetSubjectCollectionTypeOrDeleteUseCase
 */
interface DeleteSubjectCachesWhenDoneUseCase {
    /**
     * 在后台开始删除并立即返回. 删除不随调用方取消.
     */
    operator fun invoke(subjectId: Int)
}

/**
 * 删除经由 [DownloadOperations], 与下载页的操作串行执行, 失败由它记录日志.
 * 播放页正在播放的剧集 ([PlayingEpisodeRegistry]) 的缓存等播放页不再播放它时再删除;
 * 届时若设置已关闭, 或条目已不是看过 ([isSubjectDone] 返回 `false`, 用户改了主意), 则保留.
 */
class DeleteSubjectCachesWhenDoneUseCaseImpl(
    private val settings: Settings<MediaCacheSettings>,
    private val downloadManager: MediaDownloadManager,
    private val downloadOperations: DownloadOperations,
    private val playingEpisodes: PlayingEpisodeRegistry,
    private val isSubjectDone: suspend (subjectId: Int) -> Boolean,
    private val scope: CoroutineScope,
) : DeleteSubjectCachesWhenDoneUseCase {
    override fun invoke(subjectId: Int) {
        scope.launch {
            if (!isEnabled()) return@launch
            val subjectKey = subjectId.toString()
            val caches = downloadManager.findCaches { it.metadata.subjectId == subjectKey }
            if (caches.isEmpty()) return@launch

            val playing = playingEpisodes.playing.value
            val (inUse, idle) = caches.partition { cache -> playing.any { it.matches(cache.metadata) } }
            logger.info {
                "Subject $subjectId marked as done: deleting ${idle.size} caches, " +
                        "${inUse.size} deferred until playback leaves the episode"
            }
            delete(idle)
            inUse.forEach { cache ->
                launch { deleteAfterPlayback(subjectId, cache) }
            }
        }
    }

    private suspend fun deleteAfterPlayback(subjectId: Int, cache: MediaCache) {
        playingEpisodes.playing.first { list -> list.none { it.matches(cache.metadata) } }
        if (!isEnabled() || !isSubjectDone(subjectId)) {
            logger.info { "Keeping cache ${cache.cacheId}: setting disabled or subject $subjectId is no longer done" }
            return
        }
        delete(listOf(cache))
    }

    private suspend fun isEnabled(): Boolean = settings.flow.first().deleteCachesWhenSubjectDone

    private suspend fun delete(caches: List<MediaCache>) {
        if (caches.isEmpty()) return
        downloadOperations.submit(caches.mapTo(HashSet()) { it.cacheId }, DownloadOperation.Delete).await()
    }

    private companion object {
        private val logger = logger<DeleteSubjectCachesWhenDoneUseCaseImpl>()
    }
}
