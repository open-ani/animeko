/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.player.extension

import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import me.him188.ani.app.domain.episode.EpisodeSession
import me.him188.ani.app.domain.media.cache.MediaCacheState
import me.him188.ani.app.domain.media.download.MediaDownloadManager
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger
import org.koin.core.Koin

/**
 * 打开一集时, 把这一集未完成的下载移到下载队列最前, 让它先下完.
 */
class PrioritizePlayingDownloadExtension(
    private val context: PlayerExtensionContext,
    koin: Koin,
) : PlayerExtension("PrioritizePlayingDownload") {
    private val downloadManager: MediaDownloadManager by koin.inject()

    override fun onStart(episodeSession: EpisodeSession, backgroundTaskScope: ExtensionBackgroundTaskScope) {
        backgroundTaskScope.launch("PrioritizePlayingDownload") {
            context.sessionFlow.collectLatest { session ->
                val episodeKey = session.episodeId.toString()
                // 等各存储恢复完记录, 启动时直接打开播放页也能找到.
                val unfinished = downloadManager.downloadsForSubject(context.subjectId).first()
                    .filter { it.metadata.episodeId == episodeKey && it.cache.state.first() != MediaCacheState.COMPLETED }
                if (unfinished.isEmpty()) return@collectLatest
                logger.info { "Moving downloads of episode ${session.episodeId} to the front: $unfinished" }
                downloadManager.moveToFront(unfinished.map { it.id })
            }
        }
    }

    companion object : EpisodePlayerExtensionFactory<PrioritizePlayingDownloadExtension> {
        private val logger = logger<PrioritizePlayingDownloadExtension>()

        override fun create(context: PlayerExtensionContext, koin: Koin): PrioritizePlayingDownloadExtension {
            return PrioritizePlayingDownloadExtension(context, koin)
        }
    }
}
