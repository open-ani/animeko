/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.utils.httpdownloader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class DiscardTruncatedSegmentsTest {
    @Test
    fun `complete range segments are kept`() {
        val state = state(
            DownloadStatus.COMPLETED,
            rangeSegment(0, received = SEGMENT_SIZE),
            rangeSegment(1, received = SEGMENT_SIZE),
        )

        assertSame(state, state.discardTruncatedSegments())
    }

    @Test
    fun `segments without a range are kept`() {
        // HLS 分片不按范围请求, byteSize 记录的是实际收到的字节数, 没有可比较的期望值.
        val state = state(
            DownloadStatus.COMPLETED,
            SegmentInfo(index = 0, url = URL, isDownloaded = true, byteSize = 1234, relativeTempFilePath = "0.ts"),
            SegmentInfo(index = 1, url = URL, isDownloaded = true, byteSize = -1, relativeTempFilePath = "1.ts"),
        )

        assertSame(state, state.discardTruncatedSegments())
    }

    @Test
    fun `merged download with a truncated segment is downloaded again entirely`() {
        val state = state(
            DownloadStatus.COMPLETED,
            rangeSegment(0, received = SEGMENT_SIZE),
            rangeSegment(1, received = SEGMENT_SIZE - 4096),
            rangeSegment(2, received = SEGMENT_SIZE),
        )

        val restored = state.discardTruncatedSegments()

        assertEquals(DownloadStatus.PAUSED, restored.status)
        assertEquals(listOf(false, false, false), restored.segments.map { it.isDownloaded })
        assertEquals(List(3) { SEGMENT_SIZE }, restored.segments.map { it.byteSize })
        assertEquals(0, restored.downloadedBytes)
        assertEquals(state.relativeOutputPath, restored.relativeOutputPath)
    }

    @Test
    fun `unmerged download only loses its truncated segments`() {
        val state = state(
            DownloadStatus.PAUSED,
            rangeSegment(0, received = SEGMENT_SIZE),
            rangeSegment(1, received = 100),
            rangeSegment(2, received = null),
        )

        val restored = state.discardTruncatedSegments()

        assertEquals(DownloadStatus.PAUSED, restored.status)
        assertEquals(listOf(true, false, false), restored.segments.map { it.isDownloaded })
        assertEquals(List(3) { SEGMENT_SIZE }, restored.segments.map { it.byteSize })
        assertEquals(SEGMENT_SIZE, restored.downloadedBytes)
    }

    @Test
    fun `segment longer than its range is discarded`() {
        // 服务器忽略 Range 时, 分片里是从文件开头算起的整个文件.
        val state = state(
            DownloadStatus.COMPLETED,
            rangeSegment(0, received = SEGMENT_SIZE),
            rangeSegment(1, received = SEGMENT_SIZE * 2),
        )

        val restored = state.discardTruncatedSegments()

        assertEquals(DownloadStatus.PAUSED, restored.status)
        assertEquals(listOf(false, false), restored.segments.map { it.isDownloaded })
    }

    /**
     * @param received 该分片记录的实际字节数, `null` 表示尚未下载.
     */
    @Test
    fun `completed output with the expected size is kept`() {
        val state = state(DownloadStatus.COMPLETED, rangeSegment(0, SEGMENT_SIZE), rangeSegment(1, SEGMENT_SIZE))
        assertSame(state, state.discardBrokenOutput(outputSize = 2 * SEGMENT_SIZE))
    }

    @Test
    fun `missing output of a completed download is downloaded again`() {
        val state = state(DownloadStatus.COMPLETED, rangeSegment(0, SEGMENT_SIZE), rangeSegment(1, SEGMENT_SIZE))

        val restored = state.discardBrokenOutput(outputSize = null)

        assertEquals(DownloadStatus.PAUSED, restored.status)
        assertEquals(listOf(false, false), restored.segments.map { it.isDownloaded })
        assertEquals(0, restored.downloadedBytes)
    }

    @Test
    fun `completed output with a wrong size is downloaded again`() {
        val state = state(DownloadStatus.COMPLETED, rangeSegment(0, SEGMENT_SIZE), rangeSegment(1, SEGMENT_SIZE))
        assertEquals(DownloadStatus.PAUSED, state.discardBrokenOutput(outputSize = SEGMENT_SIZE).status)
    }

    @Test
    fun `hls output is only checked for existence`() {
        // FFmpeg 重新封装后长度与分片之和无关.
        val state = state(DownloadStatus.COMPLETED, rangeSegment(0, SEGMENT_SIZE)).copy(mediaType = MediaType.M3U8)
        assertSame(state, state.discardBrokenOutput(outputSize = 1))
        assertEquals(DownloadStatus.PAUSED, state.discardBrokenOutput(outputSize = null).status)
    }

    @Test
    fun `unfinished downloads are not checked`() {
        val state = state(DownloadStatus.PAUSED, rangeSegment(0, SEGMENT_SIZE), rangeSegment(1, null))
        assertSame(state, state.discardBrokenOutput(outputSize = null))
    }

    private fun rangeSegment(index: Int, received: Long?) = SegmentInfo(
        index = index,
        url = URL,
        isDownloaded = received != null,
        byteSize = received ?: SEGMENT_SIZE,
        relativeTempFilePath = "$index.part",
        rangeStart = index * SEGMENT_SIZE,
        rangeEnd = (index + 1) * SEGMENT_SIZE - 1,
    )

    private fun state(status: DownloadStatus, vararg segments: SegmentInfo) = DownloadState(
        downloadId = DownloadId("id"),
        url = URL,
        relativeOutputPath = "id.mp4",
        segments = segments.toList(),
        totalSegments = segments.size,
        downloadedBytes = segments.filter { it.isDownloaded }.sumOf { it.byteSize.coerceAtLeast(0) },
        timestamp = 0,
        status = status,
        relativeSegmentCacheDir = "segments_id",
        requestHeaders = emptyMap(),
        mediaType = MediaType.MP4,
    )

    private companion object {
        const val URL = "https://example.com/video.mp4"
        const val SEGMENT_SIZE = 5 * 1024 * 1024L
    }
}
