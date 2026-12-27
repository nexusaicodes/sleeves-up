package com.checkin.buildlogic

import com.android.build.api.variant.BuiltArtifactsLoader
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

/**
 * Every typeface the release APK carries must be one of the app's own `res/font` files, byte for
 * byte, and every one of those must ship. A library's font arrives two ways, and keeping both out is
 * what this checks: in its own `res/font` (Spark's Nunito, discarded only by `res/raw/keep.xml`) and in
 * its assets (Spark's Compose Resources copy, stripped by [StripSparkFontAssets]). Reading the packaged
 * APK sees both after shrinking, whatever either mechanism does.
 */
@DisableCachingByDefault(because = "Reads one APK; its only output is a stamp")
abstract class VerifyPackagedFonts : VerificationTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val apk: DirectoryProperty

    @get:Internal
    abstract val apkLoader: Property<BuiltArtifactsLoader>

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val ownFonts: DirectoryProperty

    @TaskAction
    fun verify() {
        val artifacts = checkNotNull(apkLoader.get().load(apk.get())) { "No release APK in ${apk.get()}" }
        val apkFile = File(artifacts.elements.single().outputFile)
        val own = ownFonts.get().asFile.listFiles().orEmpty()
            .filter { it.isFile && it.extension.lowercase() in setOf("ttf", "otf", "ttc") }
            .associate { it.name to sha256(it.readBytes()) }
        passed(comparePackagedFonts(apkFile.name, typefacesIn(apkFile), own))
    }
}

/** Both maps are name to SHA-256: [packaged] the typefaces in the APK, [own] the files of `res/font`. */
internal fun comparePackagedFonts(apkName: String, packaged: Map<String, String>, own: Map<String, String>): String {
    check(own.isNotEmpty()) { "Found no typeface in res/font; the check would pass by comparing nothing." }

    val foreign = packaged.filterValues { it !in own.values }.keys.sorted()
    check(foreign.isEmpty()) {
        "These typefaces ship in $apkName and are not the app's own res/font files:\n" + bullets(foreign) +
            "\n\nA library brought them. Discard a res/font copy in res/raw/keep.xml, strip an assets " +
            "copy in StripSparkFontAssets (or a transform like it), or, if the app draws it, move it " +
            "to res/font and attribute it."
    }

    val missing = own.filterValues { it !in packaged.values }.keys.map { "res/font/$it" }.sorted()
    check(missing.isEmpty()) {
        "These res/font typefaces are missing from $apkName:\n" + bullets(missing) +
            "\n\nThe shrinker dropped them as unused, or a build step altered them. Delete a font " +
            "nothing draws (and its licence entry); otherwise find what changed the bytes."
    }
    return "Packaged fonts: ${packaged.size} in $apkName, each one of ${own.size} res/font files."
}

/**
 * The typefaces in a zip, entry name to SHA-256. Recognised by their header rather than their path,
 * since the release build may shorten resource paths.
 */
internal fun typefacesIn(archive: File): Map<String, String> = ZipFile(archive).use { zip ->
    zip.entries().toList()
        .filterNot { it.isDirectory }
        .mapNotNull { entry ->
            zip.getInputStream(entry).use { stream ->
                val head = stream.readNBytes(SIGNATURE_BYTES)
                if (isTypeface(head)) entry.name to sha256(head + stream.readBytes()) else null
            }
        }
        .toMap()
}

private const val SIGNATURE_BYTES = 4

/**
 * A font file's first four bytes: the sfnt version tags, TrueType (0x00010000 or 'true'), CFF
 * OpenType ('OTTO') and a collection ('ttcf'), plus the web wrappers WOFF ('wOFF') and WOFF2
 * ('wOF2'). `res/font` holds no web font, so one of those is always foreign.
 */
private fun isTypeface(head: ByteArray): Boolean {
    if (head.size < SIGNATURE_BYTES) return false
    return head.contentEquals(byteArrayOf(0, 1, 0, 0)) ||
        String(head, Charsets.ISO_8859_1) in setOf("true", "OTTO", "ttcf", "wOFF", "wOF2")
}

private fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
