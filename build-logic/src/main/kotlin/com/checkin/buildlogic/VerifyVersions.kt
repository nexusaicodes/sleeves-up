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
 * Each app's build number is the day it was cut, in its own app's [BuildForm] and never the other: both
 * stores only take a higher number than the last, and a day without a counter is lower than every day with
 * one. That it is higher than the last release is `scripts/release-check.sh`'s to say, since only the tags
 * know.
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

/** How an app writes its build number: [written] for a reader, [digits] with the day as its group. */
internal enum class BuildForm(val written: String, val digits: Regex) {
    /** Android's. Play refuses a code far above the last one, as one with a counter is. */
    DAY("YYYYMMDD", Regex("""(20\d{6})""")),

    /** iOS's, with a counter from 01. */
    DAY_AND_COUNTER("YYYYMMDDNN", Regex("""(20\d{6})(?!00)\d\d""")),
}

/** What one app declares, [source] being where; a null was not found there. */
internal data class DeclaredVersion(val source: String, val form: BuildForm, val build: String?, val label: String?)

internal fun androidVersion(properties: String) = DeclaredVersion(
    source = "gradle.properties",
    form = BuildForm.DAY,
    build = valueOf("""VERSION_CODE=(.*)""", properties),
    label = valueOf("""VERSION_NAME=(.*)""", properties),
)

internal fun iosVersion(project: String) = DeclaredVersion(
    source = "ios/project.yml",
    form = BuildForm.DAY_AND_COUNTER,
    build = valueOf("""\s*CURRENT_PROJECT_VERSION:\s*"?([^"#\s]*)"?.*""", project),
    label = valueOf("""\s*MARKETING_VERSION:\s*"?([^"#\s]*)"?.*""", project),
)

private fun valueOf(line: String, text: String): String? =
    text.lines().firstNotNullOfOrNull { Regex(line).matchEntire(it)?.groupValues?.get(1)?.trim() }

internal fun checkVersions(vararg versions: DeclaredVersion): String {
    val wrong = versions.flatMap { version ->
        listOfNotNull(
            "${version.source}: build number ${version.build}, which is not ${version.form.written}"
                .takeUnless { isBuildNumber(version.build.orEmpty(), version.form) },
            "${version.source}: version ${version.label}"
                .takeUnless { version.label.orEmpty().matches(Regex("""\d+\.\d+(\.\d+)?""")) },
        )
    }
    check(wrong.isEmpty()) {
        "These versions are not written as a release needs them:\n" + bullets(wrong) +
            "\n\nA build number is a real day, with a counter from 01 where its form has one. A version is X.Y or X.Y.Z."
    }
    return "Versions: " + versions.joinToString { "${it.source} ${it.label} (${it.build})" } + "."
}

private fun isBuildNumber(build: String, form: BuildForm): Boolean {
    val day = form.digits.matchEntire(build)?.groupValues?.get(1) ?: return false
    return try {
        LocalDate.parse(day, DateTimeFormatter.BASIC_ISO_DATE)
        true
    } catch (_: DateTimeParseException) {
        false
    }
}
