/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode.details

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import me.him188.ani.app.data.models.danmaku.DanmakuQualityFilter
import me.him188.ani.app.domain.danmaku.DanmakuLoadingState
import me.him188.ani.app.domain.episode.DanmakuDisplaySnapshot
import me.him188.ani.app.ui.episode.danmaku.DanmakuSourceItem
import me.him188.ani.danmaku.api.DanmakuServiceId
import me.him188.ani.danmaku.ui.DanmakuTextConversion
import me.him188.ani.utils.platform.Uuid

/**
 * 弹幕列表项数据类，用于在UI中显示单条弹幕信息。
 */
data class DanmakuListItem(
    val id: String,
    val randomId: Uuid,
    val content: String,
    val timeMillis: Long,
    val serviceId: DanmakuServiceId,
    val isSelf: Boolean,
)

/**
 * 弹幕列表状态数据类
 */
data class DanmakuListState(
    val danmakuItems: List<DanmakuListItem>,
    val sourceItems: List<DanmakuSourceItem>,
    val isLoading: Boolean,
    val isEmpty: Boolean,
    val loadFailed: Boolean = false,
    val qualityFilter: DanmakuQualityFilter = DanmakuQualityFilter.STANDARD,
    val recoveryFilter: DanmakuQualityFilter? = null,
    /**
     * 全局弹幕文字转换设置, 用于展示各来源的跟随值.
     */
    val globalTextConversion: DanmakuTextConversion = DanmakuTextConversion.ORIGINAL,
    /**
     * 按来源的弹幕文字转换覆盖, 用于打开统一设置对话框.
     */
    val textConversionOverrides: Map<DanmakuServiceId, DanmakuTextConversion> = emptyMap(),
) {
    companion object {
        val Loading = DanmakuListState(
            danmakuItems = emptyList(),
            sourceItems = emptyList(),
            isLoading = true,
            isEmpty = false,
        )
    }
}

/**
 * 弹幕列表状态生产者，负责处理弹幕数据的计算和转换逻辑
 */
class DanmakuListStateProducer(
    displayFlow: Flow<DanmakuDisplaySnapshot>,
    selfId: Flow<String?>,
    loadingState: Flow<DanmakuLoadingState>,
) {
    val stateFlow: Flow<DanmakuListState> = combine(
        displayFlow, selfId, loadingState,
    ) { snapshot, currentUser, loading ->
        val danmakuList = snapshot.timeline.items
        val counts = danmakuList.groupingBy { it.serviceId }.eachCount()
        val sourceItems = snapshot.sources.map { result ->
            DanmakuSourceItem(
                serviceId = result.serviceId,
                enabled = result.config.enabled,
                matchMethod = result.matchInfo.method,
                shiftMillis = result.config.shiftMillis,
                count = counts[result.serviceId] ?: 0,
                textConversionOverride = snapshot.textConversion.overrides[result.serviceId],
            )
        }
        val items = danmakuList.map { danmaku ->
            DanmakuListItem(
                id = danmaku.id,
                randomId = Uuid.random(),
                content = danmaku.text,
                timeMillis = danmaku.playTimeMillis,
                serviceId = danmaku.serviceId,
                isSelf = currentUser == danmaku.senderId,
            )
        }.sortedBy { it.timeMillis }

        val failed = loading is DanmakuLoadingState.Failed && sourceItems.isEmpty()
        DanmakuListState(
            danmakuItems = items,
            sourceItems = sourceItems,
            isLoading = sourceItems.isEmpty() && !failed && loading != DanmakuLoadingState.Success,
            isEmpty = items.isEmpty() && (sourceItems.isNotEmpty() || loading == DanmakuLoadingState.Success),
            loadFailed = failed,
            qualityFilter = snapshot.qualityFilter,
            recoveryFilter = snapshot.recoveryFilter,
            globalTextConversion = snapshot.textConversion.global,
            textConversionOverrides = snapshot.textConversion.overrides,
        )
    }.distinctUntilChanged()
}
