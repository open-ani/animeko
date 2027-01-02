/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.videoenhancement

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import me.him188.ani.app.data.models.preference.PlayerKernelConfig
import me.him188.ani.app.data.models.preference.VideoEnhancementTier
import org.openani.mediamp.MediampPlayer
import kotlin.coroutines.CoroutineContext

/**
 * Video enhancement tiers, from the lightest to the heaviest shader chain. A platform offers the tiers in
 * [VideoEnhancementController.supportedModes].
 */
enum class VideoEnhancementMode {
    OFF,
    PERFORMANCE,

    /**
     * A tier between [PERFORMANCE] and [QUALITY]. Platforms whose [QUALITY] chain already has this weight
     * do not offer it and apply [QUALITY] instead.
     */
    BALANCED,
    QUALITY,
}

interface VideoEnhancementController : AutoCloseable {
    /**
     * The modes this player offers, in [VideoEnhancementMode] declaration order. Always contains
     * [VideoEnhancementMode.OFF]. Defaults to every mode.
     */
    val supportedModes: List<VideoEnhancementMode> get() = VideoEnhancementMode.entries

    /**
     * The selected mode, always one of [supportedModes].
     */
    val mode: StateFlow<VideoEnhancementMode>

    /**
     * Selects [mode]. A mode outside [supportedModes] selects its fallback, see [fallbackWithin].
     */
    fun setMode(mode: VideoEnhancementMode)

    fun setViewportSize(width: Int, height: Int)
}

/**
 * Returns this mode if [supportedModes] contains it, otherwise the supported mode closest in weight:
 * [VideoEnhancementMode.BALANCED] falls back to [VideoEnhancementMode.QUALITY], and any other mode to
 * [VideoEnhancementMode.OFF].
 */
fun VideoEnhancementMode.fallbackWithin(supportedModes: List<VideoEnhancementMode>): VideoEnhancementMode =
    when {
        this in supportedModes -> this
        this == VideoEnhancementMode.BALANCED && VideoEnhancementMode.QUALITY in supportedModes ->
            VideoEnhancementMode.QUALITY

        else -> VideoEnhancementMode.OFF
    }

fun VideoEnhancementTier.toVideoEnhancementMode(): VideoEnhancementMode = when (this) {
    VideoEnhancementTier.OFF -> VideoEnhancementMode.OFF
    VideoEnhancementTier.PERFORMANCE -> VideoEnhancementMode.PERFORMANCE
    VideoEnhancementTier.BALANCED -> VideoEnhancementMode.BALANCED
    VideoEnhancementTier.QUALITY -> VideoEnhancementMode.QUALITY
}

expect fun createVideoEnhancementController(
    player: MediampPlayer,
    playerKernelConfig: Flow<PlayerKernelConfig>,
    parentCoroutineContext: CoroutineContext,
): VideoEnhancementController?

internal abstract class BaseVideoEnhancementController(
    protected val player: MediampPlayer,
    final override val supportedModes: List<VideoEnhancementMode>,
    parentCoroutineContext: CoroutineContext,
) : VideoEnhancementController {
    init {
        require(VideoEnhancementMode.OFF in supportedModes) { "supportedModes must contain OFF" }
    }

    private val controllerJob = SupervisorJob(parentCoroutineContext[Job])
    protected val scope = CoroutineScope(parentCoroutineContext + controllerJob + player.mainDispatcher)
    private val mutableMode = MutableStateFlow(VideoEnhancementMode.OFF)
    private val viewportSize = MutableStateFlow<VideoDimensions?>(null)

    final override val mode: StateFlow<VideoEnhancementMode> = mutableMode.asStateFlow()

    protected fun startObserving() {
        combine(mode, player.mediaProperties, viewportSize) { mode, properties, viewportSize ->
            EnhancementState(
                mode = mode,
                videoSize = properties?.let {
                    dimensionsOrNull(it.videoWidth, it.videoHeight)
                },
                viewportSize = viewportSize,
            )
        }.onEach { apply(it.mode, it.videoSize, it.viewportSize) }
            .launchIn(scope)
    }

    final override fun setMode(mode: VideoEnhancementMode) {
        mutableMode.value = mode.fallbackWithin(supportedModes)
    }

    final override fun setViewportSize(width: Int, height: Int) {
        viewportSize.value = dimensionsOrNull(width, height)
    }

    final override fun close() {
        restore()
        scope.cancel()
    }

    protected abstract suspend fun apply(
        mode: VideoEnhancementMode,
        videoSize: VideoDimensions?,
        viewportSize: VideoDimensions?,
    )

    protected abstract fun restore()
}

private data class EnhancementState(
    val mode: VideoEnhancementMode,
    val videoSize: VideoDimensions?,
    val viewportSize: VideoDimensions?,
)

internal data class VideoDimensions(
    val width: Int,
    val height: Int,
)

private fun dimensionsOrNull(width: Int?, height: Int?): VideoDimensions? =
    if (width != null && height != null && width > 0 && height > 0) {
        VideoDimensions(width, height)
    } else {
        null
    }
