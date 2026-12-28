import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The `verify*` tasks and the packaging steps android/build.gradle.kts applies as `checkin.verification`,
// and :shared's one as `checkin.verification.shared`.
// An included build, so its Kotlin is Gradle's embedded one, not the app's.
plugins {
    `kotlin-dsl`
    alias(libs.plugins.detekt)
    alias(libs.plugins.ktlint)
}

dependencies {
    // Only to compile against. At run time the plugin uses the Android plugin the root build script
    // loads beside it, so the two agree on every type of the variant API.
    compileOnly(libs.agp.api)
    testImplementation(libs.junit)
}

kotlin {
    compilerOptions {
        allWarningsAsErrors.set(true)
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

gradlePlugin {
    plugins.create("verification") {
        id = "checkin.verification"
        implementationClass = "com.checkin.buildlogic.VerificationPlugin"
    }
    plugins.create("sharedVerification") {
        id = "checkin.verification.shared"
        implementationClass = "com.checkin.buildlogic.SharedVerificationPlugin"
    }
}

// The root build script's linter settings, restated: `allprojects` there does not reach an included build.
detekt {
    buildUponDefaultConfig = true
    config.setFrom(files("../config/detekt/detekt.yml"))
}

tasks.withType<io.gitlab.arturbosch.detekt.Detekt>().configureEach {
    jvmTarget = "17"
}

ktlint {
    version.set(libs.versions.ktlint.engine)
    filter {
        exclude { it.file.path.contains("${File.separator}build${File.separator}") }
    }
}
