package com.checkin.buildlogic

import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.File

/**
 * The open-source licence list in `ui/about/OpenSourceLibraries.kt` is hand-written: it groups ~240
 * resolved artifacts into the upstream projects a reader can act on, and carries the corrections a
 * generator reading POMs alone gets wrong where a POM is silent, as with the BSD licence of the libyuv
 * that CameraX embeds. The bundled typefaces have no POM at all, and are matched against `res/font`
 * rather than against a coordinate. What it cannot do is
 * notice a new dependency, so this task supplies the half that can be automated: every group id on
 * the release runtime classpath must be covered by some entry's `coordinates`, or the build fails
 * naming it.
 */
@DisableCachingByDefault(because = "Compares three short lists; its only output is a stamp")
abstract class VerifyLicenseCoverage : VerificationTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val licenseList: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val fonts: DirectoryProperty

    /**
     * The resolved modules (`group:name:version`), not their jars: a changed dependency anywhere in the
     * graph re-runs the check, where without it a local run could stay UP-TO-DATE on a classpath it
     * never saw.
     */
    @get:Input
    abstract val resolvedModules: SetProperty<String>

    @TaskAction
    fun verify() {
        val list = licenseList.get().asFile
        passed(
            compareLicenseCoverage(
                listName = list.name,
                coordinates = licenseCoordinates(list.readText()),
                shipped = Shipped(
                    kind = "group ids",
                    names = resolvedModules.get().map { it.substringBefore(':') }.toSortedSet(),
                    isCoveredBy = ::isGroupCoveredBy,
                ),
                fonts = packagedFontsIn(fonts.get().asFile),
            ),
        )
    }
}

/**
 * The same for the iOS app, whose list is `OpenSourceLibrary.all` in Swift. It is matched by module, since
 * most of what it ships shares the one group `org.jetbrains.kotlinx`, and a Swift package, which has no
 * Maven coordinate, by its identity in `Package.resolved`: `swift:grdb.swift`.
 */
@DisableCachingByDefault(because = "Compares three short lists; its only output is a stamp")
abstract class VerifyIosLicenseCoverage : VerificationTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val licenseList: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val swiftPackages: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val fonts: DirectoryProperty

    /** The Kotlin the framework links, as `group:name:version`. */
    @get:Input
    abstract val resolvedModules: SetProperty<String>

    @TaskAction
    fun verify() {
        val list = licenseList.get().asFile
        val packages = swiftPackageNames(swiftPackages.get().asFile.readText())
        check(packages.isNotEmpty()) {
            "Parsed no package out of ${swiftPackages.get().asFile.name}; its format changed."
        }
        passed(
            compareLicenseCoverage(
                listName = list.name,
                coordinates = licenseCoordinates(list.readText()),
                shipped = Shipped(
                    kind = "iOS modules",
                    names = packages + resolvedModules.get().map { it.substringBeforeLast(':') },
                    isCoveredBy = ::isNamedBy,
                ),
                fonts = packagedFontsIn(fonts.get().asFile),
            ),
        )
    }
}

internal fun swiftPackageNames(resolved: String): Set<String> =
    Regex(""""identity"\s*:\s*"([^"]+)"""").findAll(resolved).map { "swift:${it.groupValues[1]}" }.toSortedSet()

/** What an app redistributes besides its fonts, and when an entry's coordinate answers for one of them. */
internal class Shipped(
    val kind: String,
    val names: Set<String>,
    val isCoveredBy: (name: String, coordinate: String) -> Boolean,
)

internal fun licenseCoordinates(source: String): List<String> =
    Regex("""coordinates\s*[=:]\s*"([^"]+)"""").findAll(source).map { it.groupValues[1] }.toList()

/**
 * The resource names of what aapt packages out of `res/font`: a typeface binary, or an XML family that
 * references them. Anything else in the directory is not redistributed and has no licence to state,
 * and treating it as a typeface fails the build naming a file that is not one (a Finder visit leaves a
 * .DS_Store there).
 */
internal fun packagedFontNames(fileNames: List<String>): List<String> = fileNames
    .filter { it.substringAfterLast('.', "").lowercase() in setOf("ttf", "otf", "ttc", "xml") }
    .map { it.substringBeforeLast('.') }
    .sorted()

private fun packagedFontsIn(directory: File): List<String> =
    packagedFontNames(directory.listFiles().orEmpty().filter { it.isFile }.map { it.name })

internal fun compareLicenseCoverage(
    listName: String,
    coordinates: List<String>,
    shipped: Shipped,
    fonts: List<String>,
): String {
    check(coordinates.isNotEmpty()) {
        "Parsed no coordinates out of $listName. The entry format changed, and this check would otherwise " +
            "pass by finding nothing to compare against."
    }

    val uncovered = shipped.names.filterNot { name -> coordinates.any { shipped.isCoveredBy(name, it) } }
    check(uncovered.isEmpty()) {
        "These ${shipped.kind} ship in the app with no entry in $listName:\n" + bullets(uncovered) +
            "\n\nAdd an entry per upstream project, taking the licence from that artifact's POM " +
            "rather than assuming Apache-2.0."
    }

    // Fonts are redistributed the same as any dependency but have no Maven coordinate, so the
    // classpath check above cannot see them. They are matched by resource name instead —
    // otherwise a typeface dropped into res/font/ would ship unattributed and pass silently.
    val unattributed = fonts.filterNot { font -> coordinates.any { coversFont(it, font) } }
    check(unattributed.isEmpty()) {
        "These fonts ship in the app with no entry in $listName:\n" + bullets(unattributed.map { "res/font/$it" }) +
            "\n\nAdd an entry with coordinates \"font:<resource name>\", taking the copyright " +
            "from the font's own name table rather than guessing."
    }

    // The reverse direction. The checks above fail on something shipped with no entry;
    // neither fails on an entry covering nothing shipped, so a dependency that leaves the graph
    // strands its attribution and the screen keeps crediting a library the app does not carry.
    // That is not a licence risk, but it is a false statement in the one screen whose whole job
    // is to be accurate about what the app redistributes, and nothing else would ever catch it.
    val inert = coordinates.filterNot { entry ->
        shipped.names.any { shipped.isCoveredBy(it, entry) } || fonts.any { coversFont(entry, it) }
    }
    check(inert.isEmpty()) {
        "These entries in $listName cover nothing the app ships:\n" + bullets(inert) +
            "\n\nA dependency or typeface was removed and its attribution left behind. Delete " +
            "the entry — the Licences screen must not credit what the app does not carry."
    }

    return "Licence coverage: ${shipped.names.size} ${shipped.kind} and ${fonts.size} fonts, " +
        "all covered by ${coordinates.size} entries."
}

private const val FONT_PREFIX = "font:"

/**
 * The group is everything before the first colon, so "androidx.camera:*" and "org.jspecify:jspecify"
 * both yield theirs. "androidx.*" covers androidx and everything beneath it; anything else is exact.
 */
internal fun isGroupCoveredBy(group: String, coordinate: String): Boolean {
    if (coordinate.startsWith(FONT_PREFIX)) return false
    val pattern = coordinate.substringBefore(':')
    val prefix = pattern.removeSuffix(".*")
    return group == prefix || (prefix != pattern && group.startsWith("$prefix."))
}

/** "font:outfit_*" covers every weight cut from that family; anything else is exact. */
private fun coversFont(coordinate: String, font: String): Boolean =
    coordinate.startsWith(FONT_PREFIX) && isNamedBy(font, coordinate.removePrefix(FONT_PREFIX))

/** A trailing `*` covers every name beginning so; anything else is exact. */
internal fun isNamedBy(name: String, pattern: String): Boolean =
    if (pattern.endsWith("*")) name.startsWith(pattern.dropLast(1)) else name == pattern
