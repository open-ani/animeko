/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.cache.engine

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.io.files.Path
import kotlinx.io.IOException
import me.him188.ani.app.data.persistent.MemoryDataStore
import me.him188.ani.app.data.persistent.database.dao.HttpCacheDownloadStateDao
import me.him188.ani.app.domain.media.TestMediaList
import me.him188.ani.app.domain.media.cache.storage.HttpMediaCacheStorage
import me.him188.ani.app.domain.media.cache.storage.MediaCacheSave
import me.him188.ani.app.domain.media.player.data.MediaDataProvider
import me.him188.ani.app.domain.media.resolver.EpisodeMetadata
import me.him188.ani.app.domain.media.resolver.MediaResolver
import me.him188.ani.app.domain.media.resolver.TestUniversalMediaResolver
import me.him188.ani.datasources.api.EpisodeSort
import me.him188.ani.datasources.api.Media
import me.him188.ani.datasources.api.MediaCacheMetadata
import me.him188.ani.datasources.api.source.MediaSourceKind
import me.him188.ani.datasources.api.topic.ResourceLocation
import me.him188.ani.utils.httpdownloader.DownloadError
import me.him188.ani.utils.httpdownloader.DownloadErrorCode
import me.him188.ani.utils.httpdownloader.DownloadId
import me.him188.ani.utils.httpdownloader.DownloadOptions
import me.him188.ani.utils.httpdownloader.DownloadProgress
import me.him188.ani.utils.httpdownloader.DownloadState
import me.him188.ani.utils.httpdownloader.DownloadStatus
import me.him188.ani.utils.httpdownloader.HttpDownloader
import me.him188.ani.utils.httpdownloader.MediaType
import me.him188.ani.utils.httpdownloader.SegmentInfo
import org.openani.mediamp.source.MediaExtraFiles
import org.openani.mediamp.source.UriMediaData
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class HttpUrlRefreshTest {
    private val media = TestMediaList.first().copy(
        kind = MediaSourceKind.WEB,
        download = ResourceLocation.WebVideo("https://example.com/play/1"),
    )
    private val metadata = MediaCacheMetadata(
        subjectId = "1",
        episodeId = "1",
        subjectNames = listOf("Subject"),
        episodeSort = EpisodeSort(1),
        episodeEp = EpisodeSort(1),
        episodeName = "Episode 1",
    )
    private val episodeMetadata = EpisodeMetadata("Episode 1", EpisodeSort(1), EpisodeSort(1))

    /**
     * 每次解析给出一个新地址: `https://example.com/v1.mp4`, `v2`, ...
     */
    private class CountingResolver : MediaResolver by TestUniversalMediaResolver {
        var entered = 0
        var resolved = 0
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun resolve(media: Media, episode: EpisodeMetadata): MediaDataProvider<*> {
            entered++
            gate?.await()
            val url = "https://example.com/v${++resolved}.mp4"
            return object : MediaDataProvider<UriMediaData> {
                override val extraFiles = MediaExtraFiles.EMPTY
                override suspend fun open(scopeForCleanup: CoroutineScope) =
                    UriMediaData(url, headers = mapOf("Referer" to "https://example.com/play/1"))
            }
        }
    }

    private fun TestScope.engine(
        downloader: RejectingDownloader,
        resolver: MediaResolver,
    ) = HttpMediaCacheEngine(
        downloader,
        Path("/unused-test-downloads"),
        resolver,
        "test-storage",
        downloader.dao(),
        urlRefreshDelays = listOf(0.seconds, 1.minutes, 5.minutes),
    )

    @Test
    fun `a rejected url is resolved again and the download continues`() = runTest {
        val downloader = RejectingDownloader()
        val resolver = CountingResolver()
        val cache = engine(downloader, resolver).createCache(media, metadata, episodeMetadata, backgroundScope.coroutineContext)
        val id = (cache as HttpMediaCacheEngine.HttpMediaCache).downloadId
        runCurrent()
        assertEquals(1, resolver.resolved)

        downloader.reject(id)
        runCurrent()
        assertEquals(listOf("replace https://example.com/v2.mp4", "resume"), downloader.calls)
        assertEquals(mapOf("Referer" to "https://example.com/play/1"), downloader.states.getValue(id).requestHeaders)
        assertEquals(DownloadStatus.DOWNLOADING, downloader.states.getValue(id).status)
    }

    @Test
    fun `refreshing stops after the last delay while the new urls are rejected too`() = runTest {
        val downloader = RejectingDownloader()
        val resolver = CountingResolver()
        val cache = engine(downloader, resolver).createCache(media, metadata, episodeMetadata, backgroundScope.coroutineContext)
        val id = (cache as HttpMediaCacheEngine.HttpMediaCache).downloadId
        downloader.rejectOnResume = true
        downloader.reject(id)
        fun refreshes() = downloader.calls.count { it.startsWith("replace") }
        // 立即一次, 一分钟后一次, 再五分钟后一次.
        runCurrent()
        assertEquals(1, refreshes())
        advanceTimeBy(1.minutes - 1.milliseconds)
        runCurrent()
        assertEquals(1, refreshes())
        advanceTimeBy(1.milliseconds)
        runCurrent()
        assertEquals(2, refreshes())
        advanceTimeBy(5.minutes)
        runCurrent()
        assertEquals(3, refreshes())
        advanceTimeBy(1.hours)
        runCurrent()
        assertEquals(3, refreshes())

        // 用户手动继续时立即再解析一次.
        backgroundScope.launch { cache.resume() }
        runCurrent()
        assertEquals(4, downloader.calls.count { it.startsWith("replace") })
    }

    @Test
    fun `downloaded segments between rejections start the count again`() = runTest {
        val downloader = RejectingDownloader()
        val resolver = CountingResolver()
        val cache = engine(downloader, resolver).createCache(media, metadata, episodeMetadata, backgroundScope.coroutineContext)
        val id = (cache as HttpMediaCacheEngine.HttpMediaCache).downloadId
        downloader.rejectOnResume = true
        downloader.segmentsPerResume = 1
        downloader.maxSegments = 4
        downloader.reject(id)
        advanceTimeBy(1.hours)
        runCurrent()
        // 4 次有进展的重新解析各自从头计数; 之后不再有进展, 再试 3 次.
        assertEquals(4 + 3, downloader.calls.count { it.startsWith("replace") })
    }

    @Test
    fun `restoring a download with a rejected url does not resume the old url`() = runTest {
        val downloader = RejectingDownloader()
        val resolver = CountingResolver()
        val engine = engine(downloader, resolver)
        // 上次运行时创建的任务, 应用退出前地址被拒绝.
        val lastRun = CoroutineScope(backgroundScope.coroutineContext + Job())
        val id = (engine.createCache(media, metadata, episodeMetadata, lastRun.coroutineContext) as HttpMediaCacheEngine.HttpMediaCache).downloadId
        lastRun.cancel()
        downloader.reject(id)
        runCurrent()
        assertEquals(emptyList(), downloader.calls)

        engine.restore(media, metadata, backgroundScope.coroutineContext)
        runCurrent()
        assertEquals(listOf("replace https://example.com/v2.mp4", "resume"), downloader.calls)
    }

    @Test
    fun `restoring downloads does not wait for the new urls`() = runTest {
        val downloader = RejectingDownloader()
        val resolver = CountingResolver()
        val engine = engine(downloader, resolver)
        val lastRun = CoroutineScope(backgroundScope.coroutineContext + Job())
        val id = (engine.createCache(media, metadata, episodeMetadata, lastRun.coroutineContext) as HttpMediaCacheEngine.HttpMediaCache).downloadId
        lastRun.cancel()
        downloader.reject(id)
        runCurrent()

        val store = MemoryDataStore(listOf(MediaCacheSave(media, metadata, MediaCacheEngineKey.WebM3u)))
        val storage = HttpMediaCacheStorage("test-storage", store, downloader.dao(), engine, "Test", backgroundScope.coroutineContext)
        resolver.gate = CompletableDeferred() // 源站很慢
        backgroundScope.launch { storage.restorePersistedCaches() }
        // 恢复记录在 IO 线程上进行, 按真实时间等待.
        val restored = withContext(Dispatchers.Default) {
            withTimeout(10.seconds) { storage.listFlow.first { it.isNotEmpty() } }
        }
        assertEquals(1, restored.size)
    }

    @Test
    fun `a refresh that fails is tried again`() = runTest {
        val downloader = RejectingDownloader()
        val resolver = CountingResolver()
        val cache = engine(downloader, resolver).createCache(media, metadata, episodeMetadata, backgroundScope.coroutineContext)
        val id = (cache as HttpMediaCacheEngine.HttpMediaCache).downloadId
        downloader.replaceFailures = 1
        downloader.reject(id)
        runCurrent()
        assertEquals(listOf("replace https://example.com/v2.mp4"), downloader.calls)

        advanceTimeBy(1.minutes)
        runCurrent()
        assertEquals(
            listOf("replace https://example.com/v2.mp4", "replace https://example.com/v3.mp4", "resume"),
            downloader.calls,
        )
    }

    @Test
    fun `other failures are not refreshed`() = runTest {
        val downloader = RejectingDownloader()
        val resolver = CountingResolver()
        val cache = engine(downloader, resolver).createCache(media, metadata, episodeMetadata, backgroundScope.coroutineContext)
        val id = (cache as HttpMediaCacheEngine.HttpMediaCache).downloadId
        downloader.states[id] = downloader.states.getValue(id).copy(
            status = DownloadStatus.FAILED,
            error = DownloadError(DownloadErrorCode.UNEXPECTED_ERROR),
        )
        downloader.emit(id)
        advanceTimeBy(1.hours)
        runCurrent()
        assertEquals(1, resolver.resolved)
        assertEquals(emptyList(), downloader.calls)
    }

    @Test
    fun `downloads are resolved again one at a time`() = runTest {
        val downloader = RejectingDownloader()
        val resolver = CountingResolver()
        val engine = engine(downloader, resolver)
        val first = engine.createCache(media, metadata, episodeMetadata, backgroundScope.coroutineContext)
        val second = engine.createCache(
            media,
            metadata.copy(episodeId = "2", episodeSort = EpisodeSort(2), episodeEp = EpisodeSort(2)),
            episodeMetadata,
            backgroundScope.coroutineContext,
        )
        val gate = CompletableDeferred<Unit>()
        resolver.gate = gate
        downloader.reject((first as HttpMediaCacheEngine.HttpMediaCache).downloadId)
        downloader.reject((second as HttpMediaCacheEngine.HttpMediaCache).downloadId)
        runCurrent()
        // 创建时各解析一次; 第二个任务等第一个解析完.
        assertEquals(2 + 1, resolver.entered)

        gate.complete(Unit)
        runCurrent()
        assertEquals(4, resolver.resolved)
    }
}

/**
 * 以内存记录模拟 downloader. [reject] 让任务因地址被拒绝而失败.
 */
private class RejectingDownloader : HttpDownloader {
    val states = mutableMapOf<DownloadId, DownloadState>()
    private val progress = mutableMapOf<DownloadId, MutableStateFlow<DownloadProgress?>>()
    val calls = mutableListOf<String>()

    /**
     * 为 true 时 [resume] 之后地址仍被拒绝.
     */
    var rejectOnResume = false
    var segmentsPerResume = 0
    var maxSegments = 0

    /**
     * [replaceUrl] 还要抛出几次异常, 模拟写数据库失败.
     */
    var replaceFailures = 0

    fun dao() = object : HttpCacheDownloadStateDao {
        override fun getAll() = flowOf(states.values.toList())
        override suspend fun upsert(state: DownloadState) = Unit
        override suspend fun updateStatus(id: DownloadId, status: DownloadStatus) = Unit
        override suspend fun deleteAll() = Unit
        override suspend fun deleteById(id: DownloadId) = Unit
        override suspend fun getById(id: DownloadId) = states[id]
    }

    fun reject(id: DownloadId) {
        states[id] = states.getValue(id).copy(
            status = DownloadStatus.FAILED,
            error = DownloadError(DownloadErrorCode.URL_REJECTED, "401 Unauthorized"),
        )
        emit(id)
    }

    fun emit(id: DownloadId) {
        val state = states.getValue(id)
        progressOf(id).value = DownloadProgress(
            downloadId = id,
            url = state.url,
            mediaType = state.mediaType,
            totalSegments = state.totalSegments,
            downloadedSegments = state.segments.size,
            downloadedBytes = state.downloadedBytes,
            totalBytes = -1,
            status = state.status,
            error = state.error,
        )
    }

    private fun progressOf(id: DownloadId) = progress.getOrPut(id) { MutableStateFlow(null) }

    override val progressFlow: Flow<DownloadProgress> = emptyFlow()
    override val downloadStatesFlow: Flow<List<DownloadState>> = flowOf(emptyList())
    override fun getProgressFlow(downloadId: DownloadId): Flow<DownloadProgress> = progressOf(downloadId).filterNotNull()
    override suspend fun init() = Unit
    override suspend fun download(url: String, options: DownloadOptions): DownloadId = error("unused")
    override suspend fun downloadWithId(downloadId: DownloadId, url: String, options: DownloadOptions): DownloadState {
        val state = states.getOrPut(downloadId) {
            DownloadState(
                downloadId, url, "${downloadId.value}.mp4", emptyList(), 0, 0, 0,
                DownloadStatus.DOWNLOADING, relativeSegmentCacheDir = "segments_${downloadId.value}",
                requestHeaders = options.headers, mediaType = MediaType.MP4,
            )
        }
        emit(downloadId)
        return state
    }

    override suspend fun replaceUrl(downloadId: DownloadId, url: String, headers: Map<String, String>): Boolean {
        calls += "replace $url"
        if (replaceFailures > 0) {
            replaceFailures--
            throw IOException("disk full")
        }
        states[downloadId] = states.getValue(downloadId).copy(url = url, requestHeaders = headers)
        return true
    }

    override suspend fun resume(downloadId: DownloadId): Boolean {
        calls += "resume"
        val old = states.getValue(downloadId)
        val segments = (old.segments.size + segmentsPerResume).coerceAtMost(maxSegments)
        states[downloadId] = old.copy(
            status = DownloadStatus.DOWNLOADING,
            error = null,
            segments = List(segments) { downloadedSegment(it) },
        )
        emit(downloadId)
        if (rejectOnResume) reject(downloadId)
        return true
    }

    private fun downloadedSegment(index: Int) = SegmentInfo(
        index = index, url = "", isDownloaded = true, relativeTempFilePath = "$index.part",
    )

    override suspend fun getActiveDownloadIds() = emptyList<DownloadId>()
    override suspend fun pause(downloadId: DownloadId) = true
    override suspend fun pauseAll() = emptyList<DownloadId>()
    override suspend fun cancel(downloadId: DownloadId) = true
    override suspend fun cancelAll() = Unit
    override suspend fun remove(downloadId: DownloadId) = states.remove(downloadId) != null
    override suspend fun getState(downloadId: DownloadId) = states[downloadId]
    override suspend fun getAllStates() = states.values.toList()
    override fun close() = Unit
}
