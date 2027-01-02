#!/usr/bin/env kotlin

/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

// 也可以在 IDE 里右键 Run

@file:CompilerOptions("-Xmulti-dollar-interpolation", "-Xdont-warn-on-error-suppression")
@file:Suppress("UNSUPPORTED_FEATURE", "UNSUPPORTED", "UNSUPPORTED_ARRAY_LITERAL_OUTSIDE_OF_ANNOTATION")

@file:Repository("https://repo.maven.apache.org/maven2/")
@file:DependsOn("io.github.typesafegithub:github-workflows-kt:3.0.1")
@file:Repository("https://bindings.krzeminski.it")

// Build
@file:DependsOn("actions:checkout:v4")
@file:DependsOn("gmitch215:setup-java:6d2c5e1f82f180ae79f799f0ed6e3e5efb4e664d")
@file:DependsOn("org.jetbrains:annotations:23.0.0")
@file:DependsOn("actions:github-script:v7")
@file:DependsOn("gradle:actions__setup-gradle:v3")
@file:DependsOn("actions:upload-artifact:v4")
@file:DependsOn("actions:download-artifact:v4")
@file:DependsOn("reactivecircus:android-emulator-runner:v2.35.0")
@file:DependsOn("jlumbroso:free-disk-space:v1.3.1")

// Release
@file:DependsOn("dawidd6:action-get-tag:v1")
@file:DependsOn("bhowell2:github-substring-action:v1.0.0")
@file:DependsOn("softprops:action-gh-release:v1")
@file:DependsOn("snow-actions:qrcode:v1.0.0")

import Secrets.APPLE_DEVELOPER_TEAM_ID
import Secrets.APPLE_DISTRIBUTION_PRIVATE_KEY_PFX
import Secrets.APPLE_DISTRIBUTION_PRIVATE_KEY_PFX_IMPORT_PWD
import Secrets.APPSTORE_API_KEY_ID
import Secrets.APPSTORE_API_PRIVATE_KEY
import Secrets.APPSTORE_ISSUER_ID
import Secrets.APPSTORE_PROVISIONING_PROFILE
import Secrets.AWS_ACCESS_KEY_ID
import Secrets.AWS_BASEURL
import Secrets.AWS_BUCKET
import Secrets.AWS_REGION
import Secrets.AWS_SECRET_ACCESS_KEY
import Secrets.DANDANPLAY_APP_ID
import Secrets.DANDANPLAY_APP_SECRET
import Secrets.FIREBASE_GA_API_SECRET
import Secrets.FIREBASE_GA_APP_ID
import Secrets.GITHUB_REPOSITORY
import Secrets.GOOGLE_SERVICES_JSON
import Secrets.OPENAI_API_KEY
import Secrets.SENTRY_DSN
import Secrets.SIGNING_RELEASE_KEYALIAS
import Secrets.SIGNING_RELEASE_KEYPASSWORD
import Secrets.SIGNING_RELEASE_STOREFILE
import Secrets.SIGNING_RELEASE_STOREPASSWORD
import io.github.typesafegithub.workflows.actions.actions.Checkout
import io.github.typesafegithub.workflows.actions.actions.DownloadArtifact
import io.github.typesafegithub.workflows.actions.actions.GithubScript
import io.github.typesafegithub.workflows.actions.actions.UploadArtifact
import io.github.typesafegithub.workflows.actions.bhowell2.GithubSubstringAction_Untyped
import io.github.typesafegithub.workflows.actions.dawidd6.ActionGetTag_Untyped
import io.github.typesafegithub.workflows.actions.gmitch215.SetupJava_Untyped
import io.github.typesafegithub.workflows.actions.gradle.ActionsSetupGradle
import io.github.typesafegithub.workflows.actions.jlumbroso.FreeDiskSpace_Untyped
import io.github.typesafegithub.workflows.actions.reactivecircus.AndroidEmulatorRunner
import io.github.typesafegithub.workflows.actions.snowactions.Qrcode_Untyped
import io.github.typesafegithub.workflows.actions.softprops.ActionGhRelease
import io.github.typesafegithub.workflows.domain.AbstractResult
import io.github.typesafegithub.workflows.domain.ActionStep
import io.github.typesafegithub.workflows.domain.CommandStep
import io.github.typesafegithub.workflows.domain.Concurrency
import io.github.typesafegithub.workflows.domain.Job
import io.github.typesafegithub.workflows.domain.JobOutputs
import io.github.typesafegithub.workflows.domain.Mode
import io.github.typesafegithub.workflows.domain.Permission
import io.github.typesafegithub.workflows.domain.RunnerType
import io.github.typesafegithub.workflows.domain.Shell
import io.github.typesafegithub.workflows.domain.actions.Action
import io.github.typesafegithub.workflows.domain.actions.CustomAction
import io.github.typesafegithub.workflows.domain.triggers.PullRequest
import io.github.typesafegithub.workflows.domain.triggers.Push
import io.github.typesafegithub.workflows.domain.triggers.WorkflowDispatch
import io.github.typesafegithub.workflows.dsl.JobBuilder
import io.github.typesafegithub.workflows.dsl.WorkflowBuilder
import io.github.typesafegithub.workflows.dsl.expressions.contexts.GitHubContext
import io.github.typesafegithub.workflows.dsl.expressions.contexts.SecretsContext
import io.github.typesafegithub.workflows.dsl.expressions.expr
import io.github.typesafegithub.workflows.dsl.workflow
import io.github.typesafegithub.workflows.yaml.ConsistencyCheckJobConfig
import kotlinx.serialization.Contextual
import org.intellij.lang.annotations.Language

check(KotlinVersion.CURRENT.isAtLeast(2, 0, 0)) {
    "This script requires Kotlin 2.0.0 or later"
}

enum class OS {
    WINDOWS,
    UBUNTU,
    MACOS;

    override fun toString(): String = name.lowercase()
}

enum class Arch {
    X64,
    AARCH64;

    override fun toString(): String = name.lowercase()
}

//enum class AndroidArch(
//    val id: String,
//) {
//    ARM64_V8A("arm64-v8a"),
//    X86_64("x86_64"),
//    ARMEABI_V7A("armeabi-v7a"),
//    UNIVERSAL("universal"),
//    ;
//}

object AndroidArch {
    const val ARM64_V8A = "arm64-v8a"
    const val X86_64 = "x86_64"
    const val ARMEABI_V7A = "armeabi-v7a"
    const val UNIVERSAL = "universal"

    val entriesWithoutUniversal = listOf(ARM64_V8A, X86_64, ARMEABI_V7A)
    val entriesWithUniversal = entriesWithoutUniversal + UNIVERSAL
}

// Build 和 Release 共享这个
// Configuration for a Runner
data class MatrixInstance(
    // 定义属性为 val, 就会生成到 yml 的 `matrix` 里.

    /**
     * 用于 matrix 的 id
     */
    val runner: Runner,
    /**
     * 显示的名字, 不能变更, 否则会导致 PR Rules 失效
     */
    val name: String = runner.name,
    /**
     * GitHub Actions 的规范名称, e.g. `ubuntu-20.04`, `windows-2019`.
     */
    val runsOn: Set<String> = runner.labels,

    /**
     * 只在脚本内部判断 OS 使用, 不影响 github 调度机器
     * @see OS
     */
    val os: OS = runner.os,
    /**
     * 只在脚本内部判断 OS 使用, 不影响 github 调度机器
     * @see Arch
     */
    val arch: Arch = runner.arch,

    /**
     * `false` = GitHub Actions 的免费机器
     */
    val selfHosted: Boolean = runner is Runner.SelfHosted,
    /**
     * 有一台机器是 true 就行
     */
    val uploadApk: Boolean,
    val runAndroidInstrumentedTests: Boolean = uploadApk,
    val uploadIpa: Boolean = false,
    /**
     * Compose for Desktop 的 resource 标识符, e.g. `windows-x64`
     */
    val composeResourceTriple: String,
    val runTests: Boolean = true,
    /**
     * 运行 build-logic 自己的测试. 它们与平台无关, Build workflow 里恰好一台机器是 true.
     */
    val runBuildLogicTests: Boolean = false,
    /**
     * 每种机器必须至少有一个是 true, 否则 release 时传不全
     */
    val uploadDesktopInstallers: Boolean = true,
    /**
     * 追加到所有 Gradle 命令的参数. 无需 quote
     */
    val extraGradleArgs: List<String> = emptyList(),
    /**
     * Self hosted 机器已经配好了环境, 无需安装
     */
    val installNativeDeps: Boolean = !selfHosted,
    val enableIos: Boolean = false,
    val buildIosFramework: Boolean = false,
    val buildAllAndroidAbis: Boolean = true,

    // Gradle command line args
    val gradleHeap: String = "4g",
    val kotlinCompilerHeap: String = "4g",
    /**
     * 在 Gradle daemon 进程内运行 Kotlin 编译器, 不另起 Kotlin daemon. 编译器与 Gradle 共用 [gradleHeap],
     * [kotlinCompilerHeap] 不起作用.
     */
    val kotlinCompilerInProcess: Boolean = false,
    /**
     * 只能在内存比较大的时候用.
     */
    private val gradleParallel: Boolean = selfHosted,
) {
    val androidAbis: String =
        if (buildAllAndroidAbis) {
            "all"
        } else {
            extraGradleArgs.first { it.startsWith("-P$ANI_ANDROID_ABIS=") }.substringAfter("=")
        }

    private val commandLineExtraGradleArgs = extraGradleArgs.filterNot {
        it.startsWith("-P$ANI_ANDROID_ABIS=") ||
                it.startsWith("-P$ANI_ENABLE_IOS=") ||
                it.startsWith("-P$ANI_BUILD_FRAMEWORK=")
    }

    @Suppress("unused")
    val gradleArgs: String = gradleArgsWith(gradleHeap, kotlinCompilerHeap)

    /**
     * 与 [gradleArgs] 相同, 但可以指定堆大小. 例如在模拟器旁边跑测试时给 Gradle 更小的堆.
     */
    fun gradleArgsWith(gradleHeap: String, kotlinCompilerHeap: String): String = buildList {

        /**
         * Windows 上必须 quote, Unix 上 quote 或不 quote 都行. 所以我们统一 quote.
         */
        fun quote(s: String): String {
            if (s.startsWith("\"")) {
                return s  // already quoted
            }
            return "\"$s\""
        }

        add(quote("--scan"))
        add(quote("-Porg.gradle.daemon.idletimeout=60000"))
        add(quote("-Dfile.encoding=UTF-8"))

        // These native build settings are for the x64-only anitorrent runtime;
        // WOA64 disables anitorrent.
        if (os == OS.WINDOWS && arch == Arch.X64) {
            add(quote("-DCMAKE_TOOLCHAIN_FILE=C:/vcpkg/scripts/buildsystems/vcpkg.cmake"))
            add(quote("-DBoost_INCLUDE_DIR=C:/vcpkg/installed/x64-windows/include"))
        }

        if (kotlinCompilerInProcess) {
            add(quote("-Dorg.gradle.jvmargs=-Xmx${gradleHeap}"))
            add(quote("-Pkotlin.compiler.execution.strategy=in-process"))
        } else {
            add(quote("-Dorg.gradle.jvmargs=-Xmx${gradleHeap} -Dkotlin.daemon.jvm.options=-Xmx${kotlinCompilerHeap}"))
            add(quote("-Dkotlin.daemon.jvm.options=-Xmx${kotlinCompilerHeap}"))
        }

        if (gradleParallel) {
            add(quote("--parallel"))
        }

        commandLineExtraGradleArgs.forEach {
            add(quote(it))
        }
    }.joinToString(" ")

    init {
        if (buildAllAndroidAbis) {
            require(extraGradleArgs.none { it.startsWith("-P$ANI_ANDROID_ABIS=") }) {
                "You must not set `-P${ANI_ANDROID_ABIS}` manually when you want to build all Android ABIs"
            }
        } else {
            require(extraGradleArgs.any { it.startsWith("-P$ANI_ANDROID_ABIS=") }) {
                "You must set `-P${ANI_ANDROID_ABIS}` when you don't want to build all Android ABIs"
            }
        }
        require(extraGradleArgs.none { it.startsWith("-P$ANI_ENABLE_IOS=") }) {
            "Use `enableIos` instead of setting `-P${ANI_ENABLE_IOS}` manually"
        }
        require(extraGradleArgs.none { it.startsWith("-P$ANI_BUILD_FRAMEWORK=") }) {
            "Use `buildIosFramework` instead of setting `-P${ANI_BUILD_FRAMEWORK}` manually"
        }
        require(!buildIosFramework || enableIos) {
            "`buildIosFramework` requires `enableIos = true`"
        }
    }
}

@Suppress("PropertyName")
val ANI_ANDROID_ABIS = "ani.android.abis"

@Suppress("PropertyName")
val ANI_ENABLE_IOS = "ani.enable.ios"

/**
 * 含 Android TV 界面的模块, 与 settings.gradle.kts 中的 `-tv` 模块一致.
 * 它们的 instrumented test 只在 Android TV 系统镜像上运行.
 */
val androidTvModules = listOf(
    ":app:shared:tv",
    ":app:shared:ui-foundation-tv",
    ":app:shared:ui-settings-tv",
    ":app:shared:ui-subject-tv",
    ":app:shared:ui-exploration-tv",
    ":app:shared:ui-onboarding-tv",
    ":app:shared:ui-episode-tv",
    ":app:shared:ui-watchtogether-tv",
)

@Suppress("PropertyName")
val ANI_BUILD_FRAMEWORK = "ani.build.framework"

sealed class Runner(
    val id: String,
    val name: String,
    val os: OS,
    val arch: Arch,
    // GitHub Actions labels, e.g. `windows-2019`, `macos-13`, `self-hosted`, `Windows`, `X64`
    val labels: Set<String>,
) {
    // Intermediate sealed classes
    sealed class GithubHosted(
        id: String,
        displayName: String,
        os: OS,
        arch: Arch,
        labels: Set<String>
    ) : Runner(id, displayName, os, arch, labels)

    sealed class SelfHosted(
        id: String,
        displayName: String,
        os: OS,
        arch: Arch,
        labels: Set<String>
    ) : Runner(id, displayName, os, arch, labels)

    // Objects under GithubHosted
    object GithubWindowsServer2025 : GithubHosted(
        id = "github-windows-2025",
        displayName = "Windows Server 2025 x86_64 (GitHub)",
        os = OS.WINDOWS,
        arch = Arch.X64,
        labels = setOf("windows-2025"),
    )

    object GithubWindowsServer2022 : GithubHosted(
        id = "github-windows-2022",
        displayName = "Windows Server 2022 x86_64 (GitHub)",
        os = OS.WINDOWS,
        arch = Arch.X64,
        labels = setOf("windows-2022"),
    )

    object GithubWindows11Arm64 : GithubHosted(
        id = "github-windows-11-arm64",
        displayName = "Windows 11 AArch64 (GitHub)",
        os = OS.WINDOWS,
        arch = Arch.AARCH64,
        labels = setOf("windows-11-arm"),
    )

    object GithubMacOS15AppleSilicon : GithubHosted(
        id = "github-macos-15-apple",
        displayName = "macOS 15 AArch64 (GitHub)",
        os = OS.MACOS,
        arch = Arch.AARCH64,
        labels = setOf("macos-15"),
    )

    object GithubMacOS26 : GithubHosted(
        id = "github-macos-26",
        displayName = "macOS 26 AArch64 (GitHub)",
        os = OS.MACOS,
        arch = Arch.AARCH64,
        labels = setOf("macos-26"),
    )

    object GithubUbuntu2404 : GithubHosted(
        id = "github-ubuntu-2404",
        displayName = "Ubuntu 24.04 x86_64 (GitHub)",
        os = OS.UBUNTU,
        arch = Arch.X64,
        labels = setOf("ubuntu-24.04"),
    )

    // Objects under SelfHosted
    object SelfHostedWindows10 : SelfHosted(
        id = "self-hosted-windows-10",
        displayName = "Windows 10 x86_64 (Self-Hosted)",
        os = OS.WINDOWS,
        arch = Arch.X64,
        labels = setOf("self-hosted", "Windows", "X64"),
    )

    object SelfHostedMacOS15 : SelfHosted(
        id = "self-hosted-macos-15",
        displayName = "macOS 15 AArch64 (Self-Hosted)",
        os = OS.MACOS,
        arch = Arch.AARCH64,
        labels = setOf("self-hosted", "macOS", "ARM64"),
    )

//    companion object {
//        val entries: List<Runner> = listOf(
//            GithubWindowsServer2019,
//            GithubWindowsServer2022,
//            GithubMacOS13,
//            GithubMacOS14,
//            GithubUbuntu2404,
//            SelfHostedWindows10,
//            SelfHostedMacOS15,
//        )
//    }

    override fun toString(): String = id
}

val Runner.isSelfHosted: Boolean
    get() = this is Runner.SelfHosted

// Machines for Build and Release
lateinit var buildMatrixInstances: List<MatrixInstance>
lateinit var releaseMatrixInstances: List<MatrixInstance>

run {
    val selfWin10 = MatrixInstance(
        runner = Runner.SelfHostedWindows10,
        uploadApk = false,
        composeResourceTriple = "windows-x64",
        uploadDesktopInstallers = false,
        extraGradleArgs = listOf(
            "-P$ANI_ANDROID_ABIS=x86_64",
        ),
        buildAllAndroidAbis = false, // 只有 win server 2019 构建的包才能正常使用 anitorrent
        gradleHeap = "6g",
        kotlinCompilerHeap = "6g",
    )
    val ghWin = MatrixInstance(
        runner = Runner.GithubWindowsServer2022,
        name = "Windows Server 2019 x86_64",
        uploadApk = false,
        composeResourceTriple = "windows-x64",
        uploadDesktopInstallers = true,
        extraGradleArgs = listOf(
            "-P$ANI_ANDROID_ABIS=x86_64",
        ),
        buildAllAndroidAbis = false,
        gradleHeap = "4g",
        gradleParallel = true,
    )
    val ghWinArm64 = MatrixInstance(
        runner = Runner.GithubWindows11Arm64,
        uploadApk = false,
        composeResourceTriple = "windows-arm64",
        uploadDesktopInstallers = true,
        extraGradleArgs = listOf(
            "-P$ANI_ANDROID_ABIS=arm64-v8a",
            "--no-configuration-cache", // WOA64: Gradle fails storing KotlinCompile state on windows-11-arm.
        ),
        buildAllAndroidAbis = false,
        gradleHeap = "4g",
        gradleParallel = true,
    )
    val ghUbuntu2404 = MatrixInstance(
        runner = Runner.GithubUbuntu2404,
        uploadApk = true,
        runAndroidInstrumentedTests = true,
        composeResourceTriple = "linux-x64",
        runTests = true,
        runBuildLogicTests = true,
        uploadDesktopInstallers = true,
        extraGradleArgs = listOf(
        ),
        buildAllAndroidAbis = true,
        // 机器只有 16 GB 内存, 构建用到的内存必须全部放得进去: 内存耗尽或者开始换页时 runner 会失联,
        // job 以 "The hosted runner lost communication with the server" 失败, 连日志都没有.
        // Gradle daemon 的常驻内存比堆上限多 3 到 4 GB. 单独的 Kotlin daemon 即使空闲也占着自己的堆,
        // build-logic 的编译器版本不同还会再起一个, 所以让编译器在 Gradle 进程内运行, 共用一个堆.
        gradleHeap = "8g",
        kotlinCompilerInProcess = true,
    )
    val ghMac15AppleSilicon = MatrixInstance(
        // upload macos aarch64 dmg, see #1479
        runner = Runner.GithubMacOS15AppleSilicon,
        uploadApk = false,
        runTests = false,
        runAndroidInstrumentedTests = false,
        composeResourceTriple = "macos-aarch64",
        uploadDesktopInstallers = true,
        enableIos = true,
        extraGradleArgs = listOf(
            "-P$ANI_ANDROID_ABIS=arm64-v8a",
        ),
        buildIosFramework = false,
        buildAllAndroidAbis = false,
        gradleHeap = "4g",
        kotlinCompilerHeap = "4g",
    )
    val selfMac15 = MatrixInstance(
        runner = Runner.SelfHostedMacOS15,
        uploadApk = false, // upload arm64-v8a once finished
        runAndroidInstrumentedTests = false,
        composeResourceTriple = "macos-arm64",
        uploadDesktopInstallers = false,
        enableIos = true,
        extraGradleArgs = listOf(
            "-P$ANI_ANDROID_ABIS=arm64-v8a",
        ),
        buildAllAndroidAbis = false,
        uploadIpa = true,
        buildIosFramework = true,
        // Kotlin ios linking needs A LOT OF memory. 12GB + 16GB is proven to work fine. 8GB + 16GB does not work.
        gradleHeap = "12g",
        kotlinCompilerHeap = "20g",
        gradleParallel = true,
    )

    buildMatrixInstances = listOf(
//        selfWin10,
        ghWin,
        ghWinArm64,
        ghUbuntu2404,
        selfMac15.copy(
            // 即使自己机器上传的 dmg 安装时会有问题 (#1479), 也在 build 时使用它, 避免使用太多 GitHub 机器占用并行.
            // 发版时还是使用 GitHub
            uploadDesktopInstallers = true,
            runAndroidInstrumentedTests = true,
        ),
    )
    check(buildMatrixInstances.count { it.runBuildLogicTests } == 1) {
        "Exactly one build machine must run the build-logic tests"
    }

    releaseMatrixInstances = listOf(
        ghWin, // win installer
        ghWinArm64, // win ARM64 portable
        selfMac15.copy(
            buildAllAndroidAbis = true,
            uploadApk = false,
            uploadDesktopInstallers = false,
            extraGradleArgs = selfMac15.extraGradleArgs.filterNot { it.startsWith("-P$ANI_ANDROID_ABIS=") },
        ), // android apks
        ghMac15AppleSilicon, // macos AArch64 installer
        ghUbuntu2404, // linux app image + Android APKs
    )
}


class BuildJobOutputs : JobOutputs() {
}

fun getBuildJobBody(matrix: MatrixInstance): JobBuilder<BuildJobOutputs>.() -> Unit = {
    uses(action = Checkout(submodules_Untyped = "recursive"))

    with(WithMatrix(matrix)) {
        freeSpace()
        installEarlyOom()
        deleteLocalProperties()
        writeLocalProperties()
        setupAndroidSdkForWindowsArm64()
        installJbr25()
        chmod777()
        setupGradle()

        runGradle(
            name = "Update dev version name",
            tasks = arrayOf("updateDevVersionNameFromGit", "\"--no-configuration-cache\""),
        )

        val prepareSigningKey = prepareSigningKey()
        prepareGoogleServicesJson()
        compileAndAssemble()
        prepareSigningKey?.let {
            buildAndroidApk(it)
        }
        if (matrix.uploadIpa) {
            prepareIosBuild()
            buildIosIpaDebug()
            // Don't upload Release - it takes 30 mins
            // buildIosIpaRelease()
        }
        packageDesktopAndUpload()
        uploadUpdateE2eRunner()

        if (!matrix.isUbuntu) {
            gradleCheck() // save time
        }
        buildLogicTest()
        // Instrumented test 在单独的 job 中运行, 见 addAndroidInstrumentedTestJobs.

        cleanupTempFiles()
    }
}

/**
 * 运行 instrumented test 的一种模拟器.
 *
 * @param label 区分本次运行的后缀, 例如 `api=30, arch=x86_64`.
 * @param artifactSuffix 测试报告 artifact 名与 logcat 文件名中区分本次运行的后缀, 只能含 artifact 名允许的字符.
 * @param modules 在这种模拟器上测试的模块, `null` 即除 [excludedModules] 外的全部模块.
 */
class AndroidEmulator(
    val label: String,
    val artifactSuffix: String,
    val apiLevel: Int,
    val arch: AndroidEmulatorRunner.Arch,
    val target: AndroidEmulatorRunner.Target,
    val profile: String,
    val modules: List<String>? = null,
    val excludedModules: List<String> = emptyList(),
) {
    fun gradleTasks(task: String): List<String> =
        modules?.map { "$it:$task" } ?: (listOf(task) + excludedModules.map { "-x $it:$task" })
}

/**
 * 一个 job 编译一次测试 APK, 然后依次在 [emulators] 上运行.
 */
class AndroidInstrumentedTestJob(
    val id: String,
    val label: String,
    val emulators: List<AndroidEmulator>,
) {
    /**
     * 各模拟器测试的模块相同时只编译这些模块, 否则编译全部模块.
     */
    fun buildTasks(task: String): List<String> =
        emulators.map { it.gradleTasks(task) }.distinct().singleOrNull() ?: listOf(task)
}

/**
 * 每个 job 都要下载依赖、编译测试 APK, 在 GitHub 托管的机器上约 20 分钟, 所以同一类机器上的模拟器共用 job.
 *
 * - GitHub 托管的 Ubuntu x86_64 机器: 手机镜像与 TV 镜像各一个 job, 与构建 job 并行.
 * - 自托管的 Apple Silicon Mac: arm64-v8a 镜像. GitHub 托管的 arm64 机器 (Linux 与 macOS) 不提供嵌套虚拟化,
 *   不能运行有硬件加速的 arm64 模拟器. 只有一台 Mac, 还承担所有 run 的 iOS 与 macOS 构建,
 *   因此只在 main 与 release 分支的 push 上运行, 只测 targetSdk.
 */
fun MatrixInstance.androidInstrumentedTestJobs(): List<AndroidInstrumentedTestJob> {
    if (!runAndroidInstrumentedTests) return emptyList()
    // 模拟器 ABI 与机器一致才有硬件加速, 顺带测试 anitorrent 等原生库在该 ABI 上的加载.
    val arch = when {
        isUbuntu && isX64 && !selfHosted -> AndroidEmulatorRunner.Arch.X8664
        isMacOSAArch64 && selfHosted -> AndroidEmulatorRunner.Arch.Arm64V8a
        else -> error("Android instrumented tests are not supported on ${runner.name}")
    }
    // 手机镜像跑 TV 以外的模块.
    fun phone(apiLevel: Int) = AndroidEmulator(
        label = "api=$apiLevel, arch=${arch.stringValue}",
        artifactSuffix = "api$apiLevel-${arch.stringValue}",
        apiLevel = apiLevel,
        arch = arch,
        target = AndroidEmulatorRunner.Target.Default,
        // 默认 AVD 只有 320x640, 以常见手机的 1080x1920 屏幕运行.
        profile = "pixel_2",
        excludedModules = androidTvModules,
    )
    // TV 模块只在 Android TV 系统镜像上跑: 无系统栏、无触摸, 只有遥控器按键.
    // TV 镜像只有 x86_64 与 arm64-v8a 的 API 36, 因此只跑 targetSdk 一个版本.
    val tv = AndroidEmulator(
        label = "api=36, arch=${arch.stringValue}, target=android-tv",
        artifactSuffix = "api36-${arch.stringValue}-android-tv",
        apiLevel = 36,
        arch = arch,
        target = AndroidEmulatorRunner.Target.AndroidTv,
        profile = "tv_1080p",
        modules = androidTvModules,
    )
    return if (selfHosted) {
        listOf(
            AndroidInstrumentedTestJob(
                id = "api36",
                label = "api=36, arch=${arch.stringValue}",
                emulators = listOf(phone(36), tv),
            ),
        )
    } else {
        listOf(
            // 手机镜像在 minSdk 30 和 targetSdk 两个版本上各跑一遍.
            AndroidInstrumentedTestJob(
                id = "phone",
                label = "api=30 & 36, arch=${arch.stringValue}",
                emulators = listOf(phone(30), phone(36)),
            ),
            AndroidInstrumentedTestJob(
                id = "android-tv",
                label = tv.label,
                emulators = listOf(tv),
            ),
        )
    }
}

fun WorkflowBuilder.addAndroidInstrumentedTestJobs(matrix: MatrixInstance) {
    for (testJob in matrix.androidInstrumentedTestJobs()) {
        job(
            id = "android-test_${matrix.runner.id}_${testJob.id}",
            name = "Android Instrumented Test (${testJob.label})",
            runsOn = RunnerType.Labelled(matrix.runsOn),
            permissions = mapOf(
                Permission.Actions to Mode.Write, // Upload artifacts
            ),
            `if` = if (matrix.selfHosted) expr { github.isAnimekoRepository and github.isPush } else null,
        ) {
            uses(action = Checkout(submodules_Untyped = "recursive"))
            with(WithMatrix(matrix)) {
                freeSpace()
                installEarlyOom()
                deleteLocalProperties()
                writeLocalProperties()
                installJbr25()
                chmod777()
                setupGradle()
                androidInstrumentedTest(testJob)
            }
        }
    }
}

/**
 * 安装包都以 `archive: false` 上传 (见 [uploadFileArtifact]), 下载得到的就是文件本身, artifact 名就是文件名.
 * 开发者设置的「安装 CI 构建」按这些名字找安装包, 与客户端 `DevBuildPackageSpec` 保持一致.
 */
object ArtifactNames {
    /** @param buildType `release` 或 `debug` */
    fun androidApk(arch: String, buildType: String) = "ani-android-$arch-$buildType.apk"
    fun androidTvApk(arch: String, buildType: String) = "ani-android-tv-$arch-$buildType.apk"

    /** @param buildType `release` 或 `debug` */
    fun iosIpa(buildType: String) = "ani-ios-$buildType.ipa"

    fun macosDmg(arch: Arch) = "ani-macos-${arch}.dmg"
    fun linuxAppImage(arch: Arch) = "ani-linux-${arch}.AppImage"

    /**
     * Windows 和 macOS 的 zip 发布包, 与 Release 的 zip 格式相同. Windows 直接安装它,
     * 两者都用它和 [desktopPackageManifest] 增量拼包.
     */
    fun desktopPackage(os: OS, arch: Arch) = "ani-${os}-${arch}.zip"

    /** [desktopPackage] 的增量更新清单. */
    fun desktopPackageManifest(os: OS, arch: Arch) = desktopPackage(os, arch) + ".manifest.json"

    /** 自动更新端到端测试的驱动器 jar, Verify job 下载后直接运行. */
    fun updateE2eRunner(os: OS, arch: Arch) = "ani-update-e2e-${os}-${arch}"
}

fun getVerifyJobBody(
    buildJobOutputs: BuildJobOutputs,
    runner: Runner,
): JobBuilder<JobOutputs.EMPTY>.() -> Unit = {
    uses(action = Checkout()) // not recursive

    if (!runner.isSelfHosted) {
        // We must not destroy the self-hosted runner, 
        // but we are free to remove anything from the GitHub-hosted runners

        when (runner.os to runner.arch) {
            OS.MACOS to Arch.AARCH64 -> {
                run(
                    name = "Delete libraries from system",
                    command = shell(
                        $$"""
                        sudo rm -rfv /usr/local/lib/libssl* || true
                        sudo rm -rfv /usr/local/lib/libcrypto* || true
                        sudo rm -rfv /opt/homebrew/lib/libssl* || true
                        sudo rm -rfv /opt/homebrew/lib/libcrypto* || true
                    """.trimIndent(),
                    ),
                    continueOnError = true,
                )
            }

            OS.WINDOWS to Arch.X64 -> {
                run(
                    name = "Delete libraries from system",
                    shell = Shell.PowerShell,
                    command = shell(
                        $$"""
                        Remove-Item -Path "C:\vcpkg\installed\x64-windows\lib\libssl*" -Recurse -Force -Verbose
                        Remove-Item -Path "C:\vcpkg\installed\x64-windows\lib\libcrypto*" -Recurse -Force -Verbose
                    """.trimIndent(),
                    ),
                    continueOnError = true,
                )
            }

            else -> {}
        }
    }

    class VerifyTask(
        val name: String,
        val step: String,
        val timeoutMinutes: Int = 5,
        val `if`: String? = null,
        /**
         * 指定此项, 则只在指定的 Runner 上执行.
         */
        val enabledOnlyOn: List<Runner>? = null,
        /**
         * 指定此项, 则在所有的 Runner 上执行, 但在指定的 Runner 上不执行.
         */
        val disabledOn: List<Runner>? = null,
        /**
         * 在虚拟 X11 显示器中运行此任务.
         */
        val runWithXvfb: Boolean = false,
        /**
         * 传给该步骤的额外环境变量.
         */
        val env: LinkedHashMap<String, String> = linkedMapOf(),
    )

    val tasksToExecute = listOf(
        VerifyTask(
            name = "anitorrent-load-test",
            step = "Check that Anitorrent can be loaded",
            disabledOn = listOf(Runner.GithubUbuntu2404, Runner.GithubWindows11Arm64),
        ),
        // The app only logs native load failures at startup, so a runtime library that the OS cannot
        // load would otherwise ship unnoticed. Both tasks load the packaged mediamp natives: FFmpegKit,
        // and libmpv with the FFmpeg libraries it links.
        VerifyTask(
            name = "mediamp-ffmpeg-smoke-test",
            step = "Check that MediaMP FFmpeg can run",
        ),
        VerifyTask(
            name = "mediamp-mpv-load-test",
            step = "Check that MediaMP mpv can be loaded",
        ),
        // The episode page diagnoses a failed mpv load by loading each packaged library on its own. This
        // runs that diagnosis in a fresh process, where nothing has loaded mpv yet, so it fails if the
        // diagnosis would blame a library that loads fine (mediamp-mpv-load-test has loaded them all).
        VerifyTask(
            name = "mediamp-mpv-diagnosis-test",
            step = "Check that the MediaMP mpv diagnosis passes on the package",
        ),
        // Plays real video fixtures (HTTP, local file, and all proxied HLS variants) through the packaged
        // AniMpvMediampPlayerFactory and PlatformHlsPlaybackPreparer, verifying actual video decoding,
        // pause/resume, seek, and clean close.
        VerifyTask(
            name = "playback-test",
            step = "Check that the packaged app can play real video",
            env = linkedMapOf(
                "ANIMEKO_DESKTOP_TEST_ARGC" to "1",
                "ANIMEKO_DESKTOP_TEST_ARGV_0" to "${expr { github.workspace }}/app/shared/app-data/src/androidDeviceTest/assets/hls",
            ),
        ),
        VerifyTask(
            name = "dandanplay-app-id",
            step = "Check that Dandanplay APP ID is valid",
            `if` = expr { github.hasRepositorySecrets },
            disabledOn = listOf(Runner.GithubWindows11Arm64),
        ),
        VerifyTask(
            name = "sentry-dsn",
            step = "Check that sentryDsn is valid",
            `if` = expr { github.hasRepositorySecrets },
            disabledOn = listOf(Runner.GithubWindows11Arm64),
        ),
        // Windows ARM64 relies on the SQLite natives built by :ci-helper:sqlite-woa64 (AndroidX does
        // not ship Windows ARM64 natives). On Linux this additionally asserts that the process holds exactly one
        // libsqliteJni image — the invariant behind #3188 and #3213, both of which crashed the
        // shipped AppImage after the driver had loaded successfully.
        VerifyTask(
            name = "sqlite-bundled-load-test",
            step = "Check that bundled SQLite can be loaded",
            enabledOnlyOn = listOf(Runner.GithubWindows11Arm64, Runner.GithubUbuntu2404),
        ),
        // The Windows pointer bridge is the only input path the packaged app has that unit tests
        // cannot reach: WM_POINTER only arrives at a real window on a real desktop session. Runs
        // the same scenarios as WindowsNativeInputTest, against the packaged app.
        VerifyTask(
            name = "windows-native-input-test",
            step = "Check that OS touch and mouse input reach Compose",
            enabledOnlyOn = listOf(
                Runner.GithubWindowsServer2025,
                Runner.GithubWindowsServer2022,
                Runner.GithubWindows11Arm64,
            ),
        ),
        VerifyTask(
            name = "jcef-init-test",
            step = "Check that JCEF can be initialized",
            enabledOnlyOn = listOf(Runner.GithubUbuntu2404),
            runWithXvfb = true,
        ),
    ).filter { task ->
        // Filter task that should execute on this runner.

        check(task.enabledOnlyOn == null || task.disabledOn == null) {
            "enabledOnlyOn and disabledOn must not be set at the same time (for task ${task.name})"
        }
        if (task.enabledOnlyOn != null) {
            task.enabledOnlyOn.contains(runner)
        } else if (task.disabledOn != null) {
            !task.disabledOn.contains(runner)
        } else {
            true
        }
    }

    when (runner.os to runner.arch) {
        OS.WINDOWS to Arch.X64,
        OS.WINDOWS to Arch.AARCH64 -> {
            // download-artifact 按内容类型自动解压 zip, 得到 Ani 目录.
            usesWithAttempts(
                name = "Download Windows ${if (runner.arch == Arch.X64) "x64" else "AArch64"} Portable",
                action = DownloadArtifact(
                    name = ArtifactNames.desktopPackage(OS.WINDOWS, runner.arch),
                    path = "${expr { github.workspace }}/ci-helper/verify",
                    _customVersion = "v8",
                ),
            )
            tasksToExecute.forEach { task ->
                run(
                    name = task.step,
                    shell = Shell.PowerShell,
                    command = shell(
                        $$"""
                        powershell.exe -NoProfile -ExecutionPolicy Bypass -File "$${expr { github.workspace }}/ci-helper/verify/run-ani-test-windows-x64.ps1" "$${expr { github.workspace }}\ci-helper\verify" "$${task.name}"
                        """.trimIndent(),
                    ),
                    env = task.env,
                    `if` = task.`if`,
                    timeoutMinutes = task.timeoutMinutes,
                )
            }
        }

        OS.MACOS to Arch.AARCH64 -> {
            usesWithAttempts(
                name = "Download DMG",
                action = DownloadArtifact(name = ArtifactNames.macosDmg(Arch.AARCH64), _customVersion = "v8"),
            )
            tasksToExecute.forEach { task ->
                run(
                    name = task.step,
                    command = shell($$""""$GITHUB_WORKSPACE/ci-helper/verify/run-ani-test-macos-aarch64.sh" "$GITHUB_WORKSPACE"/*.dmg $${task.name}"""),
                    env = task.env,
                    `if` = task.`if`,
                    timeoutMinutes = task.timeoutMinutes,
                )
            }
        }

        OS.UBUNTU to Arch.X64 -> {
            usesWithAttempts(
                name = "Download Linux x64 AppImage",
                action = DownloadArtifact(
                    name = ArtifactNames.linuxAppImage(Arch.X64),
                    path = "${expr { github.workspace }}/ci-helper/verify",
                    _customVersion = "v8",
                ),
            )
            // libmpv 与 FFmpeg 链接这些宿主库而不打包它们, 桌面系统一般都有; GitHub 的 runner 缺 libpulse 等.
            run(
                name = "Install desktop libraries the player links",
                command = "sudo apt-get update && sudo apt-get install -y libpulse0 libasound2t64 libvulkan1 libgl1 libegl1 libdrm2 libfontconfig1",
            )
            tasksToExecute.forEach { task ->
                val appimagePath =
                    """${expr { github.workspace }}/ci-helper/verify/${ArtifactNames.linuxAppImage(Arch.X64)}"""
                val commandPrefix = if (task.runWithXvfb) {
                    "XDG_SESSION_TYPE=wayland WAYLAND_DISPLAY=wayland-0 xvfb-run --auto-servernum env " + ""
                } else {
                    ""
                }
                run(
                    name = task.step,
                    shell = Shell.Bash,
                    command = shell(
                        $$"""
                            ANI_APPIMAGE="$$appimagePath"
                            chmod +x "$ANI_APPIMAGE"
                            $${commandPrefix}ANIMEKO_DESKTOP_TEST_TASK="$${task.name}" "$ANI_APPIMAGE"
                        """.trimIndent(),
                    ),
                    env = task.env,
                    `if` = task.`if`,
                    timeoutMinutes = task.timeoutMinutes,
                )
            }
        }

        else -> error("Unsupported OS and arch combination: ${runner.os} ${runner.arch}")
    }

    addDesktopUpdateE2e(runner)
}

/**
 * 自动更新端到端测试 (tools/desktop-update-e2e): 用这个 job 下载下来的打包产物, 对着本机 mock 的更新服务器走一遍检查、下载、
 * 安装、重启. 驱动器是 Build job 上传的独立 jar, 用 setup-java 装的 JDK 直接运行, 不需要 Gradle. Linux 的 AppImage 走 zsync, 不在其中.
 */
fun JobBuilder<*>.addDesktopUpdateE2e(runner: Runner) {
    val appDir = when (runner.os) {
        OS.WINDOWS -> """${expr { github.workspace }}/ci-helper/verify"""
        OS.MACOS -> """${expr { github.workspace }}/extracted_dmg"""
        OS.UBUNTU -> return
    }
    val runnerDir = """${expr { github.workspace }}/update-e2e-runner"""
    val workDir = """${expr { github.workspace }}/update-e2e"""
    usesWithAttempts(
        name = "Download update E2E runner",
        action = DownloadArtifact(
            name = ArtifactNames.updateE2eRunner(runner.os, runner.arch),
            path = runnerDir,
        ),
    )
    if (runner.os == OS.MACOS) {
        // 验证脚本用 7z 解 dmg, 解出来的文件没有可执行位, 它只给启动器补了 chmod. 这里要的是和用户装的一样的 bundle
        // (权限、签名都在), 所以挂载 dmg 后用 ditto 复制. 目录名沿用验证脚本的 extracted_dmg, 先清掉它留下的.
        // dmg 带许可协议, hdiutil 会把全文打出来并等输入, 从 stdin 给它一个 y, 全文不进日志.
        run(
            name = "Extract DMG for the update E2E test",
            command = shell(
                $$"""
                    rm -rf extracted_dmg && mkdir extracted_dmg
                    MOUNT_POINT="$(mktemp -d)"
                    echo y | hdiutil attach -nobrowse -readonly -mountpoint "$MOUNT_POINT" "$GITHUB_WORKSPACE"/*.dmg > /dev/null
                    for app in "$MOUNT_POINT"/*.app; do ditto "$app" "extracted_dmg/$(basename "$app")"; done
                    hdiutil detach "$MOUNT_POINT"
                    ls -l extracted_dmg extracted_dmg/*/Contents/MacOS
                """.trimIndent(),
            ),
            shell = Shell.Bash,
        )
    }
    uses(
        name = "Setup JDK 25 for the update E2E test",
        action = SetupJava_Untyped(
            // Temurin 没有 Windows ARM64 的 JDK 25. Microsoft Build of OpenJDK 覆盖运行这个测试的所有平台.
            distribution_Untyped = "microsoft",
            javaVersion_Untyped = "25",
        ),
    )
    run(
        name = "Desktop update E2E test",
        command = shell("""java -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -jar "$runnerDir/desktop-update-e2e.jar" --app "$appDir" --work-dir "$workDir""""),
        shell = Shell.Bash,
        timeoutMinutes = 40,
    )
    uses(
        name = "Upload desktop update E2E logs",
        `if` = "failure()",
        action = UploadArtifact(
            name = "update-e2e-${runner.id}",
            path_Untyped = $$"""
                update-e2e/**/*.log
                update-e2e/**/*.json
                update-e2e/**/*.jsonl
                update-e2e/**/*.txt
            """.trimIndent(),
            ifNoFilesFound = UploadArtifact.BehaviorIfNoFilesFound.Ignore,
        ),
    )
}

fun WorkflowBuilder.addVerifyJob(build: Job<BuildJobOutputs>, runner: Runner, ifExpr: String) {
    job(
        id = "verify_${runner.id}",
        name = """Verify (${runner.name})""",
        needs = listOf(build),
        `if` = if (runner.isSelfHosted) {
            expr { github.isAnimekoRepository and ifExpr }
        } else {
            expr { ifExpr }
        },
        permissions = mapOf(
            Permission.Actions to Mode.Read, // Download artifacts
        ),
        runsOn = RunnerType.Labelled(runner.labels),
        block = getVerifyJobBody(build.outputs, runner),
    )
}

fun WorkflowBuilder.addConsistencyCheckJob(filename: String) {
    job(
        id = "consistency-check",
        name = "Workflow YAML Consistency Check",
        runsOn = RunnerType.UbuntuLatest,
        permissions = mapOf(),
    ) {
        uses(action = Checkout())
        run(
            command = "pip3 install PyYAML",
        )
        val originalPath = """.github/workflows/$filename"""
        val backupPath = """.github/workflows/$filename-check.yml"""
        run(
            command = """cp "$originalPath" "$backupPath" """,
        )
        // 脚本依赖偶尔在 Maven Central 解析失败; 失败会在本地仓库留下 "absent" 标记, 重试前需要清掉.
        run(
            command = """
                for attempt in 1 2 3; do
                  if .github/workflows/${__FILE__.name}; then exit 0; fi
                  echo "::warning::Workflow generation failed on attempt ${'$'}attempt, retrying"
                  rm -rf ~/.m2/repository/io/github/typesafegithub
                  sleep 30
                done
                exit 1
            """.trimIndent(),
        )
        run(command = "python .github/workflows/check_yaml_equivalence.py $originalPath $backupPath")
    }
}

val commonIgnoredPaths = listOf(
    "**/*.md",
    ".idea/**",
    ".junie/**",
    ".readme/**",
    ".run/**",
    "scripts/*",
)

workflow(
    name = "Build",
    on = listOf(
        // 其他分支的提交由 PR 构建. 同一个提交同时触发 push 与 pull_request 会重复运行整个 workflow.
        Push(branches = listOf("main", "release/**"), pathsIgnore = commonIgnoredPaths),
        PullRequest(pathsIgnore = commonIgnoredPaths),
        // 没有 PR 的分支需要构建时手动运行.
        WorkflowDispatch(),
    ),
    sourceFile = __FILE__,
    targetFileName = "build.yml",
    consistencyCheckJobConfig = ConsistencyCheckJobConfig.Disabled,
    concurrency = Concurrency(
        // 如果是 PR, 则限制为 1 个并发, 并且 cancelInProgress
        buildString {
            append(expr { github.workflow })
            append('-')
            append(expr { github.event_name })
            append('-')
            append(expr { """${github.ref_name} == 'main' && ${github.run_id} || ${github.ref_name}""" })
        },
        cancelInProgress = true,
    ),
) {
    addConsistencyCheckJob("build.yml")
    // Expands job matrix at compile-time so that we set job-level `if` condition. 
    val builds: List<Pair<MatrixInstance, Job<BuildJobOutputs>>> = buildMatrixInstances.map { matrix ->
        matrix to job(
            id = "build_${matrix.runner.id}",
            name = """Build (${matrix.name})""",
            runsOn = RunnerType.Labelled(matrix.runsOn),
            permissions = mapOf(
                Permission.Actions to Mode.Write, // Upload artifacts
            ),
            `if` = if (matrix.selfHosted) {
                // For self-hosted runners, only run if it's our main repository (not a fork).
                // For security concerns, all external contributors will need approval to run the workflow.
                expr { github.isAnimekoRepository }
            } else {
                null // always
            },
            outputs = BuildJobOutputs(),
            block = getBuildJobBody(matrix),
        )
    }

    buildMatrixInstances.forEach { matrix ->
        addAndroidInstrumentedTestJobs(matrix)
    }

    builds.filter { (matrix, _) ->
        matrix.runner.os == OS.WINDOWS && matrix.uploadDesktopInstallers
    }.forEach { (matrix, build) ->
        val verifyRunners = when (matrix.arch) {
            Arch.X64 -> listOf(
                Runner.GithubWindowsServer2025,
                Runner.GithubWindowsServer2022,
//                Runner.SelfHostedWindows10,
            )

            Arch.AARCH64 -> listOf(Runner.GithubWindows11Arm64)
        }
        verifyRunners.forEach { runner ->
            addVerifyJob(build, runner, build.result.eq(AbstractResult.Status.Success))
        }
    }

    builds.filter { (matrix, _) ->
        matrix.runner.os == OS.MACOS && matrix.runner.arch == Arch.AARCH64
                && matrix.uploadDesktopInstallers
    }.let { it.singleOrNull() ?: error("List contain multiple elements: $it") }
        .let { (_, build) ->
            // 不在自托管 Mac 上验证: 它与 GithubMacOS15AppleSilicon 系统和架构相同, 验证的是同一个 DMG,
            // 而这台 Mac 是所有 run 共用的瓶颈.
            listOf(
                Runner.GithubMacOS15AppleSilicon,
                Runner.GithubMacOS26,
            ).forEach { runner ->
                addVerifyJob(build, runner, build.result.eq(AbstractResult.Status.Success))
            }
        }

    builds.filter { (matrix, _) ->
        matrix.runner.os == OS.UBUNTU && matrix.uploadDesktopInstallers
    }.forEach { (_, build) ->
        listOf(
            Runner.GithubUbuntu2404,
        ).forEach { runner ->
            addVerifyJob(build, runner, build.result.eq(AbstractResult.Status.Success))
        }
    }
}

operator fun List<Pair<MatrixInstance, Job<BuildJobOutputs>>>.get(runner: Runner): Job<BuildJobOutputs> {
    return first { it.first.runner == runner }.second
}

workflow(
    name = "Release",
    permissions = mapOf(
        Permission.Actions to Mode.Write,
        Permission.Contents to Mode.Write, // Releases
    ),
    on = listOf(
        // Only commiter with write-access can trigger this
        Push(tags = listOf("v*")),
    ),
    sourceFile = __FILE__,
    targetFileName = "release.yml",
    consistencyCheckJobConfig = ConsistencyCheckJobConfig.Disabled,
) {
    addConsistencyCheckJob("release.yml")
    val createRelease = job(
        id = "create-release",
        name = "Create Release",
        runsOn = RunnerType.UbuntuLatest,
        outputs = object : JobOutputs() {
            var uploadUrl by output()
            var id by output()
        },
    ) {
        uses(action = Checkout()) // No need to be recursive

        val gitTag = getGitTag()

        run(
            name = "Install and Authenticate Codex CLI",
            command = shell(
                $$"""
                  npm install -g @openai/codex@latest
                  printenv OPENAI_API_KEY | codex login --with-api-key
            """.trimIndent(),
            ),
            env = mapOf(
                "OPENAI_API_KEY" to expr { secrets.OPENAI_API_KEY },
            ),
        )

        val releaseNotes = run(
            name = "Generate Release Notes with Codex",
            command = shell(
                $$"""
                  set -euo pipefail

                  # 先赋值再 export: `export VAR="$(cmd)"` 的退出码是 export 自己的 0, 脚本失败会被吞掉, 导致用空 notes 建 release.
                  RELEASE_NOTES="$(ci-helper/generate-release-notes-with-codex.sh "$${expr { gitTag.tagExpr }}" "$${expr { gitTag.tagVersionExpr }}")"
                  export RELEASE_NOTES

                  python3 - <<'PY' > "$RUNNER_TEMP/release-body.md"
                  import os
                  from pathlib import Path

                  body = Path("ci-helper/release-template.md").read_text()
                  replacements = {
                      "$RELEASE_NOTES": os.environ["RELEASE_NOTES"],
                      "$GIT_TAG": os.environ["GIT_TAG"],
                      "$TAG_VERSION": os.environ["TAG_VERSION"],
                  }
                  for key, value in replacements.items():
                      body = body.replace(key, value)
                  print(body, end="")
                  PY

                  echo "result<<EOF" >> "$GITHUB_OUTPUT"
                  cat "$RUNNER_TEMP/release-body.md" >> "$GITHUB_OUTPUT"
                  echo "EOF" >> "$GITHUB_OUTPUT"
            """.trimIndent(),
            ),
            env = mapOf(
                "GITHUB_TOKEN" to expr { secrets.GITHUB_TOKEN },
                "GH_TOKEN" to expr { secrets.GITHUB_TOKEN },
                "OPENAI_API_KEY" to expr { secrets.OPENAI_API_KEY },
                "GITHUB_REPOSITORY" to expr { github.repository },
                "GIT_TAG" to expr { gitTag.tagExpr },
                "TAG_VERSION" to expr { gitTag.tagVersionExpr },
            ),
        )

        val createRelease = uses(
            name = "Create Release",
            action = ActionGhRelease(
                tagName = expr { gitTag.tagExpr },
                name = expr { gitTag.tagVersionExpr },
                body = expr { releaseNotes.outputs["result"] },
                draft = true,
                prerelease_Untyped = expr { contains(gitTag.tagExpr, "'-'") },
            ),
            env = mapOf("GITHUB_TOKEN" to expr { secrets.GITHUB_TOKEN }),
        )

        jobOutputs.uploadUrl = createRelease.outputs.uploadUrl
        jobOutputs.id = createRelease.outputs.id
    }

    val matrixInstancesForRelease = releaseMatrixInstances

    fun addJob(matrix: MatrixInstance) = with(WithMatrix(matrix)) {
        val jobBody: JobBuilder<JobOutputs.EMPTY>.() -> Unit = {
            uses(action = Checkout(submodules_Untyped = "recursive"))

            val gitTag = getGitTag()

            freeSpace()
            installEarlyOom()
            deleteLocalProperties()
            writeLocalProperties()
            updateJvmArgsInGradleProperties()
            setupAndroidSdkForWindowsArm64()
            installJbr25()
            chmod777()
            setupGradle()

            runGradle(
                name = "Update Release Version Name",
                tasks = arrayOf("updateReleaseVersionNameFromGit", "\"--no-configuration-cache\""),
                env = mapOf(
                    "GITHUB_TOKEN" to expr { secrets.GITHUB_TOKEN },
                    "GITHUB_REPOSITORY" to expr { secrets.GITHUB_REPOSITORY },
                    "CI_RELEASE_ID" to expr { createRelease.outputs.id },
                    "CI_TAG" to expr { gitTag.tagExpr },
                ),
            )

            val prepareSigningKey = prepareSigningKey()
            prepareGoogleServicesJson()
            compileAndAssemble()

            prepareSigningKey?.let {
                buildAndroidApk(it)
            }
            // No Check. We've already checked in build

            with(
                CIHelper(
                    releaseIdExpr = createRelease.outputs.id,
                    gitTag,
                ),
            ) {
                uploadAndroidApkToCloud()
                generateQRCodeAndUpload()
                if (matrix.isUbuntu) {
                    // Ubuntu `uploadDesktopInstallers` assumes `Animeko-x86_64.AppImage` is already built
                    packageDesktopAndUpload()
                }
                uploadDesktopInstallers()
                if (matrix.uploadIpa) {
                    prepareIosBuild()
                    // Don't build debug
                    buildIosIpaRelease()
                    buildIosSignedIpaRelease()
                }
                uploadIosIpa()
                uploadAppStoreConnectTestflight()
                uploadComposeLogs()
            }
            cleanupTempFiles()
        }

        job(
            id = "release_${matrix.runner.id}",
            name = matrix.name,
            needs = listOf(createRelease),
            runsOn = RunnerType.Labelled(matrix.runsOn),
            `if` = if (matrix.selfHosted) expr { github.isAnimekoRepository } else null, // Don't run on forks
            block = jobBody,
        )
    }

    for (matrix in matrixInstancesForRelease) {
        addJob(matrix)
    }
}
/*
workflow(
    name = "Testflight",
    permissions = mapOf(
        Permission.Actions to Mode.Write,
        Permission.Contents to Mode.Write, // Releases
    ),
    on = listOf(
        Release(),
    ),
    sourceFile = __FILE__,
    targetFileName = "testflight.yml",
    consistencyCheckJobConfig = ConsistencyCheckJobConfig.Disabled,
) {

}*/

data class GitTag(
    /**
     * The full git tag, e.g. `v1.0.0`
     */
    val tagExpr: String,
    /**
     * The tag version, e.g. `1.0.0`
     */
    val tagVersionExpr: String,
)

fun JobBuilder<*>.getGitTag(): GitTag {
    val tag = uses(
        name = "Get Tag",
        action = ActionGetTag_Untyped(),
    )

    val tagVersion = uses(
        action = GithubSubstringAction_Untyped(
            value_Untyped = expr { tag.outputs.tag },
            indexOfStr_Untyped = "v",
            defaultReturnValue_Untyped = expr { tag.outputs.tag },
        ),
    )

    return GitTag(
        tagExpr = tag.outputs.tag,
        tagVersionExpr = tagVersion.outputs["substring"],
    )
}

class WithMatrix(
    val matrix: MatrixInstance
) {
    fun JobBuilder<*>.runGradle(
        name: String? = null,
        `if`: String? = null,
        @Language("shell", prefix = "./gradlew ") vararg tasks: String,
        env: Map<String, String> = emptyMap(),
        maxAttempts: Int = 2,
        timeoutMinutes: Int = 180,
        gradleArgs: String = matrix.gradleArgs,
        maxWorkers: Int? = null,
    ) = runWithAttempts(
        name = name,
        `if` = `if`,
        timeoutMinutes = timeoutMinutes,
        command = buildString {
            append("./gradlew ")
            tasks.joinTo(this, " ")
            append(' ')
            append(gradleArgs)
            if (maxWorkers != null) {
                append(' ')
                append("--max-workers=$maxWorkers")
            }
        },
        env = env,
        maxAttempts = maxAttempts,
    )

    /**
     * GitHub Actions 上给的硬盘比较少, 我们删掉一些不必要的文件来腾出空间.
     */
    fun JobBuilder<*>.freeSpace() {
        if (matrix.isMacOS && !matrix.selfHosted) {
            run(
                name = "Free space for macOS",
                command = shell($$"""chmod +x ./ci-helper/free-space-macos.sh && ./ci-helper/free-space-macos.sh"""),
                continueOnError = true,
            )
        }
        if (matrix.isUbuntu && !matrix.selfHosted) {
            uses(
                name = "Free space for Ubuntu",
                action = FreeDiskSpace_Untyped(
                    // https://github.com/marketplace/actions/free-disk-space-ubuntu
                    toolCache_Untyped = "false",
                    android_Untyped = "false",
                    largePackages_Untyped = "false",
                    // others are true
                    // swap-storage 也保持开启: 它会关掉镜像自带的 swap 文件. 这些机器一旦开始换页就可能失联,
                    // 所以不使用 swap, 内存预算见 ghUbuntu2404.
                ),
            )
        }
    }

    /**
     * GitHub 托管的 Ubuntu 机器内存耗尽时, runner 进程会一起失联: job 卡到超时, 没有日志, 步骤也无从重试.
     * earlyoom 在可用内存见底前结束占用内存最多的进程 (Gradle daemon), 让当前步骤立即失败并留下日志.
     *
     * 装不上时不影响构建, 只是少了这层保护.
     */
    fun JobBuilder<*>.installEarlyOom() {
        if (matrix.isUbuntu && !matrix.selfHosted) {
            run(
                name = "Install earlyoom",
                command = """
                    sudo apt-get install -y earlyoom
                    echo 'EARLYOOM_ARGS="-m 4 -r 0"' | sudo tee /etc/default/earlyoom
                    sudo systemctl restart earlyoom
                """.trimIndent(),
                continueOnError = true,
            )
        }
    }

    fun JobBuilder<*>.deleteLocalProperties() {
        run(
            command = shell($$"""rm local.properties"""),
            continueOnError = true,
        )
    }

    // Must be run before starting Gradle daemon
    fun JobBuilder<*>.writeLocalProperties() {
        run(
            command = shell(
                buildString {
                    fun property(key: String, value: String) {
                        appendLine("""echo "${"$key=$value"}" >> local.properties""")
                    }

                    property(ANI_ANDROID_ABIS, matrix.androidAbis)
                    if (matrix.enableIos) {
                        property(ANI_ENABLE_IOS, "true")
                    }
                    if (matrix.buildIosFramework) {
                        property(ANI_BUILD_FRAMEWORK, "true")
                    }
                    property("ani.dandanplay.app.id", expr { secrets.DANDANPLAY_APP_ID })
                    property("ani.dandanplay.app.secret", expr { secrets.DANDANPLAY_APP_SECRET })
                    property("ani.sentry.dsn", expr { secrets.SENTRY_DSN })
                    property("kotlin.native.ignoreDisabledTargets", "true")
                },
            ),
            continueOnError = true,
        )
        run(
            command = shell(
                buildString {
                    fun property(key: String, value: String) {
                        appendLine("""echo "${"$key=$value"}" >> local.properties""")
                    }

                    property("ani.enable.firebase", "true")
                    property("firebase.ga.app.id", expr { secrets.FIREBASE_GA_APP_ID })
                    property("firebase.ga.api.secret", expr { secrets.FIREBASE_GA_API_SECRET })
                },
            ),
            continueOnError = true,
            `if` = expr { github.hasRepositorySecrets },
        )
    }

    fun JobBuilder<*>.updateJvmArgsInGradleProperties() {
        // 将 Gradle 内存设置写入 gradle.properties. 因为构建 iOS 时 Xcode 会跑 ./gradlew, 而不包含 matrix.gradleArgs
        if (matrix.uploadIpa) {
            val newVmArgs =
                "-Xmx${matrix.gradleHeap} -Dkotlin.daemon.jvm.options=-Xmx${matrix.kotlinCompilerHeap}"

            run(
                name = "Update JVM args in gradle.properties",
                command = shell(
                    $$"""
                # Update org.gradle.jvmargs in gradle.properties
                if grep -q '^org.gradle.jvmargs=' gradle.properties; then
                  # replace the existing line
                  sed -i -E 's/^org.gradle.jvmargs=.*/org.gradle.jvmargs=$${newVmArgs}/' gradle.properties
                else
                  # append if the key is not present
                  echo "org.gradle.jvmargs=$${newVmArgs}" >> gradle.properties
                fi
                """.trimIndent(),
                ),
            )

            run(
                name = "Display gradle.properties",
                command = shell("cat ./gradle.properties"),
            )
        }
    }

    fun JobBuilder<*>.setupAndroidSdkForWindowsArm64() {
        if (matrix.isWindowsAArch64) {
            // Unlike the x64 Windows images, windows-11-arm does not provide the Android SDK
            // used by the shared build.
            uses(
                name = "Setup Android SDK",
                action = CustomAction(
                    actionOwner = "android-actions",
                    actionName = "setup-android",
                    actionVersion = "v3",
                    inputs = mapOf(
                        "accept-android-sdk-licenses" to "true",
                        // API 37 起 platform 包 id 带上了 minor version (如 `android-37.1`).
                        // 写成 `android-37` 会 Failed to find package. 与 gradle.properties 的 android.compile.sdk 和 android.compile.sdk.minor 对应.
                        "packages" to "platform-tools platforms;android-37.1 build-tools;36.0.0",
                    ),
                ),
            )
        }
    }

    fun JobBuilder<*>.installJbr25() {
        // For mac
        fun downloadJbrUnix(
            filename: String,
        ): String {
            val jbrUrl = "https://cache-redirector.jetbrains.com/intellij-jbr/$filename"
            val jbrChecksumUrl = "https://cache-redirector.jetbrains.com/intellij-jbr/$filename.checksum"

            val jbrFilename = jbrUrl.substringAfterLast('/')

            val jbrLocationExpr = run(
                name = "Resolve JBR location",
                command = shell(
                    $$"""
            # Expand jbrLocationExpr
            jbr_location_expr='$${expr { runner.tool_cache } + "/" + jbrFilename}'
            echo "jbrLocation=$jbr_location_expr" >> $GITHUB_OUTPUT
            """.trimIndent(),
                ),
                shell = Shell.Bash,
//                env = mapOf("MY_PATH" to ),
            ).outputs["jbrLocation"]

            runWithAttempts(
                name = "Get JBR 25 for macOS AArch64",
                command = shell(
                    $$"""
        jbr_location="$jbrLocation"
        checksum_url="$$jbrChecksumUrl"
        checksum_file="checksum.tmp"
        wget -q -O $checksum_file $checksum_url

        expected_checksum=$(awk '{print $1}' $checksum_file)
        file_checksum=""
        
        if [ -f "$jbr_location" ]; then
            file_checksum=$(shasum -a 512 "$jbr_location" | awk '{print $1}')
        fi
        
        if [ "$file_checksum" != "$expected_checksum" ]; then
            wget -q --tries=3 $$jbrUrl -O "$jbr_location"
            file_checksum=$(shasum -a 512 "$jbr_location" | awk '{print $1}')
        fi
        
        if [ "$file_checksum" != "$expected_checksum" ]; then
            echo "Checksum verification failed!" >&2
            rm -f $checksum_file
            exit 1
        fi
        
        rm -f $checksum_file
        file "$jbr_location"
    """.trimIndent(),
                ),
                env = mapOf(
                    "jbrLocation" to expr { jbrLocationExpr },
                ),
                shell = Shell.Bash,
            )

            return jbrLocationExpr
        }

        fun downloadJbrUsingPython(
            filename: String,
        ): String {
            // These URLs should remain the same; only the shell commands change.
            val jbrUrl = "https://cache-redirector.jetbrains.com/intellij-jbr/$filename"
            val jbrChecksumUrl = "https://cache-redirector.jetbrains.com/intellij-jbr/$filename.checksum"

            val jbrFilename = jbrUrl.substringAfterLast('/')
            val step = run(
                name = "Get JBR (Windows)",
                command = "python .github/workflows/download_jbr.py",
                // Pass in environment variables that the script can read
                env = mapOf(
                    "RUNNER_TOOL_CACHE" to expr { runner.tool_cache },
                    "JBR_URL" to jbrUrl,
                    "JBR_CHECKSUM_URL" to jbrChecksumUrl,
                ),
                shell = if (matrix.isWindows) Shell.Cmd else Shell.Bash,
            )

            return step.outputs["jbrLocation"]
        }

        when (matrix.runner.os) {
            OS.MACOS -> {
                val jbrLocationExpr = downloadJbrUnix("jbrsdk_jcef-25.0.5.1-osx-aarch64-b635.117.tar.gz")

                uses(
                    name = "Setup JBR 25 for macOS ",
                    action = SetupJava_Untyped(
                        distribution_Untyped = "jdkfile",
                        javaVersion_Untyped = "25",
                        jdkFile_Untyped = expr { jbrLocationExpr },
                    ),
                    env = mapOf("GITHUB_TOKEN" to expr { secrets.GITHUB_TOKEN }),
                )
            }

            OS.WINDOWS -> {
                val jbrLocationExpr = if (matrix.arch == Arch.AARCH64) {
                    // WoA-only: Windows ARM64 needs a JBR/JCEF build matching the process architecture.
                    downloadJbrUsingPython("jbrsdk_jcef-25.0.5.1-windows-aarch64-b635.117.tar.gz")
                } else {
                    downloadJbrUsingPython("jbrsdk_jcef-25.0.5.1-windows-x64-b635.117.tar.gz")
                }
                uses(
                    name = "Setup JBR 25 for Windows",
                    action = SetupJava_Untyped(
                        distribution_Untyped = "jdkfile",
                        javaVersion_Untyped = "25",
                        jdkFile_Untyped = expr { jbrLocationExpr },
                    ),
                    env = mapOf("GITHUB_TOKEN" to expr { secrets.GITHUB_TOKEN }),
                )
            }

            OS.UBUNTU -> {
                val jbrLocationExpr = downloadJbrUsingPython("jbrsdk_jcef-25.0.5.1-linux-x64-b635.117.tar.gz")
                uses(
                    name = "Setup JBR 25 for Ubuntu",
                    action = SetupJava_Untyped(
                        distribution_Untyped = "jdkfile",
                        javaVersion_Untyped = "25",
                        jdkFile_Untyped = expr { jbrLocationExpr },
                    ),
                    env = mapOf("GITHUB_TOKEN" to expr { secrets.GITHUB_TOKEN }),
                )
            }
        }

        run(
            name = "Dump Local Properties",
            command = shell($$"""echo "jvm.toolchain.version=25" >> local.properties"""),
        )
    }

    fun JobBuilder<*>.installNativeDeps() {
        // Windows
        if (matrix.isWindows and matrix.installNativeDeps) {
            uses(
                name = "Setup vcpkg cache",
                action = GithubScript(
                    script = """
                core.exportVariable('ACTIONS_CACHE_URL', process.env.ACTIONS_CACHE_URL || '');
                core.exportVariable('ACTIONS_RUNTIME_TOKEN', process.env.ACTIONS_RUNTIME_TOKEN || '');
            """.trimIndent(),
                ),
            )
            run(
                name = "Install Native Dependencies for Windows",
                command = "./ci-helper/install-deps-windows.cmd",
                env = mapOf("VCPKG_BINARY_SOURCES" to "clear;x-gha,readwrite"),
            )
        }

        if (matrix.isMacOS and matrix.installNativeDeps) {
            // MacOS
            run(
                name = "Install Native Dependencies for MacOS",
                command = shell($$"""chmod +x ./ci-helper/install-deps-macos-ci.sh && ./ci-helper/install-deps-macos-ci.sh"""),
            )
        }

        run(
            command = shell($$"""cat local.properties"""),
            shell = Shell.Bash,
        )
    }

    fun JobBuilder<*>.chmod777() {
        if (matrix.isUnix) {
            run(
                command = "chmod -R 777 .",
            )
        }
    }

    fun JobBuilder<*>.setupGradle() {
        uses(
            name = "Setup Gradle",
            action = ActionsSetupGradle(
                cacheDisabled = true,
            ),
        )
        runGradle(
            name = "Clean and download dependencies",
            tasks = arrayOf("--scan"),
            gradleArgs = matrix.gradleArgs.replace(
                "--scan",
                "--stacktrace", // com.gradle.develocity.DevelocityException: Internal error in Develocity Gradle plugin: finished notification
            ),
        )
    }

    /**
     * Returns the action step if it's enabled, otherwise returns `null`.
     */
    fun JobBuilder<*>.prepareSigningKey(): CommandStep? {
        return if (matrix.uploadApk) {
            prepareBase64File(
                name = "Prepare signing key",
                `if` = expr { github.hasRepositorySecrets },
                fileName = "android_signing_key",
                fileDir = ".",
                encodedString = expr { secrets.SIGNING_RELEASE_STOREFILE },
            )
        } else {
            null
        }
    }

    /**
     * Returns the action step if it's enabled, otherwise returns `null`.
     */
    fun JobBuilder<*>.prepareGoogleServicesJson(): CommandStep {
        return prepareBase64File(
            name = "Prepare google-services.json",
            `if` = expr { github.hasRepositorySecrets },
            fileName = "google-services.json",
            fileDir = "./app/android",
            encodedString = expr { secrets.GOOGLE_SERVICES_JSON },
        )
    }

    fun JobBuilder<*>.prepareBase64File(
        name: String,
        @SuppressWarnings("FunctionParameterNaming")
        `if`: String,
        fileName: String,
        fileDir: String,
        encodedString: String,
    ): CommandStep {
        val filePath = "$fileDir/$fileName"
        return run(
            name = name,
            `if` = `if`,
            continueOnError = true,
            shell = Shell.Bash,
            env = mapOf(
                "BASE64_CONTENT" to encodedString,
                "FILE_PATH" to filePath,
            ),
            command = shell(
                $$"""
                set -euo pipefail

                if [ -z "${BASE64_CONTENT:-}" ]; then
                  echo "BASE64_CONTENT is empty" >&2
                  exit 1
                fi

                mkdir -p "$(dirname "$FILE_PATH")"
                if ! printf '%s' "$BASE64_CONTENT" | base64 --decode > "$FILE_PATH" 2>/dev/null; then
                  printf '%s' "$BASE64_CONTENT" | base64 -D > "$FILE_PATH"
                fi
                chmod 600 "$FILE_PATH"
                echo "filePath=$FILE_PATH" >> "$GITHUB_OUTPUT"
                """.trimIndent(),
            ),
        )
    }

    fun JobBuilder<*>.compileAndAssemble() {
        runGradle(
            name = "Compile Kotlin",
            tasks = arrayOf(
                "compileKotlin",
                "compileCommonMainKotlinMetadata",
                "compileJvmMainKotlinMetadata",
                "compileKotlinDesktop",
                "compileKotlinMetadata",
            ),
            maxAttempts = 2,
        )
        // Run separately to avoid OOM
        if (matrix.uploadApk || matrix.runTests || matrix.runAndroidInstrumentedTests) {
            runGradle(
                name = "Compile Kotlin Android",
                tasks = arrayOf(
                    "compileDefaultDebugKotlin",
                    "compileDefaultReleaseKotlin",
                ),
                maxAttempts = 2,
            )
        }
    }

    fun JobBuilder<*>.buildAndroidApk(prepareSigningKey: CommandStep) {
        if (matrix.uploadApk) {
            runGradle(
                name = "Build Android Debug APKs",
                tasks = arrayOf("assembleDefaultDebug", "assembleTvDebug"),
            )
            runGradle(
                name = "Test Android TV",
                tasks = buildList {
                    for (module in listOf(":app:shared:tv", ":app:shared:ui-foundation-tv", ":app:shared:ui-episode-tv", ":app:shared:ui-subject-tv")) {
                        add("$module:testAndroidHostTest")
                        add("--tests 'me.him188.ani.tv.*'")
                    }
                }.toTypedArray(),
            )
        }

        for (arch in AndroidArch.entriesWithUniversal) {
            val shouldUpload = if (arch == AndroidArch.UNIVERSAL) {
                matrix.uploadApk and matrix.buildAllAndroidAbis
            } else {
                matrix.uploadApk
            }
            if (shouldUpload) {
                uploadFileArtifact(
                    path = "app/android/build/outputs/apk/default/debug/android-default-${arch}-debug.apk",
                    artifactName = ArtifactNames.androidApk(arch, "debug"),
                )
            }
        }

        if (matrix.uploadApk) {
            runGradle(
                name = "Build Android Release APKs",
                `if` = expr { github.hasRepositorySecrets },
                tasks = arrayOf("assembleDefaultRelease", "assembleTvRelease"),
                env = mapOf(
                    "signing_release_storeFileFromRoot" to expr { prepareSigningKey.outputs["filePath"] },
                    "signing_release_storePassword" to expr { secrets.SIGNING_RELEASE_STOREPASSWORD },
                    "signing_release_keyAlias" to expr { secrets.SIGNING_RELEASE_KEYALIAS },
                    "signing_release_keyPassword" to expr { secrets.SIGNING_RELEASE_KEYPASSWORD },
                ),
            )
        }

        for (arch in AndroidArch.entriesWithUniversal) {
            val shouldUpload = if (arch == AndroidArch.UNIVERSAL) {
                matrix.uploadApk and matrix.buildAllAndroidAbis
            } else {
                matrix.uploadApk
            }
            if (shouldUpload) {
                // 没有签名密钥时 (例如来自 fork 的 PR) 不产生 release APK, 跳过上传.
                uploadFileArtifact(
                    path = "app/android/build/outputs/apk/default/release/android-default-${arch}-release.apk",
                    artifactName = ArtifactNames.androidApk(arch, "release"),
                )
                uploadFileArtifact(
                    path = "app/android/build/outputs/apk/tv/release/android-tv-${arch}-release.apk",
                    artifactName = ArtifactNames.androidTvApk(arch, "release"),
                )
            }
        }
    }

    fun JobBuilder<*>.prepareIosBuild() {
        if (matrix.uploadIpa) {
            runGradle(
                name = "generateDummyFramework",
                tasks = arrayOf(":app:shared:application:generateDummyFramework"),
            )
        }

        if (matrix.uploadIpa) {
            runGradle(
                name = "Pod Install",
                tasks = arrayOf(":app:ios:podInstall"),
            )
        }

        if (matrix.uploadIpa) {
            runGradle(
                name = "Patch ios Plist",
                tasks = arrayOf(":app:ios:patchInfoPlist"),
            )
        }
    }

    fun JobBuilder<*>.buildIosIpaDebug() {
        if (matrix.uploadIpa) {
            runGradle(
                name = "Build iOS Debug IPA",
                tasks = arrayOf(":app:ios:buildDebugIpa"),
            )
            uploadFileArtifact(
                path = "app/ios/build/archives/debug/Animeko.ipa",
                artifactName = ArtifactNames.iosIpa("debug"),
            )
        }
    }

    fun JobBuilder<*>.buildIosIpaRelease() {
        if (matrix.uploadIpa) {
            // No need to do this. `:app:ios:buildReleaseIpa` will redo linking because it uses different gradle properties.
//            runGradle(
//                name = "linkPodReleaseFrameworkIosArm64",
//                tasks = [
//                    ":app:shared:application:linkPodReleaseFrameworkIosArm64",
//                ],
//                maxAttempts = 6,
//                maxWorkers = 1, // Save memory on CI
//            )
            runGradle(
                name = "Build iOS Release IPA",
                tasks = arrayOf(":app:ios:buildReleaseIpa"),
                maxAttempts = 3,
            )
        }
    }

    fun JobBuilder<*>.gradleCheck() {
        if (matrix.runTests) {
            runGradle(
                name = "Check (Desktop)",
                // There is no Windows ARM64 anitorrent runtime, so its native desktop tests cannot run here.
                tasks = if (matrix.isWindowsAArch64) {
                    arrayOf("desktopTest", "-x", ":torrent:anitorrent:desktopTest")
                } else {
                    arrayOf("desktopTest")
                },
                maxAttempts = 3,
                timeoutMinutes = 180,
            )
            runGradle(
                name = "Check (Android Host)",
                tasks = arrayOf("testAndroidHostTest"),
                maxAttempts = 3,
                timeoutMinutes = 180,
            )
            // 只有构建 iOS framework 的机器配置了应用模块的 native 依赖 (FFmpeg, onnxruntime), 测试可执行文件才能链接.
            if (matrix.buildIosFramework) {
                runGradle(
                    name = "Check (iOS)",
                    tasks = arrayOf(
                        ":app:ios:testSentryTerminatePatch",
                        ":app:shared:application:iosSimulatorArm64Test",
                    ),
                    maxAttempts = 2,
                    timeoutMinutes = 120,
                )
            }
        }
    }

    /**
     * build-logic 是 included build, 按名字选任务 (`./gradlew test`) 不会选中它的任务, 要写出带 build 名的路径.
     */
    fun JobBuilder<*>.buildLogicTest() {
        if (matrix.runBuildLogicTests) {
            runGradle(
                name = "Check (build-logic)",
                tasks = arrayOf(":build-logic:test"),
                timeoutMinutes = 30,
            )
        }
    }

    fun JobBuilder<*>.androidInstrumentedTest(testJob: AndroidInstrumentedTestJob) {
        if (matrix.isUbuntu) {
            run(
                name = "Enable KVM",
                command = """
                  echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' | sudo tee /etc/udev/rules.d/99-kvm4all.rules
                  sudo udevadm control --reload-rules
                  sudo udevadm trigger --name-match=kvm
                """.trimIndent(),
            )
        }
        // device test 以 minSdk 30 构建: 测试函数内的局部类会以带空格的测试名命名, DEX 040 (API 30) 起才允许类名含空格.
        // 先打包 APK, 测试名不能 dex 之类的问题在启动模拟器之前就能暴露.
        runGradle(
            name = "Build Android Instrumented Tests",
            tasks = (testJob.buildTasks("assembleAndroidDeviceTest") + "\"-Pandroid.min.sdk=30\"").toTypedArray(),
            maxAttempts = 3,
        )

        // 每种模拟器的测试结果. 一种模拟器上的测试失败不跳过其余模拟器, 最后统一判定.
        val testFailures = testJob.emulators.mapIndexed { index, emulator ->
            if (index > 0) {
                // 上一次的测试结果已经上传, 删掉以免混进下一次的报告.
                val removeResults = "find . -type d \\( -path '*/build/outputs/androidTest-results' -o -path '*/build/reports/androidTests' \\) -prune -exec rm -rf {} +"
                if (matrix.selfHosted) {
                    // 自托管机器的 SDK 由其他构建共用, 保留模拟器与系统镜像.
                    run(name = "Remove previous test results", command = removeResults)
                } else {
                    // GitHub 托管的机器磁盘较小, 装下一个系统镜像前先删掉上一个.
                    run(
                        name = "Remove previous emulator and test results",
                        command = $$"""
                            sdkmanager --uninstall emulator || true
                            rm -rf "$ANDROID_HOME/emulator" "$ANDROID_HOME/system-images"
                            $$removeResults
                        """.trimIndent(),
                    )
                }
            }
            runOnEmulator(emulator)
        }
        run(
            name = "Check Android Instrumented Test results",
            `if` = expr { testFailures.joinToString(" || ") { "($it)" } },
            command = "echo '::error::Android instrumented tests failed. See the \"Android Instrumented Test\" steps.'; exit 1",
        )
    }

    /**
     * 在 [emulator] 上运行测试并上传报告. 测试失败不让步骤失败.
     *
     * @return 测试失败的条件表达式, 不带 `${{ }}`.
     */
    private fun JobBuilder<*>.runOnEmulator(emulator: AndroidEmulator): String {
        if (!matrix.selfHosted) {
            // GitHub 托管的机器只有 16 GB 内存, 模拟器要和 Gradle 一起跑.
            // 先停掉打包阶段留下的 Gradle/Kotlin daemon, 并记录内存与磁盘余量便于排查.
            // 自托管机器上可能同时有其他 job 在用 daemon, 不能停.
            run(
                name = "Stop Gradle daemons before emulator (${emulator.label})",
                command = """
                    ./gradlew --stop
                    pkill -f KotlinCompileDaemon || true
                    free -h
                    df -h .
                """.trimIndent(),
            )
        }

        // 脚本第一条命令留下的标记. 没有标记说明失败发生在下载 SDK 或启动模拟器阶段 (例如开机后 adb 短暂 offline),
        // 与测试无关, 可以重试. 测试开始后的失败只有 ART 崩溃会在 run-android-device-tests.sh 里重跑, 这里不重试, 以免掩盖不稳定的测试.
        val startedMarker = "android-instrumented-test-started-${emulator.artifactSuffix}"
        val emulatorRunner = AndroidEmulatorRunner(
            apiLevel = emulator.apiLevel.toString(),
            arch = emulator.arch,
            target = emulator.target,
            profile = emulator.profile,
            ramSize = "2048M",
            script = buildString {
                append("touch $startedMarker; ")
                append("./ci-helper/prepare-android-emulator.sh; ")
                append("./ci-helper/run-android-device-tests.sh logcat-${emulator.artifactSuffix}.txt ")
                append(emulator.gradleTasks("connectedDeviceTest").joinToString(" "))
                // --continue: 一个模块失败也把其余模块的测试跑完, 最后统一报告.
                append(" --continue \"-Pandroid.min.sdk=30\" ")
                // 测试 APK 已在上一步打包好, 这里 Gradle 只负责安装和运行, 用小堆给模拟器留内存.
                append(matrix.gradleArgsWith(gradleHeap = "3g", kotlinCompilerHeap = "2g"))
                // 结束 crashpad_handler 后要以测试脚本的退出码退出, 否则测试失败不会让步骤失败.
                // https://github.com/ReactiveCircus/android-emulator-runner/issues/385#issuecomment-2492035091
                append("; status=\$?; ")
                if (matrix.selfHosted) {
                    // 自托管机器上还有其他程序, 只结束模拟器自己的 crashpad_handler.
                    append("pkill -INT -f \"\$ANDROID_HOME/emulator/crashpad_handler\" || true; exit \$status")
                } else {
                    append("killall -INT crashpad_handler || true; exit \$status")
                }
            },
            emulatorBootTimeout = 1800,
        )
        // 正常约 20 分钟. 模拟器卡死时尽早失败, 不占用 runner 到 job 的默认超时.
        val emulatorTimeoutMinutes = 60
        val firstAttempt = uses(
            name = "Android Instrumented Test (${emulator.label})",
            action = emulatorRunner,
            continueOnError = true,
            timeoutMinutes = emulatorTimeoutMinutes,
        )
        val retry = uses(
            name = "Android Instrumented Test (${emulator.label}) (Retry after emulator failure)",
            `if` = expr { firstAttempt.outcome.eq(AbstractResult.Status.Failure) and "hashFiles('$startedMarker') == ''" },
            action = emulatorRunner,
            continueOnError = true,
            timeoutMinutes = emulatorTimeoutMinutes,
        )
        uses(
            name = "Upload Android Instrumented Test Reports (${emulator.label})",
            `if` = "always()",
            action = UploadArtifact(
                name = "android-device-test-reports-${emulator.artifactSuffix}",
                path_Untyped = "**/build/reports/androidTests/**\n**/build/outputs/androidTest-results/**\nlogcat-${emulator.artifactSuffix}.txt",
                ifNoFilesFound = UploadArtifact.BehaviorIfNoFilesFound.Ignore,
                overwrite = true,
            ),
        )
        return firstAttempt.outcome.eq(AbstractResult.Status.Failure) and retry.outcome.neq(AbstractResult.Status.Success)
    }

    class PackageDesktopAndUploadOutputs {
    }

    fun JobBuilder<*>.packageDesktopAndUpload(): PackageDesktopAndUploadOutputs {
        if (matrix.isWindows) {
            // Windows does not support installers
            runGradle(
                name = "Package Desktop",
                tasks = arrayOf("createReleaseDistributable"), // portable
            )
        }

        if (matrix.isMacOS) {
            // macOS uses installers
            runGradle(
                name = "Package Desktop",
                tasks = arrayOf("packageReleaseDistributionForCurrentOS"), // dmg
            )
        }

        if (matrix.isUbuntu) {
            run(
                // isolateLinuxBundledLibraries needs it to give the bundled libraries a DT_RPATH.
                name = "Install patchelf",
                command = "sudo apt-get install -y patchelf",
            )
            if (!matrix.selfHosted) {
                // 打完 Android 包的 Gradle daemon 占着十多 GB, 桌面打包还要另起 ProGuard 进程.
                // 先停掉 daemon 腾出内存, 并记录内存余量便于排查.
                run(
                    name = "Stop Gradle daemons before desktop packaging",
                    command = """
                        ./gradlew --stop
                        free -h
                    """.trimIndent(),
                )
            }
            runGradle(
                name = "Package Desktop",
                tasks = arrayOf("createReleaseDistributable"),
            )
        }

        uploadComposeLogs()

        return PackageDesktopAndUploadOutputs().also {
            if (matrix.isMacOSAArch64) {
                uploadFileArtifact(
                    path = "app/desktop/build/compose/binaries/main-release/dmg/Ani-*.dmg",
                    artifactName = ArtifactNames.macosDmg(matrix.arch),
                    ifNoFilesFound = UploadArtifact.BehaviorIfNoFilesFound.Error,
                )
            }

            if (matrix.isWindows || matrix.isMacOS) {
                uploadDesktopPackage()
            }

            if (matrix.isUbuntu && matrix.isX64) {
                run(
                    name = "Build AppImage",
                    command = $$"""
                        # Download appimagetool
                        wget https://github.com/AppImage/appimagetool/releases/download/continuous/appimagetool-x86_64.AppImage
                        chmod +x appimagetool-x86_64.AppImage

                        # Bundle the external updater. It is copied out of the read-only AppImage mount before use.
                        appImageUpdateVersion="2.0.0-alpha-1-20251018"
                        appImageUpdateTool="appimageupdatetool-x86_64.AppImage"
                        wget "https://github.com/AppImageCommunity/AppImageUpdate/releases/download/$appImageUpdateVersion/$appImageUpdateTool"
                        echo "d976cdac667b03dee8cb23fb95ef74b042c406c5cbab3ff294d2b16efeaff84f  $appImageUpdateTool" | sha256sum -c -
                        chmod +x "$appImageUpdateTool"
                        
                        # Prepare AppDir
                        mkdir -p AppDir/usr
                        cp -r app/desktop/build/compose/binaries/main-release/app/Ani/* AppDir/usr
                        cp "$appImageUpdateTool" AppDir/usr/lib/app/resources/
                        
                        cp app/desktop/appResources/linux-x64/AppRun AppDir/AppRun
                        cp app/desktop/appResources/linux-x64/animeko.desktop AppDir/animeko.desktop
                        cp app/desktop/appResources/linux-x64/icon.png AppDir/icon.png
                        
                        # Fix permissions
                        chmod a+x AppDir/AppRun
                        chmod a+x AppDir/usr/bin/Ani

                        # The CEF helpers get their executable bit from restoreLinuxRuntimeExecutables,
                        # so assert rather than chmod. A chmod here would keep the AppImage green while
                        # the deb, the rpm and every direct user of createReleaseDistributable ship a
                        # runtime whose helpers cannot be spawned (#3259).
                        test -x AppDir/usr/lib/runtime/lib/jcef_helper
                        test -x AppDir/usr/lib/runtime/lib/cef_server
                        
                        # Build an AppImage whose zsync metadata points at this repository's release asset.
                        # Build with the final release filename so the generated zsync metadata keeps that name,
                        # then normalize the local filenames expected by the upload tasks below.
                        releaseTag="$GITHUB_REF_NAME"
                        releaseVersion="$(printf '%s' "$releaseTag" | sed 's/^v//')"
                        # Pull request merge refs contain '/', which must not become a path separator here.
                        releaseVersion="${releaseVersion//\//-}"
                        releaseAsset="ani-$releaseVersion-linux-x86_64.appimage"
                        updateInformation="zsync|https://github.com/$GITHUB_REPOSITORY/releases/download/$releaseTag/$releaseAsset.zsync"
                        ARCH=x86_64 ./appimagetool-x86_64.AppImage \
                          -u "$updateInformation" \
                          AppDir \
                          "$releaseAsset"
                        # Keep the zsync reusable on GitHub, d.myani.org and compatible mirrors.
                        sed -i "s|^URL:.*|URL: $releaseAsset|" "$releaseAsset.zsync"
                        mv "$releaseAsset" Animeko-x86_64.AppImage
                        mv "$releaseAsset.zsync" Animeko-x86_64.AppImage.zsync
                        """.trimIndent(),
                )
                // Expected output paths: Animeko-x86_64.AppImage and Animeko-x86_64.AppImage.zsync.
                // If changed, change also uploadDesktopDistributions in :ci-helper

                // zsync 元数据指向 Release 的资产, 对 CI 构建没有用, 只上传 AppImage.
                uploadFileArtifact(
                    path = "Animeko-x86_64.AppImage",
                    artifactName = ArtifactNames.linuxAppImage(matrix.arch),
                    ifNoFilesFound = UploadArtifact.BehaviorIfNoFilesFound.Error,
                )
            }
        }
    }

    /**
     * 上传 zip 发布包和增量更新清单. 开发者设置的「安装 CI 构建」以已安装的版本为基础增量拼包, 只下载有变化的文件;
     * 不压缩上传, 客户端才能按清单里的偏移用 Range 读取.
     */
    fun JobBuilder<*>.uploadDesktopPackage() {
        val packageName = ArtifactNames.desktopPackage(matrix.os, matrix.arch)
        runGradle(
            name = "Prepare desktop package",
            tasks = arrayOf(":ci-helper:prepareDevBuildDesktopPackage"),
            env = mapOf("DEV_BUILD_PACKAGE_NAME" to packageName),
        )
        if (matrix.isMacOS) {
            // macOS 的应用在下载阶段解压或拼好 .app 后要先通过签名校验才会安装. 打包后改动过 .app 而没有重签时这里会失败.
            run(
                name = "Verify code signature in $packageName",
                shell = Shell.Bash,
                command = shell(
                    $$"""
                        VERIFY_DIR="$(mktemp -d)"
                        unzip -q "ci-helper/build/dev-build-package/$$packageName" -d "$VERIFY_DIR"
                        codesign --verify --deep --strict "$VERIFY_DIR"/*.app
                        rm -rf "$VERIFY_DIR"
                    """.trimIndent(),
                ),
            )
        }
        for (fileName in listOf(packageName, ArtifactNames.desktopPackageManifest(matrix.os, matrix.arch))) {
            uploadFileArtifact(
                path = "ci-helper/build/dev-build-package/$fileName",
                ifNoFilesFound = UploadArtifact.BehaviorIfNoFilesFound.Error,
            )
        }
    }

    /**
     * 自动更新端到端测试的驱动器 (tools/desktop-update-e2e) 打成独立 jar 上传, Verify job 用它对下载的产物跑测试, 见 addDesktopUpdateE2e.
     */
    fun JobBuilder<*>.uploadUpdateE2eRunner() {
        if (!matrix.uploadDesktopInstallers || !(matrix.isWindows || matrix.isMacOS)) return
        runGradle(
            name = "Build update E2E runner",
            tasks = arrayOf(":tools:desktop-update-e2e:standaloneJar"),
        )
        usesWithAttempts(
            name = "Upload update E2E runner",
            action = UploadArtifact(
                name = ArtifactNames.updateE2eRunner(matrix.os, matrix.arch),
                path_Untyped = "tools/desktop-update-e2e/build/libs/desktop-update-e2e.jar",
                overwrite = true,
                ifNoFilesFound = UploadArtifact.BehaviorIfNoFilesFound.Error,
            ),
        )
    }

    fun JobBuilder<*>.uploadComposeLogs() {
        if (matrix.uploadDesktopInstallers) {
            uses(
                name = "Upload compose logs",
                `if` = expr { always() },
                action = UploadArtifact(
                    name = "compose-logs-${matrix.runner.id}",
                    path_Untyped = "app/desktop/build/compose/logs",
                ),
            )
        }
    }

    fun JobBuilder<*>.cleanupTempFiles() {
        if (matrix.selfHosted and matrix.isMacOSAArch64) {
            run(
                name = "Cleanup temp files",
                command = shell("""chmod +x ./ci-helper/cleanup-temp-files-macos.sh && ./ci-helper/cleanup-temp-files-macos.sh"""),
                continueOnError = true,
            )
        }
    }

    inner class CIHelper(
        releaseIdExpr: String,
        private val gitTag: GitTag,
    ) {
        private val ciHelperSecrets: Map<String, String> = mapOf(
            "GITHUB_TOKEN" to expr { secrets.GITHUB_TOKEN },
            "GITHUB_REPOSITORY" to expr { secrets.GITHUB_REPOSITORY },
            "CI_RELEASE_ID" to expr { releaseIdExpr },
            "CI_TAG" to expr { gitTag.tagExpr },
            "UPLOAD_TO_S3" to "true",
            "AWS_ACCESS_KEY_ID" to expr { secrets.AWS_ACCESS_KEY_ID },
            "AWS_SECRET_ACCESS_KEY" to expr { secrets.AWS_SECRET_ACCESS_KEY },
            "AWS_BASEURL" to expr { secrets.AWS_BASEURL },
            "AWS_REGION" to expr { secrets.AWS_REGION },
            "AWS_BUCKET" to expr { secrets.AWS_BUCKET },
            "APPSTORE_API_KEY_ID" to expr { secrets.APPSTORE_API_KEY_ID },
            "APPSTORE_API_PRIVATE_KEY" to expr { secrets.APPSTORE_API_PRIVATE_KEY },
            "APPSTORE_ISSUER_ID" to expr { secrets.APPSTORE_ISSUER_ID },
            "APPLE_DEVELOPER_TEAM_ID" to expr { secrets.APPLE_DEVELOPER_TEAM_ID },
            "APPSTORE_PROVISIONING_PROFILE" to expr { secrets.APPSTORE_PROVISIONING_PROFILE },
            "APPLE_DISTRIBUTION_PRIVATE_KEY_PFX" to expr { secrets.APPLE_DISTRIBUTION_PRIVATE_KEY_PFX },
            "APPLE_DISTRIBUTION_PRIVATE_KEY_PFX_IMPORT_PWD" to expr { secrets.APPLE_DISTRIBUTION_PRIVATE_KEY_PFX_IMPORT_PWD },
        )

        fun JobBuilder<*>.uploadAndroidApkToCloud() {
            if (matrix.uploadApk) {
                runGradle(
                    name = "Upload Android APK for Release",
                    tasks = arrayOf(":ci-helper:uploadAndroidApk", "\"--no-configuration-cache\""),
                    env = ciHelperSecrets,
                )
                runGradle(
                    name = "Upload Android TV APK for Release",
                    tasks = arrayOf(":ci-helper:uploadAndroidTvApk", "\"--no-configuration-cache\""),
                    env = ciHelperSecrets,
                )
            }
        }

        fun JobBuilder<*>.generateQRCodeAndUpload() {
            if (matrix.uploadApk and matrix.buildAllAndroidAbis) {
                uses(
                    name = "Generate QR code for APK (GitHub)",
                    `if` = condition,
                    action = Qrcode_Untyped(
                        text_Untyped = """https://github.com/open-ani/animeko/releases/download/${expr { gitTag.tagExpr }}/ani-${expr { gitTag.tagVersionExpr }}-universal.apk""",
                        path_Untyped = "apk-qrcode-github.png",
                    ),
                )
                uses(
                    name = "Generate QR code for APK (Cloudflare)",
                    `if` = condition,
                    action = Qrcode_Untyped(
                        text_Untyped = """https://d.myani.org/${expr { gitTag.tagExpr }}/ani-${expr { gitTag.tagVersionExpr }}-universal.apk""",
                        path_Untyped = "apk-qrcode-cloudflare.png",
                    ),
                )
                runGradle(
                    name = "Upload QR code",
                    `if` = condition,
                    tasks = arrayOf(":ci-helper:uploadAndroidApkQR", "\"--no-configuration-cache\""),
                    env = ciHelperSecrets,
                )
                uses(
                    name = "Generate QR code for iOS (GitHub)",
                    `if` = condition,
                    action = Qrcode_Untyped(
                        text_Untyped = """https://github.com/open-ani/animeko/releases/download/${expr { gitTag.tagExpr }}/ani-${expr { gitTag.tagVersionExpr }}.ipa""",
                        path_Untyped = "ipa-qrcode-github.png",
                    ),
                )
                uses(
                    name = "Generate QR code for iOS (Cloudflare)",
                    `if` = condition,
                    action = Qrcode_Untyped(
                        text_Untyped = """https://d.myani.org/${expr { gitTag.tagExpr }}/ani-${expr { gitTag.tagVersionExpr }}.ipa""",
                        path_Untyped = "ipa-qrcode-cloudflare.png",
                    ),
                )
                runGradle(
                    name = "Upload QR code",
                    `if` = condition,
                    tasks = arrayOf(":ci-helper:uploadIosIpaQR", "\"--no-configuration-cache\""),
                    env = ciHelperSecrets,
                )
            }
        }

        fun JobBuilder<*>.uploadDesktopInstallers() {
            if (matrix.uploadDesktopInstallers) {
                runGradle(
                    name = "Upload Desktop Installers",
                    tasks = arrayOf(":ci-helper:uploadDesktopInstallers", "\"--no-configuration-cache\""),
                    env = ciHelperSecrets,
                )
            }
        }

        fun JobBuilder<*>.uploadIosIpa() {
            if (matrix.uploadIpa) {
                uploadFileArtifact(
                    path = "app/ios/build/archives/release/Animeko.ipa",
                    artifactName = ArtifactNames.iosIpa("release"),
                )
                runGradle(
                    name = "Upload iOS Release IPA to Bucket",
                    tasks = arrayOf(":ci-helper:uploadIosIpa"),
                    env = ciHelperSecrets,
                )
            }
        }

        fun JobBuilder<*>.buildIosSignedIpaRelease() {
            if (matrix.uploadIpa) {
                runGradle(
                    name = "Build iOS Signed Release IPA",
                    tasks = arrayOf(":app:ios:buildSignedReleaseIpa"),
                    maxAttempts = 3,
                    env = ciHelperSecrets,
                )
            }
        }

        fun JobBuilder<*>.uploadAppStoreConnectTestflight() {
            if (matrix.uploadIpa) {
                runGradle(
                    name = "Upload AppStore Testflight",
                    tasks = arrayOf(":ci-helper:uploadAppStoreConnectTestflight"),
                    env = ciHelperSecrets,
                    maxAttempts = 6,
                )
            }
        }
    }
}

/// ENV

object Secrets {
    val SecretsContext.GITHUB_REPOSITORY by SecretsContext.propertyToExprPath
    val SecretsContext.SIGNING_RELEASE_STOREFILE by SecretsContext.propertyToExprPath
    val SecretsContext.SIGNING_RELEASE_STOREPASSWORD by SecretsContext.propertyToExprPath
    val SecretsContext.SIGNING_RELEASE_KEYALIAS by SecretsContext.propertyToExprPath
    val SecretsContext.SIGNING_RELEASE_KEYPASSWORD by SecretsContext.propertyToExprPath

    val SecretsContext.AWS_ACCESS_KEY_ID by SecretsContext.propertyToExprPath
    val SecretsContext.AWS_SECRET_ACCESS_KEY by SecretsContext.propertyToExprPath
    val SecretsContext.AWS_BASEURL by SecretsContext.propertyToExprPath
    val SecretsContext.AWS_REGION by SecretsContext.propertyToExprPath
    val SecretsContext.AWS_BUCKET by SecretsContext.propertyToExprPath
    val SecretsContext.DANDANPLAY_APP_ID by SecretsContext.propertyToExprPath
    val SecretsContext.DANDANPLAY_APP_SECRET by SecretsContext.propertyToExprPath
    val SecretsContext.SENTRY_DSN by SecretsContext.propertyToExprPath
    val SecretsContext.ANALYTICS_SERVER by SecretsContext.propertyToExprPath
    val SecretsContext.ANALYTICS_KEY by SecretsContext.propertyToExprPath

    val SecretsContext.GOOGLE_SERVICES_JSON by SecretsContext.propertyToExprPath
    val SecretsContext.OPENAI_API_KEY by SecretsContext.propertyToExprPath
    val SecretsContext.FIREBASE_GA_APP_ID by SecretsContext.propertyToExprPath
    val SecretsContext.FIREBASE_GA_API_SECRET by SecretsContext.propertyToExprPath
    val SecretsContext.APPSTORE_API_KEY_ID by SecretsContext.propertyToExprPath
    val SecretsContext.APPSTORE_API_PRIVATE_KEY by SecretsContext.propertyToExprPath
    val SecretsContext.APPSTORE_ISSUER_ID by SecretsContext.propertyToExprPath
    val SecretsContext.APPLE_DEVELOPER_TEAM_ID by SecretsContext.propertyToExprPath
    val SecretsContext.APPSTORE_PROVISIONING_PROFILE by SecretsContext.propertyToExprPath
    val SecretsContext.APPLE_DISTRIBUTION_PRIVATE_KEY_PFX by SecretsContext.propertyToExprPath
    val SecretsContext.APPLE_DISTRIBUTION_PRIVATE_KEY_PFX_IMPORT_PWD by SecretsContext.propertyToExprPath
}

/// EXTENSIONS

val GitHubContext.isAnimekoRepository
    get() = """$repository == 'open-ani/animeko'"""

val GitHubContext.isPullRequest
    get() = """$event_name == 'pull_request'"""

val GitHubContext.isPush
    get() = """$event_name == 'push'"""

/**
 * 能读取仓库 secrets 的运行: 本仓库的 push 与手动运行, 以及来自本仓库分支的 PR. fork 的 PR 读不到 secrets.
 */
val GitHubContext.hasRepositorySecrets
    get() = isAnimekoRepository and (!isPullRequest or "github.event.pull_request.head.repo.full_name == $repository")

val MatrixInstance.isX64 get() = arch == Arch.X64
val MatrixInstance.isAArch64 get() = arch == Arch.AARCH64

val MatrixInstance.isMacOS get() = os == OS.MACOS
val MatrixInstance.isWindows get() = os == OS.WINDOWS
val MatrixInstance.isUbuntu get() = os == OS.UBUNTU
val MatrixInstance.isUnix get() = (os == OS.UBUNTU) or (os == (OS.MACOS))

val MatrixInstance.isMacOSAArch64 get() = (os == OS.MACOS) and (arch == Arch.AARCH64)
val MatrixInstance.isWindowsAArch64 get() = (os == OS.WINDOWS) and (arch == Arch.AARCH64)

// only for highlighting (though this does not work in KT 2.1.0)
fun shell(@Language("shell") command: String) = command

infix fun String.and(other: String) = "($this) && ($other)"
infix fun String.or(other: String) = "($this) || ($other)"

// 由于 infix 优先级问题, 这里要求使用传统调用方式.
fun String.eq(other: OS) = this.eq(other.toString())
fun String.eq(other: String) = "($this == '$other')"
fun String.eq(other: Boolean) = "($this == $other)"
fun String.neq(other: String) = "($this != '$other')"
fun String.neq(other: Boolean) = "($this != $other)"

operator fun String.not() = "!($this)"

/**
 * 以 `archive: false` 上传单个文件: 下载得到的就是文件本身, 不再包一层 zip. 这时 artifact 名就是文件名.
 *
 * [artifactName] 与 [path] 的文件名不同时, 先把文件复制成 [artifactName]. [path] 可以是 glob, 但只能匹配一个文件;
 * 没有匹配时按 [ifNoFilesFound] 处理.
 *
 * `name` 只在 `overwrite` 删除上一次尝试留下的同名 artifact 时用到, 要设成文件名才能删对 (actions/upload-artifact#769).
 */
fun JobBuilder<*>.uploadFileArtifact(
    path: String,
    artifactName: String = path.substringAfterLast('/'),
    ifNoFilesFound: UploadArtifact.BehaviorIfNoFilesFound = UploadArtifact.BehaviorIfNoFilesFound.Warn,
) {
    val uploadPath = if (artifactName == path.substringAfterLast('/')) {
        path
    } else {
        val stagedPath = "file-artifacts/$artifactName"
        run(
            name = "Prepare $artifactName",
            shell = Shell.Bash,
            command = shell(
                $$"""
                    mkdir -p file-artifacts
                    rm -f "$$stagedPath"
                    if ls $$path > /dev/null 2>&1; then cp $$path "$$stagedPath"; fi
                """.trimIndent(),
            ),
        )
        stagedPath
    }
    usesWithAttempts(
        name = "Upload $artifactName",
        action = UploadArtifact(
            name = artifactName,
            path_Untyped = uploadPath,
            overwrite = true,
            ifNoFilesFound = ifNoFilesFound,
            _customInputs = mapOf("archive" to "false"),
            _customVersion = "v7",
        ),
    )
}

/**
 * Unroll attempts at compile time.
 *
 * 例如, [maxAttempts] 为 3 时, 这个函数将会添加三个 step.
 * 当第一个 step 完成时, 后面的两个 step 都会被跳过.
 * 如果第一个 step 失败了, 则继续执行第二个 step.
 */
fun <T : Action.Outputs> JobBuilder<*>.usesWithAttempts(
    @Suppress("UNUSED_PARAMETER")
    vararg pleaseUseNamedArguments: Unit,
    action: Action<T>,
    name: String? = null,
    env: Map<String, String> = mapOf(),
    @SuppressWarnings("FunctionParameterNaming")
    `if`: String? = null,
    condition: String? = null,
    continueOnError: Boolean? = null,
    timeoutMinutes: Int? = null,
    @SuppressWarnings("FunctionParameterNaming")
    _customArguments: Map<String, @Contextual Any> = mapOf(),

    // ADDED:
    maxAttempts: Int? = when (action) {
        is DownloadArtifact -> 3
        is UploadArtifact -> 3
        else -> null
    },
) {
    if (maxAttempts == null) {
        uses(
            // calls member
            action = action,
            name = name,
            env = env,
            `if` = `if`,
            condition = condition,
            continueOnError = continueOnError,
            timeoutMinutes = timeoutMinutes,
            _customArguments = _customArguments,
        )
        return
    }
    require(maxAttempts > 0) { "maxAttempts must be greater than 0" }

    fun unroll(attemptNumber: Int, previousAttempt: ActionStep<T>?) = uses(
        action = action,
        name = "$name (Attempt #$attemptNumber)",
        env = env,
        `if` = if (previousAttempt == null) {
            // First attempt
            `if`
        } else {
            // 前一步失败了就重试, 否则跳过重试
            expr { previousAttempt.outcome.eq(AbstractResult.Status.Failure) }
        },
        condition = condition,
        continueOnError = if (continueOnError == true) {
            // 整个 task 允许失败, 所以一直都 continueOnError
            true
        } else {
            // Last step does not allow failure
            attemptNumber != maxAttempts
        },
        timeoutMinutes = timeoutMinutes,
        _customArguments = _customArguments,
    )

    // First attempt
    var previousAttempt = unroll(1, null)
    repeat(maxAttempts - 1) {
        previousAttempt = unroll(it + 2, previousAttempt)
    }
}


/**
 * Unroll attempts at compile time.
 *
 * 例如, [maxAttempts] 为 3 时, 这个函数将会添加三个 step.
 * 当第一个 step 完成时, 后面的两个 step 都会被跳过.
 * 如果第一个 step 失败了, 则继续执行第二个 step.
 */
fun JobBuilder<*>.runWithAttempts(
    @Suppress("UNUSED_PARAMETER")
    vararg pleaseUseNamedArguments: Unit,
    command: String,
    name: String? = null,
    env: Map<String, String> = mapOf(),
    @SuppressWarnings("FunctionParameterNaming")
    `if`: String? = null,
    condition: String? = null,
    continueOnError: Boolean? = null,
    timeoutMinutes: Int? = 180, // CHANGED default
    shell: Shell? = null,
    workingDirectory: String? = null,
    @SuppressWarnings("FunctionParameterNaming")
    _customArguments: Map<String, @Contextual Any> = mapOf(),

    // ADDED:
    maxAttempts: Int? = 2,
) {
    if (maxAttempts == null) {
        run(
            // calls member
            command = command,
            name = name,
            env = env,
            `if` = `if`,
            condition = condition,
            continueOnError = continueOnError,
            timeoutMinutes = timeoutMinutes,
            shell = shell,
            workingDirectory = workingDirectory,
            _customArguments = _customArguments,
        )
        return
    }
    require(maxAttempts > 0) { "maxAttempts must be greater than 0" }

    fun unroll(attemptNumber: Int, previousAttempt: CommandStep?) = run(
        command = command,
        name = "$name (Attempt #$attemptNumber)",
        env = env,
        `if` = if (previousAttempt == null) {
            // First attempt
            `if`
        } else {
            // 前一步失败了就重试, 否则跳过重试
            expr { previousAttempt.outcome.eq(AbstractResult.Status.Failure) }
        },
        condition = condition,
        continueOnError = if (continueOnError == true) {
            // 整个 task 允许失败, 所以一直都 continueOnError
            true
        } else {
            // Last step does not allow failure
            attemptNumber != maxAttempts
        },
        timeoutMinutes = timeoutMinutes,
        shell = shell,
        workingDirectory = workingDirectory,
        _customArguments = _customArguments,
    )

    // First attempt
    var previousAttempt = unroll(1, null)
    repeat(maxAttempts - 1) {
        previousAttempt = unroll(it + 2, previousAttempt)
    }
}
