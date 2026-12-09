/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

// included build 不共享主构建的 repositories / 版本目录, 都要自己声明一遍.
pluginManagement {
    repositories {
        // build-logic 自身的插件 (kotlin-dsl) 及其依赖从这里解析, 不声明时只有 Gradle Plugin Portal.
        // GitHub 托管 runner 上先查 Google Maven 和 Maven Central 的 Google 镜像, 原因见根项目 settings.gradle.kts.
        if (System.getenv("RUNNER_ENVIRONMENT") == "github-hosted") {
            google()
            maven("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        gradlePluginPortal()
    }
}

rootProject.name = "build-logic"

dependencyResolutionManagement {
    repositories {
        // GitHub 托管 runner 上先查 Google Maven 和 Maven Central 的 Google 镜像, 原因见根项目 settings.gradle.kts.
        if (System.getenv("RUNNER_ENVIRONMENT") == "github-hosted") {
            google()
            maven("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        gradlePluginPortal()
        mavenCentral()
        google()
        maven("https://maven.pkg.jetbrains.space/public/p/compose/dev") // Compose Multiplatform pre-release versions
    }
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}
