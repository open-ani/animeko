/*
 * Copyright (C) 2024-2025 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.desktop

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import me.him188.ani.app.domain.foundation.HttpClientProvider
import me.him188.ani.app.domain.foundation.ScopedHttpClientUserAgent
import me.him188.ani.app.data.persistent.database.BundledSqliteInterpositionGuard
import me.him188.ani.app.data.persistent.database.SqliteGlobalScopeProbe
import me.him188.ani.app.domain.foundation.get
import me.him188.ani.app.platform.AniCefApp
import me.him188.ani.app.platform.DesktopContext
import me.him188.ani.app.platform.currentAniBuildConfig
import me.him188.ani.app.platform.window.WindowsNativeInputVerification
import me.him188.ani.app.platform.window.WindowsNativeInputVerificationResult
import me.him188.ani.app.tools.update.DefaultFileDownloader
import me.him188.ani.app.tools.update.InstallationResult
import me.him188.ani.app.tools.update.UpdateInstaller
import me.him188.ani.app.torrent.anitorrent.AnitorrentLibraryLoader
import me.him188.ani.app.videoplayer.player.MpvRuntimeDiagnostics
import me.him188.ani.utils.io.inSystem
import me.him188.ani.utils.io.toKtPath
import me.him188.ani.utils.logging.error
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.warn
import me.him188.ani.utils.platform.Platform
import me.him188.ani.utils.platform.currentPlatformDesktop
import me.him188.ani.utils.platform.isLinux
import org.koin.core.context.GlobalContext
import org.koin.mp.KoinPlatform
import org.openani.mediamp.ffmpeg.FFmpegKit
import org.openani.mediamp.mpv.MPVHandle
import org.openani.mediamp.mpv.MpvMediampPlayer
import java.io.File
import kotlin.system.exitProcess

object TestTasks {
    private val koin = GlobalContext.get()
    private val clientProvider by koin.inject<HttpClientProvider>()

    private val logger = logger<TestTasks>()
    fun handleTestTask(taskName: String, args: List<String>, context: DesktopContext): Nothing {
        when (taskName) {
            "anitorrent-load-test" -> {
                AnitorrentLibraryLoader.loadLibraries()
                exitProcess(0)
            }

            "mediamp-ffmpeg-smoke-test" -> {
                checkMediampFfmpeg()
                exitProcess(0)
            }

            "mediamp-mpv-load-test" -> {
                checkMediampMpv()
                exitProcess(0)
            }

            "mediamp-mpv-diagnosis-test" -> {
                checkMediampMpvDiagnosis()
                exitProcess(0)
            }

            "playback-test" -> {
                PlaybackTestTask.run(args, context)
            }

            "sqlite-bundled-load-test" -> {
                checkBundledSqlite()
                exitProcess(0)
            }

            "windows-native-input-test" -> {
                exitProcess(checkWindowsNativeInput())
            }

            "jcef-init-test" -> {
                checkJcef(context)
                exitProcess(0)
            }

            "download-update-and-install" -> {
                downloadUpdateAndInstall(args, context)
            }

            "update-e2e" -> {
                UpdateE2eTestTask.run(File(args[0]), context)
            }

            "dandanplay-app-id" -> {
                if (currentAniBuildConfig.dandanplayAppId.isBlank()) {
                    logger.error { "dandanplayAppId is empty" }
                    exitProcess(1)
                }
                if (currentAniBuildConfig.dandanplayAppSecret.isBlank()) {
                    logger.error { "dandanplayAppSecret is empty" }
                    exitProcess(1)
                }
                exitProcess(0)
            }

            "sentry-dsn" -> {
                if (currentAniBuildConfig.sentryDsn.isBlank()) {
                    logger.error { "sentryDsn is empty" }
                    exitProcess(1)
                }
                exitProcess(0)
            }

            else -> {
                logger.error { "Unknown test task: $taskName" }
                exitProcess(1)
            }
        }
    }

    private fun checkMediampFfmpeg() {
        val runtimeDirectory = File(System.getProperty("compose.application.resources.dir"))
            .parentFile.absolutePath
        FFmpegKit.setRuntimeLibraryDirectory(runtimeDirectory, false)
        val result = runBlocking {
            FFmpegKit().execute(listOf("-version"))
        }
        check(result.isSuccess) { "FFmpeg smoke test failed: $result" }
    }

    /**
     * Loads libmpv and the FFmpeg libraries it links from the packaged runtime and creates a player,
     * as playback does. At startup the app records a failed load and the episode page shows an error page,
     * so a library the running OS cannot load, for example one that links a system library newer than this
     * macOS, would reach users. CI catches it here.
     */
    private fun checkMediampMpv() {
        val runtimeDirectory = File(System.getProperty("compose.application.resources.dir"))
            .parentFile.absolutePath
        MPVHandle.setRuntimeLibraryDirectory(runtimeDirectory, false)
        val dispatcher = Dispatchers.Default.limitedParallelism(1)
        MpvMediampPlayer(Any(), dispatcher, mainDispatcher = dispatcher).close()
        logger.info { "mpv load check succeeded." }
    }

    /**
     * Runs the diagnosis that the episode page shows after mpv fails to load, against the intact package.
     * Test tasks run before the app loads mpv and the FFmpeg libraries it links (only the bundled SQLite
     * driver is preloaded by then), so, as after a failed load, the diagnosis loads each packaged library
     * on its own, in manifest order, with the OS loader. It must find every file of the manifest and load
     * each library, or the page would blame a file that is fine.
     *
     * This is a task of its own because after [checkMediampMpv] has created a player, every library of the
     * manifest is already in the process and the OS loader only hands back the loaded copy.
     */
    private fun checkMediampMpvDiagnosis() {
        val runtimeDirectory = File(System.getProperty("compose.application.resources.dir")).parentFile
        val diagnosis = MpvRuntimeDiagnostics.diagnose(runtimeDirectory)
        check(diagnosis.isHealthy) {
            val failure = diagnosis.loadFailure
            "mpv runtime diagnosis reports a problem in an intact package: missing=${diagnosis.missingFiles}, " +
                    "firstLoadFailure=${failure?.fileName}, code=${failure?.error?.code}, message=${failure?.describeError()}"
        }
        logger.info { "mpv runtime diagnosis found no problem." }
    }

    // Asserts that JCEF can reach the INITIALIZED state under the same X11-fallback path
    // that the AppImage's CI verify job exercises (xvfb-run with XDG_SESSION_TYPE=wayland),
    // which is the Wayland session that crashes Chromium's default display backend (#3359).
    private fun checkJcef(context: DesktopContext) {
        runBlocking {
            AniCefApp.initialize(
                logDir = context.logsDir,
                cacheDir = context.cacheDir.resolve("jcef-cache"),
            )
        }
        logger.info { "JCEF initialization check succeeded." }
        AniCefApp.disposeBlocking()
    }

    /**
     * Drives the packaged app's own window with injected touch and OS mouse input, so that the
     * Windows pointer bridge is verified against the ProGuard/jpackage output rather than against
     * the Gradle classpath, which the `desktopTest` suite already covers.
     *
     * A machine that cannot host the scenarios (no interactive desktop, no foreground window, no
     * touch injection device) is reported as skipped and does not fail the job; only events that
     * reach Compose in the wrong shape do.
     */
    private fun checkWindowsNativeInput(): Int {
        return when (val result = WindowsNativeInputVerification.runAll()) {
            is WindowsNativeInputVerificationResult.Passed -> {
                result.retried.forEach { logger.warn { "Windows native input verification retried $it" } }
                logger.info { "Windows native input verification passed: ${result.scenarios}" }
                0
            }

            is WindowsNativeInputVerificationResult.Unavailable -> {
                logger.info { "Windows native input verification skipped: ${result.reason}" }
                0
            }

            is WindowsNativeInputVerificationResult.Failed -> {
                logger.error { "Windows native input verification failed in ${result.scenario}: ${result.reason}" }
                1
            }
        }
    }

    private fun checkBundledSqlite() {
        BundledSQLiteDriver().open(":memory:").use { }

        // On Linux the driver loading successfully is not enough: #3188 and #3213 both crashed
        // *after* a successful load, once a second sqlite build got into the process. Runs against
        // the packaged AppImage after full startup, so JCEF/NSS and Koin have had their chance to
        // break the ordering — which a unit test JVM cannot reproduce.
        // See BundledSqliteInterpositionGuard for the two ordering constraints.
        if (currentPlatformDesktop().isLinux()) {
            val images = BundledSqliteInterpositionGuard.mappedSqliteJniImages()
            check(images.size == 1) {
                "expected exactly one libsqliteJni image in the process, got $images"
            }
            check(images.single().endsWith(BundledSqliteInterpositionGuard.LIB_FILE_NAME)) {
                "the mapped libsqliteJni is not the guard's copy: ${images.single()}"
            }
            logger.info { "Bundled SQLite check: single image ${images.single()}" }

            checkBundledSqliteOwnsGlobalScope()
        }
    }

    /**
     * Constraint 2 of [BundledSqliteInterpositionGuard]: the bundled sqlite must own the global
     * scope, so that the system libsqlite3 cannot take the symbols over when CEF loads NSS later.
     *
     * This task exits the process long before JCEF initialization, so rather than reordering
     * startup — every other verify task dispatches from the same point and would inherit a JCEF
     * dependency — it publishes the system sqlite into the global scope itself, which is the only
     * part of NSS that matters here.
     */
    private fun checkBundledSqliteOwnsGlobalScope() {
        check(SqliteGlobalScopeProbe.loadSystemSqliteIntoGlobalScope()) {
            "system libsqlite3 is not installed on this machine, so global scope ownership " +
                    "cannot be verified; the check would pass vacuously"
        }
        val owner = SqliteGlobalScopeProbe.globalSqliteSymbolOwner()
        check(owner != null && owner.endsWith(BundledSqliteInterpositionGuard.LIB_FILE_NAME)) {
            "sqlite3_initialize resolves to $owner in the global scope, not the bundled library; " +
                    "the guard ran too late and the system libsqlite3 has taken the symbols over"
        }
        logger.info { "Bundled SQLite check: global scope owned by $owner" }
    }

    // https://d.myani.org/v4.0.0-release-checksum-1/ani-4.0.0-release-checksum-1-macos-aarch64.dmg
    // https://d.myani.org/v4.0.0-release-checksum-1/ani-4.0.0-release-checksum-1-windows-x86_64.zip
    private fun downloadUpdateAndInstall(args: List<String>, context: DesktopContext): Nothing {
        val url = args[0]

        val result = runBlocking {
            logger.info { "Downloading update from $url" }
            DefaultFileDownloader(clientProvider.get(ScopedHttpClientUserAgent.ANI)).download(
                listOf(url),
                saveDir = File(".").toKtPath().inSystem,
            ).also {
                logger.info { "Downloading done" }
            } ?: error("Download failed")
        }

        when (currentPlatformDesktop()) {
            is Platform.Linux -> {
                // not supported
                exitProcess(0)
            }

            is Platform.MacOS -> {
                check(result.path.toString().endsWith(".dmg")) { "Not a dmg file: $result" }
                // no auto update so OK
                exitProcess(0)
            }

            is Platform.Windows -> {
                logger.info { "Performing install" }
                val updateInstaller = KoinPlatform.getKoin().get<UpdateInstaller>()
                val installationResult = updateInstaller.install(result, context)
                when (installationResult) {
                    InstallationResult.Succeed -> {
                        // OK
                        exitProcess(0)
                    }

                    is InstallationResult.Failed -> {
                        logger.error { "Failed to install update: $installationResult" }
                        exitProcess(1)
                    }
                }
            }
        }
    }

}
