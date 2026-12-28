package com.checkin.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.File
import java.util.Properties

/**
 * Every APK and bundle waits on this. Only packaging needs the URL, so tests, lint, static analysis
 * and `:shared` run without one, and no installable build goes out with sync missing.
 */
@DisableCachingByDefault(because = "Compares one string")
abstract class VerifySyncBaseUrl : DefaultTask() {
    @get:Input
    abstract val url: Property<String>

    init {
        group = "verification"
        description = "Fails unless SYNC_BASE_URL names the sync server over https, which every packaged app needs."
    }

    @TaskAction
    fun verify() = checkSyncBaseUrl(url.get())
}

/** The message leaves the value out, which a public CI log would otherwise show. */
internal fun checkSyncBaseUrl(url: String) = require(url.startsWith("https://")) {
    "SYNC_BASE_URL must name the sync server over https (-PSYNC_BASE_URL=https://…); see docs/build-and-ci.md"
}

/**
 * The release bundle waits on this: a bundle is only ever built to upload, and Play refuses one signed
 * with the debug key. The release APK does not wait, since `make build-android-release` builds one on
 * machines that hold no key, where it falls back to the debug key.
 */
@DisableCachingByDefault(because = "Reads one small file")
abstract class VerifyReleaseSigning : DefaultTask() {
    // Read when the task runs, never declared as an input: it holds passwords, and it may not exist.
    @get:Internal
    abstract val keystoreProperties: RegularFileProperty

    init {
        group = "verification"
        description = "Fails unless keystore.properties names the upload key, which the release bundle is signed with."
    }

    @TaskAction
    fun verify() = checkReleaseSigning(keystoreProperties.get().asFile)
}

/** The keys keystore.properties must give; keystore.properties.template explains each. */
private val signingKeys = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")

internal fun checkReleaseSigning(file: File) {
    check(file.isFile) {
        "${file.name} is missing, so the release bundle would be signed with the debug key, which Play refuses. " +
            "Copy keystore.properties.template and fill it in; see docs/build-and-ci.md."
    }
    val properties = Properties().apply { file.inputStream().use { load(it) } }
    val missing = signingKeys.filter { properties.getProperty(it).isNullOrBlank() }
    check(missing.isEmpty()) { "${file.name} gives no ${missing.joinToString()}; see keystore.properties.template." }
}
