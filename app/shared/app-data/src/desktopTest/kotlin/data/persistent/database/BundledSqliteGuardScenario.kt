/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.persistent.database

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.nio.file.Path

/**
 * The checks of [BundledSqliteInterpositionGuardTest], each run by [main] in a JVM of its own.
 *
 * [BundledSqliteInterpositionGuard]'s invariants are properties of the whole process: which
 * `libsqliteJni` images are mapped, and which of them owns the `sqlite3_*` symbols in the global
 * scope. They hold only if the guard runs before anything else loads sqlite, which desktop startup
 * ensures and a shared test JVM cannot: [AniDatabaseMigrationTest], and the DAO and repository
 * tests through [createTestAniDatabase], open [BundledSQLiteDriver] without the guard, so the
 * driver's own `RTLD_LOCAL` copy may already be mapped. Installing the guard after that violates
 * constraint 1 of the guard. These checks then see a second image, and the JVM crashes (`SIGSEGV`
 * in `dbMallocRawFinish`, the #3195 crash) as soon as the driver's copy calls a `sqlite3_*`
 * function it has not called before, because that call now binds to the guard's copy.
 *
 * [main] prints each observation as a `key=value` line after [OUTPUT_PREFIX], to tell it apart from
 * log output on the same stream. A `null` value prints as an empty string.
 */
enum class BundledSqliteGuardScenario {
    /** The guard, then the driver: what desktop startup and [Context.createDatabaseBuilder] do. */
    DRIVER_AFTER_GUARD,

    /**
     * The driver, then the guard: constraint 1 violated on purpose, which is what a shared test JVM
     * does when a database test runs first. No sqlite call follows the guard, because that call is
     * the one that crashes.
     */
    DRIVER_BEFORE_GUARD,

    /** Two calls to [BundledSqliteInterpositionGuard.install] with different cache directories. */
    INSTALL_TWICE,

    /** The guard, then the system sqlite published globally: what CEF does later through NSS. */
    SYSTEM_SQLITE_AFTER_GUARD,
    ;

    companion object {
        const val OUTPUT_PREFIX = "sqlite-guard-scenario: "

        const val KEY_MAPPED_IMAGE = "mappedImage"
        const val KEY_DRIVER_PATH = "driverPath"
        const val KEY_DRIVER_NAME = "driverName"
        const val KEY_DRIVER_PATH_AFTER_SECOND_INSTALL = "driverPathAfterSecondInstall"
        const val KEY_DRIVER_NAME_AFTER_SECOND_INSTALL = "driverNameAfterSecondInstall"
        const val KEY_OWNER_BEFORE = "globalOwnerBefore"
        const val KEY_SYSTEM_SQLITE_LOADED = "systemSqliteLoaded"
        const val KEY_OWNER_AFTER = "globalOwnerAfter"

        private const val PROPERTY_DRIVER_PATH = "androidx.sqlite.driver.bundled.path"
        private const val PROPERTY_DRIVER_NAME = "androidx.sqlite.driver.bundled.name"

        /** `args`: the [BundledSqliteGuardScenario] name, then a directory the scenario may write to. */
        @JvmStatic
        fun main(args: Array<String>) {
            val scenario = valueOf(args[0])
            val workDir = Path.of(args[1])
            fun report(key: String, value: Any?) = println("$OUTPUT_PREFIX$key=${value ?: ""}")
            fun reportMappedImages() =
                BundledSqliteInterpositionGuard.mappedSqliteJniImages().forEach { report(KEY_MAPPED_IMAGE, it) }

            // Forces BundledSQLiteDriver to load its JNI library, which is what extracts the driver's
            // own copy into java.io.tmpdir unless the guard's redirect properties are in place.
            fun openDriver() = BundledSQLiteDriver().open(":memory:").use { }

            when (scenario) {
                DRIVER_AFTER_GUARD -> {
                    BundledSqliteInterpositionGuard.install(workDir.resolve("cache"))
                    openDriver()
                    reportMappedImages()
                }

                DRIVER_BEFORE_GUARD -> {
                    openDriver()
                    BundledSqliteInterpositionGuard.install(workDir.resolve("cache"))
                    reportMappedImages()
                }

                INSTALL_TWICE -> {
                    BundledSqliteInterpositionGuard.install(workDir.resolve("cache"))
                    report(KEY_DRIVER_PATH, System.getProperty(PROPERTY_DRIVER_PATH))
                    report(KEY_DRIVER_NAME, System.getProperty(PROPERTY_DRIVER_NAME))
                    BundledSqliteInterpositionGuard.install(workDir.resolve("cache-2"))
                    report(KEY_DRIVER_PATH_AFTER_SECOND_INSTALL, System.getProperty(PROPERTY_DRIVER_PATH))
                    report(KEY_DRIVER_NAME_AFTER_SECOND_INSTALL, System.getProperty(PROPERTY_DRIVER_NAME))
                    reportMappedImages()
                }

                SYSTEM_SQLITE_AFTER_GUARD -> {
                    BundledSqliteInterpositionGuard.install(workDir.resolve("cache"))
                    report(KEY_OWNER_BEFORE, SqliteGlobalScopeProbe.globalSqliteSymbolOwner())
                    report(KEY_SYSTEM_SQLITE_LOADED, SqliteGlobalScopeProbe.loadSystemSqliteIntoGlobalScope())
                    report(KEY_OWNER_AFTER, SqliteGlobalScopeProbe.globalSqliteSymbolOwner())
                }
            }
        }
    }
}
