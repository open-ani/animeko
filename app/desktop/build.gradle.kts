/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.tasks.AbstractJLinkTask
import org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask
import org.jetbrains.compose.desktop.application.tasks.AbstractProguardTask
import org.jetbrains.compose.reload.gradle.ComposeHotRun
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask
import java.util.UUID

plugins {
    id("ani.jvm-library")
    alias(libs.plugins.kotlin.plugin.compose)
    alias(libs.plugins.jetbrains.compose)
    alias(libs.plugins.kotlin.plugin.serialization)
    alias(libs.plugins.kotlinx.atomicfu)
    idea
}

dependencies {
    implementation(projects.app.shared)
    implementation(projects.app.shared.uiFoundation)
    implementation(projects.app.shared.application)
    implementation(projects.utils.videoEnhancementShaderProvider)
    implementation(libs.compose.components.resources)
    implementation(libs.compose.native.tray)
    implementation(libs.log4j.core)
    implementation(libs.jsystemthemedetector)
    implementation(libs.bytebuddy.agent)
    implementation(libs.bytebuddy)
    implementation(libs.mediamp.ffmpeg.desktop)

    // mpv runtime 必须声明在 ffmpeg runtime 之前: 两个 runtime jar 的 libav* 同名且不同构建,
    // dev run 的 natives 提取按 classpath 首匹配, mpv 需要命中自己 jar 里的全功能 libav.
    if (getLocalProperty("ani.build.mediamp.path") != null) {
        // Dev natives (ani.build.mediamp.mpv.devNativeDir): the JNI wrapper is loaded from that
        // directory at startup instead of a runtime jar, so skip the composite runtime
        // dependency — resolving it would trigger mediamp's full meson mpv build.
        if (getLocalProperty("ani.build.mediamp.mpv.devNativeDir") == null) {
            runtimeOnly(libs.mediamp.mpv) {
                capabilities {
                    requireCapability("org.openani.mediamp:mediamp-mpv-runtime-${getOsTriple()}")
                }
            }
        }
    } else {
        when (val triple = getOsTriple()) {
            "windows-x64" -> runtimeOnly(libs.mediamp.mpv.runtime.windows.x64)
            "windows-arm64" -> runtimeOnly(libs.mediamp.mpv.runtime.windows.arm64)
            "linux-x64" -> runtimeOnly(libs.mediamp.mpv.runtime.linux.x64)
            "macos-arm64" -> runtimeOnly(libs.mediamp.mpv.runtime.macos.arm64)
            else -> {}
        }
    }

    when (val triple = getOsTriple()) {
        "windows-x64" -> runtimeOnly(libs.mediamp.ffmpeg.runtime.windows.x64)
        "linux-x64" -> runtimeOnly(libs.mediamp.ffmpeg.runtime.linux.x64)
        "macos-arm64" -> runtimeOnly(libs.mediamp.ffmpeg.runtime.macos.arm64)
        "windows-arm64" -> runtimeOnly(libs.mediamp.ffmpeg.runtime.windows.arm64)
        else -> throw UnsupportedOperationException("Unknown os: $triple")
    }

}

// workaround for compose limitation
tasks.named("processResources") {
    dependsOn(":app:shared:desktopProcessResources")
    dependsOn(":app:shared:ui-foundation:desktopProcessResources")
}

sourceSets {
    main {
        resources.srcDirs(
            project(projects.app.shared.path).layout.buildDirectory
                .file("processedResources/desktop/main"),
            project(projects.app.shared.uiFoundation.path).layout.buildDirectory
                .file("processedResources/desktop/main"),
        )
    }
}

val isDebianBased: Boolean by lazy {
    File("/etc/debian_version").exists()
}

val isRedHatBased: Boolean by lazy {
    File("/etc/redhat-release").exists()
}

compose.desktop {
    application {
        jvmArgs(
            "-XX:+UseZGC",
            "-XX:SoftMaxHeapSize=512m",
            "-XX:-UseBASE64Intrinsics",
            "-Dorg.slf4j.simpleLogger.defaultLogLevel=TRACE",
            "-Dsun.java2d.metal=true",
            "-Djogamp.debug.JNILibLoader=true", // JCEF 加载 native 库的日志, 方便 debug
            // JCEF
            "--add-opens=java.desktop/java.awt.peer=ALL-UNNAMED",
            "--add-opens=java.desktop/sun.awt=ALL-UNNAMED",
            "-XX:+EnableDynamicAgentLoading", // ByteBuddy agent
            "--enable-native-access=ALL-UNNAMED",
            "--enable-native-access=jcef",
        )
        if (getOs() == Os.MacOS) {
            jvmArgs(
                // Compose 1.11.1 can crash while synchronizing its macOS accessibility tree.
                // Remove this workaround after MediaMP is compatible with Compose 1.12+, which
                // includes the upstream fix: https://github.com/JetBrains/compose-multiplatform-core/commit/81c2b3c283afae15b642f39dc8f8a1859041a755
                "-Dcompose.accessibility.enable=false",
                "--add-opens=java.desktop/sun.lwawt=ALL-UNNAMED",
                "--add-opens=java.desktop/sun.lwawt.macosx=ALL-UNNAMED",
                // 触摸板捏合手势 (图片查看器), 见 MacTrackpadGestures
                "--add-exports=java.desktop/com.apple.eawt.event=ALL-UNNAMED",
            )
        }
        mainClass = "me.him188.ani.app.desktop.AniDesktop"
        nativeDistributions {
            System.getenv("ANI_COMPOSE_JAVA_HOME")?.let {
                javaHome = it
            }
            modules(
                "jdk.unsupported", // sun.misc.Unsafe used by androidx datastore
                "java.management", // javax.management.MBeanRegistrationException
                "java.net.http",
                "jcef",
                "gluegen.rt",
                "jogl.all",
                "java.instrument", // ByteBuddy, for disabling PagingLogger
                "jdk.security.auth", // com.sun.security.auth.module.UnixSystem used by dbus-java SASL auth
            )

            // ./gradlew suggestRuntimeModules

            appResourcesRootDir.set(file("appResources"))
            val formats = buildList {
                when (getOs()) {
                    Os.Linux -> {
                        when {
                            isDebianBased -> {
                                add(TargetFormat.Deb)
                            }

                            isRedHatBased -> {
                                add(TargetFormat.Rpm)
                            }
                        }
                    }

                    Os.MacOS -> {
                        add(TargetFormat.Dmg)
                    }

                    Os.Windows -> {
                    }

                    else -> {}
                }
//                if (getOs() == Os.Windows) {
//                    add(TargetFormat.AppImage) // portable distribution (installation-free)
//                }
            }
            if (formats.isNotEmpty()) {
                targetFormats(
                    *formats.toTypedArray(),
                )
            }
            packageName = "Ani"
            description = project.description
            vendor = "Him188"

            val projectVersion = project.version.toString() // 3.0.0-beta22
            macOS {
                dockName = "Animeko"
                pkgPackageVersion = projectVersion
                pkgPackageBuildVersion = projectVersion
                setDockNameSameAsPackageName = false
                // 写入 Info.plist 的 LSMinimumSystemVersion. 打包的 mpv runtime 中有库强链接 macOS 13.3 才有的
                // libc++ 符号 (libplacebo 的浮点 std::to_chars, libshaderc 的 __libcpp_verbose_abort), 更低的系统上播放器无法加载.
                minimumSystemVersion = "13.3"
                iconFile.set(file("icons/a_512x512.icns"))
//                iconFile.set(project(":app:shared").projectDir.resolve("androidRes/mipmap-xxxhdpi/a.png"))
                infoPlist {
                    extraKeysRawXml = macOSExtraPlistKeys
                }
            }
            windows {
                this.upgradeUuid = UUID.randomUUID().toString()
                iconFile.set(file("icons/a_1024x1024_rounded.ico"))
            }
            linux {
                shortcut = true
                packageName = "animeko"
//                packageVersion = properties["package.version"].toString()
//                debPackageVersion = properties["package.version"].toString()
//                iconFile.set(file("icons/a_1024x1024_rounded.ico"))
            }

            // adding copyright causes package to fail.
//            copyright = """
//                    Ani
//                    Copyright (C) 2022-2024 Him188
//
//                    This program is free software: you can redistribute it and/or modify
//                    it under the terms of the GNU General Public License as published by
//                    the Free Software Foundation, either version 3 of the License, or
//                    (at your option) any later version.
//
//                    This program is distributed in the hope that it will be useful,
//                    but WITHOUT ANY WARRANTY; without even the implied warranty of
//                    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
//                    GNU General Public License for more details.
//
//                    You should have received a copy of the GNU General Public License
//                    along with this program.  If not, see <https://www.gnu.org/licenses/>.
//            """.trimIndent()
            licenseFile.set(layout.settingsDirectory.file("LICENSE.txt"))
            packageVersion = providers.gradleProperty("package.version").get()
        }

        if (getLocalProperty("ani.desktop.proguard")?.toBooleanStrict() != false) {
            buildTypes.release.proguard {
                isEnabled.set(true)
                // 7.9.1 起 (proguard-core 9.3.2 + kotlin-metadata-jvm 2.3.0) 才能读 Kotlin 2.4 metadata.
                version = "7.9.1"
                // 不做优化, 只裁剪. ProGuard 7.9.1 与 7.10.0 (proguard-core 9.3.2 / 9.4.1) 优化 max_locals 超过 64
                // 且含 long 局部变量的方法时会生成错误的 StackMapTable, 类加载时抛出 VerifyError.
                // Compose Material 3 1.13 有 88 个这样的方法 (例如 ListItemKt.InteractiveListItem), 用到哪个就坏哪个.
                // 关闭优化后安装包大约增加 3 MiB. 输出由 verifyReleaseJars 校验.
                optimize.set(false)
                obfuscate.set(false)
                this.configurationFiles.from(project(":app:shared").sharedAndroidProguardRules())
                this.configurationFiles.from(file("proguard-desktop.pro"))
            }
        }
    }
}

// ProGuard 的输出可能无法通过 JVM 字节码校验 (见上面 optimize 的说明), 而增量更新的 SHA-256 与 macOS 签名都是对输出计算的,
// 坏的类会原样发到用户那里, 加载时才抛出 VerifyError. 每次 proguardReleaseJars 之后用打包的运行时校验全部类, 失败则构建失败.
afterEvaluate {
    val proguardReleaseJars = tasks.findByName("proguardReleaseJars") as AbstractProguardTask? ?: return@afterEvaluate
    val javaHome = proguardReleaseJars.javaHome
    val jarsDir = proguardReleaseJars.destinationDir
    val verifier = layout.projectDirectory.file("bytecode-verifier/VerifyBytecode.java")
    val marker = layout.buildDirectory.file("bytecode-verifier/verified")
    val isWindows = getOs() == Os.Windows
    val verifyReleaseJars = tasks.register<Exec>("verifyReleaseJars") {
        description = "Loads every class produced by proguardReleaseJars with -Xverify:all and fails on invalid bytecode"
        inputs.dir(jarsDir)
        inputs.file(verifier)
        inputs.property("javaHome", javaHome)
        outputs.file(marker)
        argumentProviders.add(CommandLineArgumentProvider {
            listOf("-Xverify:all", verifier.asFile.absolutePath, jarsDir.get().asFile.absolutePath)
        })
        doFirst {
            executable = File(javaHome.get(), if (isWindows) "bin/java.exe" else "bin/java").absolutePath
        }
        doLast {
            marker.get().asFile.writeText("ok")
        }
    }
    proguardReleaseJars.finalizedBy(verifyReleaseJars)
}

afterEvaluate {
    val os = getOs()
    when (os) {
        Os.Windows -> {
            // 每个 build type 有自己的 jlink 任务 (createRuntimeImage, createReleaseRuntimeImage),
            // 各自产出一份运行时镜像, 每一份都要带上 JCEF 的文件.
            tasks.withType(AbstractJLinkTask::class).configureEach {
                val dirsNames = listOf(
                    // From your (JBR's) Java Home to Packed Java Home 
                    "bin/jcef_helper.exe" to "bin/jcef_helper.exe",
                    "bin/icudtl.dat" to "bin/icudtl.dat",
                    "bin/chrome_100_percent.pak" to "bin/chrome_100_percent.pak",
                    "bin/chrome_200_percent.pak" to "bin/chrome_200_percent.pak",
                    "bin/resources.pak" to "bin/resources.pak",
                    "bin/v8_context_snapshot.bin" to "bin/v8_context_snapshot.bin",
                )
                val optionalJcefRuntimeFiles = setOf(
                    "bin/chrome_100_percent.pak",
                    "bin/chrome_200_percent.pak",
                    "bin/resources.pak",
                )

                dirsNames.forEach { (sourcePath, destPath) ->
                    val source = File(javaHome.get()).resolve(sourcePath)
                    if (sourcePath in optionalJcefRuntimeFiles && !source.exists()) {
                        logger.info("Skipped missing optional JCEF runtime file $source")
                        return@forEach
                    }
                    inputs.file(source)
                    val dest = destinationDir.file(destPath)
                    outputs.file(dest)
                    doLast("copy $sourcePath") {
                        source.copyTo(dest.get().asFile)
                        logger.info("Copied $source to $dest")
                    }
                }

                // Copy JCEF locales directory
                val localesSource = File(javaHome.get()).resolve("bin/locales")
                val localesDest = destinationDir.dir("bin/locales")
                if (localesSource.exists()) {
                    inputs.dir(localesSource)
                    outputs.dir(localesDest)
                    doLast("copy locales") {
                        localesSource.copyRecursively(localesDest.get().asFile, overwrite = true)
                        logger.info("Copied $localesSource to $localesDest")
                    }
                }
            }
        }

        Os.MacOS -> {
            // JCEF needs the JBR's Contents/Frameworks (CEF framework + helpers) next to the packed
            // runtime's Home; jpackage only copies Home, so the app crashes at JCEF init without this.
            // The *Impl tasks are the jpackage tasks that produce the app image, see below.
            listOf("createDistributableImpl", "createReleaseDistributableImpl").forEach { taskName ->
                tasks.named(taskName, AbstractJPackageTask::class) {
                    val dirsNames = listOf(
                        // From your (JBR's) Java Home to Packed Java Home
                        "../Frameworks" to "Contents/runtime/Contents",
                    )

                    dirsNames.forEach { (sourcePath, destPath) ->
                        val source = File(javaHome.get()).resolve(sourcePath).normalize()
                        inputs.dir(source)
                        doLast("copy $sourcePath") {
                            val appBundle =
                                destinationDir.get().asFile.walk().find { it.name.endsWith(".app") && it.isDirectory }
                            var dest = appBundle?.resolve(destPath)?.normalize()
                                ?: throw GradleException("Cannot find .app bundle in $appBundle")
                            ProcessBuilder().run {
                                command("cp", "-r", source.absolutePath, dest.absolutePath)
                                inheritIO()
                                start()
                            }.waitFor().let {
                                if (it != 0) {
                                    throw GradleException("Failed to copy $sourcePath")
                                }
                            }
                            logger.info("Copied $source to $dest")
                        }
                    }
                }
            }
        }

        Os.Linux -> {}
        Os.Unknown -> {}
    }
}

val macOSExtraPlistKeys: String
    get() = """
        <key>CFBundleURLTypes</key>
        <array>
            <dict>
                <key>CFBundleURLName</key>
                <string>me.him188.ani</string>
                <key>CFBundleURLSchemes</key>
                <array>
                    <string>ani</string>
                </array>
            </dict>
        </array>
        <key>NSLocalNetworkUsageDescription</key>
        <string>Animeko uses the local network to find TVs and cast videos to them.</string>
    """.trimIndent()

// workaround for CMP resources bug
tasks.withType(KotlinCompilationTask::class) {
    mustRunAfter("generateComposeResClass")
}

//kotlin.sourceSets.main.get().resources.srcDir(project(":common").projectDir.resolve("src/androidMain/res/raw"))
// `createReleaseDistributable` 只是一个聚合任务: 它依赖真正运行 jpackage 生成 app image 的
// `createReleaseDistributableImpl`, 并把后者的输出目录作为自己的输出.
// 后处理挂在 Impl 任务上, 成为生成 app image 的一部分, 这样所有消费 app image 的任务
// (createReleaseDistributable, 安装包, runReleaseDistributable, AOT 归档) 拿到的都是处理后的结果.
afterEvaluate {
    tasks.named("createReleaseDistributableImpl", AbstractJPackageTask::class) {
        doLast {
            unpackComposeDesktopNativeLibraries()
            reconstructLinuxSolink()
            isolateLinuxBundledLibraries()
            restoreLinuxRuntimeExecutables()
            linkLinuxLauncherToCef()
            // 上面的步骤会重打包 jar.
            normalizeJarsForReproducibility()
            // zip 发布包不保存符号链接, 签名之前把它们换成普通文件.
            replaceMacAppSymbolicLinksWithCopies()
            // 必须最后执行: 前面的步骤 (包括另一个 afterEvaluate 里复制 CEF) 都会改动已签名的 .app.
            signMacAppBundleAdHoc()
        }
    }
}

// 自动更新端到端测试: 以打包好的应用为旧版本, 对着本机 mock 的更新服务器走一遍检查、下载、安装、重启.
// 场景和核对项见 tools/desktop-update-e2e 的 DesktopUpdateE2e. CI 的 Verify job 以独立 jar 对下载的产物跑;
// 本地: ./gradlew :app:desktop:updateE2eTest [-Pani.updateE2e.scenario=delta]
if (getOs() == Os.Windows || getOs() == Os.MacOS) {
    val desktopUpdateE2e: Configuration by configurations.creating
    dependencies {
        desktopUpdateE2e(project(":tools:desktop-update-e2e"))
    }
    tasks.register("updateE2eTest", JavaExec::class) {
        group = "verification"
        description = "Runs the packaged app through mocked auto updates"
        dependsOn("createReleaseDistributable")
        classpath = desktopUpdateE2e
        mainClass.set("me.him188.ani.tools.updatee2e.MainKt")
        val packagedApp = layout.buildDirectory.dir("compose/binaries/main-release/app")
        val workDir = layout.buildDirectory.dir("update-e2e")
        val scenario = providers.gradleProperty("ani.updateE2e.scenario")
        argumentProviders.add {
            buildList {
                add("--app")
                add(packagedApp.get().asFile.absolutePath)
                add("--work-dir")
                add(workDir.get().asFile.absolutePath)
                scenario.orNull?.let {
                    add("--scenario")
                    add(it)
                }
            }
        }
    }
}

idea {
    module {
        excludeDirs.add(file("appResources/macos-arm64/lib"))
        excludeDirs.add(file("appResources/macos-arm64/plugins"))
        excludeDirs.add(file("appResources/windows-x64/lib"))
        excludeDirs.add(file("test-sandbox"))
    }
}

tasks.withType<ComposeHotRun> {
    configureDevProperties()
    // Compose 的 run/runRelease 任务会自动带上 compose.application.resources.dir, 热重载任务不会,
    // 而 AniDesktop.main 启动时无条件读它 (File(System.getProperty(...))), 缺失就是 NPE.
    // 取值与 Compose 的 run 任务一致; dev 运行里它只影响打包形态下的 native 库/着色器定位.
    val prepareAppResources = tasks.named<Sync>("prepareAppResources")
    dependsOn(prepareAppResources)
    // 必须在这里解析成具体路径: 热重载的参数文件不会解析 Provider, 会把 provider.toString() 写进去
    systemProperty("compose.application.resources.dir", prepareAppResources.get().destinationDir.absolutePath)
}

afterEvaluate {
    tasks.named("run", JavaExec::class) {
        configureDevProperties()
    }
}

fun JavaExec.configureDevProperties() {
    // Override to run scratch mains (e.g. FullscreenTest): ./gradlew :app:desktop:run -Pani.desktop.mainClass=...
    mainClass.set(
        providers.gradleProperty("ani.desktop.mainClass").getOrElse("me.him188.ani.app.desktop.AniDesktop"),
    )
    this.jvmArgs(
//        "-XX:+UseZGC", // this may crash the VM
        "-Xmx512m",
        "-XX:+EnableDynamicAgentLoading",
    )
    systemProperty("org.slf4j.simpleLogger.defaultLogLevel", "TRACE")
    systemProperty("kotlinx.coroutines.debug", "on")
    systemProperty("ani.debug", "true")
    // Windows 原生触摸事件日志: ./gradlew :app:desktop:run -Pani.windows.nativeTouch.debug=true
    systemProperty(
        "ani.windows.nativeTouch.debug",
        providers.gradleProperty("ani.windows.nativeTouch.debug").getOrElse("false"),
    )
    // mediamp composite 开发: 从本地目录加载 mpv JNI wrapper (配合 mediamp 的 compileJniDevMacos)
    getLocalProperty("ani.build.mediamp.mpv.devNativeDir")?.let {
        systemProperty("mediamp.mpv.dev.native.dir", it)
    }
    // MpvVerify 无头自测: ./gradlew :app:desktop:run -Pani.desktop.mainClass=...MpvVerifyKt -Pani.mpv.selftest=true
    systemProperty("ani.mpv.selftest", providers.gradleProperty("ani.mpv.selftest").getOrElse("false"))
    workingDir(file("test-sandbox"))
}
