/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.settings.tabs.media

import androidx.compose.runtime.Stable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import me.him188.ani.app.data.repository.torrent.TrackerSubscriptionEntry
import me.him188.ani.app.tools.MonoTasker

/**
 * 设置页的 Tracker 订阅状态.
 *
 * @param entries 当前设置的各订阅地址最近一次获取的结果
 * @param refreshAll 立即重新获取全部地址. 获取失败由仓库记录在各地址的结果中, 不抛出.
 */
@Stable
class TrackerSubscriptionState(
    val entries: Flow<List<TrackerSubscriptionEntry>>,
    private val refreshAll: suspend () -> Unit,
    backgroundScope: CoroutineScope,
) {
    private val tasker = MonoTasker(backgroundScope)

    val isRefreshing: StateFlow<Boolean> get() = tasker.isRunning

    fun refresh() {
        if (tasker.isRunning.value) return
        tasker.launch { refreshAll() }
    }
}
