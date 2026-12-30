/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.models.preference

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import me.him188.ani.utils.platform.annotations.SerializationOnly
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

@Immutable
@Serializable
enum class FullscreenSwitchMode {
    /**
     * 在小屏 (竖屏) 模式下也在右下角总是显示全屏按钮.
     */
    ALWAYS_SHOW_FLOATING,

    /**
     * 在小屏 (竖屏) 模式下也在右下角显示全屏按钮, 但在五秒后自动隐藏
     */
    AUTO_HIDE_FLOATING,

    /**
     * 仅在控制器显示时才有全屏按钮.
     */
    ONLY_IN_CONTROLLER
}

/**
 * [VideoScaffoldConfig.videoEnhancementDefaultMode] 的类型, 已经发布并持久化. 不要再加常量: 旧版本解码到不认识的常量会失败,
 * 整个 [VideoScaffoldConfig] 回退为默认值, 设置备份也无法导入. 新的档位加到 [VideoEnhancementTier].
 */
@Serializable
enum class VideoEnhancementDefaultMode {
    OFF,
    PERFORMANCE,
    QUALITY,
}

/**
 * 默认画质增强档位, 从轻到重. 用 [VideoScaffoldConfig.videoEnhancementDefaultTier] 读,
 * 用 [VideoScaffoldConfig.withVideoEnhancementDefaultTier] 写. 播放器运行时的档位是 video-player 的 `VideoEnhancementMode`.
 *
 * @property legacyMode 同时写入 [VideoScaffoldConfig.videoEnhancementDefaultMode] 的最接近的已发布档位,
 * 不认识这个档位的版本使用它. 新增档位时要为它选一个.
 */
enum class VideoEnhancementTier(val legacyMode: VideoEnhancementDefaultMode) {
    OFF(VideoEnhancementDefaultMode.OFF),
    PERFORMANCE(VideoEnhancementDefaultMode.PERFORMANCE),

    /**
     * 只有桌面端提供单独的均衡档位. 其他平台进入播放器时使用 [QUALITY].
     */
    BALANCED(VideoEnhancementDefaultMode.QUALITY),
    QUALITY(VideoEnhancementDefaultMode.QUALITY),
}

/**
 * 播放中用户离开应用（上滑回桌面/锁屏等）时的行为.
 *
 * @see VideoScaffoldConfig.backgroundBehavior
 */
@Serializable
enum class BackgroundBehavior {
    /**
     * 上滑回桌面时自动进入系统画中画小窗继续播放 (仅移动端).
     */
    AUTO_PICTURE_IN_PICTURE,

    /**
     * 退到后台时暂停播放 (原有行为).
     */
    PAUSE,

    /**
     * 退到后台时继续播放 (只听声音).
     *
     * 注意: 尚未实现, 仅为设置 schema 预留. Android 需要前台服务与媒体通知 (单独立项), iOS 依赖音频后台模式.
     */
    BACKGROUND_PLAYBACK,
}

/**
 * 对哪些数据源过滤 HLS 插播广告 (`HlsManifestFilter`).
 *
 * 过滤要在起播前探测播放列表各段的时间戳, 可能含广告的播放列表因此晚 1-4 秒开播, 最多 8 秒.
 * 多数数据源没有插播广告, 不值得每次都等, 所以默认只对订阅标记过的数据源过滤.
 *
 * @see VideoScaffoldConfig.hlsAdFilteringMode
 */
@Serializable
enum class HlsAdFilteringMode {
    /**
     * 所有数据源都过滤.
     */
    ALL,

    /**
     * 只过滤订阅标记为可能含插播广告的数据源 (`MediaSourceTags.HLS_ADS`).
     */
    SMART,

    OFF,
}

@Serializable
@Immutable
data class VideoScaffoldConfig @SerializationOnly constructor(
    // TODO: 这个名字可能不好 
    /**
     * 在小屏 (竖屏) 模式下也在右下角显示全屏按钮.
     */
    val fullscreenSwitchMode: FullscreenSwitchMode = FullscreenSwitchMode.ALWAYS_SHOW_FLOATING,
    /**
     * 悬浮或拖动播放进度条时显示视频帧预览.
     */
    val enableFramePreview: Boolean = true,
    /**
     * 进入播放器时使用的默认画质增强档位中旧版本认识的部分. 读写用 [videoEnhancementDefaultTier] 和
     * [withVideoEnhancementDefaultTier].
     */
    val videoEnhancementDefaultMode: VideoEnhancementDefaultMode = VideoEnhancementDefaultMode.OFF,
    /**
     * 在编辑弹幕时暂停视频.
     * @since 3.2.0-beta01
     */
    val pauseVideoOnEditDanmaku: Boolean = true,
    /**
     * 在观看到 90% 进度后, 自动标记看过
     */
    val autoMarkDone: Boolean = true,
    /**
     * 在点击选择剧集后, 立即隐藏 media selector
     */
    val hideSelectorOnSelect: Boolean = false,
    /**
     * 横屏时自动全屏
     */
    val autoFullscreenOnLandscapeMode: Boolean = false,
    /**
     * 设备半折叠时使用悬停布局.
     */
    val enableFoldableHoverMode: Boolean = true,
    /**
     * 自动连播
     */
    val autoPlayNext: Boolean = true,
    /**
     * 跳过 OP 和 ED
     */
    val autoSkipOpEd: Boolean = true,
    /**
     * 跳过 OP 和 ED 的时长. UI 仅提供 80, 85 和 90 秒三个选项.
     */
    val opEdSkipDuration: Duration = 85.seconds,
    /**
     * 在播放器错误时自动切换视频源
     */
    val autoSwitchMediaOnPlayerError: Boolean = true,
    /**
     * 在 Android 上使用高质量 WSOLA 处理非 1x 速度的音频.
     */
    val enableHighQualityAudioTimeStretch: Boolean = true,
    /**
     * 6.2 的 HLS 插播广告过滤开关, 由 [hlsAdFilteringMode] 取代, 只在迁移时读取 (见 [effectiveHlsAdFilteringMode]).
     *
     * 5.7 至 6.1 的同类开关是默认关闭的 `enableExperimentalHlsSegmentFiltering`, 不读取.
     *
     * @since 6.2
     */
    val enableHlsAdFiltering: Boolean = true,
    /**
     * 对哪些数据源过滤 HLS 插播广告. `null` 表示用户没有选过, 实际生效的值见 [effectiveHlsAdFilteringMode].
     *
     * @since 6.3
     */
    val hlsAdFilteringMode: HlsAdFilteringMode? = null,
    /**
     * 用于在安卓上设置屏幕刷新率, 解决某些设备会自动限制刷新率的问题 (三星).
     *
     * 0 为不设置 (使用系统默认).
     *
     * @since 4.8
     */
    val displayModeId: Int = 0,
    /**
     * 长按期间使用的播放速度. 是绝对速度, 不是相对当前倍速的倍率.
     *
     * @since 4.9
     */
    val fastForwardSpeed: Float = 2.5f, // 3 倍弹幕会跳, 所以慢点, see #1524
    /**
     * 播放倍速. 语义取决于 [rememberPlaybackSpeed]:
     *
     * - [rememberPlaybackSpeed] 为 `true` 时, 这是**全局常驻倍速**: 播放器内的调整会写回这里,
     *   跨剧集、条目和应用重启保持.
     * - [rememberPlaybackSpeed] 为 `false` 时, 这是**默认倍速**: 只作为每次进入播放器的起始值,
     *   播放器内的调整不会写回, 退出播放器后即丢弃.
     *
     * 始终位于 [minPlaybackSpeed]..[maxPlaybackSpeed] 范围内; 量化由 UI 层 (SteppedSlider) 保证.
     *
     * @since 5.8
     */
    val playbackSpeed: Float = 1f,
    /**
     * 是否记住播放器内的倍速调整. 见 [playbackSpeed].
     *
     * @since 6.0
     */
    val rememberPlaybackSpeed: Boolean = true,
    /**
     * 用户可调倍速范围的下界.
     *
     * @since 5.8
     */
    val minPlaybackSpeed: Float = 0.5f,
    /**
     * 用户可调倍速范围的上界.
     *
     * @since 5.8
     */
    val maxPlaybackSpeed: Float = 2.5f,
    /**
     * 播放器的音量.
     *
     * 在 Desktop 和 iOS 使用, Android 总是使用系统音量.
     *
     * @since 4.11
     */
    val playerVolume: PlayerVolume = PlayerVolume(1f, false),
    /**
     * 播放中用户离开应用时的行为. 见 [BackgroundBehavior].
     *
     * @since 5.0
     */
    val backgroundBehavior: BackgroundBehavior = BackgroundBehavior.AUTO_PICTURE_IN_PICTURE,
    /**
     * 投屏时一律由本机转发媒体给设备, 而不是让设备直接访问源站.
     *
     * 默认只在必要时转发 (本地文件, BT, 需要请求头的地址, 要移除广告的 HLS). 设备自己访问不了源站时
     * (例如源站需要代理) 打开这个选项. 转发期间本应用必须保持运行.
     *
     * @since 6.6
     */
    val castAlwaysRelay: Boolean = false,
    /**
     * 投屏时把弹幕画进画面. 设备只会播放一个视频地址, 弹幕要显示在电视上只能成为画面的一部分:
     * 本机把视频连同弹幕实时重新编码后提供给设备. 比不带弹幕的投屏耗电, 期间本应用必须保持运行.
     *
     * @since 6.6
     */
    val castDanmaku: Boolean = false,
    /**
     * 触摸操作时, 双击画面左侧三分之一快退、右侧三分之一快进, 中间暂停或继续播放.
     * 为 `false` 时双击画面任意位置都是暂停或继续播放. 时长未知 (例如直播流) 时两侧也是暂停或继续播放.
     *
     * @since 6.6
     */
    val doubleTapToSeek: Boolean = false,
    /**
     * 默认画质增强档位 ([VideoEnhancementTier.name]), 细化 [videoEnhancementDefaultMode]. `null` 表示由旧版本写入.
     *
     * 存为字符串而不是枚举: 旧版本会忽略这个键, 以后新增的档位在本版本读出时回退到 [videoEnhancementDefaultMode],
     * 都不会解码失败. 读写用 [videoEnhancementDefaultTier] 和 [withVideoEnhancementDefaultTier].
     *
     * @since 6.6
     */
    val videoEnhancementDefaultTierName: String? = null,
    // WARNING: if you add new property here, review Companion properties.
    @Suppress("PropertyName") @Transient val _placeholder: Int = 0,
) {
    /**
     * 实际生效的 [hlsAdFilteringMode]. 用户没有选过时, 在 6.2 关闭了过滤 ([enableHlsAdFiltering]) 的保持关闭,
     * 其余使用 [HlsAdFilteringMode.SMART].
     */
    val effectiveHlsAdFilteringMode: HlsAdFilteringMode
        get() = hlsAdFilteringMode
            ?: if (enableHlsAdFiltering) HlsAdFilteringMode.SMART else HlsAdFilteringMode.OFF

    /**
     * 进入播放器时使用的默认画质增强档位. 使用 [videoEnhancementDefaultTierName], 除非本版本不认识它,
     * 或者它与 [videoEnhancementDefaultMode] 不一致 (旧字段之后被单独改过); 这两种情况使用 [videoEnhancementDefaultMode].
     */
    val videoEnhancementDefaultTier: VideoEnhancementTier
        get() = VideoEnhancementTier.entries.firstOrNull {
            it.name == videoEnhancementDefaultTierName && it.legacyMode == videoEnhancementDefaultMode
        } ?: when (videoEnhancementDefaultMode) {
            VideoEnhancementDefaultMode.OFF -> VideoEnhancementTier.OFF
            VideoEnhancementDefaultMode.PERFORMANCE -> VideoEnhancementTier.PERFORMANCE
            VideoEnhancementDefaultMode.QUALITY -> VideoEnhancementTier.QUALITY
        }

    /**
     * 设置默认画质增强档位, 同时把 [VideoEnhancementTier.legacyMode] 写入 [videoEnhancementDefaultMode] 供旧版本使用.
     */
    fun withVideoEnhancementDefaultTier(tier: VideoEnhancementTier): VideoScaffoldConfig = copy(
        videoEnhancementDefaultMode = tier.legacyMode,
        videoEnhancementDefaultTierName = tier.name,
    )

    /**
     * 应用新的可调倍速范围，并将依赖该范围的值限制在其中。
     */
    fun withPlaybackSpeedRange(
        range: ClosedFloatingPointRange<Float>,
    ): VideoScaffoldConfig {
        require(range.endInclusive - range.start >= MIN_PLAYBACK_SPEED_RANGE_WIDTH) {
            "Playback speed range must span at least $MIN_PLAYBACK_SPEED_RANGE_WIDTH, but was $range"
        }
        return copy(
            minPlaybackSpeed = range.start,
            maxPlaybackSpeed = range.endInclusive,
            playbackSpeed = playbackSpeed.coerceIn(range),
            fastForwardSpeed = fastForwardSpeed.coerceIn(range),
        )
    }

    companion object {
        /**
         * 播放器统一支持的硬范围下界.
         */
        const val MIN_SUPPORTED_PLAYBACK_SPEED: Float = 0.25f

        /**
         * 播放器统一支持的硬范围上界.
         */
        const val MAX_SUPPORTED_PLAYBACK_SPEED: Float = 4.0f

        /** 用户可调倍速范围的最小宽度，即一个档位。 */
        const val MIN_PLAYBACK_SPEED_RANGE_WIDTH: Float = 0.25f

        /**
         * 将 RangeSlider 的候选值规范化为至少一个档位宽的合法范围。
         */
        fun normalizePlaybackSpeedRange(
            range: ClosedFloatingPointRange<Float>,
            previousRange: ClosedFloatingPointRange<Float>? = null,
        ): ClosedFloatingPointRange<Float> {
            val start = range.start.coerceIn(MIN_SUPPORTED_PLAYBACK_SPEED, MAX_SUPPORTED_PLAYBACK_SPEED)
            val end = range.endInclusive.coerceIn(MIN_SUPPORTED_PLAYBACK_SPEED, MAX_SUPPORTED_PLAYBACK_SPEED)
            if (end - start >= MIN_PLAYBACK_SPEED_RANGE_WIDTH) return start..end

            // RangeSlider 允许两个 thumb 重合。此时依据前一帧的值判断被拖动的一端，
            // 固定另一端，避免左 thumb 向右拖时把整个最小范围一起向右推。
            if (previousRange != null) {
                if (start > previousRange.start) {
                    return (end - MIN_PLAYBACK_SPEED_RANGE_WIDTH).coerceAtLeast(MIN_SUPPORTED_PLAYBACK_SPEED)..end
                }
                if (end < previousRange.endInclusive) {
                    return start..(start + MIN_PLAYBACK_SPEED_RANGE_WIDTH).coerceAtMost(MAX_SUPPORTED_PLAYBACK_SPEED)
                }
            }

            val adjustedEnd = (start + MIN_PLAYBACK_SPEED_RANGE_WIDTH).coerceAtMost(MAX_SUPPORTED_PLAYBACK_SPEED)
            return if (adjustedEnd - start >= MIN_PLAYBACK_SPEED_RANGE_WIDTH) {
                start..adjustedEnd
            } else {
                (end - MIN_PLAYBACK_SPEED_RANGE_WIDTH).coerceAtLeast(MIN_SUPPORTED_PLAYBACK_SPEED)..end
            }
        }

        @OptIn(SerializationOnly::class)
        @Stable
        val Default = VideoScaffoldConfig()

        @OptIn(SerializationOnly::class)
        val AllDisabled = VideoScaffoldConfig(
            fullscreenSwitchMode = FullscreenSwitchMode.ONLY_IN_CONTROLLER,
            enableFramePreview = false,
            videoEnhancementDefaultMode = VideoEnhancementDefaultMode.OFF,
            pauseVideoOnEditDanmaku = false,
            autoMarkDone = false,
            hideSelectorOnSelect = false,
            autoFullscreenOnLandscapeMode = false,
            enableFoldableHoverMode = false,
            autoPlayNext = false,
            autoSkipOpEd = false,
            autoSwitchMediaOnPlayerError = false,
            enableHighQualityAudioTimeStretch = false,
            hlsAdFilteringMode = HlsAdFilteringMode.OFF,
            backgroundBehavior = BackgroundBehavior.PAUSE,
        )
    }

    @Serializable
    data class PlayerVolume(val level: Float, val mute: Boolean)
}
