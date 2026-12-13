/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

import com.android.build.api.dsl.CompileSdkSpec
import org.gradle.api.Project

/**
 * 按 `gradle.properties` 的 `android.compile.sdk` 与 `android.compile.sdk.minor` 设置 compileSdk.
 *
 * API 37 起 Android SDK 平台带 minor API level (如 37.1), 依赖的 AAR 可以要求最低的 minor 版本,
 * 因此所有 Android 模块统一经由这里声明, 保证 major 与 minor 一起生效:
 * ```
 * android {
 *     compileSdk { useAniCompileSdk(project) }
 * }
 * ```
 */
fun CompileSdkSpec.useAniCompileSdk(project: Project) {
    version = release(project.getIntProperty("android.compile.sdk")) {
        minorApiLevel = project.getIntProperty("android.compile.sdk.minor")
    }
}
