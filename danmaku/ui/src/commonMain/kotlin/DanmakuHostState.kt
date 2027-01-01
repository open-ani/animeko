/*
 * Copyright (C) 2024-2025 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.danmaku.ui

import androidx.compose.runtime.LongState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.DanmakuLocation
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.warn
import kotlin.math.absoluteValue
import kotlin.math.floor

/**
 * [DanmakuHostState] is the core state holder for managing and rendering danmakus (bullet-screen comments)
 * within a Compose UI. It encapsulates the configuration, display properties, and lifecycle management
 * needed to render danmakus on the screen with different styles (floating, top, bottom).
 *
 * This state class maintains:
 * - Screen dimension updates for danmakus.
 * - A [UIContext] containing measurement utilities and density for text measurement.
 * - Track-based rendering for floating (NORMAL), top (TOP), and bottom (BOTTOM) danmakus.
 * - Observers that react to changes in [DanmakuConfig] (font size, style, speed, etc.).
 * - Methods to send or repopulate danmakus according to time offsets or track positions.
 *
 * Typical usage flow:
 * 1. Call [setUIContext] to initialize text measurement, styling, and density.
 * 2. Observe changes via [observeConfig] in a coroutine scope (usually during composition).
 * 3. Drive the rendering loop with [interpolateFrameLoop], which automatically updates danmaku positions.
 * 4. Use [send] or [trySend] to add new danmakus.
 * 5. Optionally, use [repopulate] to clear and re-initialize the screen with a pre-sorted list of danmakus.
 *
 * @param danmakuConfigState A [State] of [DanmakuConfig], containing all user-configurable aspects of danmakus.
 * @param danmakuTrackProperties Static properties for the danmaku tracks, such as speed multipliers and durations.
 */
@Stable
class DanmakuHostState(
    danmakuConfigState: State<DanmakuConfig> = mutableStateOf(DanmakuConfig.Default),
    private val danmakuTrackProperties: DanmakuTrackProperties = DanmakuTrackProperties.Default,
) {
    private val danmakuConfig by danmakuConfigState
    private val uiContext: UIContext = UIContext()

    /**
     * The width of this DanmakuHost. Measured in pixels. Updated when the Composable hosting it changes size.
     */
    private val hostWidthState = mutableIntStateOf(0)
    internal var hostWidth by hostWidthState

    /**
     * The height of this DanmakuHost. Measured in pixels. Updated when the Composable hosting it changes size.
     */
    private val hostHeightState = mutableIntStateOf(0)
    internal var hostHeight by hostHeightState

    /**
     * The height of each track in this DanmakuHost. Updated whenever the font size, display area,
     * or host height changes.
     */
    private val trackHeightState = mutableIntStateOf(0)
    internal var trackHeight by trackHeightState
        private set

    /**
     * Multiplier for floating danmaku speed. Currently not configurable outside of initialization.
     */
    private val floatingSpeedMultiplierState = mutableFloatStateOf(danmakuTrackProperties.speedMultiplier)

    /**
     * Duration (in milliseconds) to present fixed (TOP/BOTTOM) danmakus on the screen.
     * Currently not configurable outside of initialization.
     */
    private val fixedDanmakuPresentDuration = mutableLongStateOf(danmakuTrackProperties.fixedDanmakuPresentDuration)

    /**
     * The alpha value of danmakus on the canvas, derived from [DanmakuConfig.style.alpha].
     */
    internal val canvasAlpha by derivedStateOf { danmakuConfig.style.alpha }

    /**
     * Whether the danmaku system is paused, halting all position updates.
     */
    internal var paused by mutableStateOf(false)

    /**
     * Whether debugging visuals are enabled (e.g., drawing bounding boxes).
     */
    internal val isDebug by derivedStateOf { danmakuConfig.isDebug }

    /**
     * The total elapsed frame time in nanoseconds. This value accumulates over time
     * unless [setPaused] is called to pause.
     */
    private val elapsedFrameTimeNanoState =
        mutableLongStateOf(danmakuTrackProperties.initialFrameTimeNanos) // workaround for emulating frame time.

    /**
     * 已经过的帧时间, 在 [setPaused] 设置暂停时此帧时间也会暂停
     */
    internal var elapsedFrameTimeNanos by elapsedFrameTimeNanoState

    /**
     * 帧间隔的估计跨帧循环的重启保留, 见 [FrameTimeSmoother].
     */
    private val frameTimeSmoother = FrameTimeSmoother()

    /**
     * 当前的帧生成时间 (经 [FrameTimeSmoother] 平滑后)
     */
    internal var currentFrameTimeDeltaNanos by mutableLongStateOf(0L)
        private set

    /**
     * 当前的帧生成时间 (平滑前的原始值, 仅用于调试)
     */
    internal var currentFrameRawDeltaNanos by mutableLongStateOf(0L)
        private set

    /**
     * A timestamp-like value used to manually prompt updates (e.g., after config changes).
     */
    internal var danmakuUpdateSubscription by mutableLongStateOf(0L)
        private set

    /**
     * Tracks for NORMAL (floating) danmakus.
     */
    internal val floatingTrack = mutableListOf<FloatingDanmakuTrack<StyledDanmaku>>()

    /**
     * Tracks for TOP (fixed) danmakus.
     */
    internal val topTrack = mutableListOf<FixedDanmakuTrack<StyledDanmaku>>()

    /**
     * Tracks for BOTTOM (fixed) danmakus.
     */
    internal val bottomTrack = mutableListOf<FixedDanmakuTrack<StyledDanmaku>>()


    private val danmakuRepopulator = DanmakuRepopulator(
        currentFrameTimeNanosState = elapsedFrameTimeNanoState,
        onSend = { danmaku, placeFrameTimeNanos -> trySend(danmaku, placeFrameTimeNanos) },
    )

    /**
     * Sets the [UIContext] required for text layout, styling, and density.
     * Must be called before any layout or rendering logic.
     *
     * @param baseStyle A [TextStyle] used as the base for all danmakus.
     * @param textMeasurer A [TextMeasurer] used to measure danmaku text.
     * @param density A [Density] providing pixel-density-related conversions.
     */
    fun setUIContext(
        baseStyle: TextStyle,
        textMeasurer: TextMeasurer,
        density: Density
    ) {
        uiContext.set(baseStyle, textMeasurer, density)
    }

    /**
     * Observes relevant [DanmakuConfig] changes (e.g., font size, display area, speed) and
     * responds by updating track counts, track static properties, or repopulating existing
     * danmakus. This method typically runs in a coroutine scope, often from a LaunchedEffect block.
     *
     * @param measurer A [TextMeasurer] to measure any newly required text layout adjustments.
     */
    internal suspend fun observeConfig(measurer: TextMeasurer) {
        uiContext.await()
        coroutineScope {
            /**
             * 以下配置变更将导致 DanmakuTrack 数量和属性的变化
             * - [hostHeight] 屏幕高度
             * - [DanmakuStyle.fontSize] in [DanmakuConfig.style] 弹幕字体大小
             * - [DanmakuConfig.displayArea] 弹幕显示区域
             * - [DanmakuConfig.enableTop], [DanmakuConfig.enableBottom] 和 [DanmakuConfig.enableFloating]
             */
            launch {
                var lastFontSize = danmakuConfig.style.fontSize
                // var lastSafeSeparation = danmakuConfig.safeSeparation
                // var lastIsDebug = danmakuConfig.isDebug

                combine(
                    snapshotFlow { hostHeight },
                    snapshotFlow { danmakuConfig }.distinctUntilChanged { old, new ->
                        old.style.fontSize == new.style.fontSize
                                && old.displayArea == new.displayArea
                                && old.enableTop == new.enableTop
                                && old.enableFloating == new.enableFloating
                                && old.enableBottom == new.enableBottom
                    },
                ) { newHeight, newConfig ->
                    val dummyTextLayout = dummyDanmaku(
                        measurer = measurer,
                        baseStyle = uiContext.baseStyle,
                        style = newConfig.style,
                        dummyText = "哈哈哈哈",
                    )
                    val verticalPadding = with(uiContext.density) {
                        (danmakuTrackProperties.verticalPadding * 2).dp.toPx()
                    }

                    val trackHeight = (dummyTextLayout.danmakuHeight + verticalPadding).toInt()
                    val trackCount = floor(newHeight / trackHeight * newConfig.displayArea)
                        .coerceAtLeast(1f)
                        .toInt()

                    Triple(trackCount, trackHeight to dummyTextLayout.danmakuWidth, newConfig)
                }
                    .distinctUntilChanged()
                    .collect { (trackCount, trackSize, newConfig) ->
                        val (trackHeight, baseTrackSpeedWidth) = trackSize
                        if (trackHeight != this@DanmakuHostState.trackHeight) {
                            this@DanmakuHostState.trackHeight = trackHeight
                        }

                        updateTrackCount(trackCount, newConfig, baseTrackSpeedWidth)
                        // 如果弹幕字体大小变化了也会导致弹幕重置和浮动弹幕的一个静态属性更新
                        if (lastFontSize != newConfig.style.fontSize) {
                            updateTrackStaticProperties(newBaseSpeedTextWidth = baseTrackSpeedWidth)
                            repopulatePresentDanmaku()
                            lastFontSize = newConfig.style.fontSize
                        }
                        danmakuUpdateSubscription++ // update subscription manually if paused
                    }
            }
            /**
             * 以下变更将导致弹幕重新放置
             * - [DanmakuConfig.safeSeparation] 弹幕最小间隔
             * - [DanmakuConfig.isDebug] 是否开启调试模式, 将改变弹幕内容
             * - 弹幕字体大小已在上面的 flow 中监听, 并且也会导致弹幕重新放置.
             * - 弹幕的基础速度宽度已在上面的 flow 中监听, 并且也会导致弹幕重新放置.
             */
            launch {
                snapshotFlow { danmakuConfig }.distinctUntilChanged { old, new ->
                    old.safeSeparation == new.safeSeparation && old.isDebug == new.isDebug
                }.collect { newConfig ->
                    updateTrackStaticProperties(newConfigSafeSeparation = newConfig.safeSeparation)
                    repopulatePresentDanmaku()
                    danmakuUpdateSubscription++ // update subscription manually if paused
                }
            }
            /**
             * 以下变会导致更新 DanmakuTrack 的静态属性发生变化
             * - [DanmakuConfig.speed] 浮动弹幕的速度
             * - 弹幕最小间隔已在上面的 flow 中监听, 并且也会更新 DanmakuTrack 属性.
             * - 弹幕的基础速度宽度已在上面的 flow 中监听, 并且也会更新 DanmakuTrack 属性.
             */
            launch {
                snapshotFlow { danmakuConfig }.distinctUntilChanged { old, new ->
                    old.speed == new.speed
                }.collect { newConfig ->
                    updateTrackStaticProperties(newConfigSpeed = newConfig.speed)
                    danmakuUpdateSubscription++ // update subscription manually if paused
                }
            }
            /**
             * 以下变化将仅导致弹幕重新变更样式, 而不用重新计算静态位置
             *
             * - [DanmakuStyle.alpha] in [DanmakuConfig.style]
             * - [DanmakuStyle.fontWeight] in [DanmakuConfig.style]
             * - [DanmakuStyle.shadow] in [DanmakuConfig.style]
             * - [DanmakuStyle.strokeColor] in [DanmakuConfig.style]
             * - [DanmakuStyle.strokeWidth] in [DanmakuConfig.style]
             */
            launch {
                snapshotFlow { danmakuConfig }
                    .distinctUntilChanged { old, new ->
                        old.style.alpha == new.style.alpha &&
                                old.style.fontWeight == new.style.fontWeight &&
                                old.style.shadow == new.style.shadow &&
                                old.style.strokeColor == new.style.strokeColor &&
                                old.style.strokeWidth == new.style.strokeWidth &&
                                old.enableColor == new.enableColor
                    }
                    .collect { newConfig ->
                        fun StyledDanmaku.transform(): StyledDanmaku {
                            return copy(
                                baseStyle = uiContext.baseStyle,
                                style = newConfig.style,
                                enableColor = newConfig.enableColor,
                            )
                        }

                        forEachFloatingDanmaku { it.danmaku = it.danmaku.transform() }
                        forEachFixedDanmaku { it.danmaku = it.danmaku.transform() }

                        danmakuUpdateSubscription++ // update subscription manually
                    }
            }
            /**
             * 如果在暂停的时候屏幕高度和宽度有变化, 需要更新一次固定弹幕的位置
             */
            launch {
                snapshotFlow { hostHeight }.collect {
                    if (!paused) return@collect
                    forEachFixedDanmaku { if (it.fromBottom) it.y = it.calculatePosY() }
                    danmakuUpdateSubscription++ // update subscription manually
                }
            }
        }
    }

    /**
     * Updates the number of tracks for floating, top, and bottom danmakus. Called whenever
     * relevant configuration or dimension changes occur (e.g., screen height changes, enabling/disabling of track types).
     *
     * @param count The new track count.
     * @param config The current [DanmakuConfig].
     * @param baseTrackSpeedWidth A reference width used to calculate base speed for floating danmakus.
     */
    private suspend fun updateTrackCount(count: Int, config: DanmakuConfig, baseTrackSpeedWidth: Int) {
        uiContext.await()
        // updateTrack 时 speed 和 safeSeparation 也可能变化, 也需要更新
        val newFloatingTrackSpeed = with(uiContext.density) { danmakuConfig.speed.dp.toPx() }
        val newFloatingTrackSafeSeparation = with(uiContext.density) { danmakuConfig.safeSeparation.toPx() }

        floatingTrack.setTrackCountImpl(if (config.enableFloating) count else 0) { index ->
            FloatingDanmakuTrack(
                trackIndex = index,
                frameTimeNanosState = elapsedFrameTimeNanoState,
                trackHeight = trackHeightState,
                trackWidth = hostWidthState,
                baseSpeedPxPerSecond = newFloatingTrackSpeed,
                safeSeparation = newFloatingTrackSafeSeparation,
                baseSpeedTextWidth = baseTrackSpeedWidth,
                speedMultiplier = floatingSpeedMultiplierState,
            )
        }

        topTrack.setTrackCountImpl(count * config.enableTop.int) { index ->
            FixedDanmakuTrack(
                trackIndex = index,
                frameTimeNanosState = elapsedFrameTimeNanoState,
                trackHeight = trackHeightState,
                hostHeight = hostHeightState,
                fromBottom = false,
                durationMillis = fixedDanmakuPresentDuration,
            )
        }

        bottomTrack.setTrackCountImpl(count * config.enableBottom.int) { index ->
            FixedDanmakuTrack(
                trackIndex = index,
                frameTimeNanosState = elapsedFrameTimeNanoState,
                trackHeight = trackHeightState,
                hostHeight = hostHeightState,
                fromBottom = true,
                durationMillis = fixedDanmakuPresentDuration,
            )
        }
    }

    /**
     * 更新一些 DanmakuTrack 的一些静态属性, 这些属性不是 State, 需要手动更新.
     * - [FloatingDanmakuTrack.baseSpeedPxPerSecond]: 修改时轨道会重新锚定已有弹幕, 位置连续不跳变.
     * - [FloatingDanmakuTrack.safeSeparation]
     * - [FloatingDanmakuTrack.baseSpeedTextWidth]
     *
     * @param newConfigSpeed The new speed (dp/s) to apply to floating tracks.
     * @param newConfigSafeSeparation The new minimum separation (Dp) to keep between danmakus.
     * @param newBaseSpeedTextWidth The new reference width for base speed calculations.
     */
    private suspend fun updateTrackStaticProperties(
        newConfigSpeed: Float? = null,
        newConfigSafeSeparation: Dp? = null,
        newBaseSpeedTextWidth: Int? = null
    ) {
        uiContext.await()
        val newFloatingTrackSpeed = with(uiContext.density) { newConfigSpeed?.dp?.toPx() }
        val newFloatingTrackSafeSeparation = with(uiContext.density) { newConfigSafeSeparation?.toPx() }

        floatingTrack.forEach {
            if (newFloatingTrackSafeSeparation != null) it.safeSeparation = newFloatingTrackSafeSeparation
            if (newFloatingTrackSpeed != null) it.baseSpeedPxPerSecond = newFloatingTrackSpeed
            if (newBaseSpeedTextWidth != null) it.baseSpeedTextWidth = newBaseSpeedTextWidth
        }
    }

    /**
     * Re-places all currently displayed danmakus (both floating and fixed), for example to re-measure
     * text after a font size change. 此方法的行为与 [repopulate] 相同, 但是具有更高的执行效率.
     *
     * 浮动弹幕保留原有的[放置时间][FloatingDanmaku.placeFrameTimeNanos]和[速度倍率][FloatingDanmaku.speedMultiplier],
     * 因此重新放置前后位置与速度完全一致, 不会跳变.
     */
    private suspend fun repopulatePresentDanmaku() {
        uiContext.await()
        val presentFloatingDanmakuCopied = DanmakuCollectionIterator(floatingTrack).toList()
        val presentFixedDanmakuCopied = DanmakuCollectionIterator(listOf(topTrack, bottomTrack).flatten()).toList()

        clearPresentDanmaku()

        // Restore fixed danmakus in correct track positions.
        presentFixedDanmakuCopied.forEach {
            trySend(it.danmaku.presentation, it.placeFrameTimeNanos)
        }
        // Restore floating danmakus, keeping their original anchors and speeds.
        presentFloatingDanmakuCopied.forEach {
            if (it.placeFrameTimeNanos >= 0) {
                trySendImpl(it.danmaku.presentation, it.placeFrameTimeNanos, it.speedMultiplier)
            }
        }

        // 暂停时重新放置后需要计算一次位置, 否则重新填充弹幕后,
        // 暂停的这一帧中所有填充的弹幕的静态属性都没有被计算而导致屏幕上没有弹幕
        if (paused) calculateDanmakuInFrame()
    }

    /**
     * Drives the danmaku animation loop by incrementally updating the frame time and
     * recalculating the positions of active danmakus. Should be launched in a coroutine that
     * remains active (e.g., from a LaunchedEffect).
     *
     * This method will:
     * - Advance [elapsedFrameTimeNanos] every frame by the step from [FrameTimeSmoother], which stays
     *   constant across frame callback timestamp jitter and dropped frames.
     * - Call [calculateDanmakuInFrame] to finalize fixed danmaku positions.
     *
     * If [paused] is true, danmakus remain in place, but the loop keeps running.
     */
    internal suspend fun interpolateFrameLoop() {
        uiContext.await()
        var currentFrameTimeNanos = withFrameNanos {
            // 使用了这一帧来获取时间, 需要补偿平均帧时间
            // elapsedFrameTimeNanos += avgFrameTimeNanos.avg()
            it
        }

        while (true) {
            withFrameNanos { nanos ->
                val rawDelta = nanos - currentFrameTimeNanos
                val delta = frameTimeSmoother.smooth(rawDelta)

                elapsedFrameTimeNanos += delta
                currentFrameTimeDeltaNanos = delta
                currentFrameRawDeltaNanos = rawDelta
                currentFrameTimeNanos = nanos

                calculateDanmakuInFrame()
                danmakuUpdateSubscription++ // update subscription manually if paused
            }
        }
    }

    /**
     * Calculates the position of all currently displayed danmakus.
     * - For floating danmakus, initializes the [FloatingDanmaku.y] coordinate.
     *   ([FloatingDanmaku.distanceX] is a pure function of [elapsedFrameTimeNanos] and needs no update.)
     * - For fixed danmakus, ensures placement time and [FixedDanmaku.y] coordinate are set.
     */
    private fun calculateDanmakuInFrame() {
        forEachFloatingDanmaku { danmaku ->
            // calculate y once
            if (danmaku.y.isNaN()) danmaku.y = danmaku.calculatePosY()
        }
        forEachFixedDanmaku {
            if (it.placeFrameTimeNanos == DanmakuTrack.NOT_PLACED) {
                it.placeFrameTimeNanos = elapsedFrameTimeNanos
            }
            // calculate y once
            if (it.y.isNaN()) it.y = it.calculatePosY()
        }
    }

    /**
     * Executes a "tick" to remove danmakus that have scrolled out of view (floating) or
     * exceeded their presentation time (fixed).
     */
    internal fun tick() {
        floatingTrack.forEach { it.tick() }
        topTrack.forEach { it.tick() }
        bottomTrack.forEach { it.tick() }
    }

    /**
     * Attempts to place a danmaku on the screen at the current frame time.
     *
     * If the tracks are all busy at the exact moment, this method may fail and return `false`.
     * Use [send] for a guaranteed placement (possibly with a slight delay).
     *
     * @param danmaku The [DanmakuPresentation] data describing the text and style.
     * @param placeFrameTimeNanos Optional. The frame time (in nanos) to place this danmaku.
     *   Defaults to [DanmakuTrack.NOT_PLACED], meaning it will be placed immediately.
     * @return True if placed successfully, otherwise false.
     *
     * @see send
     */
    // 若是浮动弹幕则加入到 [presentFloatingDanmaku], 固定弹幕加到 [presentFixedDanmaku].
    suspend fun trySend(
        danmaku: DanmakuPresentation,
        placeFrameTimeNanos: Long = DanmakuTrack.NOT_PLACED
    ): Boolean = trySendImpl(danmaku, placeFrameTimeNanos, overrideSpeedMultiplier = null)

    /**
     * @param overrideSpeedMultiplier 重新放置已在屏幕上的浮动弹幕时, 指定原速度倍率以保证位置与速度完全不变.
     */
    private suspend fun trySendImpl(
        danmaku: DanmakuPresentation,
        placeFrameTimeNanos: Long,
        overrideSpeedMultiplier: Float?,
    ): Boolean {
        uiContext.await()
        val styledDanmaku = StyledDanmaku(
            presentation = danmaku,
            measurer = uiContext.textMeasurer,
            baseStyle = uiContext.baseStyle,
            style = danmakuConfig.style,
            enableColor = danmakuConfig.enableColor,
            isDebug = danmakuConfig.isDebug,
        )

        return withContext(Dispatchers.Main.immediate) {
            when (danmaku.danmaku.location) {
                DanmakuLocation.NORMAL -> {
                    if (!danmakuConfig.isLocationEnabled(DanmakuLocation.NORMAL)) return@withContext false
                    val floatingDanmaku = floatingTrack.firstNotNullOfOrNull {
                        it.tryPlace(styledDanmaku, placeFrameTimeNanos, overrideSpeedMultiplier)
                    }
                    floatingDanmaku != null
                }

                DanmakuLocation.TOP -> {
                    if (!danmakuConfig.isLocationEnabled(DanmakuLocation.TOP)) return@withContext false
                    val floatingDanmaku = topTrack.firstNotNullOfOrNull {
                        it.tryPlace(styledDanmaku, placeFrameTimeNanos)
                    }
                    floatingDanmaku != null
                }

                DanmakuLocation.BOTTOM -> {
                    if (!danmakuConfig.isLocationEnabled(DanmakuLocation.BOTTOM)) return@withContext false
                    val floatingDanmaku = bottomTrack.firstNotNullOfOrNull {
                        it.tryPlace(styledDanmaku, placeFrameTimeNanos)
                    }
                    floatingDanmaku != null
                }
            }
        }
    }

    /**
     * Guaranteed method to place a danmaku on the screen. If all tracks are busy at the moment,
     * [send] will schedule the danmaku to appear as soon as possible, potentially replacing a
     * pending danmaku if no free track is found.
     *
     * @param danmaku The [DanmakuPresentation] data to send.
     */
    suspend fun send(danmaku: DanmakuPresentation) {
        uiContext.await()

        withContext(Dispatchers.Main.immediate) {
            val currentElapsedFrameTimeNanos = elapsedFrameTimeNanos
            val styledDanmaku = StyledDanmaku(
                presentation = danmaku,
                measurer = uiContext.textMeasurer,
                baseStyle = uiContext.baseStyle,
                style = danmakuConfig.style,
                enableColor = danmakuConfig.enableColor,
                isDebug = danmakuConfig.isDebug,
            )

            if (danmaku.danmaku.location == DanmakuLocation.NORMAL) {
                // 没开启就没办法发送, 因为轨道数量为 0
                if (!danmakuConfig.enableFloating) return@withContext

                val safeSeparation = with(uiContext.density) { danmakuConfig.safeSeparation.toPx() }
                val floatingTrackSpeed = with(uiContext.density) { danmakuConfig.speed.dp.toPx() }

                var sendTrack: FloatingDanmakuTrack<StyledDanmaku>? = null
                var maxDanmakuRight = Float.NEGATIVE_INFINITY

                floatingTrack.forEach { track ->
                    val lastDanmaku = track.getLastDanmaku() ?: kotlin.run {
                        // 表示当前轨道没有弹幕, 可以直接发送到这条轨道
                        track.place(styledDanmaku)
                        return@withContext
                    }
                    val right = lastDanmaku.distanceX - (lastDanmaku.danmaku.danmakuWidth + safeSeparation)
                    if (right >= 0) {
                        // 最后一条弹幕完全可见, 表示当前轨道没有在屏幕右边的弹幕, 可以直接发送到这条轨道
                        track.place(styledDanmaku)
                        return@withContext
                    }
                    if (right > maxDanmakuRight) {
                        // 如果没办法放, 那就获取最先可以放的轨道
                        maxDanmakuRight = right
                        sendTrack = track
                    }
                }

                val track = ensureTrackNotNull(sendTrack, floatingTrack) ?: return@withContext
                val placeTimeNanos = (maxDanmakuRight.absoluteValue / floatingTrackSpeed * 1_000_000_000f).toLong()
                track.place(styledDanmaku, currentElapsedFrameTimeNanos + placeTimeNanos)
            } else {
                val tracks = if (danmaku.danmaku.location == DanmakuLocation.TOP) {
                    // 没开启就没办法发送, 因为轨道数量为 0
                    if (!danmakuConfig.enableTop) return@withContext
                    topTrack
                } else {
                    // 没开启就没办法发送, 因为轨道数量为 0
                    if (!danmakuConfig.enableBottom) return@withContext
                    bottomTrack
                }
                var sendTrack: FixedDanmakuTrack<StyledDanmaku>? = null
                var minDanmakuTime = Long.MAX_VALUE

                for (track in tracks) {
                    val lastDanmaku = track.currentDanmaku
                    if (lastDanmaku == null) {
                        // 表示当前轨道没有弹幕, 可以直接发送到这条轨道
                        track.place(styledDanmaku)
                        return@withContext
                    }
                    if (lastDanmaku.placeFrameTimeNanos < minDanmakuTime) {
                        // 获取弹幕最先消失的轨道
                        minDanmakuTime = lastDanmaku.placeFrameTimeNanos
                        sendTrack = track
                    }
                }

                val track = ensureTrackNotNull(sendTrack, tracks) ?: return@withContext
                if (track.pendingDanmaku == null) {
                    // 如果这个轨道没有等待发送的弹幕, 那就把这条弹幕放进去等待发送
                    track.setPending(styledDanmaku)
                    return@withContext
                }
                // 待发送的轨道有正在等待发送的弹幕了
                val trackWithoutPending = tracks.firstOrNull { it.pendingDanmaku == null }
                if (trackWithoutPending != null) {
                    // 找第一个没有待发送弹幕的轨道
                    track.setPending(styledDanmaku)
                    return@withContext
                }
                // 所有的轨道都有弹幕和待发送弹幕, 那就随机找一个轨道覆盖掉待发送的, 保证我们的弹幕必须发送出去
                tracks.random().setPending(styledDanmaku)
            }
        }
    }

    private fun <T : DanmakuTrack<*, *>> ensureTrackNotNull(sendTrack: T?, tracks: List<T>): T? {
        if (sendTrack == null) {
            val firstOrNull = tracks.firstOrNull()
            if (firstOrNull == null) {
                logger.warn { "Did not find track to send danmaku. floatingTrack was empty." }
            }
            return firstOrNull
        }

        return sendTrack
    }

    /**
     * 以[新弹幕列表][list]填充屏幕.
     *
     * [replaceExisting] 为 true 时清空并重新装填，确保切换质量档位时也清除早于新列表起点的弹幕。
     * 其余情况如果播放进度与当前屏幕上的弹幕连续 (例如弹幕列表刷新, 弹幕源开关, 正则过滤规则变更),
     * 则增量更新: 已在屏幕上的弹幕保持原位置和速度完全不变, 仅添加缺少的和移除多余的弹幕.
     * 这可以避免屏幕上所有弹幕同时跳变位置.
     *
     * 如果不连续 (快进/快退等), 则清空屏幕后按 [currentPlayMillis] 重新装填.
     *
     * @see DanmakuRepopulator.repopulate
     */
    suspend fun repopulate(
        list: List<DanmakuPresentation>,
        currentPlayMillis: Long,
        replaceExisting: Boolean = false,
    ) {
        val newDanmaku = withContext(Dispatchers.Main.immediate) {
            if (replaceExisting) {
                clearPresentDanmaku()
                list
            } else {
                prepareRepopulate(list, currentPlayMillis)
            }
        }

        if (newDanmaku.isNotEmpty()) {
            uiContext.await()
            danmakuRepopulator.repopulate(newDanmaku, currentPlayMillis)
        }

        withContext(Dispatchers.Main.immediate) {
            // 暂停时帧循环不在运行, 需要手动计算一次位置并触发重绘
            if (paused) calculateDanmakuInFrame()
            danmakuUpdateSubscription++
        }
    }

    /**
     * 移除屏幕上不应再显示的弹幕, 并返回 [list] 中需要新放置的弹幕.
     *
     * 只有当 [currentPlayMillis] 与屏幕上最新弹幕的[发送时间][DanmakuInfo.playTimeMillis]接近时
     * 才增量更新, 否则视为快进/快退, 清空屏幕并重新装填全部.
     * 屏幕上最新的弹幕来自最近的 Add 事件或上一次 repopulate, 它的发送时间戳始终紧跟播放进度,
     * 因此这个判断不受播放倍速影响.
     */
    private fun prepareRepopulate(
        list: List<DanmakuPresentation>,
        currentPlayMillis: Long,
    ): List<DanmakuPresentation> {
        // 弹幕 id 仅保证服务内唯一, 用 serviceId + id 作为全局唯一键
        fun key(info: DanmakuInfo) = "${info.serviceId.value}:${info.id}"

        var newestPresentPlayTime = Long.MIN_VALUE
        val presentPlayTimes = HashMap<String, Long>()
        fun recordPresent(info: DanmakuInfo) {
            newestPresentPlayTime = maxOf(newestPresentPlayTime, info.playTimeMillis)
            presentPlayTimes[key(info)] = info.playTimeMillis
        }
        forEachFloatingDanmaku {
            recordPresent(it.danmaku.presentation.danmaku)
        }
        forEachFixedDanmaku {
            recordPresent(it.danmaku.presentation.danmaku)
        }

        // 同一弹幕的发送时间变了 (例如校准偏移), 不能复用旧位置, 需要按新时间重新放置。
        val playTimeChanged = list.any { presentation ->
            val info = presentation.danmaku
            val presentTime = presentPlayTimes[key(info)]
            presentTime != null && presentTime != info.playTimeMillis
        }
        val isContinuous = list.isNotEmpty() &&
                newestPresentPlayTime != Long.MIN_VALUE &&
                !playTimeChanged &&
                (currentPlayMillis - newestPresentPlayTime).absoluteValue <= REPOPULATE_CONTINUOUS_THRESHOLD_MILLIS

        if (!isContinuous) {
            clearPresentDanmaku()
            return list
        }

        val incomingKeys = list.mapTo(HashSet(list.size)) { key(it.danmaku) }
        // list 覆盖的时间范围的起点. 比这更早的弹幕不在本次 repopulate 范围内, 无法判断去留, 保留它们自然滚出屏幕.
        val coveredStartMillis = list.minOf { it.danmaku.playTimeMillis }

        fun shouldRemove(info: DanmakuInfo): Boolean {
            if (key(info) in incomingKeys) return false
            // 在 list 覆盖范围内却不在 list 中: 已被过滤或弹幕源被关闭; 晚于当前进度: 稍微快退了一点
            return info.playTimeMillis >= coveredStartMillis || info.playTimeMillis > currentPlayMillis
        }

        floatingTrack.forEach { track ->
            track.removeAll { shouldRemove(it.danmaku.presentation.danmaku) }
        }
        topTrack.forEach { track ->
            track.removeCurrentIf { shouldRemove(it.danmaku.presentation.danmaku) }
        }
        bottomTrack.forEach { track ->
            track.removeCurrentIf { shouldRemove(it.danmaku.presentation.danmaku) }
        }

        val presentKeys = HashSet<String>()
        forEachFloatingDanmaku { presentKeys += key(it.danmaku.presentation.danmaku) }
        forEachFixedDanmaku { presentKeys += key(it.danmaku.presentation.danmaku) }

        return list.filter { key(it.danmaku) !in presentKeys }
    }

    /**
     * Clears all currently displayed danmakus from the screen, resetting the internal track structures.
     */
    private fun clearPresentDanmaku() {
        floatingTrack.forEach { it.clearAll() }
        topTrack.forEach { it.clearAll() }
        bottomTrack.forEach { it.clearAll() }

        // We expect presentFloatingDanmaku.size and presentFixedDanmaku.size to be zero, but we don't crash UI here if they are not the case.
        // It's possible some thread

//        check(presentFloatingDanmaku.size == 0) {
//            "presentFloatingDanmaku is not totally cleared after releasing track."
//        }
//        check(presentFixedDanmaku.size == 0) {
//            "presentFloatingDanmaku is not totally cleared after releasing track."
//        }
    }

    /** Track lists must not be structurally modified during [block]. */
    internal inline fun forEachFixedDanmaku(block: (FixedDanmaku<StyledDanmaku>) -> Unit) {
        for (index in topTrack.indices) {
            topTrack[index].forEachDanmaku(block)
        }
        for (index in bottomTrack.indices) {
            bottomTrack[index].forEachDanmaku(block)
        }
    }

    /** Track lists must not be structurally modified during [block]. */
    internal inline fun forEachFloatingDanmaku(block: (FloatingDanmaku<StyledDanmaku>) -> Unit) {
        for (index in floatingTrack.indices) {
            floatingTrack[index].forEachDanmaku(block)
        }
    }


    /**
     * Toggles the paused state of the danmaku system. While paused:
     * - [elapsedFrameTimeNanos] stops accumulating.
     * - Danmakus remain in their current positions (floating stops moving).
     * - Layout changes can still occur, but no movement or timing-based updates happen.
     *
     * @param pause True to pause, false to resume.
     */
    fun setPaused(pause: Boolean) {
        paused = pause
    }

    /**
     * Internal UI context class storing text measurement and density information.
     * Ensures these are set before any layout or population logic executes.
     */
    private class UIContext {
        lateinit var baseStyle: TextStyle
        lateinit var textMeasurer: TextMeasurer
        lateinit var density: Density

        private val setDeferred: CompletableDeferred<Unit> = CompletableDeferred()

        /**
         * Sets the fields of this [UIContext] and completes the internal deferred,
         * unblocking any pending UI measurement or rendering operations.
         */
        fun set(baseStyle: TextStyle, textMeasurer: TextMeasurer, density: Density) {
            this.baseStyle = baseStyle
            this.textMeasurer = textMeasurer
            this.density = density
            setDeferred.complete(Unit)
        }

        /**
         * Suspends until [set] is called, ensuring all measurement tools and densities
         * are initialized before proceeding.
         */
        suspend fun await() = setDeferred.await()
    }

    private companion object {
        val logger = logger<DanmakuHostState>()

        /**
         * repopulate 时, 播放进度与屏幕上最新弹幕的发送时间差在此范围内视为连续播放 (增量更新而不清屏).
         */
        const val REPOPULATE_CONTINUOUS_THRESHOLD_MILLIS = 10_000L
    }
}

/**
 * A class that manages the repopulation of danmakus on the screen.
 *
 * @param onSend A callback to send a danmaku to the screen.
 */
internal class DanmakuRepopulator(
    private val currentFrameTimeNanosState: LongState,
    private val onSend: suspend (DanmakuPresentation, placeFrameTimeNanos: Long) -> Unit
) {
    /**
     * 清空屏幕并填充[新弹幕列表][list]到屏幕.
     *
     * 以 [currentPlayMillis] 为放置的基准, 换句话说:
     * 如果 [list] 中最后一条弹幕的[放置时间][DanmakuInfo.playTimeMillis]等于 [currentPlayMillis] 那它就会被放到屏幕最右侧, 然后立刻出现.
     *
     * @param currentPlayMillis 放置到最右侧的弹幕的基准时间戳.
     * 如果不许需要关联实际播放的时间, 可以传入 [list.last().danmaku.placeTimeMillis], 这将会把最后一条弹幕放到最右侧.
     * @param list 要填充到屏幕的弹幕, 必须按发送时间戳排序.
     */
    suspend fun repopulate(list: List<DanmakuPresentation>, currentPlayMillis: Long) {
        val currentElapsedFrameTimeNanos = currentFrameTimeNanosState.longValue // take snapshot
        val sortedList = list.sortedBy { it.danmaku.playTimeMillis }

        val isFloatingDanmaku = { danmaku: DanmakuPresentation ->
            danmaku.danmaku.location == DanmakuLocation.NORMAL
        }

        val floatingDanmaku = sortedList.filter(isFloatingDanmaku)
        if (floatingDanmaku.isNotEmpty()) {
            // 第一条和最后一条浮动弹幕发送时间戳
            val firstDanmakuTimeMillis = floatingDanmaku.first().danmaku.playTimeMillis
            val firstDanmakuPlaceFrameTimeNanos = currentElapsedFrameTimeNanos -
                    (currentPlayMillis - firstDanmakuTimeMillis) * 1_000_000L

            floatingDanmaku.forEach { danmaku ->
                val placeFrameTimeNanos = firstDanmakuPlaceFrameTimeNanos +
                        (danmaku.danmaku.playTimeMillis - firstDanmakuTimeMillis) * 1_000_000L
                if (placeFrameTimeNanos >= 0) onSend(danmaku, placeFrameTimeNanos)
            }
        }

        val fixedDanmaku = sortedList.filterNot(isFloatingDanmaku)
        if (fixedDanmaku.isNotEmpty()) {
            val lastDanmakuTimeMillis = fixedDanmaku.last().danmaku.playTimeMillis

            val lastDanmakuPlaceFrameTimeNanos = currentElapsedFrameTimeNanos -
                    (currentPlayMillis - lastDanmakuTimeMillis) * 1_000_000L

            // 浮动弹幕倒序 place 进 presentDanmaku 里
            fixedDanmaku.asReversed().forEach { danmaku ->
                val placeFrameTimeNanos = lastDanmakuPlaceFrameTimeNanos -
                        (lastDanmakuTimeMillis - danmaku.danmaku.playTimeMillis) * 1_000_000L
                if (placeFrameTimeNanos >= 0) onSend(danmaku, placeFrameTimeNanos)
            }
        }
    }
}

internal fun DanmakuConfig.isLocationEnabled(location: DanmakuLocation): Boolean =
    when (location) {
        DanmakuLocation.NORMAL -> enableFloating
        DanmakuLocation.TOP -> enableTop
        DanmakuLocation.BOTTOM -> enableBottom
    }

private fun <D : SizeSpecifiedDanmaku, DT, T : DanmakuTrack<D, DT>>
        MutableList<T>.setTrackCountImpl(count: Int, newInstance: List<T>.(index: Int) -> T) {
    when {
        size == count -> return
        // 清除 track 的同时要把 track 里的 danmaku 也要清除
        count < size -> repeat(size - count) { removeLastOrNull()?.clearAll() }
        else -> addAll(
            List(count - size) { newInstance(this@setTrackCountImpl, size + it) },
        )
    }
}

private val Boolean.int: Int
    get() = if (this) 1 else 0
