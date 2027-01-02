// Top-level build file where you can add configuration options common to all sub-projects/modules.

// AGP 9 compiles Kotlin itself (built-in Kotlin) against the Kotlin Gradle plugin it bundles. This
// classpath entry raises that plugin to the Kotlin the compose compiler plugin below is built for;
// AGP documents it as the one way to choose a newer KGP.
buildscript {
    dependencies {
        classpath(libs.kotlin.gradle.plugin)
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.detekt)
    alias(libs.plugins.ktlint)
    // From build-logic/. Named here so that it shares a classloader with the Android plugin, whose
    // variant API it calls.
    id("checkin.verification") apply false
}

// Static analysis is applied to every project, including this root build script itself, so the
// `.gradle.kts` files are linted too. Detekt's own analysis runs without type resolution: it needs
// no compiled classpath, so `detekt` is runnable on a clean checkout and in CI without a build.
allprojects {
    apply(plugin = "io.gitlab.arturbosch.detekt")
    apply(plugin = "org.jlleitschuh.gradle.ktlint")

    detekt {
        // Merge the project's overrides onto detekt's shipped defaults, so the checked-in config
        // only has to state what differs.
        buildUponDefaultConfig = true
        config.setFrom(rootProject.files("config/detekt/detekt.yml"))
        // Wired up, but the file deliberately does not exist and detekt tolerates that. A baseline
        // turns a finding into permanent invisible debt; the tree is clean, so a new finding gets a
        // real fix or a site-level @Suppress carrying its reason.
        baseline = rootProject.file("config/detekt/baseline.xml")
        // No androidTest set is listed because there is none: the suite is pure JVM and no
        // instrumentation dependency is declared. Every project gets the same list, so the app's
        // java/ dirs and :shared's own sets are both covered; absent dirs cost nothing.
        source.setFrom(
            "src/main/java",
            "src/main/kotlin",
            "src/test/java",
            "src/test/kotlin",
            "src/commonMain/kotlin",
            "src/iosMain/kotlin",
            "src/commonTest/kotlin",
        )
    }

    ktlint {
        // Rule set and code style come from .editorconfig; the plugin only supplies the runner.
        version.set(rootProject.libs.versions.ktlint.engine)
        android.set(true)
        ignoreFailures.set(false)
        reporters {
            reporter(org.jlleitschuh.gradle.ktlint.reporter.ReporterType.PLAIN)
        }
        filter {
            exclude { it.file.path.contains("${File.separator}build${File.separator}") }
        }
    }

    tasks.withType<io.gitlab.arturbosch.detekt.Detekt>().configureEach {
        jvmTarget = "17"
        reports {
            html.required.set(true)
            xml.required.set(false)
            txt.required.set(false)
            sarif.required.set(false)
            md.required.set(false)
        }
    }
    tasks.withType<io.gitlab.arturbosch.detekt.DetektCreateBaselineTask>().configureEach {
        jvmTarget = "17"
    }

    // `make check-android` is the one command that verifies everything, locally and in CI.
    apply(plugin = "lifecycle-base")
    tasks.named("check") { dependsOn("ktlintCheck", "detekt") }
}

// build-logic/ is an included build, which `allprojects` does not reach, so its own tasks are named here.
val buildLogic: IncludedBuild = gradle.includedBuild("build-logic")
tasks.named("check") { dependsOn(buildLogic.task(":check")) }
tasks.named("ktlintFormat") { dependsOn(buildLogic.task(":ktlintFormat")) }

// Kotlin's two linters under one name, for the pre-commit hook. `check` runs them too.
tasks.register("staticAnalysis") {
    group = "verification"
    description = "Runs ktlint and detekt across all modules and build-logic."
    dependsOn(subprojects.map { "${it.path}:ktlintCheck" } + listOf("ktlintCheck"))
    dependsOn(subprojects.map { "${it.path}:detekt" } + listOf("detekt"))
    dependsOn(buildLogic.task(":ktlintCheck"), buildLogic.task(":detekt"))
}
