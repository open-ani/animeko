/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.cache.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import me.him188.ani.app.domain.foundation.DefaultHttpClientProvider
import me.him188.ani.app.domain.foundation.get
import me.him188.ani.app.domain.settings.NoProxyProvider
import kotlin.test.Test
import kotlin.test.assertNotSame
import kotlin.test.assertSame

class MediaDownloadClientTest {
    @Test
    fun `downloads share one engine dispatcher separate from ordinary requests`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = DefaultHttpClientProvider(NoProxyProvider, scope)
        try {
            provider.get().use {
                val normalDispatcher = engine.dispatcher
                provider.getMediaDownloadClient().use {
                    val downloadEngine = engine
                    assertNotSame(normalDispatcher, downloadEngine.dispatcher)
                    assertNotSame(Dispatchers.IO, downloadEngine.dispatcher)
                    provider.getMediaDownloadClient().use {
                        assertSame(downloadEngine, engine)
                    }
                }
            }
        } finally {
            provider.forceReleaseAll()
            scope.cancel()
        }
    }
}
