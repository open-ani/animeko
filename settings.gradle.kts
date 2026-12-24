/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

import java.util.Properties

rootProject.name = "animeko"

pluginManagement {
    // 约定插件来自 build-logic; 必须在 settings 里 includeBuild, plugins {} 才解析得到 `ani.*`.
    includeBuild("build-logic")

    repositories {
        // GitHub 托管 runner 与大量项目共用出口 IP, Maven Central 会对它们限流 (HTTP 429), Gradle 把 429 视为解析失败.
        // Gradle Plugin Portal 也会把自己没有的构件重定向到 Maven Central. 在这些机器上先查 Google Maven 和
        // Maven Central 的 Google 镜像, 两者都没有的构件才按下面的顺序继续查找.
        if (System.getenv("RUNNER_ENVIRONMENT") == "github-hosted") {
            google()
            maven("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        gradlePluginPortal()
        mavenCentral()
        google()
        maven("https://maven.pkg.jetbrains.space/public/p/compose/dev") // Compose Multiplatform pre-release versions
    }
}

dependencyResolutionManagement {
    // 仓库策略属于 settings; FAIL_ON_PROJECT_REPOS 防止子项目再自己加仓库.
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    @Suppress("UnstableApiUsage")
    repositories {
        // GitHub 托管 runner 上先查 Google Maven 和 Maven Central 的 Google 镜像, 原因见 pluginManagement.
        if (System.getenv("RUNNER_ENVIRONMENT") == "github-hosted") {
            google()
            maven("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        // mavenLocal 的位置不能动: 本地 mediamp / anitorrent 调试构建依赖它排在这里.
        mavenCentral()
        google()
        mavenLocal()
        maven("https://maven.pkg.jetbrains.space/public/p/compose/dev")
        maven("https://androidx.dev/storage/compose-compiler/repository/")
        maven("https://jogamp.org/deployment/maven")
    }
    versionCatalogs {
        create("anitorrentLibs") {
            from("org.openani.anitorrent:catalog:0.2.0")
        }

    }
}

plugins {
    id("com.gradle.develocity") version "4.3.2"
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

develocity {
    buildScan {
        // Keep scans opt-in via --scan and only allow publication from CI.
        publishing.onlyIf { !System.getenv("CI").isNullOrEmpty() }
        termsOfUseUrl = "https://gradle.com/terms-of-service"
        termsOfUseAgree = "yes"
        uploadInBackground = System.getenv("CI").isNullOrEmpty()
    }
}

fun includeProject(projectPath: String, dir: String? = null) {
    include(projectPath)
    if (dir != null) project(projectPath).projectDir = file(dir)
}

// Utilities shared by client and server (targeting JVM)
includeProject(":utils:platform") // 适配各个平台的基础 API
includeProject(":tools:desktop-update-e2e") // 桌面发布包清单生成与自动更新端到端测试, CI 用
includeProject(":utils:intellij-annotations")
includeProject(":utils:logging") // shared by client and server (targets JVM)
includeProject(":utils:serialization", "utils/serialization")
includeProject(":utils:coroutines", "utils/coroutines")
includeProject(":utils:ktor-client", "utils/ktor-client")
includeProject(":utils:io", "utils/io")
includeProject(":utils:testing", "utils/testing")
includeProject(":utils:xml")
includeProject(":utils:jsonpath")
includeProject(":utils:bbcode", "utils/bbcode")
includeProject(":utils:bbcode:test-codegen")
includeProject(":utils:ip-parser", "utils/ip-parser")
includeProject(":utils:ui-testing")
includeProject(":utils:androidx-lifecycle-runtime-testing")
includeProject(":utils:ui-preview")
includeProject(":utils:analytics")
includeProject(":utils:http-downloader")
includeProject(":utils:build-config")
includeProject(":utils:video-enhancement-shader-provider")
includeProject(":utils:selector-workflow") // 数据源选择流程示意动画的数据层
includeProject(":utils:macos-share") // macOS 系统分享菜单的 JNI 实现, 见其 build.gradle.kts


includeProject(":torrent:torrent-api", "torrent/api") // Torrent 系统 API
includeProject(":torrent:anitorrent")
//includeProject(":torrent:anitorrent:anitorrent-native")
includeProject(":torrent:pikpak") // PikPak 云离线下载后端

includeProject(":app:shared")
// TV child modules compile their parent's src/androidTv directories and depend on the shared KMP modules.
includeProject(":app:shared:tv", "app/shared/shared-tv")
includeProject(":app:shared:app-platform")
includeProject(":app:shared:app-data")
includeProject(":app:shared:app-data-aidl")
includeProject(":app:shared:app-lang") // We have a separate module so that the project compiles faster
includeProject(":app:shared:ui-foundation")
includeProject(":app:shared:ui-foundation-tv", "app/shared/ui-foundation/tv")
includeProject(":app:shared:ui-settings")
includeProject(":app:shared:ui-settings-tv", "app/shared/ui-settings/tv")
includeProject(":app:shared:ui-adaptive")
includeProject(":app:shared:ui-subject")
includeProject(":app:shared:ui-subject-tv", "app/shared/ui-subject/tv")
includeProject(":app:shared:ui-download")
includeProject(":app:shared:ui-notification")
includeProject(":app:shared:ui-exploration")
includeProject(":app:shared:ui-exploration-tv", "app/shared/ui-exploration/tv")
includeProject(":app:shared:ui-comment")
includeProject(":app:shared:ui-onboarding")
includeProject(":app:shared:ui-onboarding-tv", "app/shared/ui-onboarding/tv")
includeProject(":app:shared:ui-mediaselect")
includeProject(":app:shared:ui-episode")
includeProject(":app:shared:ui-episode-tv", "app/shared/ui-episode/tv")
includeProject(":app:shared:ui-exprovider")
includeProject(":app:shared:ui-watchtogether")
includeProject(":app:shared:ui-watchtogether-tv", "app/shared/ui-watchtogether/tv")
includeProject(":app:shared:video-player:video-player-api", "app/shared/video-player/api")
includeProject(":app:shared:video-player:torrent-source")
includeProject(":app:shared:video-player")
includeProject(":app:shared:application")

includeProject(":app:shared:placeholder", "app/shared/thirdparty/placeholder")
includeProject(":app:shared:paging-compose", "app/shared/thirdparty/paging-compose")
includeProject(":app:shared:reorderable", "app/shared/thirdparty/reorderable")

includeProject(":app:desktop", "app/desktop") // desktop JVM client for macOS, Windows, and Linux
includeProject(":app:android", "app/android") // Android client
includeProject(":app:ios", "app/ios") // iOS Launcher

includeProject(":client")

// server
//includeProject(":server:core", "server/core") // server core
//includeProject(":server:database", "server/database") // server database interfaces
//includeProject(":server:database-xodus", "server/database-xodus") // database implementation with Xodus

// data sources
includeProject(":datasource:datasource-api", "datasource/api") // data source interfaces: Media, MediaSource 
includeProject(":datasource:datasource-api:test-codegen", "datasource/api/test-codegen") // 生成单元测试
includeProject(
    ":datasource:datasource-core",
    "datasource/core",
) // data source managers: MediaFetcher, MediaCacheStorage
//   BT 数据源
includeProject(":datasource:dmhy", "datasource/bt/dmhy") // https://dmhy.org
includeProject(":datasource:mikan", "datasource/bt/mikan") // https://mikanani.me/
//   Web 数据源
includeProject(":datasource:web-base", "datasource/web/web-base") // web 基础
includeProject(":datasource:jellyfin", "datasource/jellyfin")
includeProject(":datasource:webdav", "datasource/webdav")
includeProject(":datasource:ikaros", "datasource/ikaros") // https://ikaros.run/

// danmaku
includeProject(":danmaku:danmaku-ui-config", "danmaku/ui-config")
includeProject(":danmaku:danmaku-api", "danmaku/api")
includeProject(":danmaku:danmaku-ui", "danmaku/ui")
includeProject(":danmaku:dandanplay", "danmaku/dandanplay")

includeProject(
    ":datasource:dmhy:dataset-tools",
    "datasource/bt/dmhy/dataset-tools",
) // tools for generating dataset for ML title parsing

// ci
includeProject(":ci-helper", "ci-helper") // 
includeProject(
    ":ci-helper:sqlite-woa64",
    "ci-helper/sqlite-woa64",
) // Windows ARM64 SQLite natives, see its build.gradle.kts
includeProject(":tools:datasource-test-mcp", "tools/datasource-test-mcp")

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")


// settings 先于 build-logic 构建, 拿不到 LocalPropertiesValueSource, 这里单独实现一份.
val localProperties: Provider<Properties> =
    providers.fileContents(layout.settingsDirectory.file("local.properties")).asText
        .map { text -> Properties().apply { text.reader().use { load(it) } } }

fun findLocalProperty(key: String): String? = localProperties.orNull?.getProperty(key)

findLocalProperty("ani.build.mediamp.path")?.let { mediampPath ->
    println("i:: Including mediamp as a Composite Build from: $mediampPath")
    includeBuild(mediampPath) {
        dependencySubstitution {
            substitute(module("org.openani.mediamp:mediamp-api"))
                .using(project(":mediamp-api"))
            substitute(module("org.openani.mediamp:mediamp-exoplayer"))
                .using(project(":mediamp-exoplayer"))
            substitute(module("org.openani.mediamp:mediamp-mpv"))
                .using(project(":mediamp-mpv"))
            /*substitute(module("org.openani.mediamp:mediamp-ffmpeg"))
                .using(project(":mediamp-ffmpeg"))*/
            substitute(module("org.openani.mediamp:mediamp-test"))
                .using(project(":mediamp-test"))
            substitute(module("org.openani.mediamp:mediamp-source-ktxio"))
                .using(project(":mediamp-source-ktxio"))
            substitute(module("org.openani.mediamp:mediamp-avkit"))
                .using(project(":mediamp-avkit"))
        }
    }
}

findLocalProperty("ani.build.anitorrent.path")?.let { anitorrentPath ->
    println("i:: Including anitorrent as a Composite Build from: $anitorrentPath")
    includeBuild(anitorrentPath) {
        dependencySubstitution {
            substitute(module("org.openani.anitorrent:anitorrent-native"))
                .using(project(":anitorrent-native"))
            substitute(module("org.openani.anitorrent:anitorrent-native-desktop-jni"))
                .using(project(":anitorrent-native-desktop-jni"))
        }
    }
}
