/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.persistent.database

import me.him188.ani.app.data.persistent.database.BundledSqliteGuardScenario.Companion.KEY_DRIVER_NAME
import me.him188.ani.app.data.persistent.database.BundledSqliteGuardScenario.Companion.KEY_DRIVER_NAME_AFTER_SECOND_INSTALL
import me.him188.ani.app.data.persistent.database.BundledSqliteGuardScenario.Companion.KEY_DRIVER_PATH
import me.him188.ani.app.data.persistent.database.BundledSqliteGuardScenario.Companion.KEY_DRIVER_PATH_AFTER_SECOND_INSTALL
import me.him188.ani.app.data.persistent.database.BundledSqliteGuardScenario.Companion.KEY_MAPPED_IMAGE
import me.him188.ani.app.data.persistent.database.BundledSqliteGuardScenario.Companion.KEY_OWNER_AFTER
import me.him188.ani.app.data.persistent.database.BundledSqliteGuardScenario.Companion.KEY_OWNER_BEFORE
import me.him188.ani.app.data.persistent.database.BundledSqliteGuardScenario.Companion.KEY_SYSTEM_SQLITE_LOADED
import me.him188.ani.app.data.persistent.database.BundledSqliteGuardScenario.Companion.OUTPUT_PREFIX
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.absolutePathString
import kotlin.io.path.readLines
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Regression guard for #3188 / #3195 / #3213.
 *
 * The crash these tests protect against is a load-order race that cannot be triggered on demand,
 * so they assert the *invariant* instead of the symptom: after the guard runs, the process must
 * hold exactly one `libsqliteJni.so` image and the bundled sqlite must own the `sqlite3_*` symbols
 * in the global scope.
 *
 * That invariant is process-wide state, and it holds only if the guard runs before anything else
 * loads sqlite. The test JVM is shared with [AniDatabaseMigrationTest] and the DAO and repository
 * tests, which use [androidx.sqlite.driver.bundled.BundledSQLiteDriver] without the guard, and
 * Gradle does not fix the order of test classes: a database test that runs first breaks the
 * invariant, and installing the guard afterwards crashes the shared JVM. So every check runs in a
 * fresh JVM (see [BundledSqliteGuardScenario]), which also keeps the guard's global library and the
 * system sqlite out of the shared one.
 *
 * This also acts as the canary for androidx.sqlite upgrades — the redirect relies on the
 * semi-internal `androidx.sqlite.driver.bundled.path`/`.name` properties, and an upgrade that
 * stops honouring them shows up here as a second image.
 */
@EnabledOnOs(
    value = [OS.LINUX],
    disabledReason = "ELF global symbol interposition; macOS and Windows are immune by design.",
)
class BundledSqliteInterpositionGuardTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `driver reuses the preloaded image instead of extracting its own`() {
        val result = runScenario(BundledSqliteGuardScenario.DRIVER_AFTER_GUARD)

        val mappings = result.values(KEY_MAPPED_IMAGE)
        assertEquals(
            1, mappings.size,
            "expected exactly one libsqliteJni image in the process, got $mappings\n${result.output}",
        )
        assertTrue(
            mappings.single().endsWith(BundledSqliteInterpositionGuard.LIB_FILE_NAME),
            "the mapped image is not the guard's copy: ${mappings.single()}",
        )
    }

    /**
     * Without this, the check above would also pass if the driver's own copy were invisible to
     * [BundledSqliteInterpositionGuard.mappedSqliteJniImages], for example after an androidx.sqlite
     * upgrade renames the extracted file.
     */
    @Test
    fun `the image check sees the driver's own copy when the driver loads before the guard`() {
        val result = runScenario(BundledSqliteGuardScenario.DRIVER_BEFORE_GUARD)

        val mappings = result.values(KEY_MAPPED_IMAGE)
        assertEquals(
            2, mappings.size,
            "expected the guard's copy and the driver's own copy, got $mappings\n${result.output}",
        )
        assertEquals(
            1, mappings.count { it.endsWith(BundledSqliteInterpositionGuard.LIB_FILE_NAME) },
            "expected exactly one of $mappings to be the guard's copy",
        )
    }

    @Test
    fun `install is idempotent`() {
        val result = runScenario(BundledSqliteGuardScenario.INSTALL_TWICE)

        // A second call must not repoint the driver at a different file: by the time anything calls
        // install() twice, the driver may already have resolved these properties.
        val path = result.value(KEY_DRIVER_PATH)
        val name = result.value(KEY_DRIVER_NAME)
        assertTrue(
            path.isNotEmpty() && name.isNotEmpty(),
            "the guard did not set the redirect properties\n${result.output}",
        )
        assertEquals(path, result.value(KEY_DRIVER_PATH_AFTER_SECOND_INSTALL))
        assertEquals(name, result.value(KEY_DRIVER_NAME_AFTER_SECOND_INSTALL))
        assertEquals(1, result.values(KEY_MAPPED_IMAGE).size, result.output)
    }

    /**
     * Covers the `dlsym`/`dladdr` plumbing that the `sqlite-bundled-load-test` CI task relies on,
     * and the property itself: publishing the system sqlite into the global scope afterwards — what
     * CEF does through NSS — must not displace symbols the guard already bound with `RTLD_NOW`.
     */
    @Test
    fun `bundled sqlite keeps global scope ownership after the system library is published`() {
        val result = runScenario(BundledSqliteGuardScenario.SYSTEM_SQLITE_AFTER_GUARD)

        val before = result.value(KEY_OWNER_BEFORE)
        assertTrue(
            before.isNotEmpty(),
            "sqlite3_initialize is not globally visible; the guard did not load\n${result.output}",
        )
        assertTrue(
            before.endsWith(BundledSqliteInterpositionGuard.LIB_FILE_NAME),
            "the global sqlite3_initialize belongs to $before, not the bundled library",
        )

        assumeTrue(
            result.value(KEY_SYSTEM_SQLITE_LOADED).toBoolean(),
            "no system libsqlite3 on this machine; the takeover half would prove nothing",
        )
        assertEquals(
            before, result.value(KEY_OWNER_AFTER),
            "the system libsqlite3 took over sqlite3_initialize after being published globally",
        )
    }

    private class ScenarioResult(
        val output: String,
        private val reported: List<Pair<String, String>>,
    ) {
        fun values(key: String): List<String> = reported.filter { it.first == key }.map { it.second }

        fun value(key: String): String =
            values(key).singleOrNull() ?: fail("expected exactly one '$key' line in the output:\n$output")
    }

    /**
     * Runs [scenario] by [BundledSqliteGuardScenario.main] in a new JVM with this one's classpath,
     * and fails unless that JVM exits normally.
     */
    private fun runScenario(scenario: BundledSqliteGuardScenario): ScenarioResult {
        val workDir = Files.createDirectory(tempDir.resolve(scenario.name))
        // The classpath goes in an argument file: Linux caps every single argument at 128 KiB, which
        // this test runtime classpath can exceed.
        val argFile = workDir.resolve("java-args")
        argFile.writeText("-cp ${quoteForArgFile(System.getProperty("java.class.path"))}\n")
        val outputFile = workDir.resolve("output.txt")

        val process = ProcessBuilder(
            Path.of(System.getProperty("java.home"), "bin", "java").absolutePathString(),
            "--enable-native-access=ALL-UNNAMED",
            // Puts the driver's own extracted copy, if any, where the TempDir cleanup removes it.
            "-Djava.io.tmpdir=${workDir.absolutePathString()}",
            // A crash is what these scenarios catch: keep its report in the TempDir and skip the core dump,
            // instead of leaving both in the module directory.
            "-XX:ErrorFile=${workDir.resolve("hs_err_pid%p.log").absolutePathString()}",
            "-XX:-CreateCoredumpOnCrash",
            "@${argFile.absolutePathString()}",
            BundledSqliteGuardScenario::class.java.name,
            scenario.name,
            workDir.absolutePathString(),
        ).directory(workDir.toFile())
            .redirectErrorStream(true)
            .redirectOutput(outputFile.toFile())
            .start()

        if (!process.waitFor(2, TimeUnit.MINUTES)) {
            process.destroyForcibly().waitFor()
            fail("scenario $scenario did not finish in 2 minutes:\n${outputFile.readLines().joinToString("\n")}")
        }
        val lines = outputFile.readLines()
        val output = lines.joinToString("\n")
        assertEquals(0, process.exitValue(), "scenario $scenario exited abnormally:\n$output")

        val reported = lines.filter { it.startsWith(OUTPUT_PREFIX) }.map {
            val keyValue = it.removePrefix(OUTPUT_PREFIX)
            keyValue.substringBefore('=') to keyValue.substringAfter('=')
        }
        return ScenarioResult(output, reported)
    }

    /** Quotes [value] as one token of a `java @argfile`, where a backslash escapes the next character. */
    private fun quoteForArgFile(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
