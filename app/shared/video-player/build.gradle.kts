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
        namespace = "me.him188.ani.app.video.player"
    }
    sourceSets.commonMain.dependencies {
        api(projects.app.shared.appPlatform)
        api(projects.app.shared.uiFoundation)
        api(projects.app.shared.videoPlayer.videoPlayerApi)
        api(libs.mediamp.api)
        api(libs.kotlinx.coroutines.core)
        api(projects.utils.coroutines)
        api(projects.danmaku.danmakuApi)
        implementation(projects.utils.videoEnhancementShaderProvider)
        implementation(projects.utils.io)
        implementation(projects.utils.ktorClient)
        implementation(libs.mediamp.ffmpeg)
    }
    sourceSets.commonTest.dependencies {
        implementation(projects.utils.uiTesting)
        implementation(libs.mediamp.test)
    }
    sourceSets.androidMain.dependencies {
        implementation(libs.compose.material3.adaptive.core)
        implementation(libs.androidx.media3.ui)
        implementation(libs.androidx.media3.effect)
        implementation(libs.androidx.media3.exoplayer)
        implementation(libs.androidx.media3.exoplayer.dash)
        implementation(libs.androidx.media3.exoplayer.hls)
        implementation(libs.libass.media)
        implementation(libs.libass.kt)
        implementation(libs.androidx.core.ktx)
        api(libs.mediamp.exoplayer)
    }
    sourceSets.getByName("androidHostTest").dependencies {
        implementation(libs.mediamp.test)
        implementation(libs.kotlinx.coroutines.test)
    }
    sourceSets.getByName("androidDeviceTest").dependencies {
        implementation(libs.libass.kt)
        implementation(libs.mediamp.source.ktxio)
    }
    sourceSets.desktopMain.dependencies {
        api(compose.desktop.currentOs) {
            exclude("org.jetbrains.compose.material:material") // We use material3
        }

        api(libs.kotlinx.coroutines.swing)
        // desktopMain 是所有桌面平台共用的 source set, 这里引入 mpv 后端的 API,
        // 各平台的 native library 由 app/desktop 按构建主机引入.
        api(libs.mediamp.mpv)
    }
    sourceSets.appleMain.dependencies {
        api(libs.mediamp.avkit)
        implementation(projects.utils.ktorClient)
        implementation(projects.utils.io)
        implementation(projects.utils.logging)
//        api(libs.mediamp.avkit.compose)
    }
}
