package com.checkin.buildlogic

import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/**
 * Each app's build number is the day it was cut and a two-digit counter, `YYYYMMDDNN`, always with the
 * counter: both stores only take a higher number than the last, and any day written without one is lower
 * than every day written with one. That it is higher than the last release is `scripts/release-check.sh`'s
 * to say, since only the tags know.
 */
@DisableCachingByDefault(because = "Reads two small files; its only output is a stamp")
abstract class VerifyVersions : VerificationTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val android: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val ios: RegularFileProperty

    @TaskAction
    fun verify() = passed(
        checkVersions(androidVersion(android.get().asFile.readText()), iosVersion(ios.get().asFile.readText())),
    )
}

/** What one app declares, [source] being where; a null was not found there. */
internal data class DeclaredVersion(val source: String, val build: String?, val label: String?)

internal fun androidVersion(properties: String) = DeclaredVersion(
    source = "gradle.properties",
    build = valueOf("""VERSION_CODE=(.*)""", properties),
    label = valueOf("""VERSION_NAME=(.*)""", properties),
)

internal fun iosVersion(project: String) = DeclaredVersion(
    source = "ios/project.yml",
    build = valueOf("""\s*CURRENT_PROJECT_VERSION:\s*"?([^"#\s]*)"?.*""", project),
    label = valueOf("""\s*MARKETING_VERSION:\s*"?([^"#\s]*)"?.*""", project),
)

private fun valueOf(line: String, text: String): String? =
    text.lines().firstNotNullOfOrNull { Regex(line).matchEntire(it)?.groupValues?.get(1)?.trim() }

internal fun checkVersions(vararg versions: DeclaredVersion): String {
    val wrong = versions.flatMap { version ->
        listOfNotNull(
            "${version.source}: build number ${version.build}".takeUnless { isBuildNumber(version.build.orEmpty()) },
            "${version.source}: version ${version.label}"
                .takeUnless { version.label.orEmpty().matches(Regex("""\d+\.\d+(\.\d+)?""")) },
        )
    }
    check(wrong.isEmpty()) {
        "These versions are not written as a release needs them:\n" + bullets(wrong) +
            "\n\nA build number is YYYYMMDDNN, the day and a counter from 01. A version is X.Y or X.Y.Z."
    }
    return "Versions: " + versions.joinToString { "${it.source} ${it.label} (${it.build})" } + "."
}

private fun isBuildNumber(build: String): Boolean {
    val (day, counter) = Regex("""(20\d{6})(\d\d)""").matchEntire(build)?.destructured ?: return false
    return counter != "00" &&
        try {
            LocalDate.parse(day, DateTimeFormatter.BASIC_ISO_DATE)
            true
        } catch (_: DateTimeParseException) {
            false
        }
}
