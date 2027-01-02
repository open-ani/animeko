/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.episode

import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import me.him188.ani.danmaku.api.DanmakuServiceId

/**
 * 播放会话内的弹幕来源配置。
 *
 * [configFlow] 只包含确认后的配置；[previewShiftMillis] 写入的临时偏移仅影响 [effectiveConfigFlow]，
 * 会话销毁或取消预览时随之丢弃，不修改已保存配置。
 */
internal class DanmakuOriginConfigStore {
    private data class State(
        val configs: PersistentMap<DanmakuServiceId, DanmakuOriginConfig> = persistentMapOf(),
        val previewShifts: PersistentMap<DanmakuServiceId, Long> = persistentMapOf(),
    ) {
        val effectiveConfigs: PersistentMap<DanmakuServiceId, DanmakuOriginConfig>
            get() = if (previewShifts.isEmpty()) {
                configs
            } else {
                previewShifts.entries.fold(configs) { acc, (serviceId, shiftMillis) ->
                    acc.put(
                        serviceId,
                        (acc[serviceId] ?: DanmakuOriginConfig.Default).copy(shiftMillis = shiftMillis),
                    )
                }
            }
    }

    private val state = MutableStateFlow(State())

    val configFlow: Flow<PersistentMap<DanmakuServiceId, DanmakuOriginConfig>> =
        state.map { it.configs }.distinctUntilChanged()

    val effectiveConfigFlow: Flow<PersistentMap<DanmakuServiceId, DanmakuOriginConfig>> =
        state.map { it.effectiveConfigs }.distinctUntilChanged()

    fun setEnabled(serviceId: DanmakuServiceId, enabled: Boolean) {
        state.update { current ->
            current.copy(
                configs = current.configs.put(
                    serviceId,
                    current.configs.getConfigOrDefault(serviceId).copy(enabled = enabled),
                ),
            )
        }
    }

    /** 写入确认后的偏移，并在同一次状态更新中移除该来源的临时预览。 */
    fun setShiftMillis(serviceId: DanmakuServiceId, shiftMillis: Long) {
        state.update { current ->
            current.copy(
                configs = current.configs.put(
                    serviceId,
                    current.configs.getConfigOrDefault(serviceId).copy(shiftMillis = shiftMillis),
                ),
                previewShifts = current.previewShifts.remove(serviceId),
            )
        }
    }

    /** `null` 清除临时偏移并恢复使用已保存配置。 */
    fun previewShiftMillis(serviceId: DanmakuServiceId, shiftMillis: Long?) {
        state.update { current ->
            current.copy(
                previewShifts = if (shiftMillis == null) {
                    current.previewShifts.remove(serviceId)
                } else {
                    current.previewShifts.put(serviceId, shiftMillis)
                },
            )
        }
    }

    private fun Map<DanmakuServiceId, DanmakuOriginConfig>.getConfigOrDefault(serviceId: DanmakuServiceId) =
        this[serviceId] ?: DanmakuOriginConfig.Default
}
