/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.download

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class DownloadQueueOrdersTest {
    private val downloads = listOf("a" to 10L, "b" to 20L, "c" to 30L, "d" to 40L)

    private fun DownloadQueueOrders.queue(): List<String> =
        downloads.sortedBy { (id, creationTime) -> orderOf(id, creationTime) }.map { it.first }

    @Test
    fun `downloads without an order follow their creation time`() {
        assertEquals(listOf("a", "b", "c", "d"), DownloadQueueOrders.Empty.queue())
    }

    @Test
    fun `moved downloads go before every other download`() {
        val orders = DownloadQueueOrders.Empty.movedToFront(downloads, setOf("c"))
        assertEquals(listOf("c", "a", "b", "d"), orders.queue())
    }

    @Test
    fun `several moved downloads keep their relative order`() {
        val orders = DownloadQueueOrders.Empty
            .movedToFront(downloads, setOf("c"))
            .movedToFront(downloads, setOf("d", "b"))
        assertEquals(listOf("b", "d", "c", "a"), orders.queue())
    }

    @Test
    fun `orders of removed downloads are dropped`() {
        val orders = DownloadQueueOrders(mapOf("gone" to 1L, "a" to 5L)).movedToFront(downloads, setOf("b"))
        assertEquals(setOf("a", "b"), orders.orders.keys)
        assertEquals(listOf("b", "a", "c", "d"), orders.queue())
    }

    @Test
    fun `unknown ids change nothing`() {
        val orders = DownloadQueueOrders(mapOf("a" to 5L))
        assertSame(orders, orders.movedToFront(downloads, setOf("gone")))
    }
}
