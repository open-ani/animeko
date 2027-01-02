/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.desktop

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.LocalContextMenuRepresentation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import me.him188.ani.app.data.models.preference.DarkMode
import me.him188.ani.app.data.models.preference.DebugSettings
import me.him188.ani.app.data.models.preference.UISettings
import me.him188.ani.app.data.persistent.database.BundledSqliteInterpositionGuard
import me.him188.ani.app.data.repository.SavedWindowState
import me.him188.ani.app.data.repository.WindowStateRepository
import me.him188.ani.app.data.repository.user.SettingsRepository
import me.him188.ani.app.data.repository.user.UserRepository
import me.him188.ani.app.desktop.storage.AppFolderResolver
import me.him188.ani.app.desktop.storage.AppInfo
import me.him188.ani.app.desktop.window.WindowFrame
import me.him188.ani.app.domain.settings.ProxyProvider
import me.him188.ani.app.domain.update.UpdateManager
import me.him188.ani.app.navigation.AniNavigator
import me.him188.ani.app.navigation.LocalNavigator
import me.him188.ani.app.platform.AniBuildConfigDesktop
import me.him188.ani.app.platform.AniCefApp
import me.him188.ani.app.platform.AppStartupTasks
import me.him188.ani.app.platform.DesktopContext
import me.him188.ani.app.platform.ExtraWindowProperties
import me.him188.ani.app.platform.JvmLogHelper
import me.him188.ani.app.platform.LocalContext
import me.him188.ani.app.platform.PlatformWindow
import me.him188.ani.app.platform.StartupTimeMonitor
import me.him188.ani.app.platform.StepName
import me.him188.ani.app.platform.create
import me.him188.ani.app.platform.createAppRootCoroutineScope
import me.him188.ani.app.platform.currentAniBuildConfig
import me.him188.ani.app.platform.getCommonKoinModule
import me.him188.ani.app.platform.startCommonKoinModule
import me.him188.ani.app.platform.trace.recordAppStart
import me.him188.ani.app.platform.window.HandleWindowsWindowProc
import me.him188.ani.app.platform.window.LocalTitleBarThemeController
import me.him188.ani.app.platform.window.WindowsWindowUtils
import me.him188.ani.app.platform.window.rememberLayoutHitTestOwner
import me.him188.ani.app.platform.window.setTitleBar
import me.him188.ani.app.tools.update.DesktopUpdateInstaller
import me.him188.ani.app.tools.update.UpdateInstaller
import me.him188.ani.app.torrent.anitorrent.AnitorrentLibraryLoader
import me.him188.ani.app.ui.foundation.LocalPlatform
import me.him188.ani.app.ui.foundation.LocalWindowState
import me.him188.ani.app.ui.foundation.WindowDropHost
import me.him188.ani.app.ui.foundation.input.ProvideTouchViewConfiguration
import me.him188.ani.app.ui.foundation.effects.OverrideCaptionButtonAppearance
import me.him188.ani.app.ui.foundation.ifThen
import me.him188.ani.app.ui.foundation.layout.LocalAppWindowVisible
import me.him188.ani.app.ui.foundation.layout.LocalPlatformWindow
import me.him188.ani.app.ui.foundation.layout.LocalSecondaryWindowFrame
import me.him188.ani.app.ui.foundation.layout.isSystemInFullscreen
import me.him188.ani.app.ui.foundation.navigation.LocalOnBackPressedDispatcherOwner
import me.him188.ani.app.ui.foundation.navigation.OnBackPressedDispatcher
import me.him188.ani.app.ui.foundation.navigation.SkikoOnBackPressedDispatcherOwner
import me.him188.ani.app.ui.foundation.navigation.BackKeyEventHandler
import me.him188.ani.app.ui.foundation.rememberRetryingClipboard
import me.him188.ani.app.ui.foundation.theme.AniThemeDefaults
import me.him188.ani.app.ui.foundation.theme.LocalSystemDarkThemeOverride
import me.him188.ani.app.ui.foundation.theme.LocalThemeSettings
import me.him188.ani.app.ui.foundation.theme.isSystemInDarkThemeDetected
import me.him188.ani.app.ui.foundation.widgets.LocalToaster
import me.him188.ani.app.ui.foundation.widgets.Toast
import me.him188.ani.app.ui.foundation.widgets.ToastViewModel
import me.him188.ani.app.ui.foundation.widgets.Toaster
import me.him188.ani.app.ui.main.AniApp
import me.him188.ani.app.ui.main.AniAppContent
import me.him188.ani.app.ui.update.InstallPackageDropDialogs
import me.him188.ani.app.ui.update.rememberDropInstallPackageState
import me.him188.ani.app.ui.update.rememberInstallPackageDropHandler
import me.him188.ani.app.videoplayer.player.MpvRuntimeDiagnostics
import me.him188.ani.app.videoplayer.player.MpvRuntimeStatus
import me.him188.ani.app.videoplayer.player.createMpvRuntimeFailure
import me.him188.ani.desktop.generated.resources.Res
import me.him188.ani.desktop.generated.resources.a_round
import me.him188.ani.utils.analytics.Analytics
import me.him188.ani.utils.analytics.AnalyticsConfig
import me.him188.ani.utils.analytics.AnalyticsImpl
import me.him188.ani.utils.analytics.AnalyticsSecrets
import me.him188.ani.utils.logging.debug
import me.him188.ani.utils.logging.error
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.trace
import me.him188.ani.utils.logging.warn
import me.him188.ani.utils.platform.currentPlatform
import me.him188.ani.utils.platform.currentPlatformDesktop
import me.him188.ani.utils.platform.isMacOS
import me.him188.ani.utils.platform.isWindows
import me.him188.ani.utils.video.enhancement.shader.provider.VideoEnhancementShaderProvider
import org.jetbrains.compose.resources.painterResource
import org.koin.core.context.startKoin
import org.openani.mediamp.ffmpeg.FFmpegKit
import org.openani.mediamp.mpv.MPVHandle
import java.awt.Desktop
import java.awt.Frame
import java.io.File
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Locale
import kotlin.io.path.absolutePathString
import kotlin.system.exitProcess


private val logger by lazy { logger("Ani") }
private inline val toplevelLogger get() = logger

object AniDesktop {
//    init {
    // 如果要在视频上面显示弹幕或者播放按钮需要在启动的时候设置 system's blending 并且使用1.6.1之后的 Compose 版本
    // system's blending 在windows 上还是有问题，使用 EmbeddedMediaPlayerComponent 还是不会显示视频，但是在Windows 系统上使用 CallbackMediaPlayerComponent 就没问题。
    // See https://github.com/open-ani/ani/issues/115#issuecomment-2092567727
//        System.setProperty("compose.interop.blending", "true")
//    }

    init {
        System.setProperty("native.encoding", "UTF-8")
    }

    /**
     * 加载 mpv 运行时, 并把结果记到 [status]. 加载失败时按清单逐个加载原生库做诊断, 播放页据此显示原因, 不创建播放器.
     */
    private fun prepareMpvLibraries(composeResDir: String, status: MpvRuntimeStatus) {
        // mediamp composite 开发时直接加载本地编译的 JNI wrapper (见 local.properties 的 ani.build.mediamp.mpv.devNativeDir).
        // 从 IDE 运行时 mediamp 把 classpath 上的运行时解压到临时目录, 目录未知, 为 null.
        val runtimeDirectory = System.getProperty("mediamp.mpv.dev.native.dir")
            ?: composeResDir.takeIf { currentProcessName()?.contains("java") != true }
        try {
            if (runtimeDirectory != null) {
                MPVHandle.setRuntimeLibraryDirectory(runtimeDirectory, false)
            } else {
                MPVHandle.useDefaultRuntimeLibraryDirectory()
            }
            val mpvLogger = logger<MPVHandle>()
            // mpv_log_level in https://github.com/mpv-player/mpv/blob/master/include/mpv/client.h
            MPVHandle.setLogHandler {
                val prefix = it.prefix.padStart(9, ' ')
                val handle = "0x${it.instanceHandle.toHexString().trimStart('0')}"
                if (it.level in 1..20) {
                    mpvLogger.error { "[$prefix@$handle] ${it.line}" }
                } else if (it.level <= 30) {
                    mpvLogger.warn { "[$prefix@$handle] ${it.line}" }
                } else if (it.level <= 40) {
                    mpvLogger.info { "[$prefix@$handle] ${it.line}" }
                } else if (it.level <= 50) {
                    mpvLogger.debug { "[$prefix@$handle] ${it.line}" }
                } else {
                    mpvLogger.trace { "[$prefix@$handle] ${it.line}" }
                }
            }
            logger.info { "mediampv is loaded." }
            status.markAvailable()
        } catch (e: Throwable) {
            logger.error(e) { "Failed to load libmpv component of mediamp." }
            val diagnosis = runtimeDirectory?.let { directory ->
                runCatching { MpvRuntimeDiagnostics.diagnose(File(directory)) }
                    .onFailure { logger.error(it) { "Failed to diagnose the mpv runtime." } }
                    .getOrNull()
            }
            if (diagnosis != null) {
                val loadFailure = diagnosis.loadFailure
                logger.error {
                    "mpv runtime diagnosis: directory=${diagnosis.runtimeDirectory.absolutePath}, " +
                            "missing=${diagnosis.missingFiles}, " +
                            "firstLoadFailure=${loadFailure?.fileName}, " +
                            "code=${loadFailure?.error?.code}, message=${loadFailure?.describeError()}"
                }
            }
            status.markUnavailable(createMpvRuntimeFailure(e, diagnosis, currentAniBuildConfig.versionName))
        }
    }

    private fun calculateWindowSize(
        desiredWidth: Dp,
        desiredHeight: Dp,
        screenSize: DpSize = ScreenUtils.getScreenSize()
    ): DpSize {
        return DpSize(
            width = if (desiredWidth > screenSize.width) screenSize.width else desiredWidth,
            height = if (desiredHeight > screenSize.height) screenSize.height else desiredHeight,
        )
    }

    private fun isRunningUnderWine(): Boolean {
        return if (currentPlatform().isWindows()) {
            Advapi32Util.registryKeyExists(WinReg.HKEY_LOCAL_MACHINE, "Software\\Wine")
        } else {
            false
        }
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val startupTimeMonitor = StartupTimeMonitor()

        val originalExceptionHandler = Thread.currentThread().uncaughtExceptionHandler
        Thread.currentThread().uncaughtExceptionHandler = Thread.UncaughtExceptionHandler { t, e ->
            logger.error(e) { "!!!ANI FATAL EXCEPTION!!!" }
            e.printStackTrace()
            Thread.sleep(1000) // wait for logging to finish
            originalExceptionHandler.uncaughtException(t, e)
            Thread.sleep(5000)
            exitProcess(1)
        }
        startupTimeMonitor.mark(StepName.UncaughtExceptionHandler)

        val projectDirectories = AppFolderResolver.INSTANCE.resolve(
            AppInfo(
                "me",
                "Him188",
                if (AniBuildConfigDesktop.isDebug) "Ani-debug" else "Ani",
            ),
        )
        val dataDir = projectDirectories.data
        val cacheDir = projectDirectories.cache
        startupTimeMonitor.mark(StepName.ProjectDirectories)

        val logsDir = dataDir.resolve("logs").toFile().apply { mkdirs() }

        Log4j2Config.configureLogging(logsDir)
        Thread.setDefaultUncaughtExceptionHandler(
            LoggingUncaughtExceptionHandler(Thread.getDefaultUncaughtExceptionHandler()),
        )

        if (AniBuildConfigDesktop.isDebug) {
            logger.info { "Debug mode enabled" }
        }
        AppStartupTasks.printVersions()
        startupTimeMonitor.mark(StepName.Logging)

        logger.info { "dataDir: file://${dataDir.absolutePathString().replace(" ", "%20")}" }
        logger.info { "cacheDir: file://${cacheDir.absolutePathString().replace(" ", "%20")}" }
        logger.info { "logsDir: file://${logsDir.absolutePath.replace(" ", "%20")}" }
        val coroutineScope = createAppRootCoroutineScope()

        coroutineScope.launch(Dispatchers.IO) {
            kotlin.runCatching {
                JvmLogHelper.deleteOldLogs(logsDir.toPath())
            }.onFailure {
                logger.error(it) { "Failed to delete old logs" }
            }
        }


        val defaultSize = DpSize(1301.dp, 855.dp)
        // Get the screen size as a Dimension object
        val windowState = WindowState(
            size = kotlin.runCatching {
                calculateWindowSize(defaultSize.width, defaultSize.height)
            }.onFailure {
                logger.error(it) { "Failed to calculate window size" }
            }.getOrElse {
                defaultSize
            },
            position = WindowPosition.Aligned(Alignment.Center),
        )
        val context = DesktopContext(
            windowState,
            dataDir.toFile(),
            cacheDir.toFile(),
            logsDir,
            ExtraWindowProperties(),
        )
        startupTimeMonitor.mark(StepName.WindowAndContext)

        // Covers constraint 2 in BundledSqliteInterpositionGuard: nothing about JCEF startup routes
        // through the guard, so this explicit call is the only thing keeping the bundled sqlite
        // ahead of the system libsqlite3 that CEF pulls in through NSS.
        BundledSqliteInterpositionGuard.install(cacheDir)

        SingleInstanceChecker.instance.ensureSingleInstance()
        startupTimeMonitor.mark(StepName.SingletonChecker)

        coroutineScope.launch(Dispatchers.IO) {
            // since 3.4.0, anitorrent 增加后不兼容 QB 数据
            cacheDir.toFile().resolve("torrent").let {
                if (it.exists()) {
                    it.deleteRecursively()
                }
            }
        }

        val koin = startKoin {
            modules(getCommonKoinModule({ context }, coroutineScope))
            modules(getDesktopModules({ context }, coroutineScope))
        }.startCommonKoinModule(context, coroutineScope)
        startupTimeMonitor.mark(StepName.Modules)

        // Startup ok, run test task if needed
        System.getenv("ANIMEKO_DESKTOP_TEST_TASK")?.let { taskName ->
            logger.info { "Running test task: $taskName" }

            val argc = System.getenv("ANIMEKO_DESKTOP_TEST_ARGC")?.toIntOrNull() ?: 0
            val args = (0 until argc).mapNotNull { i ->
                System.getenv("ANIMEKO_DESKTOP_TEST_ARGV_$i")
            }
            TestTasks.handleTestTask(taskName, args, context)
        }
        val settingsRepository = koin.koin.get<SettingsRepository>()
        val userRepository = koin.koin.get<UserRepository>()

        coroutineScope.launch {
            settingsRepository.videoResolverSettings.flow
                .map { it.effectiveDataSourceBrowserConcurrency }
                .distinctUntilChanged()
                .collect { AniCefApp.configureDataSourceBrowserLimit(it) }
        }

        val setLocaleJob = coroutineScope.launch {
            settingsRepository.uiSettings.flow.first().appLanguage?.platformLocale?.let {
                logger.info { "Set locale to $it" }
                Locale.setDefault(it)
            }
        }

        val analyticsInitializer = coroutineScope.launch {
            val settings = settingsRepository.analyticsSettings.flow.first()
            settingsRepository.analyticsSettings.update { settings }
            if (settings.isBugReportEnabled) {
                AppStartupTasks.initializeSentry(settings.deviceId)
            }
            if (settings.isAnalyticsEnabled) {
                AppStartupTasks.initializeAnalytics {
                    AnalyticsImpl(
                        AnalyticsConfig.create(),
                        settings.deviceId,
                        userId = { userRepository.selfInfoFlow.first()?.id },
                        AnalyticsSecrets(
                            apiSecret = AniBuildConfigDesktop.firebaseGAApiSecret,
                            firebaseAppId = AniBuildConfigDesktop.firebaseGAAppId,
                        ),
                        coroutineScope.coroutineContext,
                    ).apply {
//                        AniBuildConfigDesktop.fireabseApplicationId
//                        FirebasePlatform.initializeFirebasePlatform(
//                            AniFirebasePlatform(context.dataStoresDesktop.firebaseDataStore),
//                        )
//                        Firebase.initialize(
//                            android.app.Activity(),
//                            options = FirebaseOptions(
//                                applicationId = AniBuildConfigDesktop.firebaseGAAppId,
//                                apiKey = AniBuildConfigDesktop.firebaseApiKey,
//                                storageBucket = AniBuildConfigDesktop.firebaseStorageBucket,
//                                projectId = AniBuildConfigDesktop.firebaseProjectId,
//                                gaTrackingId = AniBuildConfigDesktop.firebaseGATrackingId,
//                            ),
//                        )
                        init()
                    }
                }
            }
        }

        // 为什么是这个目录?
        // CMP 打包 task 会把 resource dir 放到 jar 包的目录里
        // 我们 hack 打包 task 把包含 runtime library 的 jar 包解压到那一堆 jar 包的目录
        val composeResDir = File(System.getProperty("compose.application.resources.dir"))
            .parentFile.absolutePath

        val loadLibraryJob = coroutineScope.launch(Dispatchers.IO) {
            configureLibrariesAndResources(composeResDir)
        }

        // Initialize CEF application.
        coroutineScope.launch {
            logger.info { "[JCEF init] awaiting anitorrent and FFmpegKit." }
            try {
                analyticsInitializer.join()
                loadLibraryJob.join()
            } catch (_: Throwable) {
            }
            // Load anitorrent libraries before JCEF, so they won't load at the same time.
            // We suspect concurrent loading of native libraries may cause some issues #1121.

            // mpv 的 native 库先于 JCEF 加载, 两者不同时加载. mpv 不使用代理, 在读取代理设置之前加载:
            // 读取失败时播放页仍然拿到 mpv 的加载结果, 不会一直显示加载中.
            val mpvRuntimeStatus = koin.koin.get<MpvRuntimeStatus>()
            try {
                mpvRuntimeStatus.trackLoading(currentAniBuildConfig.versionName) {
                    withContext(Dispatchers.IO) {
                        prepareMpvLibraries(composeResDir, mpvRuntimeStatus)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // trackLoading 已把 mpv 标记为不可用, 播放页显示这个异常. JCEF 照常初始化.
                logger.error(e) { "Failed to load the mpv runtime." }
            }

            val proxySettings = koin.koin.get<ProxyProvider>()
                .proxy.first()

            logger.info { "[JCEF init] initializing AniCefApp." }
            AniCefApp.initialize(
                logDir = dataDir.toFile().resolve("logs"),
                cacheDir = cacheDir.toFile().resolve("jcef-cache"),
                proxyServer = proxySettings?.url,
                proxyAuthUsername = proxySettings?.authorization?.username,
                proxyAuthPassword = proxySettings?.authorization?.password,
                proxyBypassHosts = proxySettings?.bypassHosts.orEmpty(),
            )
            logger.info { "[JCEF init] AniCefApp is initialized." }
        }

        coroutineScope.launch {
            kotlin.runCatching {
                val desktopUpdateInstaller = koin.koin.get<UpdateInstaller>() as DesktopUpdateInstaller
                desktopUpdateInstaller.deleteOldUpdater()
            }.onFailure {
                logger.error(it) { "Failed to delete update installer" }
            }

            kotlin.runCatching {
                koin.koin.get<UpdateManager>().deleteInstalledFiles()
            }.onFailure {
                logger.error(it) { "Failed to delete installed files" }
            }
        }
        startupTimeMonitor.mark(StepName.LaunchAsyncInitializers)

        if (currentAniBuildConfig.isDebug) {
            runCatching {
                PagingLoggingHack.install()
                logger.trace { "Successfully instrumented PagingLogging" }
            }.onFailure {
                logger.error(it) { "Failed to install paging logging hack" }
            }
            startupTimeMonitor.mark(StepName.PagingHack)
        }

        val navigator = AniNavigator()
        DesktopMediaTraceCapture.install(koin.koin, coroutineScope)?.start(navigator)

        val windowStateRepository = koin.koin.get<WindowStateRepository>()
        val savedWindowStateDeferred = coroutineScope.async {
            windowStateRepository.flow.firstOrNull()
        }


        val jobsToWait = listOf(
            setLocaleJob,
            analyticsInitializer,
            savedWindowStateDeferred,
        )
        if (jobsToWait.any { it.isActive }) {
            runBlocking { jobsToWait.joinAll() }
        }
        startupTimeMonitor.mark(StepName.Analytics)

        val systemThemeDetector = SystemThemeDetector()
        startupTimeMonitor.mark(StepName.ThemeDetector)

        coroutineScope.launch {
            Analytics.recordAppStart(startupTimeMonitor)
        }
        logger.info {
            "App startup breakdown: \n" +
                    startupTimeMonitor.getMarks().entries.joinToString("\n") { " - ${it.key}: ${it.value}ms" } +
                    "\nTotal time: ${startupTimeMonitor.getTotalDuration().inWholeMilliseconds}ms"
        }
        val savedWindowState: SavedWindowState? = savedWindowStateDeferred.getCompleted()
        restoreWindowState(windowState, savedWindowState)

        application {
            val saveCurrentWindowState = remember(windowState, windowStateRepository) {
                {
                    saveWindowState(windowState) {
                        runBlocking {
                            windowStateRepository.update(it)
                        }
                    }
                }
            }
            val exitApplicationSavingWindowState = remember(saveCurrentWindowState) {
                {
                    saveCurrentWindowState()
                    AniCefApp.disposeBlocking()
                    exitApplication()
                }
            }

            DisposableEffect(saveCurrentWindowState) {
                onDispose {
                    saveCurrentWindowState()
                }
            }
            MacOSQuitHandler(
                saveCurrentWindowState = saveCurrentWindowState,
                exitApplication = exitApplicationSavingWindowState,
            )

            val uiSettings by settingsRepository.uiSettings.flow.collectAsState(UISettings.Default)
            // 窗口置顶为运行时状态, 不持久化, 关闭应用后自动清除
            val alwaysOnTopState = remember { mutableStateOf(false) }
            val trayState = rememberAniTrayState()
            val appIcon = painterResource(Res.drawable.a_round)

            AniSystemTray(
                state = trayState,
                icon = appIcon,
                tooltip = "Ani",
                onExit = exitApplicationSavingWindowState,
            )

            // 没有任何启用的 BackHandler 时, 返回等价于退出当前页面
            val backPressedDispatcher = remember(navigator) {
                OnBackPressedDispatcher(fallback = { navigator.popBackStack() })
            }
            val backKeyEventHandler = remember { BackKeyEventHandler() }
            Window(
                visible = !trayState.isWindowHiddenToTray,
                onCloseRequest = {
                    trayState.handleCloseRequest(
                        closeBehavior = uiSettings.desktopCloseBehavior,
                        onExit = exitApplicationSavingWindowState,
                    )
                },
                state = windowState,
                title = "Ani",
                icon = appIcon,
                alwaysOnTop = alwaysOnTopState.value,
                // 只在没有任何节点消费按键时才会走到这里 (通常是没有焦点, 例如侧边栏关闭后清除了焦点).
                // 不接管的话, Compose Desktop 会把这个 Escape 直接交给 Navigation 3 出栈,
                // 绕过播放页全屏等 BackHandler, 表现为「全屏按 ESC 返回了上一页」.
                onKeyEvent = { event -> backKeyEventHandler.onKeyEvent(event, backPressedDispatcher::onBackPressed) },
            ) {
                // In dev mode this enables hot reload,
                // In release mode this just executes the content
                val lifecycleOwner = LocalLifecycleOwner.current
                val backPressedDispatcherOwner = remember(backPressedDispatcher, lifecycleOwner) {
                    SkikoOnBackPressedDispatcherOwner(backPressedDispatcher, lifecycleOwner)
                }

                trayState.TrackWindowComposition()

                DisposableEffect(Unit) {
                    window.extendedState = window.extendedState and Frame.ICONIFIED.inv()
                    window.toFront()
                    window.requestFocus()
                    onDispose {}
                }

                SideEffect {
                    // 防止闪眼
                    window.background = java.awt.Color.BLACK
                    window.contentPane.background = java.awt.Color.BLACK
                    window.minimumSize = java.awt.Dimension(400, 400)

                    logger.info {
                        "renderApi: " + this.window.renderApi
                    }
                }

                val systemIsDark by systemThemeDetector.isDark.collectAsStateWithLifecycle()
                val platform = LocalPlatform.current
                // We need layout hit test owner to do hit test on windows.
                val layoutHitTestOwner = if (platform.isWindows()) {
                    rememberLayoutHitTestOwner()
                } else {
                    null
                }
                CompositionLocalProvider(
                    LocalContext provides context,
                    LocalClipboard provides rememberRetryingClipboard(),
                    LocalWindowState provides windowState,
                    LocalPlatformWindow provides remember(window.windowHandle, this, platform, windowState) {
                        PlatformWindow(
                            windowHandle = window.windowHandle,
                            windowScope = this,
                            platform = platform,
                            windowState = windowState,
                            layoutHitTestOwner = layoutHitTestOwner,
                            alwaysOnTopState = alwaysOnTopState,
                        )
                    },
                    LocalOnBackPressedDispatcherOwner provides backPressedDispatcherOwner,
                    LocalSystemDarkThemeOverride provides systemIsDark,
                    LocalAppWindowVisible provides remember(trayState) {
                        derivedStateOf { !trayState.isWindowHiddenToTray }
                    },
                    // 二级窗口 (图片查看器) 沿用主窗口的自定义外观
                    LocalSecondaryWindowFrame provides if (isRunningUnderWine()) {
                        null
                    } else {
                        { secondaryWindowState, onCloseRequest, content ->
                            HandleWindowsWindowProc()
                            ProvideTouchViewConfiguration {
                                WindowFrame(secondaryWindowState, onCloseRequest, content)
                            }
                        }
                    },
                ) {
                    if (isRunningUnderWine()) {
                        ProvideTouchViewConfiguration {
                            MainWindowContent(navigator, settingsRepository)
                        }
                    } else {
                        HandleWindowsWindowProc()
                        if (platform.isWindows()) {
                            val platformWindow = LocalPlatformWindow.current
                            LaunchedEffect(platformWindow, trayState) {
                                WindowsWindowUtils.instance.windowIsActive(platformWindow)
                                    .filter { it == true }
                                    .collect {
                                        if (trayState.isWindowHiddenToTray) {
                                            trayState.restoreWindow()
                                        }
                                    }
                            }
                        }
                        WindowFrame(
                            windowState = windowState,
                            onCloseRequest = {
                                trayState.handleCloseRequest(
                                    closeBehavior = uiSettings.desktopCloseBehavior,
                                    onExit = exitApplicationSavingWindowState,
                                )
                            },
                        ) {
                            ProvideTouchViewConfiguration {
                                MainWindowContent(navigator, settingsRepository)
                            }
                        }
                    }
                }
            }

        }
        // unreachable here
    }

    private fun configureLibrariesAndResources(composeResDir: String) {
        try {
            AnitorrentLibraryLoader.loadLibraries()
            logger.info { "Anitorrent is loaded." }
        } catch (e: Throwable) {
            logger.error(e) { "Failed to load anitorrent libraries" }
        }

        try {
            if (currentProcessName()?.contains("java") == true) {
                FFmpegKit.useDefaultRuntimeLibraryDirectory()
            } else {
                FFmpegKit.setRuntimeLibraryDirectory(composeResDir, false)
            }
            logger.info { "FFmpegKit is loaded." }
        } catch (e: Throwable) {
            logger.error(e) { "Failed to load FFmpeg component of mediamp." }
        }

        if (currentProcessName()?.contains("java") != true) {
            val shaderPath = Path.of(composeResDir, "resources", "anime4k")
            VideoEnhancementShaderProvider.setShaderBasePath(Path.of(composeResDir, "resources", "anime4k"))
            logger.info { "Using bundled video enhancement shaders from $${shaderPath.toAbsolutePath()}" }
        }
    }

    fun currentProcessName(): String? {
        return ProcessHandle.current()
            .info()
            .command()
            .map { Paths.get(it).fileName.toString() }
            .orElse(null)
    }
}

@OptIn(InternalComposeUiApi::class)
@Composable
private fun FrameWindowScope.MainWindowContent(
    aniNavigator: AniNavigator,
    settingsRepository: SettingsRepository,
) {
    AniApp {
        val themeSettings = LocalThemeSettings.current
        val titleBarThemeController = LocalTitleBarThemeController.current
        val systemIsDark = isSystemInDarkThemeDetected()
        val navContainerColor = AniThemeDefaults.navigationContainerColor

        val isTitleBarDark = remember(themeSettings, systemIsDark) {
            when (themeSettings.darkMode) {
                DarkMode.AUTO -> systemIsDark
                DarkMode.LIGHT -> false
                DarkMode.DARK -> true
            }
        }
        DisposableEffect(isTitleBarDark, navContainerColor, titleBarThemeController) {
            window.setTitleBar(navContainerColor, isTitleBarDark)
            onDispose {}
        }

        OverrideCaptionButtonAppearance(isDark = isTitleBarDark)

        Box(
            Modifier
                .ifThen(!isSystemInFullscreen()) {
                    statusBarsPadding() // Windows 有, macOS 没有
                }
                .fillMaxSize(),
        ) {
            Box(Modifier.fillMaxSize()) {
                val paddingByWindowSize by animateDpAsState(0.dp)

                val vm = viewModel { ToastViewModel() }

                val showing by vm.showing.collectAsStateWithLifecycle()
                val content by vm.content.collectAsStateWithLifecycle()

                CompositionLocalProvider(
                    LocalNavigator provides aniNavigator,
                    LocalToaster provides remember(vm) {
                        object : Toaster {
                            override fun toast(text: String) {
                                vm.show(text)
                            }
                        }
                    },
                    LocalContextMenuRepresentation provides DesktopContextMenuRepresentation,
                ) {
                    Box(Modifier.padding(all = paddingByWindowSize)) {
                        // 主窗口级拖放: 各功能以 WindowDropHandler 接入, 按顺序第一个接管的生效.
                        // 页面自己的处理者 (例如播放页拖入视频文件) 由页面通过 WindowDropHandlerEffect 注册, 优先于这里的
                        val installPackageOnDrop by remember(settingsRepository) {
                            settingsRepository.debugSettings.flow
                                .map { it.enabled && it.installPackageOnDrop }
                                .distinctUntilChanged()
                        }.collectAsStateWithLifecycle(DebugSettings.Default.installPackageOnDrop)
                        val installPackageState = rememberDropInstallPackageState()
                        val installPackageHandler = rememberInstallPackageDropHandler(installPackageState)
                        WindowDropHost(
                            handlers = listOfNotNull(
                                // 开发者功能: 将安装包拖入窗口以安装测试版本
                                installPackageHandler.takeIf { installPackageOnDrop },
                            ),
                            Modifier.fillMaxSize(),
                        ) {
                            AniAppContent(aniNavigator)
                        }
                        InstallPackageDropDialogs(installPackageState)
                        Toast({ showing }, { Text(content) })
                    }
                }
            }
        }
    }
}

@Composable
private fun MacOSQuitHandler(
    saveCurrentWindowState: () -> Unit,
    exitApplication: () -> Unit,
) {
    DisposableEffect(saveCurrentWindowState, exitApplication) {
        if (!currentPlatformDesktop().isMacOS()) {
            return@DisposableEffect onDispose {}
        }
        if (!Desktop.isDesktopSupported()) {
            return@DisposableEffect onDispose {}
        }

        val desktop = Desktop.getDesktop()
        if (!desktop.isSupported(Desktop.Action.APP_QUIT_HANDLER)) {
            return@DisposableEffect onDispose {}
        }

        desktop.setQuitHandler { _, response ->
            saveCurrentWindowState()
            exitApplication()
            response.performQuit()
        }

        onDispose {
            desktop.setQuitHandler(null)
        }
    }
}

private fun saveWindowState(
    windowState: WindowState,
    update: (SavedWindowState) -> Unit,
) {
    val newState = SavedWindowState(
        x = windowState.position.x,
        y = windowState.position.y,
        width = windowState.size.width,
        height = windowState.size.height,
    )
    if (isWindowSizeValid(DpSize(width = newState.width, height = newState.height))) {
        update(newState)
    }
}

private fun restoreWindowState(
    windowState: WindowState,
    saved: SavedWindowState?,
) {
    if (saved == null) {
        return
    }

    val savedWindowPosition = WindowPosition(
        x = saved.x,
        y = saved.y,
    )
    val savedWindowSize = DpSize(
        width = saved.width,
        height = saved.height,
    )
    if (isWindowSizeValid(savedWindowSize)) {
        windowState.size = savedWindowSize
    }
    if (isWindowPositionValid(savedWindowPosition)) {
        windowState.position = savedWindowPosition
    }
}

private fun isWindowSizeValid(
    windowSize: DpSize,
    minimumSize: DpSize = DpSize(400.dp, 400.dp),
): Boolean = windowSize.width >= minimumSize.width && windowSize.height >= minimumSize.height

private fun isWindowPositionValid(
    windowPosition: WindowPosition,
    // In headless testing this will throw NoClassDefFoundError, see https://github.com/open-ani/animeko/runs/40761327501
    //  so we use runCatching to avoid this
    screenSize: DpSize = runCatching { ScreenUtils.getScreenSize() }.getOrElse { DpSize(1280.dp, 720.dp) },
): Boolean = (windowPosition.x > 0.dp && windowPosition.y > 0.dp
        && windowPosition.x < screenSize.width - 200.dp && windowPosition.y < screenSize.height - 200.dp)
