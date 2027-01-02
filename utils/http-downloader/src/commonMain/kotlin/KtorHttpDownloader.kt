/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.utils.httpdownloader

import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.HttpStatement
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.mutate
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.io.buffered
import kotlinx.io.files.FileSystem
import kotlinx.io.files.Path
import kotlinx.io.readByteArray
import me.him188.ani.utils.coroutines.IO_
import me.him188.ani.utils.coroutines.childScope
import me.him188.ani.utils.coroutines.update
import me.him188.ani.utils.httpdownloader.DownloadStatus.CANCELED
import me.him188.ani.utils.httpdownloader.DownloadStatus.COMPLETED
import me.him188.ani.utils.httpdownloader.DownloadStatus.DOWNLOADING
import me.him188.ani.utils.httpdownloader.DownloadStatus.FAILED
import me.him188.ani.utils.httpdownloader.DownloadStatus.INITIALIZING
import me.him188.ani.utils.httpdownloader.DownloadStatus.MERGING
import me.him188.ani.utils.httpdownloader.DownloadStatus.PAUSED
import me.him188.ani.utils.httpdownloader.m3u.DefaultM3u8Parser
import me.him188.ani.utils.httpdownloader.m3u.M3u8Parser
import me.him188.ani.utils.httpdownloader.m3u.M3u8Playlist
import me.him188.ani.utils.httpdownloader.m3u.MediaSegmentEncryption
import me.him188.ani.utils.httpdownloader.m3u.ResolvedMediaPlaylist
import me.him188.ani.utils.httpdownloader.m3u.export
import me.him188.ani.utils.httpdownloader.m3u.parseResolvedMediaPlaylist
import me.him188.ani.utils.io.DEFAULT_BUFFER_SIZE
import me.him188.ani.utils.io.absolutePath
import me.him188.ani.utils.io.copyTo
import me.him188.ani.utils.io.deleteRecursively
import me.him188.ani.utils.io.exists
import me.him188.ani.utils.io.inSystem
import me.him188.ani.utils.io.length
import me.him188.ani.utils.io.resolve
import me.him188.ani.utils.io.writeText
import me.him188.ani.utils.ktor.ScopedHttpClient
import me.him188.ani.utils.logging.debug
import me.him188.ani.utils.logging.error
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.trace
import me.him188.ani.utils.logging.warn
import me.him188.ani.utils.platform.Uuid
import org.openani.mediamp.ffmpeg.FFmpegResult
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlin.time.Clock

/**
 * A simple implementation of [HttpDownloader] that uses Ktor and coroutines.
 * Supports both M3u8 streams and regular media files.
 */
open class KtorHttpDownloader(
    protected val client: ScopedHttpClient,
    private val fileSystem: FileSystem,
    private val baseSaveDir: Path,
    val clock: Clock = Clock.System,
    private val m3u8Parser: M3u8Parser = DefaultM3u8Parser,
    parentScope: CoroutineScope,
    private val ioDispatcher: CoroutineContext = Dispatchers.IO_,
    maxConcurrentRequests: Int = 64,
    /**
     * 分片按任务的优先级排队的参数. 见 [SegmentRequestScheduler].
     */
    segmentSchedulerOptions: SegmentSchedulerOptions = SegmentSchedulerOptions(),
    /**
     * 多任务调度方式的初始值, 之后可通过 [setQueueMode] 在运行时切换.
     */
    initialQueueMode: DownloadQueueMode = DownloadQueueMode.SMART,
    private val mediaFileVerifier: MediaFileVerifier = FfmpegMediaFileVerifier(fileSystem, ioDispatcher),
    /**
     * 正在下载的分片两次上报已收到字节数的最小间隔.
     */
    private val receivedBytesReportInterval: Duration = 200.milliseconds,
) : HttpDownloader {

    protected val scope = parentScope.childScope()

    // 同一下载器的所有任务共用额度. 单文件的分片并发限制无法约束批量恢复时的连接数和阻塞读取数.
    private val requestSlots = Semaphore(maxConcurrentRequests)

    // 分片按任务的优先级和调度方式排队. 播放列表、密钥和 Range 探测很小, 不参与排队.
    private val segmentScheduler = SegmentRequestScheduler(scope, segmentSchedulerOptions, initialQueueMode)

    override val queuePositions: Flow<Map<DownloadId, Int>> get() = segmentScheduler.queuePositions

    override suspend fun setPriority(downloadId: DownloadId, priority: Long) {
        segmentScheduler.setPriority(downloadId, priority)
    }

    override suspend fun setQueueMode(mode: DownloadQueueMode) {
        segmentScheduler.setMode(mode)
    }

    private val _progressFlow = MutableSharedFlow<DownloadProgress>(
        replay = 1,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val progressFlow: Flow<DownloadProgress> = _progressFlow.asSharedFlow()

    /**
     * 各任务最近一次分片或密钥下载失败的重试信息. 只在内存中保留, 分片成功或任务停止时清除.
     */
    private val segmentFailures = MutableStateFlow(persistentMapOf<DownloadId, SegmentFailure>())

    /**
     * 各任务正在下载的分片已收到的字节数, 按分片序号索引. 只在内存中保留, 分片结束 (成功、失败或取消) 时移除.
     */
    private val segmentTransfers =
        MutableStateFlow(persistentMapOf<DownloadId, PersistentMap<Int, SegmentTransfer>>())

    override fun getProgressFlow(downloadId: DownloadId): Flow<DownloadProgress> {
        return combine(downloadStatesFlow, segmentFailures, segmentTransfers) { states, failures, transfers ->
            states.firstOrNull { it.downloadId == downloadId }
                ?.let { createProgress(it, failures[downloadId], transfers[downloadId]) }
        }
            .filterNotNull()
            .distinctUntilChanged()
    }

    override val receivedBytesFlow: Flow<Long>
        get() = combine(_downloadStatesFlow, segmentTransfers) { entries, transfers ->
            entries.values.sumOf { entry -> entry.state.receivedBytes(transfers[entry.state.downloadId]) }
        }.distinctUntilChanged()

    /**
     * Our map of download states.
     */
    protected val _downloadStatesFlow = MutableStateFlow(persistentMapOf<DownloadId, DownloadEntry>())

    override val downloadStatesFlow: Flow<List<DownloadState>> =
        _downloadStatesFlow.map { it.values.map { entry -> entry.state } }

    override suspend fun init() {
        // No initialization needed, but place for potential future logic
        logger.info { "KtorHttpDownloader initialized." }
    }

    protected val stateMutex = Mutex()

    override suspend fun download(
        url: String,
        options: DownloadOptions,
    ): DownloadId {
        val downloadId = DownloadId(value = Uuid.randomString())
        return downloadWithId(downloadId, url, options)?.downloadId ?: downloadId
    }

    protected fun getMediaTypeFromUrl(url: String): MediaType? {
        val parsed = io.ktor.http.Url(url)
        val path = parsed.encodedPath // without query
        fun guessFromValue(value: String): MediaType? {
            return when {
                value.endsWith(".m3u8", ignoreCase = true) -> MediaType.M3U8
                value.endsWith(".mp4", ignoreCase = true) -> MediaType.MP4
                value.endsWith(".mkv", ignoreCase = true) -> MediaType.MKV
                else -> null
            }
        }
        return guessFromValue(path) // https://foo.com/bar.m3u8
            ?: guessFromValue(url) // https://foo.com/index.php?key=video.m3u8
    }

    override suspend fun downloadWithId(
        downloadId: DownloadId,
        url: String,
        options: DownloadOptions,
    ): DownloadState? {
        val mediaType = getMediaTypeFromUrl(url) ?: MediaType.MP4
        logger.info { "Preparing to download with id=$downloadId, url=$url, mediaType=$mediaType" }

        // 1) Set initial state if not present
        stateMutex.withLock {
            val currentMap = _downloadStatesFlow.value.toMutableMap()
            val existingEntry = currentMap[downloadId]
            if (existingEntry != null) {
                // If there's already a state in COMPLETED, do nothing
                logger.info { "Existing completed download found for $downloadId, ignoring." }
                return existingEntry.state
            }
            val segmentCacheDir = ("segments_" + downloadId.value)
                .also { fileSystem.createDirectories(baseSaveDir.resolve(it)) }
            val initialState = DownloadState(
                downloadId = downloadId,
                url = url,
                relativeOutputPath = downloadId.value + mediaType.outputFileExtension,
                segments = emptyList(),
                totalSegments = 0,
                downloadedBytes = 0L,
                timestamp = clock.now().toEpochMilliseconds(),
                status = INITIALIZING,
                relativeSegmentCacheDir = segmentCacheDir,
                mediaType = mediaType,
                requestHeaders = options.headers,
            )
            _downloadStatesFlow.update {
                put(downloadId, DownloadEntry(job = null, state = initialState))
            }
            onCreateDownloadState(initialState)
            logger.info { "Created initial state for $downloadId" }
        }
        emitProgress(downloadId)

        // 2) Create segments
        if (!createSegments(downloadId, url, mediaType, options)) {
            // If creation failed, the state is set to FAILED. We stop here.
            return null
        }

        // 3) Mark status=DOWNLOADING and launch the job
        updateState(downloadId) {
            it.copy(status = DOWNLOADING)
        }
        emitProgress(downloadId)

        logger.info { "Launching download job for $downloadId" }
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                logger.info { "Downloading segments for $downloadId" }
                downloadSegments(downloadId, options)

                clearSegmentFailure(downloadId)
                updateState(downloadId) {
                    it.copy(status = MERGING, timestamp = clock.now().toEpochMilliseconds())
                }
                emitProgress(downloadId)
                logger.info { "Merging segments for $downloadId" }

                mergeSegments(downloadId)

                updateState(downloadId) {
                    it.copy(status = COMPLETED, timestamp = clock.now().toEpochMilliseconds())
                }
                emitProgress(downloadId)
                logger.info { "Download completed for $downloadId" }
            } catch (e: CancellationException) {
                logger.info { "Download cancelled for $downloadId" }
                throw e
            } catch (e: Throwable) {
                logger.error(e) { "Download failed for $downloadId" }
                updateState(downloadId) {
                    it.copy(
                        status = FAILED,
                        error = downloadErrorOf(e, technicalMessage = e.toString()),
                        timestamp = clock.now().toEpochMilliseconds(),
                    )
                }
                if (e is UnplayableOutputException) deleteArtifactsOf(downloadId)
                clearSegmentFailure(downloadId)
                emitProgress(downloadId)
            }
        }

        // 4) Store the job
        return stateMutex.withLock {
            val entry = _downloadStatesFlow.value[downloadId]
                ?: error("Job of new download request $downloadId is created, but the download state is not found.")

            _downloadStatesFlow.update { put(downloadId, entry.copy(job = job)) }

            entry.state
        }
    }

    /**
     * If segments are empty, tries to create them again.
     * Returns false if creation fails (the state will be marked FAILED), otherwise true.
     */
    override suspend fun resume(downloadId: DownloadId): Boolean {
        val st = getState(downloadId) ?: return false
        if (st.status != PAUSED && st.status != FAILED) {
            if (st.status != COMPLETED) {
                logger.info { "Cannot resume $downloadId because status=${st.status}" }
            }
            return false
        }
        if (st.status == FAILED && st.error?.code == DownloadErrorCode.UNPLAYABLE_OUTPUT) {
            logger.info { "Cannot resume $downloadId because its output cannot be played" }
            return false
        }

        // Check if there's already an active job
        val alreadyActive = stateMutex.withLock {
            val existingEntry = _downloadStatesFlow.value[downloadId]
            existingEntry?.job?.isActive == true
        }
        if (alreadyActive) {
            logger.info { "Attempting to resume $downloadId but there's already an active job." }
            emitProgress(downloadId)
            return true
        }

        logger.info { "Resuming $downloadId with status=${st.status}" }

        // If we have no segments, it means we failed during segment creation
        if (st.segments.isEmpty()) {
            if (!createSegments(downloadId, st.url, st.mediaType, DownloadOptions(headers = st.requestHeaders))) {
                return false // Already marked as FAILED
            }
        }

        clearSegmentFailure(downloadId)
        updateState(downloadId) {
            it.copy(status = DOWNLOADING, error = null)
        }
        emitProgress(downloadId)

        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                logger.info { "Resumed: downloading segments for $downloadId" }
                downloadSegments(downloadId, DownloadOptions(headers = st.requestHeaders))

                clearSegmentFailure(downloadId)
                updateState(downloadId) {
                    it.copy(status = MERGING)
                }
                emitProgress(downloadId)
                logger.info { "Merging segments for resumed $downloadId" }
                mergeSegments(downloadId)

                updateState(downloadId) {
                    it.copy(status = COMPLETED)
                }
                emitProgress(downloadId)
                logger.info { "Download completed after resume for $downloadId" }
            } catch (e: CancellationException) {
                logger.info { "Download cancelled while resumed for $downloadId" }
                throw e
            } catch (t: Throwable) {
                logger.info { "Resumed download failed for $downloadId: ${t.message}" }
                clearSegmentFailure(downloadId)
                updateState(downloadId) {
                    it.copy(
                        status = FAILED,
                        error = downloadErrorOf(t, technicalMessage = t.message),
                    )
                }
                if (t is UnplayableOutputException) deleteArtifactsOf(downloadId)
                emitProgress(downloadId)
            }
        }

        // Store the new job
        stateMutex.withLock {
            val entry = _downloadStatesFlow.value[downloadId] ?: return@withLock
            _downloadStatesFlow.update { put(downloadId, entry.copy(job = job)) }
        }
        return true
    }

    override suspend fun replaceUrl(downloadId: DownloadId, url: String, headers: Map<String, String>): Boolean {
        val st = getState(downloadId) ?: return false
        if (!st.canReplaceUrl() || isJobActive(downloadId)) {
            logger.info { "Cannot replace the URL of $downloadId because status=${st.status}" }
            return false
        }

        val mediaType = getMediaTypeFromUrl(url) ?: MediaType.MP4
        val options = DownloadOptions(headers = headers)
        // 新地址指向同一个文件时已下载的分片换上新地址; 为 null 时从头下载.
        val kept = if (mediaType == st.mediaType && st.segments.any { it.isDownloaded }) {
            try {
                when (mediaType) {
                    MediaType.M3U8 -> sameHlsSegments(st, url, options)
                    MediaType.MP4, MediaType.MKV -> sameRangeSegments(st, url, options)?.let { KeptSegments(it, null) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn(e) { "Failed to compare the new URL of $downloadId with the downloaded segments" }
                return false
            }
        } else {
            null
        }

        var replaced = false
        updateState(downloadId) { old ->
            if (!old.canReplaceUrl()) return@updateState old
            replaced = true
            if (kept != null) {
                old.copy(url = url, requestHeaders = headers, segments = kept.segments)
            } else {
                // 分片在 resume 时按新地址重新创建.
                old.copy(
                    url = url,
                    requestHeaders = headers,
                    mediaType = mediaType,
                    relativeOutputPath = downloadId.value + mediaType.outputFileExtension,
                    segments = emptyList(),
                    totalSegments = 0,
                    downloadedBytes = 0L,
                )
            }
        }
        if (!replaced) return false
        when {
            kept != null -> {
                // 导出本地播放列表时按分片的位置对应, 要与分片一起换成新的播放列表.
                kept.playlist?.let { persistResolvedMediaPlaylist(baseSaveDir.resolve(st.relativeSegmentCacheDir), it) }
                logger.info { "Replaced the URL of $downloadId, keeping the downloaded segments" }
            }

            st.segments.any { it.isDownloaded } -> {
                logger.info { "The new URL of $downloadId points to a different file, discarding the downloaded segments" }
                deleteDownloadArtifacts(st)
            }

            else -> logger.info { "Replaced the URL of $downloadId" }
        }
        emitProgress(downloadId)
        return true
    }

    private fun DownloadState.canReplaceUrl(): Boolean =
        (status == PAUSED || status == FAILED) && error?.code != DownloadErrorCode.UNPLAYABLE_OUTPUT

    private suspend fun isJobActive(downloadId: DownloadId): Boolean = stateMutex.withLock {
        _downloadStatesFlow.value[downloadId]?.job?.isActive == true
    }

    /**
     * 换上新地址的分片, 以及 HLS 要一起保存的新播放列表.
     */
    private class KeptSegments(val segments: List<SegmentInfo>, val playlist: ResolvedMediaPlaylist?)

    /**
     * [url] 与 [st] 的文件长度相同时, 把 [st] 的分片换上 [url]; 否则返回 `null`.
     */
    private suspend fun sameRangeSegments(st: DownloadState, url: String, options: DownloadOptions): List<SegmentInfo>? {
        val ranges = st.segments.map { seg -> (seg.rangeStart ?: return null)..(seg.rangeEnd ?: return null) }
        val (contentLength, rangeSupported) = probeRangeSupport(url, options) ?: return null
        if (!rangeSupported || contentLength != ranges.maxOf { it.last } + 1) return null
        return st.segments.map { it.copy(url = url) }
    }

    /**
     * [url] 的分片数与各分片时长都与 [st] 相同时, 把 [st] 的分片换上新的分片地址与密钥地址; 否则返回 `null`.
     */
    private suspend fun sameHlsSegments(st: DownloadState, url: String, options: DownloadOptions): KeptSegments? {
        val resolvedPlaylist = resolveM3u8MediaPlaylist(url, options)
        val newSegments = resolvedPlaylist.playlist.toSegments { it }
        val oldSegments = st.segments.sortedBy { it.index }
        if (newSegments.size != oldSegments.size) return null
        val same = oldSegments.zip(newSegments).all { (old, new) ->
            old.durationSeconds == new.durationSeconds &&
                    old.isDiscontinuity == new.isDiscontinuity &&
                    old.encryption?.method == new.encryption?.method &&
                    old.encryption?.iv == new.encryption?.iv
        }
        if (!same) return null
        return KeptSegments(
            oldSegments.zip(newSegments) { old, new -> old.copy(url = new.url, encryption = new.encryption) },
            resolvedPlaylist,
        )
    }

    override suspend fun getActiveDownloadIds(): List<DownloadId> {
        return stateMutex.withLock {
            _downloadStatesFlow.value.values
                .filter { it.state.status == DOWNLOADING || it.state.status == INITIALIZING }
                .map { it.state.downloadId }
        }
    }

    override suspend fun pause(downloadId: DownloadId): Boolean {
        stateMutex.withLock {
            val entry = _downloadStatesFlow.value[downloadId] ?: return false
            // 终态不允许被暂停. 尤其是重启后恢复的 COMPLETED 条目 (job == null),
            // 若被置为 PAUSED 会持久化到数据库, 导致已完成的缓存永久变为不可播放的暂停态.
            if (entry.state.status == COMPLETED || entry.state.status == CANCELED) {
                logger.info { "Cannot pause $downloadId because it is already ${entry.state.status}." }
                return false
            }
            val job = entry.job
            if (job != null) {
                if (!job.isActive) {
                    logger.info { "Cannot pause $downloadId because job is not active." }
                    return false
                }
                logger.info { "Pausing download $downloadId" }
                job.cancel()
            }

            val oldState = entry.state
            _downloadStatesFlow.update {
                put(
                    downloadId,
                    entry.copy(
                        job = null,
                        state = oldState.copy(status = PAUSED),
                    ),
                )
            }
            onUpdateDownloadStatus(downloadId, PAUSED)
        }
        clearSegmentFailure(downloadId)
        emitProgress(downloadId)
        return true
    }

    override suspend fun pauseAll(): List<DownloadId> {
        val paused = mutableListOf<DownloadId>()
        stateMutex.withLock {
            _downloadStatesFlow.update {
                mutate { map ->
                    val entriesToUpdate = map.entries.toList()
                    entriesToUpdate.forEach { (id, entry) ->
                        val job = entry.job
                        if (job != null && job.isActive) {
                            logger.info { "Pausing download $id" }
                            job.cancel()
                            map[id] = entry.copy(
                                job = null,
                                state = entry.state.copy(status = PAUSED),
                            )
                            paused.add(id)
                        }
                    }
                }
            }
        }
        paused.forEach {
            onUpdateDownloadStatus(it, PAUSED)
            emitProgress(it)
        }
        return paused
    }

    override suspend fun cancel(downloadId: DownloadId): Boolean {
        stateMutex.withLock {
            val entry = _downloadStatesFlow.value[downloadId] ?: return false
            val job = entry.job
            if (job != null && job.isActive) {
                logger.info { "Cancelling download $downloadId" }
                job.cancel()
            }
            _downloadStatesFlow.update {
                put(
                    downloadId,
                    entry.copy(
                        job = null,
                        state = entry.state.copy(status = CANCELED),
                    ),
                )
            }
        }
        clearSegmentFailure(downloadId)
        onUpdateDownloadStatus(downloadId, CANCELED)
        emitProgress(downloadId)
        return true
    }

    override suspend fun cancelAll() {
        logger.info { "Cancelling all downloads." }
        stateMutex.withLock {
            _downloadStatesFlow.update {
                mutate { map ->
                    // 先收集所有需要处理的条目
                    val entriesToUpdate = map.entries.toList()

                    entriesToUpdate.forEach { (id, entry) ->
                        if (entry.job?.isActive == true) {
                            logger.info { "Cancelling download $id" }
                            entry.job.cancel()
                        }
                        val st = entry.state
                        if (st.status in listOf(INITIALIZING, DOWNLOADING, PAUSED, MERGING)) {
                            map[id] = entry.copy(
                                job = null,
                                state = st.copy(status = CANCELED),
                            )
                        }
                    }
                }
            }
        }
        val allIds = stateMutex.withLock { _downloadStatesFlow.value.keys.toList() }
        allIds.forEach {
            clearSegmentFailure(it)
            onUpdateDownloadStatus(it, CANCELED)
            emitProgress(it)
        }
    }

    override suspend fun remove(downloadId: DownloadId): Boolean {
        val removedState = stateMutex.withLock {
            val entry = _downloadStatesFlow.value[downloadId] ?: return false
            if (entry.job?.isActive == true) {
                logger.info { "Removing download $downloadId and cancelling active job first" }
                entry.job.cancel()
            }
            entry.state
        }

        val job = stateMutex.withLock { _downloadStatesFlow.value[downloadId]?.job }
        if (job != null) {
            try {
                job.join()
            } catch (_: CancellationException) {
            }
        }

        stateMutex.withLock {
            val existing = _downloadStatesFlow.value[downloadId] ?: return@withLock
            _downloadStatesFlow.update { remove(downloadId) }
            if (existing.job?.isActive == true) {
                existing.job.cancel()
            }
        }

        clearSegmentFailure(downloadId)
        segmentScheduler.removePriority(downloadId)
        deleteDownloadArtifacts(removedState)
        onRemoveDownload(downloadId)
        return true
    }


    override suspend fun getState(downloadId: DownloadId): DownloadState? {
        return stateMutex.withLock {
            _downloadStatesFlow.value[downloadId]?.state
        }
    }

    override suspend fun getAllStates(): List<DownloadState> {
        return stateMutex.withLock {
            _downloadStatesFlow.value.values.map { it.state }
        }
    }

    override fun close() {
        logger.info { "Closing KtorHttpDownloader." }
        scope.launch(NonCancellable + CoroutineName("M3u8Downloader.close")) {
            closeSuspend()
        }
    }

    suspend fun closeSuspend() {
        logger.info { "closeSuspend() called; joining all active jobs." }
        stateMutex.withLock {
            val currentMap = _downloadStatesFlow.value
            currentMap.forEach { (_, entry) ->
                if (entry.job?.isActive == true) {
                    entry.job.cancelAndJoin()
                }
            }
            _downloadStatesFlow.update { clear() }
            segmentFailures.update { clear() }
            onRemoveAllDownloads()
        }
        scope.cancel()
        logger.info { "KtorHttpDownloader closed." }
    }

    // -------------------------------------------------------
    // Internal details
    // -------------------------------------------------------

    protected data class DownloadEntry(val job: Job?, val state: DownloadState)

    /**
     * Helper that attempts to create segments for the given [downloadId] & [url].
     * Returns `true` if it succeeds, or `false` if it fails (the state is set to FAILED).
     */
    private suspend fun createSegments(
        downloadId: DownloadId,
        url: String,
        mediaType: MediaType,
        options: DownloadOptions,
    ): Boolean {
        try {
            val newSegments = when (mediaType) {
                MediaType.M3U8 -> {
                    logger.info { "Resolving M3U8 media playlist for $downloadId" }
                    val resolvedPlaylist = resolveM3u8MediaPlaylist(url, options)

                    val segmentCacheDir = getState(downloadId)?.relativeSegmentCacheDir ?: return false
                    persistResolvedMediaPlaylist(baseSaveDir.resolve(segmentCacheDir), resolvedPlaylist)
                    resolvedPlaylist.playlist.toSegments { Path(segmentCacheDir).resolve(it).toString() }
                }

                MediaType.MP4, MediaType.MKV -> {
                    logger.info { "Creating range segments for $downloadId" }
                    createRangeSegments(downloadId, url, options)
                }
            }

            updateState(downloadId) {
                it.copy(
                    segments = newSegments,
                    totalSegments = newSegments.size,
                )
            }
            emitProgress(downloadId)
            logger.info { "Created ${newSegments.size} segments for $downloadId" }
            return true
        } catch (e: Throwable) {
            handleSegmentCreationFailure(downloadId, e)
            return false
        }
    }

    /**
     * If segment creation fails (404, parse error, OOM, etc.), mark the state as FAILED and emit progress.
     */
    private suspend fun handleSegmentCreationFailure(downloadId: DownloadId, e: Throwable) {
        logger.error(e) { "Segment creation failed for $downloadId: ${e.message}" }
        updateState(downloadId) {
            it.copy(
                status = FAILED,
                error = downloadErrorOf(e, technicalMessage = e.message),
                timestamp = clock.now().toEpochMilliseconds(),
            )
        }
        emitProgress(downloadId)
    }

    /**
     * Recursively resolves a MasterPlaylist to a MediaPlaylist (if needed).
     */
    private suspend fun resolveM3u8MediaPlaylist(
        url: String,
        options: DownloadOptions,
        depth: Int = 0,
    ): ResolvedMediaPlaylist {
        if (depth >= 5) {
            throw M3u8Exception(DownloadErrorCode.NO_MEDIA_LIST)
        }
        logger.info { "Resolving M3U8 playlist from $url (depth=$depth)" }
        val response = httpGet(url, options) { it.body<String>() }
        return when (val playlist = m3u8Parser.parse(response, url)) {
            is M3u8Playlist.MasterPlaylist -> {
                val bestVariant = playlist.variants.maxByOrNull { it.bandwidth }
                    ?: throw M3u8Exception(DownloadErrorCode.NO_MEDIA_LIST)
                logger.info { "Master playlist found; picking highest bandwidth variant=${bestVariant.bandwidth}" }
                resolveM3u8MediaPlaylist(bestVariant.uri, options, depth + 1)
            }

            is M3u8Playlist.MediaPlaylist -> {
                logger.info { "Media playlist resolved at depth=$depth for $url" }
                m3u8Parser.parseResolvedMediaPlaylist(response, url)
            }
        }
    }

    private suspend fun persistResolvedMediaPlaylist(cacheDir: Path, resolvedPlaylist: ResolvedMediaPlaylist) {
        withContext(ioDispatcher) {
            fileSystem.createDirectories(cacheDir)
        }
        cacheDir.resolve(UPSTREAM_PLAYLIST_FILE_NAME).inSystem.writeText(resolvedPlaylist.rawContent)
        cacheDir.resolve(UPSTREAM_PLAYLIST_URL_FILE_NAME).inSystem.writeText(resolvedPlaylist.sourceUrl)
    }

    private suspend fun downloadHlsEncryptionKeys(
        snapshot: DownloadState,
        requestOptions: DownloadOptions,
    ) {
        val cacheDir = baseSaveDir.resolve(snapshot.relativeSegmentCacheDir)
        val keyPaths = snapshot.buildHlsKeyRelativePaths()
        snapshot.orderedUniqueEncryptionKeys().forEach { encryption ->
            val relativeKeyPath = keyPaths[encryption.keyUri]
                ?: error("No local key path found for ${encryption.keyUri}")
            val keyPath = cacheDir.resolve(relativeKeyPath)
            if (keyPath.inSystem.exists()) {
                return@forEach
            }

            logger.info { "Downloading HLS key for ${snapshot.downloadId}: ${encryption.keyUri}" }
            val keyBytes = withRetry(
                maxRetries = requestOptions.maxRetriesPerSegment,
                baseDelayMillis = requestOptions.baseRetryDelayMillis,
                onFailure = { attempt, error ->
                    recordSegmentFailure(snapshot.downloadId, null, attempt, requestOptions.maxRetriesPerSegment, error)
                },
            ) {
                httpGet(encryption.keyUri, requestOptions) { it.body<ByteArray>() }
            }
            writeBytesToFile(keyPath, keyBytes)
        }
    }

    private suspend fun createLocalHlsPlaylist(st: DownloadState, cacheDir: Path): Path {
        val upstreamPlaylistPath = cacheDir.resolve(UPSTREAM_PLAYLIST_FILE_NAME)
        val upstreamPlaylistUrlPath = cacheDir.resolve(UPSTREAM_PLAYLIST_URL_FILE_NAME)
        val upstreamContent = readTextFromFile(upstreamPlaylistPath)
        val upstreamSourceUrl = readTextFromFile(upstreamPlaylistUrlPath).trim()
        val sortedSegments = st.segments.sortedBy { it.index }
        val keyPaths = st.buildHlsKeyRelativePaths()
        val resolvedPlaylist = m3u8Parser.parseResolvedMediaPlaylist(upstreamContent, upstreamSourceUrl)
        val localPlaylistContent = resolvedPlaylist.export(
            resolveSegmentUri = { _, index ->
                sortedSegments.getOrNull(index)?.localPlaylistPath()
                    ?: throw IllegalStateException(
                        "No segment found for index=$index while exporting local HLS for ${st.downloadId}",
                    )
            },
            resolveKeyUri = { encryption ->
                keyPaths[encryption.uri]
                    ?: throw IllegalStateException(
                        "No local key path found for ${encryption.uri} while exporting local HLS for ${st.downloadId}",
                    )
            },
        )

        val localPlaylistPath = cacheDir.resolve(LOCAL_PLAYLIST_FILE_NAME)
        localPlaylistPath.inSystem.writeText(localPlaylistContent)
        return localPlaylistPath
    }

    private suspend fun cleanupHlsArtifacts(st: DownloadState, cacheDir: Path) {
        st.buildHlsKeyRelativePaths().values.forEach { relativeKeyPath ->
            deleteIfExists(cacheDir.resolve(relativeKeyPath))
        }
        deleteIfExists(cacheDir.resolve("keys"))
        deleteIfExists(cacheDir.resolve(UPSTREAM_PLAYLIST_FILE_NAME))
        deleteIfExists(cacheDir.resolve(UPSTREAM_PLAYLIST_URL_FILE_NAME))
        deleteIfExists(cacheDir.resolve(LOCAL_PLAYLIST_FILE_NAME))
    }

    private suspend fun readTextFromFile(filePath: Path): String {
        return withContext(ioDispatcher) {
            fileSystem.source(filePath).buffered().use { source ->
                source.readByteArray().decodeToString()
            }
        }
    }

    private fun deleteIfExists(path: Path) {
        if (path.inSystem.exists()) {
            fileSystem.delete(path)
        }
    }

    /**
     * [state] 的输出文件的长度, 文件不存在时为 `null`.
     */
    protected fun outputFileSize(state: DownloadState): Long? =
        fileSystem.metadataOrNull(baseSaveDir.resolve(state.relativeOutputPath))?.takeIf { it.isRegularFile }?.size

    protected suspend fun updateState(downloadId: DownloadId, transform: (DownloadState) -> DownloadState) {
        var updatedState: DownloadState? = null
        stateMutex.withLock {
            val entry = _downloadStatesFlow.value[downloadId] ?: return
            _downloadStatesFlow.update {
                val newState = transform(entry.state)
                updatedState = newState
                put(downloadId, entry.copy(state = newState))
            }
        }
        updatedState?.let { onUpdateDownloadState(downloadId, it) }
    }

    @OptIn(ExperimentalAtomicApi::class)
    protected suspend fun createRangeSegments(
        downloadId: DownloadId,
        url: String,
        options: DownloadOptions,
    ): List<SegmentInfo> {
        val cacheDir = baseSaveDir.resolve(
            getState(downloadId)?.relativeSegmentCacheDir ?: error("Cache dir not found"),
        )

        val rangeProbe = probeRangeSupport(url, options)

        // If the probe fails or the server doesn't support range => single segment
        val (contentLength, rangeSupported) = rangeProbe
            ?: return listOf(
                SegmentInfo(
                    index = 0,
                    url = url,
                    isDownloaded = false,
                    byteSize = -1,
                    relativeTempFilePath = cacheDir.resolve("0.part").inSystem.absolutePath
                        .substringAfter(baseSaveDir.inSystem.absolutePath),
                    rangeStart = null,
                    rangeEnd = null,
                ),
            )

        if (!rangeSupported) {
            logger.info { "Range not supported for $downloadId, creating single segment." }
            return listOf(
                SegmentInfo(
                    index = 0,
                    url = url,
                    isDownloaded = false,
                    byteSize = contentLength, // might be -1 if unknown
                    relativeTempFilePath = cacheDir.resolve("0.part").inSystem.absolutePath
                        .substringAfter(baseSaveDir.inSystem.absolutePath),
                    rangeStart = null,
                    rangeEnd = null,
                ),
            )
        }

        logger.info { "Range supported for $downloadId, total file size: $contentLength" }
        val segmentSize = 5 * 1024 * 1024L // 5MB
        if (contentLength <= segmentSize) {
            logger.info { "File is smaller than $segmentSize for $downloadId, single segment." }
            return listOf(
                SegmentInfo(
                    index = 0,
                    url = url,
                    isDownloaded = false,
                    byteSize = contentLength,
                    relativeTempFilePath = cacheDir.resolve("0.part").inSystem.absolutePath
                        .substringAfter(baseSaveDir.inSystem.absolutePath),
                    rangeStart = 0,
                    rangeEnd = contentLength - 1,
                ),
            )
        }

        logger.info { "Splitting file into segments of size=$segmentSize for $downloadId" }
        val segments = mutableListOf<SegmentInfo>()
        var start = 0L
        var index = 0
        while (start < contentLength) {
            val end = (start + segmentSize - 1).coerceAtMost(contentLength - 1)
            segments.add(
                SegmentInfo(
                    index = index,
                    url = url,
                    isDownloaded = false,
                    byteSize = (end - start + 1),
                    relativeTempFilePath = cacheDir.resolve("$index.part").inSystem.absolutePath
                        .substringAfter(baseSaveDir.inSystem.absolutePath),
                    rangeStart = start,
                    rangeEnd = end,
                ),
            )
            start = end + 1
            index++
        }

        logger.info { "Created ${segments.size} range segments for $downloadId" }
        return segments
    }

    /**
     * Attempt a small GET with Range=0-0 to detect whether partial content is supported
     * and to parse the total file size from 'Content-Range: bytes 0-0/<size>'.
     */
    private suspend fun probeRangeSupport(
        url: String,
        options: DownloadOptions,
    ): Pair<Long, Boolean>? {
        val rangeOptions = options.copy(
            headers = options.headers + ("Range" to "bytes=0-0"),
        )
        return try {
            httpGet(url, rangeOptions) { statement ->
                statement.execute { response ->
                    when (response.status.value) {
                        206 -> {
                            val contentRange =
                                response.headers[io.ktor.http.HttpHeaders.ContentRange] ?: return@execute null
                            val totalSize = contentRange.substringAfter('/').toLongOrNull() ?: return@execute null
                            totalSize to true // (size, range supported)
                        }

                        200 -> {
                            val length = response.headers[io.ktor.http.HttpHeaders.ContentLength]?.toLongOrNull() ?: -1L
                            length to false
                        }

                        else -> null
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    @OptIn(ExperimentalAtomicApi::class)
    protected suspend fun downloadSingleSegment(
        segmentInfo: SegmentInfo,
        options: DownloadOptions,
        onBytesReceived: ((receivedBytes: Long, expectedBytes: Long?) -> Unit)? = null,
    ): Long {
        // If we have a range, add it to the request headers.
        val finalOptions = if (segmentInfo.rangeStart != null && segmentInfo.rangeEnd != null) {
            options.copy(
                headers = options.headers + ("Range" to "bytes=${segmentInfo.rangeStart}-${segmentInfo.rangeEnd}"),
            )
        } else {
            options
        }
        logger.info { "Downloading segment index=${segmentInfo.index}, range=(${segmentInfo.rangeStart}-${segmentInfo.rangeEnd})" }

        // 服务器不支持 range 请求时分片是整个视频文件, 慢速网络下 5MB 的分片也可能下载很久:
        // 总耗时超限会丢掉已收到的数据从头重试, 而每次重试都同样超限.
        return httpGet(segmentInfo.url, finalOptions, unlimitedDuration = true) { statement ->
            // 必须使用流式的 execute { }: 无参数的 execute() 会把整个 response body 读进一个
            // ByteArray. 当服务器不支持 range 请求时 segment 没有大小上限, 一个几百 MB 的视频
            // 会直接撑爆堆内存.
            statement.execute { response ->
                val segmentPath = baseSaveDir.resolve(segmentInfo.relativeTempFilePath)
                withContext(ioDispatcher) {
                    fileSystem.createDirectories(
                        segmentPath.parent ?: error("Parent dir not found for segmentInfo: $segmentInfo"),
                    )
                }

                val expectedSize = expectedBodySize(segmentInfo, response)
                val channel = response.bodyAsChannel()
                onBytesReceived?.invoke(0L, expectedSize)
                var lastReport = TimeSource.Monotonic.markNow()
                val byteSize = copyChannelToFile(channel, segmentPath) { received ->
                    if (onBytesReceived != null && lastReport.elapsedNow() >= receivedBytesReportInterval) {
                        lastReport = TimeSource.Monotonic.markNow()
                        onBytesReceived(received, expectedSize)
                    }
                }
                if (expectedSize != null && byteSize != expectedSize) {
                    throw IncompleteSegmentException(
                        "Segment index=${segmentInfo.index} is incomplete: " +
                                "expected $expectedSize bytes, received $byteSize",
                    )
                }
                byteSize.also {
                    logger.info { "Segment index=${segmentInfo.index} downloaded, size=$it" }
                }
            }
        }
    }

    /**
     * [response] 的响应体应有的字节数, 服务器没有给出时为 `null`. 响应与 [segment] 请求的范围不符时抛出 [IncompleteSegmentException].
     *
     * 读到 EOF 不代表响应体完整: 服务器提前结束 HTTP/2 流时, 读取端只会看到正常的 EOF.
     * 分片是否完整只能靠这里得到的长度判断.
     */
    private fun expectedBodySize(segment: SegmentInfo, response: HttpResponse): Long? {
        // 响应体经过内容编码时, Content-Length 是编码后的长度, 读到的可能是解码后的字节.
        val declaredSize = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
            ?.takeIf { response.headers[HttpHeaders.ContentEncoding].isNullOrEmpty() }

        val rangeStart = segment.rangeStart
        val rangeEnd = segment.rangeEnd
        if (rangeStart == null || rangeEnd == null) return declaredSize

        val rangeSize = rangeEnd - rangeStart + 1
        if (response.status == HttpStatusCode.PartialContent) {
            val servedRange = response.headers[HttpHeaders.ContentRange]?.let { parseContentRange(it) }
            if (servedRange != null && servedRange != rangeStart..rangeEnd) {
                throw IncompleteSegmentException(
                    "Segment index=${segment.index} requested bytes $rangeStart-$rangeEnd, " +
                            "but the server sent ${servedRange.first}-${servedRange.last}",
                )
            }
        } else if (rangeStart != 0L) {
            // 服务器忽略了 Range, 响应体从文件开头算起.
            throw IncompleteSegmentException(
                "Segment index=${segment.index} requested bytes $rangeStart-$rangeEnd, " +
                        "but the server responded ${response.status.value} instead of 206",
            )
        }
        if (declaredSize != null && declaredSize != rangeSize) {
            throw IncompleteSegmentException(
                "Segment index=${segment.index} requested $rangeSize bytes, " +
                        "but the server declared $declaredSize",
            )
        }
        return rangeSize
    }

    /**
     * 解析 `Content-Range: bytes 0-99/1234` 中的字节范围, 格式不符时为 `null`.
     */
    private fun parseContentRange(value: String): LongRange? {
        val range = value.trim().removePrefix("bytes").trim().substringBefore('/')
        val start = range.substringBefore('-').trim().toLongOrNull() ?: return null
        val end = range.substringAfter('-', "").trim().toLongOrNull() ?: return null
        return start..end
    }

    /**
     * Reads from [channel] and writes to [filePath], returning the total bytes downloaded.
     * [onBytesWritten] receives the running total after each write.
     */
    @OptIn(ExperimentalAtomicApi::class)
    private suspend fun copyChannelToFile(
        channel: ByteReadChannel,
        filePath: Path,
        onBytesWritten: (totalBytes: Long) -> Unit = {},
    ): Long {
        val totalBytes = AtomicLong(0L)
        fileSystem.sink(filePath).buffered().use { sink ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            withContext(ioDispatcher) {
                while (true) {
                    val bytesRead = channel.readAvailable(buffer, 0, buffer.size)
                    if (bytesRead == -1) break
                    sink.write(buffer, startIndex = 0, endIndex = bytesRead)
                    onBytesWritten(totalBytes.addAndFetch(bytesRead.toLong()))
                }
            }
        }
        return totalBytes.load()
    }

    private suspend fun writeBytesToFile(filePath: Path, data: ByteArray) {
        withContext(ioDispatcher) {
            fileSystem.createDirectories(
                filePath.parent ?: error("Parent dir not found for filePath: $filePath"),
            )
            fileSystem.sink(filePath).buffered().use { sink ->
                sink.write(data, startIndex = 0, endIndex = data.size)
            }
        }
    }

    @OptIn(DelicateCoroutinesApi::class, ExperimentalAtomicApi::class)
    protected suspend fun downloadSegments(downloadId: DownloadId, options: DownloadOptions) {
        val snapshot = getState(downloadId) ?: return
        if (snapshot.segments.isEmpty()) {
            logger.info { "No segments to download for $downloadId" }
            return
        }
        val requestOptions = options.copy(headers = snapshot.requestHeaders + options.headers)
        logger.info { "Downloading ${snapshot.segments.size} segments for $downloadId with concurrency=${options.maxConcurrentSegments}" }
        val semaphore = Semaphore(options.maxConcurrentSegments)

        if (snapshot.mediaType == MediaType.M3U8) {
            downloadHlsEncryptionKeys(snapshot, requestOptions)
        }

        coroutineScope {
            snapshot.segments.forEach { seg ->
                if (seg.isDownloaded) return@forEach
                semaphore.acquire()
                launch(ioDispatcher, start = CoroutineStart.ATOMIC) {
                    try {
                        // Retry with exponential backoff if download fails
                        val newSize = withRetry(
                            maxRetries = options.maxRetriesPerSegment,
                            baseDelayMillis = options.baseRetryDelayMillis,
                            onFailure = { attempt, error ->
                                setSegmentTransfer(downloadId, seg.index, null)
                                recordSegmentFailure(downloadId, seg.index, attempt, options.maxRetriesPerSegment, error)
                            },
                        ) {
                            // 名额只在请求期间占用, 重试的退避等待不占用.
                            segmentScheduler.withSlot(seg.url.hostOrEmpty(), downloadId) {
                                var reported = 0L
                                downloadSingleSegment(seg, requestOptions) { received, expected ->
                                    segmentScheduler.addReceivedBytes(downloadId, received - reported)
                                    reported = received
                                    setSegmentTransfer(downloadId, seg.index, SegmentTransfer(received, expected))
                                }.also { size -> segmentScheduler.addReceivedBytes(downloadId, size - reported) }
                            }
                        }
                        markSegmentDownloaded(downloadId, seg.index, newSize)
                    } finally {
                        // 已完成的分片先在状态中记为已下载, 再移除进行中的字节, 避免进度短暂回落.
                        setSegmentTransfer(downloadId, seg.index, null)
                        semaphore.release()
                    }
                }
            }
        }
        logger.info { "All segments downloaded for $downloadId" }
    }

    protected suspend fun markSegmentDownloaded(downloadId: DownloadId, segmentIndex: Int, byteSize: Long) {
        logger.info { "Segment index=$segmentIndex fully downloaded for $downloadId, size=$byteSize" }
        updateState(downloadId) { old ->
            val updatedSegments = old.segments.map {
                if (it.index == segmentIndex) it.copy(isDownloaded = true, byteSize = byteSize) else it
            }
            old.copy(downloadedBytes = old.downloadedBytes + byteSize, segments = updatedSegments)
        }
        clearSegmentFailure(downloadId)
        emitProgress(downloadId)
    }

    protected suspend fun mergeSegments(downloadId: DownloadId) = withContext(ioDispatcher) {
        val st = getState(downloadId) ?: return@withContext
        val cacheDir = baseSaveDir.resolve(st.relativeSegmentCacheDir)
        val finalOutputRelativePath = st.finalOutputRelativePath()
        val finalOutput = baseSaveDir.resolve(finalOutputRelativePath)

        when (st.mediaType) {
            // 输出是 FFmpeg 读取各分片后重新封装的, 合并时已经读过一遍.
            MediaType.M3U8 -> mergeM3u8Segments(st, cacheDir, finalOutput)
            MediaType.MP4,
            MediaType.MKV -> {
                concatenateSegments(st, finalOutput)
                requirePlayable(finalOutput)
            }
        }

        if (finalOutputRelativePath != st.relativeOutputPath) {
            updateState(downloadId) {
                it.copy(relativeOutputPath = finalOutputRelativePath)
            }
        }

        // remove segment files
        st.segments.forEach { seg ->
            fileSystem.delete(baseSaveDir.resolve(seg.relativeTempFilePath))
        }
        if (st.mediaType == MediaType.M3U8) {
            cleanupHlsArtifacts(st, cacheDir)
        }
        // remove the cache dir
        fileSystem.delete(cacheDir)
        logger.info { "Segments merged into $finalOutput, removed cache dir=$cacheDir for $downloadId" }
    }

    /**
     * 状态为完成的下载必须能播放. 分片各自完整不代表拼出的是一个视频:
     * 服务器可能以成功状态返回错误页面, 或在没有给出长度时提前结束响应.
     *
     * @throws UnplayableOutputException [output] 无法播放
     */
    private suspend fun requirePlayable(output: Path) {
        logger.info { "Verifying that $output can be played" }
        val verdict = mediaFileVerifier.verify(output)
        if (verdict is MediaFileVerdict.Unplayable) throw UnplayableOutputException(verdict.reason)
    }

    protected fun concatenateSegments(st: DownloadState, finalOutput: Path) {
        fileSystem.sink(finalOutput).buffered().use { out ->
            st.segments.sortedBy { it.index }.forEach { seg ->
                fileSystem.source(baseSaveDir.resolve(seg.relativeTempFilePath)).buffered().use { input ->
                    input.copyTo(out)
                }
            }
        }
    }

    // mark open for tests, don't override
    open suspend fun mergeM3u8Segments(st: DownloadState, cacheDir: Path, finalOutput: Path) {
        val localPlaylistFile = createLocalHlsPlaylist(st, cacheDir).inSystem
        val ffmpegArgs = listOf(
            "-y", "-nostdin",
            "-allowed_extensions", "ALL",
            "-protocol_whitelist", "file,crypto,data",
            "-i", localPlaylistFile.absolutePath,
            "-map", "0",
            "-c", "copy",
            "-bsf:a", "aac_adtstoasc",
            "-movflags",
            "+faststart",
            finalOutput.inSystem.absolutePath,
        )
        logger.info {
            "Running FFmpeg merge for ${st.downloadId}: ffmpeg ${ffmpegArgs.joinToString(" ") { it.quoteForLog() }}"
        }

        if (finalOutput.inSystem.exists()) {
            fileSystem.delete(finalOutput)
        }

        val result = executeFfmpeg(ffmpegArgs)
        if (!result.isSuccess) {
            if (finalOutput.inSystem.exists()) {
                fileSystem.delete(finalOutput)
            }
            throw IllegalStateException(
                "FFmpeg failed to merge HLS segments for ${st.downloadId}: exitCode=${result.exitCode}",
            )
        }

        val outputFile = finalOutput.inSystem
        if (!outputFile.exists() || outputFile.length() <= 0L) {
            if (outputFile.exists()) {
                fileSystem.delete(finalOutput)
            }
            throw IllegalStateException("FFmpeg failed to merge HLS segments for ${st.downloadId}: output file was not created")
        }
    }

    protected open suspend fun executeFfmpeg(args: List<String>): FFmpegResult {
        return FfmpegRunner.execute(args)
    }

    private fun String.quoteForLog(): String =
        if (isEmpty() || any { it.isWhitespace() || it == '"' || it == '\'' }) {
            "\"" + replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        } else {
            this
        }

    private fun DownloadState.finalOutputRelativePath(): String {
        if (mediaType != MediaType.M3U8) return relativeOutputPath
        return relativeOutputPath.replaceAfterLast('.', "mp4", missingDelimiterValue = "$relativeOutputPath.mp4")
    }

    protected suspend fun emitProgress(downloadId: DownloadId) {
        val st = getState(downloadId) ?: return
        val progress = createProgress(st)
        _progressFlow.emit(progress)
    }

    /**
     * 删除无法播放的输出与它的分片. 任务已经记为失败之后才调用:
     * 在这之前被取消的任务还留着分片, 恢复时能重新合并并得到同样的结论.
     */
    private suspend fun deleteArtifactsOf(downloadId: DownloadId) {
        val state = getState(downloadId) ?: return
        logger.info { "Deleting the unplayable output of $downloadId" }
        try {
            deleteDownloadArtifacts(state)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 留下的文件在用户删除这个下载时再清理.
            logger.warn(e) { "Failed to delete the unplayable output of $downloadId" }
        }
    }

    private suspend fun deleteDownloadArtifacts(state: DownloadState) = withContext(ioDispatcher) {
        val outputPath = baseSaveDir.resolve(state.relativeOutputPath)
        if (outputPath.inSystem.exists()) {
            fileSystem.delete(outputPath)
        }

        val cacheDir = baseSaveDir.resolve(state.relativeSegmentCacheDir)
        if (cacheDir.inSystem.exists()) {
            fileSystem.deleteRecursively(cacheDir)
        }
    }

    private fun setSegmentTransfer(downloadId: DownloadId, segmentIndex: Int, transfer: SegmentTransfer?) {
        segmentTransfers.update {
            val current = get(downloadId) ?: persistentMapOf()
            val updated = if (transfer == null) current.remove(segmentIndex) else current.put(segmentIndex, transfer)
            if (updated.isEmpty()) remove(downloadId) else put(downloadId, updated)
        }
    }

    private fun createProgress(
        st: DownloadState,
        lastSegmentFailure: SegmentFailure? = segmentFailures.value[st.downloadId],
        transfers: Map<Int, SegmentTransfer>? = segmentTransfers.value[st.downloadId],
    ): DownloadProgress {
        val downloadedSegments = st.segments.count { it.isDownloaded }
        var receivedSegments = downloadedSegments.toFloat()
        st.forEachSegmentInTransfer(transfers) { transfer ->
            val expected = transfer.expectedBytes
            if (expected != null && expected > 0) {
                receivedSegments += (transfer.receivedBytes.toFloat() / expected).coerceIn(0f, 1f)
            }
        }
        return DownloadProgress(
            downloadId = st.downloadId,
            url = st.url,
            mediaType = st.mediaType,
            totalSegments = st.totalSegments,
            downloadedSegments = downloadedSegments,
            downloadedBytes = st.downloadedBytes,
            totalBytes = st.segments.sumOf { it.byteSize.coerceAtLeast(0) }
                .coerceAtLeast(st.downloadedBytes),
            status = st.status,
            error = st.error,
            lastSegmentFailure = lastSegmentFailure,
            receivedBytes = st.receivedBytes(transfers),
            receivedSegments = receivedSegments,
        )
    }

    private suspend fun recordSegmentFailure(
        downloadId: DownloadId,
        segmentIndex: Int?,
        attempt: Int,
        maxAttempts: Int,
        error: Throwable,
    ) {
        val failure = SegmentFailure(
            segmentIndex = segmentIndex,
            attempt = attempt,
            maxAttempts = maxAttempts,
            message = error.toString(),
            timestampMillis = clock.now().toEpochMilliseconds(),
        )
        segmentFailures.update { put(downloadId, failure) }
        emitProgress(downloadId)
    }

    private fun clearSegmentFailure(downloadId: DownloadId) {
        segmentFailures.update { remove(downloadId) }
    }

    /**
     * 持有许可直到响应体消费完或请求取消. 分片重试的退避等待在许可之外.
     *
     * @param unlimitedDuration 请求不受 [HttpTimeout] 的总耗时限制. 连接与读取超时仍然生效, 停止收到数据的请求照常失败.
     */
    protected suspend fun <R> httpGet(
        url: String,
        options: DownloadOptions,
        unlimitedDuration: Boolean = false,
        block: suspend (HttpStatement) -> R,
    ): R {
        return requestSlots.withPermit {
            client.use {
                val statement = prepareGet(url) {
                    options.headers.forEach { (k, v) -> header(k, v) }
                    if (unlimitedDuration) {
                        timeout { requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS }
                    }
                }
                block(statement)
            }
        }
    }

    suspend fun joinDownload(downloadId: DownloadId) {
        val job = stateMutex.withLock {
            _downloadStatesFlow.value[downloadId]?.job
        }
        if (job != null) {
            logger.info { "Waiting for download job to complete for $downloadId" }
            job.join()
            logger.info { "Download job completed for $downloadId" }
        }
    }

    /**
     * Helper to retry the [block] up to [maxRetries] times with exponential backoff.
     * The backoff delay starts at [baseDelayMillis] and doubles each time.
     *
     * 401 与 403 直接抛出, 不进入重试: 这两个状态表示当前 URL 已无权访问 (例如带时效的
     * 签名已经过期), 用同一个 URL 重试只会得到同样的响应, 任务会长时间停在 0 速度.
     * 抛出后任务记为 [FAILED], 已完成的分片保留.
     */
    private suspend fun <T> withRetry(
        maxRetries: Int,
        baseDelayMillis: Long,
        onFailure: suspend (attempt: Int, error: Throwable) -> Unit = { _, _ -> },
        block: suspend () -> T
    ): T {
        var attempt = 1
        var currentDelay = baseDelayMillis
        while (true) {
            try {
                return block()
            } catch (ce: CancellationException) {
                // Always rethrow cancellation
                throw ce
            } catch (ex: Throwable) {
                if (ex.isUrlRejected()) {
                    logger.info {
                        "Segment download was rejected; the URL is not accepted anymore, not retrying. " +
                                "Error: ${ex.message}"
                    }
                    throw ex
                }
                onFailure(attempt, ex)
                if (attempt >= maxRetries) {
                    logger.info {
                        "Segment download failed after $attempt/$maxRetries attempts; no more retries. " +
                                "Error: ${ex.message}"
                    }
                    throw ex
                }
                logger.info {
                    "Segment download failed on attempt $attempt/$maxRetries: ${ex.message}. " +
                            "Retrying after ${currentDelay}ms..."
                }
                delay(currentDelay)
                currentDelay = (currentDelay * 2).coerceAtMost(30_000L) // cap at 30s
                attempt++
            }
        }
    }

    /**
     * Called when the downloader requests creating a new download entry. 
     */
    open fun onCreateDownloadState(state: DownloadState) {}

    /**
     * Called when update download status.
     */
    open fun onUpdateDownloadStatus(downloadId: DownloadId, status: DownloadStatus) {}

    /**
     * Called when update the whole state
     */
    open fun onUpdateDownloadState(downloadId: DownloadId, state: DownloadState) {}

    open fun onRemoveAllDownloads() {}

    open fun onRemoveDownload(downloadId: DownloadId) {
    }

    private companion object {
        val logger = logger<KtorHttpDownloader>()
        private const val UPSTREAM_PLAYLIST_FILE_NAME = "upstream-playlist.m3u8"
        private const val UPSTREAM_PLAYLIST_URL_FILE_NAME = "upstream-playlist.url"
        private const val LOCAL_PLAYLIST_FILE_NAME = "local-playlist.m3u8"
    }
}

/**
 * 正在下载的分片已收到 [receivedBytes] 字节, 分片应有 [expectedBytes] 字节, 未知时为 `null`.
 */
private data class SegmentTransfer(val receivedBytes: Long, val expectedBytes: Long?)

/**
 * 对 [transfers] 中仍未记为已下载的分片调用 [action]. 分片记为已下载后, 它的字节已计入 [DownloadState.downloadedBytes].
 */
private inline fun DownloadState.forEachSegmentInTransfer(
    transfers: Map<Int, SegmentTransfer>?,
    action: (SegmentTransfer) -> Unit,
) {
    if (transfers.isNullOrEmpty()) return
    for ((index, transfer) in transfers) {
        val segment = segments.getOrNull(index)?.takeIf { it.index == index }
            ?: segments.firstOrNull { it.index == index }
        if (segment != null && !segment.isDownloaded) action(transfer)
    }
}

private fun DownloadState.receivedBytes(transfers: Map<Int, SegmentTransfer>?): Long {
    var received = downloadedBytes
    forEachSegmentInTransfer(transfers) { received += it.receivedBytes }
    return received
}

private class M3u8Exception(val errorCode: DownloadErrorCode) : Exception()

private class UnplayableOutputException(val reason: String) : Exception("The downloaded file cannot be played: $reason")

private fun downloadErrorOf(e: Throwable, technicalMessage: String?): DownloadError = when {
    e is UnplayableOutputException -> DownloadError(DownloadErrorCode.UNPLAYABLE_OUTPUT, e.reason)
    e is M3u8Exception -> DownloadError(e.errorCode, technicalMessage)
    e.isUrlRejected() -> DownloadError(DownloadErrorCode.URL_REJECTED, technicalMessage)
    else -> DownloadError(DownloadErrorCode.UNEXPECTED_ERROR, technicalMessage)
}

/**
 * 服务器以 401 或 403 拒绝了这个地址, 例如带时效的签名已经过期. 用同一个地址重试只会得到同样的响应.
 */
private fun Throwable.isUrlRejected(): Boolean {
    val status = (this as? ClientRequestException)?.response?.status
    return status == HttpStatusCode.Unauthorized || status == HttpStatusCode.Forbidden
}

/**
 * 分片的响应与请求的内容不符, 或响应体在传输完之前结束.
 */
private class IncompleteSegmentException(message: String) : IOException(message)

private fun M3u8Playlist.MediaPlaylist.toSegments(resolveSegmentPath: (String) -> String): List<SegmentInfo> {
    return segments.mapIndexed { i, seg ->
        val idx = mediaSequence + i
        SegmentInfo(
            index = idx,
            url = seg.uri,
            isDownloaded = false,
            byteSize = seg.byteRange?.length ?: -1,
            durationSeconds = seg.duration,
            title = seg.title,
            isDiscontinuity = seg.isDiscontinuity,
            encryption = seg.encryption?.toSegmentEncryptionInfo(),
            relativeTempFilePath = resolveSegmentPath("$idx.ts"),
        )
    }
}

private fun MediaSegmentEncryption.toSegmentEncryptionInfo(): SegmentEncryptionInfo =
    SegmentEncryptionInfo(
        method = method,
        keyUri = uri,
        iv = iv,
    )

private fun DownloadState.orderedUniqueEncryptionKeys(): List<SegmentEncryptionInfo> =
    segments.sortedBy { it.index }
        .mapNotNull { it.encryption }
        .distinctBy { it.keyUri }

private fun DownloadState.buildHlsKeyRelativePaths(): Map<String, String> =
    orderedUniqueEncryptionKeys()
        .mapIndexed { index, encryption ->
            encryption.keyUri to "keys/key-$index-${encryption.keyUri.stablePathId()}.bin"
        }
        .toMap()

private fun SegmentInfo.localPlaylistPath(): String =
    relativeTempFilePath.substringAfterLast('/').substringAfterLast('\\')

private fun String.stablePathId(): String =
    hashCode().toUInt().toString(16)

/**
 * 分片按 host 排队. 地址无法解析时归入同一组.
 */
private fun String.hostOrEmpty(): String = try {
    Url(this).host
} catch (_: Exception) {
    ""
}
