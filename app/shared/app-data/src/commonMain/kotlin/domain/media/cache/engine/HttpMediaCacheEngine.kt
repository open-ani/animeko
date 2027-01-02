/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.cache.engine

import androidx.compose.runtime.Composable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.Buffer
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.writeString
import me.him188.ani.app.data.persistent.database.dao.HttpCacheDownloadStateDao
import me.him188.ani.app.domain.media.cache.DownloaderStatus
import me.him188.ani.app.domain.media.cache.MediaCache
import me.him188.ani.app.domain.media.cache.MediaCacheState
import me.him188.ani.app.domain.media.resolver.EpisodeMetadata
import me.him188.ani.app.domain.media.resolver.MediaResolver
import me.him188.ani.app.tools.Progress
import me.him188.ani.app.tools.toProgress
import me.him188.ani.app.torrent.api.files.averageRate
import me.him188.ani.datasources.api.CachedMedia
import me.him188.ani.datasources.api.DefaultMedia
import me.him188.ani.datasources.api.Media
import me.him188.ani.datasources.api.MediaCacheMetadata
import me.him188.ani.datasources.api.MediaCacheProperties
import me.him188.ani.datasources.api.topic.FileSize
import me.him188.ani.datasources.api.topic.FileSize.Companion.bytes
import me.him188.ani.datasources.api.topic.ResourceLocation
import me.him188.ani.utils.coroutines.IO_
import me.him188.ani.utils.httpdownloader.DownloadErrorCode
import me.him188.ani.utils.httpdownloader.DownloadId
import me.him188.ani.utils.httpdownloader.DownloadOptions
import me.him188.ani.utils.httpdownloader.DownloadProgress
import me.him188.ani.utils.httpdownloader.DownloadState
import me.him188.ani.utils.httpdownloader.DownloadStatus
import me.him188.ani.utils.httpdownloader.HttpDownloader
import me.him188.ani.utils.httpdownloader.MediaType
import me.him188.ani.utils.io.DigestAlgorithm
import me.him188.ani.utils.io.absolutePath
import me.him188.ani.utils.io.actualSize
import me.him188.ani.utils.io.delete
import me.him188.ani.utils.io.deleteRecursively
import me.him188.ani.utils.io.exists
import me.him188.ani.utils.io.inSystem
import me.him188.ani.utils.io.readAndDigest
import me.him188.ani.utils.logging.error
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.warn
import org.openani.mediamp.source.SeekableInputMediaData
import org.openani.mediamp.source.UriMediaData
import kotlin.concurrent.Volatile
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class HttpMediaCacheEngine(
    private val downloader: HttpDownloader,
    private val saveDir: Path,
    private val mediaResolver: MediaResolver,
    private val mediaSourceId: String,
    private val dao: HttpCacheDownloadStateDao,
    /**
     * 下载地址被拒绝后, 第 n 次让数据源重新给出地址之前的等待. 连续这么多次之后仍被拒绝就停下, 等用户手动继续.
     */
    private val urlRefreshDelays: List<Duration> = DEFAULT_URL_REFRESH_DELAYS,
) : MediaCacheEngine {
    override val engineKey: MediaCacheEngineKey = MediaCacheEngineKey.WebM3u

    // 重新解析要打开网页或请求接口. 一次只解析一个任务: 同时过期的一批任务一起请求会被源站限流.
    private val urlRefreshLock = Mutex()

    override val stats: Flow<MediaStats> = run {
        // 计入正在下载的分片已收到的字节, 速度随传输连续变化, 不随整个分片完成才跳变.
        val downloadSpeedFlow = downloader.receivedBytesFlow.averageRate()

        combine(downloader.downloadStatesFlow, downloadSpeedFlow) { list, speed ->
            MediaStats(
                uploaded = FileSize.Zero,
                downloaded = list.sumOf { it.downloadedBytes }.bytes,
                uploadSpeed = FileSize.Zero,
                downloadSpeed = speed.bytes,
            )
        }
    }

    override fun supports(media: Media): Boolean {
        // Check that the media is not already cached
        when (media) {
            is CachedMedia -> return false
            is DefaultMedia -> {} // for smart cast
        }

        return when (media.download) {
            is ResourceLocation.HttpStreamingFile -> mediaResolver.supports(media)
            is ResourceLocation.HttpTorrentFile,
            is ResourceLocation.MagnetLink,
            is ResourceLocation.LocalFile,
                -> {
                false
            }

            is ResourceLocation.WebVideo -> mediaResolver.supports(media)
        }
    }


    @Composable
    override fun ComposeContent(): Unit = mediaResolver.ComposeContent()

    override suspend fun restore(
        origin: Media,
        metadata: MediaCacheMetadata,
        parentContext: CoroutineContext,
    ): MediaCache? {
        if (!supports(origin)) throw UnsupportedOperationException("Media is not supported by this engine $this: ${origin.download}")

        logger.info { "Restarting cache '${origin.mediaId}'" }
        val downloadId = restoredHttpDownloadId(origin, metadata)
        // 先按创建时间排好队再开始; 用户调整过的顺序由 MediaDownloadManager 随后设置.
        downloader.setPriority(downloadId, metadata.creationTime)

        // 注意, getState 一般不会返回 null, 除非 downloader 的 persistent datastore 出问题了 (例如文件损坏).
        val existing = downloader.getState(downloadId)
        if (existing != null) {
            // 地址被拒绝的任务用原地址恢复只会再被拒绝, 由 HttpMediaCache 重新解析地址后继续.
            if (existing.error?.code != DownloadErrorCode.URL_REJECTED) {
                downloader.resume(downloadId) // ignore result.
            }
            // Task already exists
            logger.info { "Resumed download $downloadId" }
            return HttpMediaCache(origin, downloadId, metadata, parentContext)
        }

        val persistentState = dao.getById(downloadId) ?: kotlin.run {
            logger.error { "Failed to find download state $downloadId from persistent storage while recreating cache." }
            return null
        }

        logger.info { "Download not found, recreating $downloadId" }
        downloader.downloadWithId(
            downloadId = downloadId,
            persistentState.url,
            options = DownloadOptions(headers = persistentState.requestHeaders),
        )
        return HttpMediaCache(origin, downloadId, metadata, parentContext)
    }

    override suspend fun createCache(
        origin: Media,
        metadata: MediaCacheMetadata,
        episodeMetadata: EpisodeMetadata,
        parentContext: CoroutineContext,
    ): MediaCache {
        if (!supports(origin)) throw UnsupportedOperationException("Media is not supported by this engine $this: ${origin.download}")

        val mediaDataProvider = mediaResolver.resolve(origin, episodeMetadata)
        when (val mediaData = mediaDataProvider.open(CoroutineScope(parentContext))) {
            is SeekableInputMediaData -> {
                // This should not happen.
                throw UnsupportedOperationException("SeekableInputMediaData is not supported")
            }

            is UriMediaData -> {
                val downloadId = httpDownloadId(origin, metadata)
                downloader.setPriority(downloadId, metadata.creationTime)
                val options = DownloadOptions(headers = mediaData.headers)
                val state = downloader.downloadWithId(
                    downloadId = downloadId,
                    mediaData.uri,
                    options = options,
                ) ?: throw UnsupportedOperationException("Failed to create download job of $downloadId, state is null.")

                return HttpMediaCache(
                    origin,
                    downloadId,
                    metadata,
                    parentContext,
                )
            }
        }
    }

    /**
     * 新建任务的标识, 由 mediaId, subjectId 与 episodeId 共同决定: 合集资源各集有独立的任务与文件.
     */
    private fun httpDownloadId(media: Media, metadata: MediaCacheMetadata): DownloadId {
        val identity = listOf(media.mediaId, metadata.subjectId, metadata.episodeId)
            .joinToString("") { "${it.length}:$it" }
        val digest = Buffer().apply { writeString(identity) }.readAndDigest(DigestAlgorithm.SHA256).toHexString()
        return DownloadId("http-v2-$digest")
    }

    /**
     * 恢复记录时的任务标识: 优先 [httpDownloadId]; downloader 与 [dao] 中都没有时回退到 [toSafeDownloadId], 以匹配旧记录.
     */
    private suspend fun restoredHttpDownloadId(media: Media, metadata: MediaCacheMetadata): DownloadId {
        val current = httpDownloadId(media, metadata)
        if (downloader.getState(current) != null || dao.getById(current) != null) return current
        return media.toSafeDownloadId()
    }

    override suspend fun deleteUnusedCaches(all: List<MediaCache>) {
        if (!(SystemFileSystem.exists(saveDir))) return


        val allowedAbsolute = buildSet {
            for (mediaCache in all.filterIsInstance<HttpMediaCache>()) {
                downloader.getState(mediaCache.downloadId)?.let { state ->
                    add(Path(saveDir, state.relativeOutputPath).inSystem.absolutePath)
                    add(Path(saveDir, state.relativeSegmentCacheDir).inSystem.absolutePath)
                }
            }
        }
        withContext(Dispatchers.IO_) {
            val saves = SystemFileSystem.list(saveDir)
            for (save in saves) {
                val myPath = save.inSystem.absolutePath
                if (allowedAbsolute.none {
                        myPath.startsWith(it)
                    }) {
                    logger.warn { "本地 WEB 缓存文件未找到匹配的 MediaCache, 已释放 ${save.inSystem.actualSize().bytes}: ${save.inSystem.absolutePath}" }
                    SystemFileSystem.deleteRecursively(save)
                }
            }
        }

    }

    inner class HttpMediaCache(
        override val origin: Media,
        internal val downloadId: DownloadId,
        override val metadata: MediaCacheMetadata,
        parentContext: CoroutineContext,
    ) : MediaCache {
        /**
         * 地址被拒绝后连续重新解析的次数. 下载有进展时清零.
         */
        @Volatile
        private var urlRefreshAttempts = 0

        // 关闭或删除时取消. 解析给出的资源也在这里清理.
        private val cacheScope = CoroutineScope(parentContext + Job(parentContext[Job]))

        // 下载地址被拒绝时 (例如带时效的签名过期), 等一会儿让数据源重新给出地址继续下载.
        private fun watchRejectedUrl() = cacheScope.launch {
            // 已完成的任务不会再被拒绝, 不用一直监听它的进度.
            if (downloader.getState(downloadId)?.status == DownloadStatus.COMPLETED) return@launch
            var segmentsAtLastRefresh = -1
            while (true) {
                // 任务被删除后进度不再更新, 流结束时停下.
                val rejected = downloader.getProgressFlow(downloadId).firstOrNull { it.isUrlRejected() } ?: break
                if (rejected.downloadedSegments > segmentsAtLastRefresh) urlRefreshAttempts = 0
                val wait = urlRefreshDelays.getOrNull(urlRefreshAttempts)
                if (wait == null) {
                    logger.warn { "The URL of $downloadId is still rejected after $urlRefreshAttempts refreshes, giving up" }
                    // 等用户手动继续.
                    downloader.getProgressFlow(downloadId).firstOrNull { !it.isUrlRejected() } ?: break
                    continue
                }
                delay(wait)
                urlRefreshAttempts++
                segmentsAtLastRefresh = rejected.downloadedSegments
                // 成功时任务已经开始下载; 失败时任务仍是被拒绝的状态, 下一轮按下一个等待时间再试.
                refreshUrl()
            }
        }

        init {
            watchRejectedUrl()
        }

        override val state: Flow<MediaCacheState> =
            downloader.getProgressFlow(downloadId).map { it.status.toMediaCacheState() }

        override val canPlay: Flow<Boolean>
            get() = downloader.getProgressFlow(downloadId).map {
                it.status == DownloadStatus.COMPLETED
            }

        /**
         * [MediaCache.FileStats.downloadedBytes] 包括正在下载的分片已收到的字节, 供进度与速度连续变化.
         * 完成状态以 [DownloadStatus.COMPLETED] 为准.
         */
        override val fileStats: Flow<MediaCache.FileStats> = downloader.getProgressFlow(downloadId).map {
            MediaCache.FileStats(
                totalSize = it.totalBytes.bytes,
                downloadedBytes = it.receivedBytes.bytes,
                downloadProgress = it.toHttpCacheProgress(),
            )
        }
        override val downloaderStatus: Flow<DownloaderStatus?> = downloader.getProgressFlow(downloadId).map {
            DownloaderStatus.Http(
                status = it.status,
                error = it.error,
                downloadedSegments = it.downloadedSegments,
                totalSegments = it.totalSegments,
                lastSegmentFailure = it.lastSegmentFailure,
            )
        }

        override val sessionStats: Flow<MediaCache.SessionStats> = run {
            val downloadSpeedFlow = fileStats.map { it.downloadedBytes.inBytes }.averageRate()

            combine(downloadSpeedFlow, fileStats) { speed, stats ->
                MediaCache.SessionStats(
                    totalSize = stats.totalSize,
                    downloadedBytes = stats.downloadedBytes,
                    downloadSpeed = speed.bytes,
                    uploadedBytes = FileSize.Zero,
                    uploadSpeed = FileSize.Zero,
                    downloadProgress = stats.downloadProgress,
                )
            }
        }
        override val isDeleted: MutableStateFlow<Boolean> = MutableStateFlow(false)
        private val closeMutex = Mutex()

        override suspend fun getCachedMedia(): CachedMedia {
            val state = downloader.getState(downloadId)
                ?: throw IllegalStateException("Download state not found for $downloadId")

            return when (state.status) {
                DownloadStatus.INITIALIZING,
                DownloadStatus.DOWNLOADING,
                DownloadStatus.MERGING,
                DownloadStatus.PAUSED,
                    -> {
                    error("Download not completed, cannot get cached media for $downloadId")
                }

                DownloadStatus.COMPLETED -> {
                    val actualFileSize = withContext(Dispatchers.IO_) {
                        try {
                            Path(saveDir, state.relativeOutputPath).inSystem.actualSize().bytes
                        } catch (_: Exception) {
                            FileSize.Unspecified
                        }
                    }
                    CachedMedia(
                        origin,
                        cacheMediaSourceId = mediaSourceId,
                        download = ResourceLocation.LocalFile(
                            Path(saveDir, state.relativeOutputPath).inSystem.absolutePath,
                            state.toFileType(),
                            originalUri = state.url,
                        ),
                        properties = origin.properties.copy(
                            size = if (actualFileSize.isUnspecified) {
                                origin.properties.size
                            } else {
                                actualFileSize
                            },
                        ),
                        cacheProperties = MediaCacheProperties(
                            totalSegments = state.totalSegments,
                            httpDownloaderStatus = state.status.toString(),
                        ),
                    )
                }

                DownloadStatus.FAILED,
                DownloadStatus.CANCELED,
                    -> {
                    error("Download failed or canceled")
                }
            }
        }

        override suspend fun pause() {
            downloader.pause(downloadId)
        }

        override suspend fun close() {
            if (isDeleted.value) return
            closeMutex.withLock {
                if (isDeleted.value) return
                cacheScope.cancel()
                downloader.cancel(downloadId)
            }
        }

        override suspend fun resume() {
            // 地址被拒绝时立即重新解析, 并重新计数. 解析可能很久, 恢复记录时要调用这里, 不等结果.
            if (downloader.getState(downloadId)?.error?.code == DownloadErrorCode.URL_REJECTED) {
                urlRefreshAttempts = 0
                cacheScope.launch { refreshUrl() }
                return
            }
            downloader.resume(downloadId)
        }

        /**
         * 让数据源重新给出这个资源的地址, 换上后继续下载. 任务已经不是地址被拒绝的失败状态时不做.
         */
        private suspend fun refreshUrl() = urlRefreshLock.withLock {
            if (downloader.getState(downloadId)?.error?.code != DownloadErrorCode.URL_REJECTED) return@withLock
            logger.info { "The URL of $downloadId was rejected, resolving a new one" }
            try {
                val mediaData = mediaResolver.resolve(origin, metadata.toEpisodeMetadata()).open(cacheScope)
                if (mediaData !is UriMediaData) {
                    logger.warn { "The resolver gave ${mediaData::class.simpleName} for $downloadId, which cannot be downloaded" }
                    return@withLock
                }
                if (downloader.replaceUrl(downloadId, mediaData.uri, mediaData.headers)) {
                    downloader.resume(downloadId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 任务仍是地址被拒绝的状态, 按下一个等待时间再试.
                logger.warn(e) { "Failed to refresh the URL of $downloadId" }
            }
        }

        override suspend fun setQueueOrder(order: Long) {
            downloader.setPriority(downloadId, order)
        }

        override val queuePosition: Flow<Int?> =
            downloader.queuePositions.map { it[downloadId] }.distinctUntilChanged()

        override suspend fun closeAndDeleteFiles() {
            if (isDeleted.value) return
            closeMutex.withLock {
                if (isDeleted.value) return
                cacheScope.cancel()
                val removed = downloader.remove(downloadId)
                if (!removed) {
                    dao.getById(downloadId)?.let { state ->
                        deleteDownloadFiles(state)
                    }
                }
                isDeleted.value = true
            }
        }
    }

    private suspend fun deleteDownloadFiles(state: DownloadState) {
        withContext(Dispatchers.IO_) {
            val outputPath = Path(saveDir, state.relativeOutputPath).inSystem
            if (outputPath.exists()) {
                outputPath.delete()
            }

            val cacheDir = Path(saveDir, state.relativeSegmentCacheDir).inSystem
            if (cacheDir.exists()) {
                cacheDir.deleteRecursively()
            }
        }
        dao.deleteById(state.downloadId)
    }

    companion object {
        private val logger = logger<HttpMediaCacheEngine>()

        @Deprecated("Use HttpMediaCacheEngine.MEDIA_CACHE_DIR instead")
        const val LEGACY_MEDIA_CACHE_DIR = "web-m3u-cache"
        const val MEDIA_CACHE_DIR = "web-m3u"
    }
}

private val PATH_AFFECTING_CHARS_REGEX = Regex("[\\\\/:*?\"<>|]")

private val DEFAULT_URL_REFRESH_DELAYS = listOf(0.seconds, 1.minutes, 5.minutes)

private fun MediaCacheMetadata.toEpisodeMetadata() = EpisodeMetadata(title = episodeName, ep = episodeEp, sort = episodeSort)

private fun DownloadProgress.isUrlRejected() =
    status == DownloadStatus.FAILED && error?.code == DownloadErrorCode.URL_REJECTED

// Legacy id derived from mediaId only. Rows written before httpDownloadId are keyed by it, so both
// the restore fallback and the PikPak migration derive it the same way. Any change orphans those rows.
internal fun Media.toSafeDownloadId(): DownloadId {
    return DownloadId(mediaId.replace(PATH_AFFECTING_CHARS_REGEX, "-"))
}

internal fun DownloadStatus.toMediaCacheState(): MediaCacheState {
    return when (this) {
        DownloadStatus.INITIALIZING,
        DownloadStatus.DOWNLOADING,
        DownloadStatus.MERGING,
            -> MediaCacheState.IN_PROGRESS

        DownloadStatus.PAUSED,
            -> MediaCacheState.PAUSED

        DownloadStatus.FAILED,
        DownloadStatus.CANCELED,
            -> MediaCacheState.FAILED

        DownloadStatus.COMPLETED,
            -> MediaCacheState.COMPLETED
    }
}

/**
 * 进度包括正在下载的分片已收到的部分. 只有 [DownloadStatus.COMPLETED] 取 `1`: 分片全部收到后还要合并.
 */
internal fun DownloadProgress.toHttpCacheProgress(): Progress {
    if (status == DownloadStatus.COMPLETED) {
        return 1f.toProgress()
    }

    val fraction = when (mediaType) {
        MediaType.M3U8 -> {
            if (totalSegments <= 0) return Progress.Unspecified
            receivedSegments / totalSegments.toFloat()
        }

        MediaType.MP4,
        MediaType.MKV,
            -> {
            if (totalBytes <= 0L) return Progress.Unspecified
            receivedBytes.toFloat() / totalBytes.toFloat()
        }
    }
    return fraction.coerceIn(0f, MAX_UNFINISHED_HTTP_PROGRESS).toProgress()
}

private const val MAX_UNFINISHED_HTTP_PROGRESS = 0.999999f

private fun DownloadState.toFileType(): ResourceLocation.LocalFile.FileType? {
    return when {
        relativeOutputPath.endsWith(".ts", ignoreCase = true) -> ResourceLocation.LocalFile.FileType.MPTS
        else -> ResourceLocation.LocalFile.FileType.CONTAINED
    }
}
