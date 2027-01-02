/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.utils.httpdownloader

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.TypeConverters
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.jvm.JvmInline

/**
 * Interface for downloading HTTP media files, including HLS (m3u8) streams and regular media files (.mp4, .mkv, etc.).
 *
 * This interface handles:
 * - Management of multiple concurrent downloads
 * - Progress reporting via Flow for all downloads
 * - Pause/resume/cancel functionality for individual downloads
 * - Support for both HLS streams and regular media files using HTTP range requests
 */
interface HttpDownloader : AutoCloseable {
    /**
     * Flow of progress updates for all downloads.
     */
    val progressFlow: Flow<DownloadProgress>

    /**
     * Gets a flow of progress updates for a specific download.
     */
    fun getProgressFlow(downloadId: DownloadId): Flow<DownloadProgress>

    /**
     * Flow that emits the entire list of known download states.
     * These states remain until removed internally (e.g. upon close).
     */
    val downloadStatesFlow: Flow<List<DownloadState>>

    /**
     * 所有任务已收到的字节数之和, 包括正在下载的分片已收到的部分, 供计算总下载速度.
     */
    val receivedBytesFlow: Flow<Long>
        get() = downloadStatesFlow.map { states -> states.sumOf { it.downloadedBytes } }

    /**
     * 正在排队的任务: 有分片在等待连接, 并且没有分片正在下载. 值为它排队的位置, 从 1 开始. 不排队的实现始终为空.
     */
    val queuePositions: Flow<Map<DownloadId, Int>>
        get() = flowOf(emptyMap())

    /**
     * 设置任务的优先级, 数值越小越靠前; 没有设置的任务排在最后. 只影响之后的请求, 不打断已经开始的请求.
     * 可以在任务创建前设置. 不排队的实现忽略.
     */
    suspend fun setPriority(downloadId: DownloadId, priority: Long) {}

    /**
     * 设置多个任务并发时的下载调度方式. 立即生效, 不打断已经开始的请求. 不排队的实现忽略.
     */
    suspend fun setQueueMode(mode: DownloadQueueMode) {}

    /**
     * Initialize this downloader. Should be called before starting downloads.
     *
     * This may load any persisted download states, but does NOT resume downloads.
     * You may need to call [resume] for each download [getActiveDownloadIds] to resume them.
     */
    suspend fun init()

    /**
     * Starts a new download and returns its initial download state.
     *
     * @param parentDirectory absolute path
     */
    suspend fun download(
        url: String,
        options: DownloadOptions = DownloadOptions(),
    ): DownloadId

    /**
     * Starts a new download with a specific ID.
     *
     * @return initial download state if the download job is newly created,
     *  or the snapshot state of the download job if job with [downloadId] already exists.
     */
    suspend fun downloadWithId(
        downloadId: DownloadId,
        url: String,
        options: DownloadOptions = DownloadOptions(),
    ): DownloadState?

    /**
     * Resumes a previously paused or failed download by ID.
     */
    suspend fun resume(downloadId: DownloadId): Boolean

    /**
     * 把暂停或失败的任务换到 [url] 下载, 例如带时效签名的地址过期 ([DownloadErrorCode.URL_REJECTED]) 后,
     * 数据源重新给出的地址. [headers] 替换原来的请求头.
     *
     * 新地址指向同一个文件时保留已下载的分片: MP4 与 MKV 要求文件长度相同, HLS 要求分片数与各分片时长相同.
     * 否则已下载的分片不能和新文件拼在一起, 丢弃它们从头下载.
     * 任务保持暂停或失败, 之后调用 [resume] 继续. 任务不存在、正在下载或已经结束时返回 `false`. 不支持的实现始终返回 `false`.
     */
    suspend fun replaceUrl(downloadId: DownloadId, url: String, headers: Map<String, String>): Boolean = false

    /**
     * Gets all currently active download IDs.
     */
    suspend fun getActiveDownloadIds(): List<DownloadId>

    /**
     * Pauses a specific download.
     */
    suspend fun pause(downloadId: DownloadId): Boolean

    /**
     * Pauses all active downloads.
     */
    suspend fun pauseAll(): List<DownloadId>

    /**
     * Cancels a specific download.
     */
    suspend fun cancel(downloadId: DownloadId): Boolean

    /**
     * Cancels all active downloads.
     */
    suspend fun cancelAll()

    /**
     * Removes a download, including any cached files owned by the downloader.
     */
    suspend fun remove(downloadId: DownloadId): Boolean

    /**
     * Gets the current state of a download by ID.
     */
    suspend fun getState(downloadId: DownloadId): DownloadState?

    /**
     * Gets states of all known downloads.
     */
    suspend fun getAllStates(): List<DownloadState>

    /**
     * Closes and releases all resources used by this downloader.
     */
    override fun close()
}

@JvmInline
@Serializable
value class DownloadId(val value: String) {
    override fun toString(): String = value
}

@Serializable
enum class DownloadErrorCode {
    NO_MEDIA_LIST,
    UNEXPECTED_ERROR,

    /**
     * 数据已经下载完, 但得到的文件无法播放, 文件已被删除.
     *
     * 这是终态, [HttpDownloader.resume] 不会重新下载: 同一个地址给出的仍是同样的内容,
     * 而失败的任务在每次应用启动时都会被恢复.
     */
    UNPLAYABLE_OUTPUT,

    /**
     * 服务器拒绝了下载地址 (401 或 403), 例如带时效的签名已经过期. 同一个地址重试只会得到同样的响应,
     * 要由数据源重新给出地址, 见 [HttpDownloader.replaceUrl].
     */
    URL_REJECTED,
}

@Serializable
data class DownloadError(
    val code: DownloadErrorCode,
    val technicalMessage: String? = null,
)

@Serializable
data class DownloadProgress(
    val downloadId: DownloadId,
    val url: String,
    val mediaType: MediaType,
    val totalSegments: Int,
    val downloadedSegments: Int,
    /**
     * 已下载完成的分片的字节数之和.
     */
    val downloadedBytes: Long,
    val totalBytes: Long, // -1 for unknown
    val status: DownloadStatus,
    val error: DownloadError? = null,
    /**
     * 分片或密钥下载最近一次失败的重试信息. 只在内存中保留, 分片成功或任务停止后为 `null`.
     */
    val lastSegmentFailure: SegmentFailure? = null,
    /**
     * [downloadedBytes] 加上正在下载的分片已收到的字节数. 进行中的部分只在内存中保留, 分片重试时从零计起.
     */
    val receivedBytes: Long = downloadedBytes,
    /**
     * [downloadedSegments] 加上正在下载的分片按字节计的完成比例. 长度未知的分片在完成前计 `0`.
     */
    val receivedSegments: Float = downloadedSegments.toFloat(),
)

@Serializable
data class SegmentFailure(
    /**
     * 失败的分片序号, 下载 HLS 密钥失败时为 `null`.
     */
    val segmentIndex: Int?,
    val attempt: Int,
    val maxAttempts: Int,
    val message: String,
    val timestampMillis: Long,
)

@Serializable
enum class DownloadStatus {
    INITIALIZING,
    DOWNLOADING,
    MERGING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELED
}

@Entity(
    tableName = "http_cache_download_state",
    primaryKeys = ["downloadId"],
    indices = [
        Index(value = ["downloadId"], unique = true),
    ],
)
@Serializable // saved in data store
data class DownloadState(
    @field:TypeConverters(DownloadIdConverter::class)
    val downloadId: DownloadId,
    val url: String,
    @ColumnInfo("path")
    @SerialName("outputPath")
    val relativeOutputPath: String,
    @field:TypeConverters(SegmentInfoListConverter::class)
    val segments: List<SegmentInfo>,
    val totalSegments: Int,
    val downloadedBytes: Long,
    val timestamp: Long,
    @field:TypeConverters(DownloadStatusConverter::class)
    val status: DownloadStatus,
    @Embedded(prefix = "error_")
    val error: DownloadError? = null,
    @SerialName("segmentCacheDir")
    @ColumnInfo("segmentDir")
    val relativeSegmentCacheDir: String,
    @field:TypeConverters(StringMapConverter::class)
    val requestHeaders: Map<String, String>,
    val mediaType: MediaType,
)

@Serializable
enum class MediaType {
    M3U8, MP4, MKV;

    /**
     * The file extension for the output file of this media type.
     *
     * M3U8 segments are remuxed into a single MP4 file.
     */
    val outputFileExtension: String
        get() = when (this) {
            M3U8 -> ".mp4"
            MP4 -> ".mp4"
            MKV -> ".mkv"
        }
}

@Serializable
data class SegmentInfo(
    val index: Int,
    val url: String,
    val isDownloaded: Boolean,
    val byteSize: Long = -1,
    val durationSeconds: Float? = null,
    val title: String? = null,
    val isDiscontinuity: Boolean = false,
    val encryption: SegmentEncryptionInfo? = null,
    @SerialName("tempFilePath")
    val relativeTempFilePath: String,
    val rangeStart: Long? = null,
    val rangeEnd: Long? = null,
)

/**
 * 按字节范围下载的分片应有的字节数, 不按范围下载的分片为 `null`.
 */
val SegmentInfo.rangeSize: Long?
    get() {
        val start = rangeStart ?: return null
        val end = rangeEnd ?: return null
        return end - start + 1
    }

/**
 * 把记为已下载、但长度与请求的范围不符的分片退回未下载, 没有这样的分片时返回 `this`.
 *
 * 不校验分片长度的已发布版本会把响应体被提前截断的分片记为下载完成, 并照常合并, 合并出的文件内容错位, 无法播放.
 * 任务已经合并时分片文件已被删除, 所有分片都退回未下载; 状态退回 [DownloadStatus.PAUSED], 由 [HttpDownloader.resume] 重新下载.
 */
fun DownloadState.discardTruncatedSegments(): DownloadState {
    fun SegmentInfo.isTruncated(): Boolean {
        val expected = rangeSize ?: return false
        return isDownloaded && byteSize != expected
    }
    if (segments.none { it.isTruncated() }) return this

    val redownloadAll = status == DownloadStatus.COMPLETED
    var discardedBytes = 0L
    val restoredSegments = segments.map { segment ->
        if (segment.isDownloaded && (redownloadAll || segment.isTruncated())) {
            discardedBytes += segment.byteSize.coerceAtLeast(0)
            segment.copy(isDownloaded = false, byteSize = segment.rangeSize ?: -1)
        } else {
            segment
        }
    }
    return copy(
        segments = restoredSegments,
        downloadedBytes = (downloadedBytes - discardedBytes).coerceAtLeast(0),
        status = if (redownloadAll) DownloadStatus.PAUSED else status,
    )
}

/**
 * 核对已完成任务的输出文件. [outputSize] 是输出文件的长度, 文件不存在时为 `null`.
 *
 * 输出文件缺失, 或 MP4/MKV 的输出长度与各分片的 [SegmentInfo.byteSize] 之和不符时, 文件无法完整播放: 分片文件在合并后已被删除,
 * 所有分片退回未下载, 状态退回 [DownloadStatus.PAUSED], 由 [HttpDownloader.resume] 重新下载. 其余情况返回 `this`.
 * HLS 的输出经 FFmpeg 重新封装, 长度与分片之和无关, 只检查文件是否存在.
 */
fun DownloadState.discardBrokenOutput(outputSize: Long?): DownloadState {
    if (status != DownloadStatus.COMPLETED) return this
    val broken = when {
        outputSize == null -> true
        mediaType == MediaType.M3U8 -> false
        // 合并按顺序连接所有分片, 输出长度等于各分片长度之和. 有分片长度未知时无法核对.
        segments.isEmpty() || segments.any { it.byteSize < 0 } -> false
        else -> outputSize != segments.sumOf { it.byteSize }
    }
    if (!broken) return this
    return copy(
        segments = segments.map { it.copy(isDownloaded = false, byteSize = it.rangeSize ?: -1) },
        downloadedBytes = 0,
        status = DownloadStatus.PAUSED,
    )
}

@Serializable
data class SegmentEncryptionInfo(
    val method: String,
    val keyUri: String,
    val iv: String? = null,
)

@Serializable
data class DownloadOptions(
    /**
     * 一个任务同时等待连接或正在下载的分片数. 实际同时下载的分片数还受下载器的排队与每个任务的连接数限制,
     * 这个值要比每个任务的限制大: 见 [SegmentSchedulerOptions.maxRequestsPerDownload].
     */
    val maxConcurrentSegments: Int = 6,
    val segmentRetryCount: Int = 3,
    val connectTimeoutMs: Long = 30_000,
    val readTimeoutMs: Long = 30_000,
    val autoSaveIntervalMs: Long = 5_000,
    val headers: Map<String, String> = emptyMap(),
    val maxRetriesPerSegment: Int = 100,
    val baseRetryDelayMillis: Long = 1000L,
)
