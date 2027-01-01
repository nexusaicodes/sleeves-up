package com.checkin.buildlogic

import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.tasks.TaskProvider
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.named
import org.gradle.kotlin.dsl.register
import org.gradle.kotlin.dsl.withType

/**
 * Registers the Android app's checks and hooks each to `check` or to the packaging it guards. The one that
 * reads the release APK is hooked to neither: `check` builds no app, and `make build-android-release` runs
 * it. Applied after the Android application plugin. What a check allows is not decided here but in the
 * file it compares with, or where android/build.gradle.kts configures the task.
 */
class VerificationPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        val checks = listOf(
            project.registerLicenseCoverage(),
            project.registerDocMap(),
            project.registerMergedManifest(),
            project.registerComposableLength(),
            project.registerVersions(),
        )
        project.runWithCheck(checks)
        project.registerPackagedFonts()
        project.registerPackagingGuards()
        project.stripSparkFonts()
    }
}

/** `:shared`'s own check: what it brings to the iOS app is attributed there. Applied after Kotlin's plugin. */
class SharedVerificationPlugin : Plugin<Project> {
    override fun apply(project: Project) = project.runWithCheck(listOf(project.registerIosLicenseCoverage()))
}

private fun Project.runWithCheck(checks: List<TaskProvider<out Task>>) {
    tasks.withType<VerificationTask>().configureEach {
        stamp.convention(layout.buildDirectory.file("reports/verification/$name.txt"))
    }
    tasks.named("check") { dependsOn(checks) }
}

private fun Project.registerLicenseCoverage(): TaskProvider<out Task> =
    tasks.register<VerifyLicenseCoverage>("verifyLicenseCoverage") {
        description = "Fails if a release-classpath group id or a res/font typeface has no licence entry."
        licenseList.set(layout.projectDirectory.file("src/main/java/com/checkin/app/ui/about/OpenSourceLibraries.kt"))
        fonts.set(layout.projectDirectory.dir("src/main/res/font"))
        resolvedModules.set(
            configurations.named("releaseRuntimeClasspath")
                .flatMap { it.incoming.resolutionResult.rootComponent }
                .map(::modulesReachableFrom),
        )
    }

private fun Project.registerIosLicenseCoverage(): TaskProvider<out Task> =
    tasks.register<VerifyIosLicenseCoverage>("verifyIosLicenseCoverage") {
        description = "Fails if the iOS app's licence list and what it ships (Kotlin, Swift packages, fonts) disagree."
        val root = isolated.rootProject.projectDirectory
        licenseList.set(root.file("ios/SleevesUp/Settings/LicensesView.swift"))
        swiftPackages.set(root.file("ios/Package.resolved"))
        fonts.set(root.dir("android/src/main/res/font"))
        resolvedModules.set(
            configurations.named("iosArm64CompileKlibraries")
                .flatMap { it.incoming.resolutionResult.rootComponent }
                .map(::modulesReachableFrom),
        )
    }

/** Every external module in the graph, BOMs included, as `group:name:version`. */
private fun modulesReachableFrom(root: ResolvedComponentResult): Set<String> {
    val seen = linkedSetOf(root)
    val queue = ArrayDeque(seen)
    while (queue.isNotEmpty()) {
        queue.removeFirst().dependencies
            .filterIsInstance<ResolvedDependencyResult>()
            .forEach { if (seen.add(it.selected)) queue.add(it.selected) }
    }
    return seen.mapNotNull { (it.id as? ModuleComponentIdentifier)?.displayName }.toSortedSet()
}

private fun Project.registerDocMap(): TaskProvider<out Task> = tasks.register<VerifyDocMap>("verifyDocMap") {
    description =
        "Fails if CLAUDE.md, docs/ or a skill names a package, file or type the sources do not hold, or omits " +
        "a package, or a comment names a gone member of a project type."
    val root = isolated.rootProject.projectDirectory
    repository.set(root)
    map.set(root.file("CLAUDE.md"))
    pages.from(fileTree(root.dir("docs")) { include("*.md") })
    pages.from(fileTree(root.dir(".claude/skills")) { include("**/*.md") })
    externalNames.set(root.file("docs/external-names.txt"))
    mainSources.from(
        layout.projectDirectory.dir("src/main/java"),
        root.dir("shared/src/commonMain/kotlin"),
        root.dir("shared/src/iosMain/kotlin"),
    )
    buildSources.from(layout.projectDirectory.file("build.gradle.kts"), root.dir("build-logic/src"))
    otherSources.from(
        layout.projectDirectory.dir("src/test/java"),
        root.dir("shared/src/commonTest/kotlin"),
        fileTree(root.dir("ios")) {
            include("**/*.swift")
            exclude("build/**")
        },
    )
}

private fun Project.registerMergedManifest(): TaskProvider<out Task> {
    val task = tasks.register<VerifyMergedManifest>("verifyMergedManifest") {
        description = "Fails if the merged release manifest and merged-manifest-allowlist.txt disagree."
        allowlist.set(layout.projectDirectory.file("merged-manifest-allowlist.txt"))
    }
    androidComponents {
        onVariants(selector().withBuildType("release")) { variant ->
            task.configure { manifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST)) }
        }
    }
    return task
}

private fun Project.registerPackagedFonts() {
    val task = tasks.register<VerifyPackagedFonts>("verifyPackagedFonts") {
        description = "Fails unless the release APK's typefaces are exactly the app's own res/font files."
        ownFonts.set(layout.projectDirectory.dir("src/main/res/font"))
    }
    androidComponents {
        onVariants(selector().withBuildType("release")) { variant ->
            task.configure {
                apk.set(variant.artifacts.get(SingleArtifact.APK))
                apkLoader.set(variant.artifacts.getBuiltArtifactsLoader())
            }
        }
    }
}

private fun Project.registerComposableLength(): TaskProvider<out Task> =
    tasks.register<VerifyComposableLength>("verifyComposableLength") {
        description = "Fails if a top-level @Composable function runs past the limit, or an exception covers none."
        sources.set(layout.projectDirectory.dir("src/main/java"))
    }

private fun Project.registerVersions(): TaskProvider<out Task> = tasks.register<VerifyVersions>("verifyVersions") {
    description = "Fails unless Android's build number is YYYYMMDD, iOS's YYYYMMDDNN, and their labels X.Y or X.Y.Z."
    val root = isolated.rootProject.projectDirectory
    android.set(root.file("gradle.properties"))
    ios.set(root.file("ios/project.yml"))
}

/** An app needs the sync server's URL to be packaged, and a release bundle the upload key as well. */
private fun Project.registerPackagingGuards() {
    val syncBaseUrl = tasks.register<VerifySyncBaseUrl>("verifySyncBaseUrl") {
        url.set(providers.gradleProperty("SYNC_BASE_URL").orElse(""))
    }
    val releaseSigning = tasks.register<VerifyReleaseSigning>("verifyReleaseSigning")
    tasks.configureEach {
        if (name.matches(Regex("package(Debug|Release)(Bundle)?"))) dependsOn(syncBaseUrl)
        if (name == "packageReleaseBundle") dependsOn(releaseSigning)
    }
}

private fun Project.stripSparkFonts() = androidComponents {
    onVariants { variant ->
        val strip = tasks.register<StripSparkFontAssets>(
            "strip${variant.name.replaceFirstChar { it.uppercase() }}SparkFontAssets",
        )
        variant.artifacts.use(strip)
            .wiredWithDirectories(StripSparkFontAssets::mergedAssets, StripSparkFontAssets::strippedAssets)
            .toTransform(SingleArtifact.ASSETS)
    }
}

private fun Project.androidComponents(action: ApplicationAndroidComponentsExtension.() -> Unit) =
    extensions.configure<ApplicationAndroidComponentsExtension> { action() }
