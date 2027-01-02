/*
 * Copyright (C) 2024 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.platform

import me.him188.ani.utils.platform.Platform
import me.him188.ani.utils.platform.currentPlatformDesktop

internal actual fun createSystemProxyDetector(): SystemProxyDetector {
    return when (currentPlatformDesktop()) {
        is Platform.Windows -> WindowsSystemProxyDetector()
        is Platform.Linux -> LinuxSystemProxyDetector()
        is Platform.MacOS -> NoOpSystemProxyDetector
    }
}
