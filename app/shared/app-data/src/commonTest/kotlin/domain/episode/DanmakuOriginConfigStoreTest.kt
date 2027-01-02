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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.him188.ani.danmaku.api.DanmakuServiceId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DanmakuOriginConfigStoreTest {
    private val dandan = DanmakuServiceId.Dandanplay
    private val ani = DanmakuServiceId.Animeko

    private fun PersistentMap<DanmakuServiceId, DanmakuOriginConfig>.shift(serviceId: DanmakuServiceId) =
        this[serviceId]?.shiftMillis

    private fun kotlinx.coroutines.test.TestScope.collectInto(
        store: DanmakuOriginConfigStore,
        configs: MutableList<PersistentMap<DanmakuServiceId, DanmakuOriginConfig>>,
        effective: MutableList<PersistentMap<DanmakuServiceId, DanmakuOriginConfig>>,
    ) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            store.configFlow.collect { configs += it }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            store.effectiveConfigFlow.collect { effective += it }
        }
    }

    @Test
    fun `preview is isolated from committed config and clear restores original`() = runTest {
        val store = DanmakuOriginConfigStore()
        val configs = mutableListOf<PersistentMap<DanmakuServiceId, DanmakuOriginConfig>>()
        val effective = mutableListOf<PersistentMap<DanmakuServiceId, DanmakuOriginConfig>>()
        collectInto(store, configs, effective)
        runCurrent()

        store.setShiftMillis(dandan, 2_500L)
        runCurrent()
        store.previewShiftMillis(dandan, -120_125L)
        runCurrent()

        assertEquals(2_500L, configs.last().shift(dandan))
        assertTrue(configs.none { it[dandan]?.shiftMillis == -120_125L })
        assertEquals(-120_125L, effective.last().shift(dandan))

        // 已确认配置的快照不受预览影响
        assertEquals(2_500L, store.configFlow.first().shift(dandan))

        store.previewShiftMillis(dandan, null)
        runCurrent()
        assertEquals(2_500L, effective.last().shift(dandan))
        assertEquals(2_500L, configs.last().shift(dandan))
    }

    @Test
    fun `preview works for source without committed config and keeps other fields`() = runTest {
        val store = DanmakuOriginConfigStore()
        val configs = mutableListOf<PersistentMap<DanmakuServiceId, DanmakuOriginConfig>>()
        val effective = mutableListOf<PersistentMap<DanmakuServiceId, DanmakuOriginConfig>>()
        collectInto(store, configs, effective)
        runCurrent()

        store.previewShiftMillis(ani, 5_000L)
        runCurrent()
        assertEquals(DanmakuOriginConfig(enabled = true, shiftMillis = 5_000L), effective.last()[ani])
        assertNull(store.configFlow.first()[ani])

        store.setEnabled(ani, false)
        runCurrent()
        assertEquals(DanmakuOriginConfig(enabled = false, shiftMillis = 5_000L), effective.last()[ani])
        assertEquals(DanmakuOriginConfig(enabled = false, shiftMillis = 0L), configs.last()[ani])

        store.previewShiftMillis(ani, null)
        runCurrent()
        assertEquals(DanmakuOriginConfig(enabled = false, shiftMillis = 0L), effective.last()[ani])
    }

    @Test
    fun `confirm commits preview atomically without reverting through old value`() = runTest {
        val store = DanmakuOriginConfigStore()
        val configs = mutableListOf<PersistentMap<DanmakuServiceId, DanmakuOriginConfig>>()
        val effective = mutableListOf<PersistentMap<DanmakuServiceId, DanmakuOriginConfig>>()
        collectInto(store, configs, effective)
        runCurrent()

        store.setShiftMillis(dandan, 2_500L)
        runCurrent()
        store.previewShiftMillis(dandan, 4_000L)
        runCurrent()
        assertEquals(4_000L, effective.last().shift(dandan))
        assertEquals(2_500L, configs.last().shift(dandan))
        val effectiveCountBeforeCommit = effective.size
        val configCountBeforeCommit = configs.size

        store.setShiftMillis(dandan, 4_000L)
        runCurrent()

        assertEquals(4_000L, configs.last().shift(dandan))
        assertEquals(1, configs.size - configCountBeforeCommit)
        assertEquals(4_000L, effective.last().shift(dandan))
        // 预览值与确认值相同，有效配置没有中途回退到旧值
        assertEquals(0, effective.size - effectiveCountBeforeCommit)
    }

    @Test
    fun `preview equal to committed value does not emit duplicate effective state`() = runTest {
        val store = DanmakuOriginConfigStore()
        val configs = mutableListOf<PersistentMap<DanmakuServiceId, DanmakuOriginConfig>>()
        val effective = mutableListOf<PersistentMap<DanmakuServiceId, DanmakuOriginConfig>>()
        collectInto(store, configs, effective)
        runCurrent()

        store.setShiftMillis(dandan, 2_500L)
        runCurrent()
        val count = effective.size

        store.previewShiftMillis(dandan, 2_500L)
        runCurrent()
        store.previewShiftMillis(dandan, null)
        runCurrent()

        assertEquals(count, effective.size)
        assertEquals(2_500L, effective.last().shift(dandan))
    }

    @Test
    fun `preview state is discarded with its session and original remains committed`() = runTest {
        val store = DanmakuOriginConfigStore()
        store.setShiftMillis(dandan, 1_000L)
        store.previewShiftMillis(dandan, 9_000L)
        assertEquals(9_000L, store.effectiveConfigFlow.first().shift(dandan))

        // 新会话只看到已保存配置，不继承上一次会话的临时偏移
        val nextStore = DanmakuOriginConfigStore()
        assertFalse(nextStore.effectiveConfigFlow.first().containsKey(dandan))

        // 原会话取消预览后回到原值
        store.previewShiftMillis(dandan, null)
        assertEquals(1_000L, store.effectiveConfigFlow.first().shift(dandan))
        assertTrue(store.configFlow.first().containsKey(dandan))
    }

    @Test
    fun `shifted play time saturates instead of wrapping`() {
        assertEquals(1_500L, shiftDanmakuPlayTimeMillis(1_000L, 500L))
        assertEquals(500L, shiftDanmakuPlayTimeMillis(1_000L, -500L))
        assertEquals(Long.MAX_VALUE, shiftDanmakuPlayTimeMillis(1_000L, Long.MAX_VALUE))
        assertEquals(Long.MAX_VALUE, shiftDanmakuPlayTimeMillis(Long.MAX_VALUE - 10L, 100L))
        assertEquals(Long.MIN_VALUE + 1_000L, shiftDanmakuPlayTimeMillis(1_000L, Long.MIN_VALUE))
        assertEquals(Long.MIN_VALUE, shiftDanmakuPlayTimeMillis(Long.MIN_VALUE + 10L, -100L))
    }
}
