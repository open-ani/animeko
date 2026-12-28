/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.danmaku

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import me.him188.ani.app.domain.danmaku.DanmakuLoadingState
import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.TimeBasedDanmakuSession
import me.him188.ani.danmaku.ui.DanmakuConfig

/**
 * 要画进投屏画面里的弹幕: 一集的全部弹幕与它们的样式.
 *
 * @param items 已经过来源开关、时间偏移与屏蔽规则处理的弹幕, 顺序不限.
 */
data class CastDanmaku(
    val items: List<DanmakuInfo>,
    val style: CastDanmakuStyle,
)

/**
 * 弹幕在视频画面上的样式. 长度都以画面高度为单位, 因此与输出的分辨率无关.
 *
 * @param fontSize 字号 (em) 与画面高度之比.
 * @param speed 滚动弹幕每秒移动的距离与画面高度之比. 这是基础速度, 较长的弹幕更快.
 * @param safeSeparation 同一轨道上前后两条滚动弹幕的最小间距与画面高度之比.
 * @param strokeWidth 描边宽度与画面高度之比.
 * @param displayArea 弹幕轨道占画面高度的比例, 从顶部算起.
 */
data class CastDanmakuStyle(
    val fontSize: Float,
    val speed: Float,
    val safeSeparation: Float,
    val strokeWidth: Float,
    val bold: Boolean,
    val alpha: Float,
    val displayArea: Float,
    val enableColor: Boolean,
    val enableTop: Boolean,
    val enableFloating: Boolean,
    val enableBottom: Boolean,
) {
    companion object {
        /**
         * 用户的弹幕设置以 dp 和 sp 计, 是相对于本机播放器的大小而言的. 换算时把电视的画面当作这么高的一个播放器,
         * 接近手机横屏全屏时的高度: 弹幕占画面的比例与在手机上全屏观看时一致.
         */
        private const val REFERENCE_HEIGHT_DP = 400f

        /**
         * 设置里的描边宽度以像素计, 按这个高度的画面折算.
         */
        private const val REFERENCE_HEIGHT_PX = 1080f

        fun from(config: DanmakuConfig): CastDanmakuStyle = CastDanmakuStyle(
            fontSize = config.style.fontSize.value / REFERENCE_HEIGHT_DP,
            speed = config.speed / REFERENCE_HEIGHT_DP,
            safeSeparation = config.safeSeparation.value / REFERENCE_HEIGHT_DP,
            // 描边以字形轮廓为中心, 露在字外面的只有一半
            strokeWidth = config.style.strokeWidth / 2 / REFERENCE_HEIGHT_PX,
            bold = config.style.fontWeight.weight >= 600,
            alpha = config.style.alpha,
            displayArea = config.displayArea,
            enableColor = config.enableColor,
            enableTop = config.enableTop,
            enableFloating = config.enableFloating,
            enableBottom = config.enableBottom,
        )
    }
}

/**
 * 把播放页的弹幕组装成投屏用的 [CastDanmaku].
 *
 * @param allDanmaku 已启用的来源的全部弹幕.
 * @param regexFilters 用户的屏蔽规则, 匹配的弹幕不画.
 * @return 弹幕还在加载时是 `null`: 收集方等到弹幕到齐再开始转码, 也不会把 [allDanmaku] 里还留着的上一集的弹幕当成这一集的.
 */
fun castDanmakuFlow(
    allDanmaku: Flow<List<DanmakuInfo>>,
    regexFilters: Flow<List<String>>,
    config: Flow<DanmakuConfig>,
    loadingState: Flow<DanmakuLoadingState>,
): Flow<CastDanmaku?> = combine(
    allDanmaku,
    regexFilters,
    config.map { CastDanmakuStyle.from(it) }.distinctUntilChanged(),
    loadingState,
) { list, filters, style, state ->
    if (state is DanmakuLoadingState.Loading) null
    else CastDanmaku(TimeBasedDanmakuSession.filterList(list, filters), style)
}.distinctUntilChanged()
