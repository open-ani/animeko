/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.subject

import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SubjectEnglishNameStoreTest {
    @Test
    fun `loads display names for requested subjects`() = runTest {
        val loaded = mutableListOf<Int>()
        val store = SubjectEnglishNameStore(this, loadDisplayName = { id ->
            loaded += id
            "English $id"
        })

        store.request(listOf(1, 2))
        advanceUntilIdle()

        assertEquals(setOf(1, 2), loaded.toSet())
        assertEquals(mapOf(1 to "English 1", 2 to "English 2"), store.names.value)
    }

    /** 同一进程内每个条目只请求一次. */
    @Test
    fun `requests each subject only once`() = runTest {
        var calls = 0
        val store = SubjectEnglishNameStore(this, loadDisplayName = { id ->
            calls++
            "English $id"
        })

        store.request(listOf(1, 2))
        advanceUntilIdle()
        store.request(listOf(1, 2, 3))
        advanceUntilIdle()

        assertEquals(3, calls)
        assertEquals(mapOf(1 to "English 1", 2 to "English 2", 3 to "English 3"), store.names.value)
    }

    /** 请求失败或返回空名时保留原显示名, 不写入结果. */
    @Test
    fun `failed or blank loads are ignored`() = runTest {
        val store = SubjectEnglishNameStore(this, loadDisplayName = { id ->
            when (id) {
                1 -> error("network failure")
                2 -> ""
                else -> null
            }
        })

        store.request(listOf(1, 2, 3))
        advanceUntilIdle()

        assertEquals(emptyMap(), store.names.value)
    }

    /** 同时进行的详情请求不超过上限. */
    @Test
    fun `concurrent requests are limited`() = runTest {
        var active = 0
        var maxActive = 0
        val store = SubjectEnglishNameStore(
            this,
            loadDisplayName = { id ->
                active++
                maxActive = maxOf(maxActive, active)
                kotlinx.coroutines.yield()
                active--
                "English $id"
            },
            maxConcurrentRequests = 1,
        )

        store.request(listOf(1, 2, 3, 4, 5))
        advanceUntilIdle()

        assertEquals(1, maxActive)
        assertEquals(5, store.names.value.size)
    }

    @Test
    fun `non positive ids are not requested`() = runTest {
        val loaded = mutableListOf<Int>()
        val store = SubjectEnglishNameStore(this, loadDisplayName = { id ->
            loaded += id
            "English $id"
        })

        store.request(listOf(0, -1))
        advanceUntilIdle()

        assertEquals(emptyList(), loaded)
        assertNull(store.names.value[0])
    }
}
