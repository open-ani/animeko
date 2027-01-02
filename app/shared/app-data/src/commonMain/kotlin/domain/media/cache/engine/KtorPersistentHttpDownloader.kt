/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.cache.engine

import kotlinx.collections.immutable.toPersistentMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.io.files.FileSystem
import kotlinx.io.files.Path
import me.him188.ani.app.data.persistent.database.dao.HttpCacheDownloadStateDao
import me.him188.ani.app.domain.foundation.HttpClientProvider
import me.him188.ani.app.domain.foundation.get
import me.him188.ani.utils.coroutines.IO_
import me.him188.ani.utils.httpdownloader.DownloadId
import me.him188.ani.utils.httpdownloader.DownloadState
import me.him188.ani.utils.httpdownloader.DownloadStatus
import me.him188.ani.utils.httpdownloader.FfmpegMediaFileVerifier
import me.him188.ani.utils.httpdownloader.KtorHttpDownloader
import me.him188.ani.utils.httpdownloader.MediaFileVerifier
import me.him188.ani.utils.httpdownloader.discardBrokenOutput
import me.him188.ani.utils.httpdownloader.discardTruncatedSegments
import me.him188.ani.utils.httpdownloader.m3u.DefaultM3u8Parser
import me.him188.ani.utils.httpdownloader.m3u.M3u8Parser
import me.him188.ani.utils.ktor.ScopedHttpClient
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.warn
import me.him188.ani.utils.platform.currentPlatform
import me.him188.ani.utils.platform.isDesktop
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock

// 所有任务的请求共用的上限, 同一 host 的分片另有 maxSegmentRequestsPerHost 的限制. 移动端限制同时占用的线程与连接数.
private val maxCacheRequests = if (currentPlatform().isDesktop()) 128 else 64

// 同一 host 同时下载的分片数, 由下载器按任务的优先级分配.
private val maxSegmentRequestsPerHost =
    if (currentPlatform().isDesktop()) KtorHttpDownloader.DEFAULT_MAX_SEGMENT_REQUESTS_PER_HOST else 4

// 引擎自己的每 host 上限要比分片的上限高, 否则多出的请求在引擎里先来先到地排队, 下载器定的顺序不起作用.
// 播放列表、密钥与 Range 探测不参与下载器的排队, 也要留出余量.
private const val ENGINE_MAX_REQUESTS_PER_HOST = 16

// Ktor 的 OkHttp 引擎在自己的调度器上阻塞读取响应体. 即使每个请求都在等待数据,
// 引擎也有额外的并发额度用于处理取消和收尾. 写文件的协程与网络读取分开调度.
private val cacheNetworkDispatcher = Dispatchers.IO_.limitedParallelism(maxCacheRequests + 8)

fun HttpClientProvider.getMediaDownloadClient(): ScopedHttpClient =
    get(maxRequestsPerHost = ENGINE_MAX_REQUESTS_PER_HOST, engineDispatcher = cacheNetworkDispatcher)

/**
 * A persistent version of [me.him188.ani.utils.httpdownloader.KtorHttpDownloader] that automatically:
 * - Loads saved download states from [dao] on construction.
 * - Saves new/updated states whenever [_downloadStatesFlow] changes.
 */
class KtorPersistentHttpDownloader(
    private val dao: HttpCacheDownloadStateDao,
    client: ScopedHttpClient,
    fileSystem: FileSystem,
    baseSaveDir: Path,
    ioDispatcher: CoroutineContext = Dispatchers.IO_,
    clock: Clock = Clock.System,
    m3u8Parser: M3u8Parser = DefaultM3u8Parser,
    scope: CoroutineScope,
    mediaFileVerifier: MediaFileVerifier = FfmpegMediaFileVerifier(fileSystem, ioDispatcher),
) : KtorHttpDownloader(
    client = client,
    fileSystem = fileSystem,
    baseSaveDir = baseSaveDir,
    clock = clock,
    m3u8Parser = m3u8Parser,
    parentScope = scope,
    ioDispatcher = ioDispatcher,
    maxConcurrentRequests = maxCacheRequests,
    maxSegmentRequestsPerHost = maxSegmentRequestsPerHost,
    mediaFileVerifier = mediaFileVerifier,
) {
    override suspend fun init() {
        super.init()
        restoreStates()
    }

    /**
     * Replaces the current in-memory map with data loaded from [dataStore], but does not resume them.
     * To resume downloads, call [resume] for each entry in the restored map.
     */
    private suspend fun restoreStates() {
        val savedList: List<DownloadState> = dao.getAll().first()
        stateMutex.withLock {
            val currentMap: MutableMap<DownloadId, DownloadEntry> = LinkedHashMap(savedList.size)

            savedList.forEach { st ->
                val restored = st.copy(
                    status = when (val status = st.status) {
                        // 恢复时必须将原本的下载中状态设置为 PAUSED, 否则无法 resume.
                        DownloadStatus.INITIALIZING,
                        DownloadStatus.DOWNLOADING,
                        DownloadStatus.MERGING -> DownloadStatus.PAUSED

                        DownloadStatus.PAUSED,
                        DownloadStatus.COMPLETED,
                        DownloadStatus.FAILED,
                        DownloadStatus.CANCELED -> status
                    },
                )
                val untruncated = restored.discardTruncatedSegments()
                if (untruncated !== restored) {
                    logger.warn {
                        "Download ${st.downloadId} (${st.status}) has truncated segments, " +
                                "${untruncated.segments.count { !it.isDownloaded }}/${untruncated.segments.size} segments will be downloaded again"
                    }
                }
                val verified = untruncated.discardBrokenOutput(
                    if (untruncated.status == DownloadStatus.COMPLETED) outputFileSize(untruncated) else null,
                )
                if (verified !== untruncated) {
                    logger.warn {
                        "Output of completed download ${st.downloadId} is missing or has a wrong size, it will be downloaded again"
                    }
                }
                currentMap[st.downloadId] = DownloadEntry(job = null, state = verified)
            }
            _downloadStatesFlow.value = currentMap.toPersistentMap()
            logger.info { "Restored ${currentMap.size} downloads from DataStore" }
        }
    }

    override fun onCreateDownloadState(state: DownloadState) {
        scope.launch {
            dao.upsert(state)
        }
    }

    override fun onUpdateDownloadState(downloadId: DownloadId, state: DownloadState) {
        scope.launch {
            dao.upsert(state)
        }
    }

    override fun onUpdateDownloadStatus(downloadId: DownloadId, status: DownloadStatus) {
        scope.launch {
            dao.updateStatus(downloadId, status)
        }
    }

    override fun onRemoveAllDownloads() {
        scope.launch {
            dao.deleteAll()
        }
    }

    override fun onRemoveDownload(downloadId: DownloadId) {
        scope.launch {
            dao.deleteById(downloadId)
        }
    }

    private companion object {
        private val logger = logger<KtorPersistentHttpDownloader>()
    }
}
