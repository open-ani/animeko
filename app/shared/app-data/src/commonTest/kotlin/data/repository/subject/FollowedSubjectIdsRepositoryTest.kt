/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.repository.subject

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FollowedSubjectIdsRepositoryTest {
    @Test
    fun `loads all pages including collections beyond the continue watching limit`() = runTest {
        val all = (1..235).toList()
        val offsets = mutableListOf<Int>()
        val result = loadFollowedSubjectIds { offset, limit ->
            offsets += offset
            all.drop(offset).take(limit)
        }
        assertEquals(all.toSet(), result)
        assertEquals(listOf(0, 100, 200), offsets)
    }

    @Test
    fun `empty collection terminates on the first page`() = runTest {
        var calls = 0
        assertEquals(emptySet(), loadFollowedSubjectIds { _, _ -> calls++; emptyList() })
        assertEquals(1, calls)
    }

    @Test
    fun `full last page terminates after an empty page and deduplicates ids`() = runTest {
        val offsets = mutableListOf<Int>()
        val ids = loadFollowedSubjectIds { offset, limit ->
            offsets += offset
            if (offset == 0) List(limit) { 1 } else emptyList()
        }
        assertEquals(setOf(1), ids)
        assertEquals(listOf(0, 100), offsets)
    }

    @Test
    fun `failed page does not return a partial collection`() = runTest {
        assertFailsWith<IllegalStateException> {
            loadFollowedSubjectIds { offset, limit ->
                if (offset == 0) (1..limit).toList() else error("Network failure")
            }
        }
    }
}
