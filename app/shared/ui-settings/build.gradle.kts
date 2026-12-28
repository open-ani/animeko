/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

plugins {
    id("ani.kmp-compose")
    alias(libs.plugins.kotlin.plugin.serialization)

    // alias(libs.plugins.kotlinx.atomicfu)
}

kotlin {
    android {
        namespace = "me.him188.ani.app.ui.settings"
        packaging {
            resources {
                excludes.add("win32-x86-64/attach_hotspot_windows.dll")
                excludes.add("win32-x86/attach_hotspot_windows.dll")
                pickFirsts.add("META-INF/AL2.0")
                pickFirsts.add("META-INF/LGPL2.1")
                excludes.add("META-INF/DEPENDENCIES")
                excludes.add("META-INF/licenses/ASM")
            }
        }
    }
    sourceSets.commonMain.dependencies {
        api(projects.app.shared.uiFoundation)
        api(projects.app.shared.uiAdaptive)
        implementation(libs.compose.components.resources)
        implementation(projects.app.shared.reorderable)
        implementation(projects.app.shared.placeholder)
        implementation(libs.filekit.dialogs)
        implementation(libs.filekit.dialogs.compose)
        implementation(libs.atomicfu)
        implementation(libs.aboutlibraries.compose.m3)
        implementation(projects.utils.selectorWorkflow)
        // 哔哩哔哩扫码登录的二维码. 纯 Kotlin 实现, iOS 也能用
        implementation(libs.qrcode.kotlin)
    }
    sourceSets.commonTest.dependencies {
        implementation(libs.kotlinx.coroutines.test)
        implementation(projects.utils.uiTesting)
    }
    sourceSets.androidMain.dependencies {
        implementation(libs.androidx.appcompat)
    }
    sourceSets.desktopMain.dependencies {
    }
    sourceSets.getByName("desktopTest").dependencies {
        // 核对二维码能被识别
        implementation(libs.zxing.core)
    }
    sourceSets.getByName("jvmTest").dependencies {
        implementation(libs.slf4j.simple)
        implementation(libs.ktor.client.mock)
        implementation(libs.ktor.server.core)
        implementation(libs.ktor.server.test.host)
    }
}

compose.resources {
    packageOfResClass = "me.him188.ani.app.ui.settings"
}
