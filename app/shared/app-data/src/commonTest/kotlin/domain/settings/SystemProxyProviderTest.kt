/*
 * Copyright (C) 2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.settings

import app.cash.turbine.test
import io.ktor.http.Url
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.him188.ani.app.data.models.preference.ProxyConfig
import me.him188.ani.app.data.models.preference.ProxySettings
import me.him188.ani.app.platform.SystemProxyDetector
import me.him188.ani.app.platform.SystemProxyInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

class SystemProxyProviderTest {
    @Test
    fun `preview shares detection with the saved system mode without applying it early`() = runTest {
        val settings = MutableStateFlow(ProxySettings.Disabled)
        val detector = object : SystemProxyDetector {
            var calls = 0
            override fun detect(): SystemProxyInfo {
                calls++
                return SystemProxyInfo(Url("http://localhost:${8000 + calls}"))
            }
        }
        val system = SystemProxyProvider(backgroundScope, detector)
        val applied = ProxySettingsFlowProxyProvider(settings, backgroundScope, system)
        applied.proxy.test {
            val network = this
            assertNull(awaitItem())
            assertEquals(0, detector.calls)
            system.proxy.test {
                val preview = awaitItem()
                assertEquals(ProxyConfig("http://localhost:8001"), preview)
                network.expectNoEvents()
                settings.value = ProxySettings.Default
                assertEquals(preview, network.awaitItem())
                assertEquals(1, detector.calls)
            }

            settings.value = ProxySettings.Disabled
            assertNull(awaitItem())
            runCurrent()
            assertEquals(ProxyConfig("http://localhost:8002"), system.proxy.first())
            expectNoEvents()
        }
    }

    @Test
    fun `detects changes at the platform interval and skips unchanged values`() = runTest {
        val detector = object : SystemProxyDetector {
            override val refreshInterval = 30.seconds
            var current: SystemProxyInfo? = null
            override fun detect() = current
        }
        val provider = SystemProxyProvider(backgroundScope, detector)
        provider.proxy.test {
            assertNull(awaitItem())
            detector.current = SystemProxyInfo(Url("http://127.0.0.1:7897"))
            advanceTimeBy(30.seconds)
            runCurrent()
            assertEquals(ProxyConfig("http://127.0.0.1:7897"), awaitItem())
            advanceTimeBy(30.seconds)
            runCurrent()
            expectNoEvents()

            detector.current = null
            advanceTimeBy(30.seconds)
            runCurrent()
            assertNull(awaitItem())
        }
    }
}
