import com.checkin.buildlogic.VerifyComposableLength
import com.checkin.buildlogic.VerifyReleaseSigning
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    id("checkin.verification")
}

// Release signing, populated from a git-ignored keystore.properties at the project root, or from the
// file -PKEYSTORE_PROPERTIES names. When absent (fresh clone / CI without secrets) the release APK falls
// back to debug signing so it is still installable, and `verifyReleaseSigning` refuses the bundle. See
// keystore.properties.template for the expected keys.
val keystorePropertiesFile: File =
    rootProject.file(providers.gradleProperty("KEYSTORE_PROPERTIES").getOrElse("keystore.properties"))
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}

// The sync server each app build names (docs/build-and-ci.md): -PSYNC_BASE_URL=https://…, an entry
// in ~/.gradle/gradle.properties (outside the repo), or CI's ORG_GRADLE_PROJECT_SYNC_BASE_URL.
val syncBaseUrl: Provider<String> = providers.gradleProperty("SYNC_BASE_URL").orElse("")

android {
    namespace = "com.checkin.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.nexusai.checkin.app"
        // Android 12. docs/build-and-ci.md (SDK levels) has what breaks below it and what branches above it.
        minSdk = 31
        targetSdk = 36
        // Sourced from gradle.properties (VERSION_CODE / VERSION_NAME) — the single source of
        // truth. Override per-build with -PVERSION_CODE / -PVERSION_NAME. Fallbacks keep a fresh
        // checkout building if the properties are ever absent.
        versionCode = (project.findProperty("VERSION_CODE") as String? ?: "1").toInt()
        versionName = project.findProperty("VERSION_NAME") as String? ?: "1.0"

        // The sync server; `verifySyncBaseUrl` refuses to package an app without it.
        buildConfigField("String", "SYNC_BASE_URL", "\"${syncBaseUrl.get()}\"")

        // AGP template residue: there is no androidTest source set, so nothing runs this. Kept
        // as the declaration a future instrumentation set would need, and harmless until then —
        // adding one also means adding the androidx.test dependency that puts this class on a
        // classpath. See the test-source note further down this file.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        create("release") {
            if (keystorePropertiesFile.exists()) {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // Request native debug symbols in the bundle. Today's only native libs (CameraX, and the
            // libyuv it embeds) ship pre-stripped by their vendor, so nothing is extracted and Play's
            // "missing native symbols" warning persists — this is future-proofing for NDK code and
            // costs nothing (symbols are stored server-side and stripped before delivery).
            ndk {
                debugSymbolLevel = "FULL"
            }
            signingConfig = if (keystorePropertiesFile.exists()) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        // Needed for BuildConfig.VERSION_NAME / VERSION_CODE, which the About card renders and the
        // feedback draft carries. Nothing reads BuildConfig.DEBUG — the app has no debug-only branch.
        buildConfig = true
    }

    // Generates the manifest's localeConfig from the values-* folders, with res/resources.properties
    // naming the unqualified folder's language (en-GB). That list is what Android's per-app language
    // screen offers, so a new language appears there by adding its folder and nothing else.
    androidResources {
        generateLocaleConfig = true
    }

    // Every language ships in the base APK. Play otherwise installs only the device language's
    // resource split, so a user on an English phone who picks Arabic on the per-app language screen
    // could be left on the English fallback. The strings are a few KB; the Arabic typeface is in
    // res/font, which is not split by language either way.
    bundle {
        language {
            enableSplit = false
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    lint {
        // An unreferenced resource is dead weight a reader has to rule out: two plausible empty-state
        // strings for one screen, and no way to tell from the file which one is drawn. Nothing else
        // catches it — verifyLicenseCoverage guards res/font against the classpath, ktlint and detekt
        // never see resources at all, and lint is the only gate that reads them.
        //
        // An error rather than the default warning, for the same reason detekt runs at maxIssues = 0:
        // a warning nobody has to clear is a finding that accumulates. Anything genuinely referenced
        // only indirectly — from the manifest, a theme, or the icon generator — takes a scoped
        // tools:ignore carrying the reason, never a blanket disable here.
        error += "UnusedResources"
    }
}

// A Kotlin warning fails the build, in main and test code alike: a cached task does not print its
// warnings again, so one left standing goes unseen. Fix it, or suppress it at the site with a reason.
kotlin {
    compilerOptions {
        allWarningsAsErrors.set(true)
    }
}

// Room writes each `_app` and `nudges.db` version's schema here, committed so a schema change shows
// in review and `AppDatabaseSchemaTest` can hold the migration SQL to it.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    // Core
    implementation(project(":shared"))
    implementation(libs.core.ktx)
    implementation(libs.core.splashscreen)
    implementation(libs.lifecycle.runtime.ktx)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.activity.compose)

    // Compose
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material3.window.size)
    implementation(libs.compose.material.icons.extended)
    implementation(platform(libs.spark.bom))
    implementation(libs.spark)
    implementation(libs.spark.icons)

    // Navigation
    implementation(libs.navigation.compose)

    // Room Database
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // ViewModel
    implementation(libs.lifecycle.viewmodel.compose)

    // CameraX
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)

    // Device-unlock fallback, offered when the camera cannot run a check or has looked without
    // finding anyone for DeviceUnlock.DEVICE_UNLOCK_OFFERED_AFTER_MS
    implementation(libs.biometric)

    // Declared only to raise the version biometric 1.1.0 would otherwise pin, and it is load-bearing:
    // that release depends on fragment 1.2.5, whose FragmentActivity.startActivityForResult still
    // rejects any request code above 16 bits, while ActivityResultRegistry — which every
    // rememberLauncherForActivityResult goes through — generates them from 65536 up. MainActivity is
    // a FragmentActivity (BiometricPrompt requires one), so the pair crashed the app outright at
    // every runtime permission request: the POST_NOTIFICATIONS ask after the welcome tour, and the
    // camera request inside PresenceGate. Nothing else in the graph pulls fragment forward, and
    // biometric 1.1.0 is still the newest stable, so the floor has to be stated here.
    // A removed dependency can lower a version another relied on, as this one shows: diff
    // `:app:dependencies --configuration releaseRuntimeClasspath` after any removal.
    implementation(libs.fragment)

    // Hourly backstop pass: the session-service revive, the nudge re-arm and the send-ledger
    // prune all hang off it (see notify/nudge/NudgeWorker). Nudges are delivered by an alarm.
    implementation(libs.work.runtime.ktx)

    // Flexible in-app update prompt (platform/AppUpdates). It asks the Play Store app over IPC and
    // declares no permission; it brings core-common and gms basement/tasks, all proprietary terms
    // listed in OpenSourceLibraries. Not the -ktx artifact, whose old fragment/coroutines floors and
    // Flow wrapper this needs none of.
    implementation(libs.app.update)
    // Play Billing: the one-time sync purchase. Proprietary terms, listed in OpenSourceLibraries;
    // declares com.android.vending.BILLING, allowed in merged-manifest-allowlist.txt.
    implementation(libs.billing)

    // Floors for libraries that arrive only transitively, at the versions the Spark design system
    // (com.adevinta.spark 4.2.1) resolves them to, so adopting it adds artifacts without moving any
    // the app already ships. A constraint adds nothing to the graph by itself: each takes effect
    // only on a library something else already brings.
    constraints {
        implementation(libs.floor.annotation.experimental)
        implementation(libs.floor.appcompat)
        implementation(libs.floor.appcompat.resources)
        implementation(libs.floor.exifinterface)
        implementation(libs.floor.profileinstaller)
        implementation(libs.floor.startup.runtime)
        implementation(libs.floor.window)
        implementation(libs.floor.coroutines.android)
        implementation(libs.floor.serialization.core)
    }

    // Testing
    // JUnit plus the coroutines test dispatcher, and nothing else: the suite is pure JVM and mocks
    // nothing, standing every seam up with a hand-written fake instead (android/src/test/.../Fakes.kt).
    // There is no androidTest source set, so no instrumentation dependency has anything to run.
    testImplementation(libs.junit)
    // A real SQLite for the record's migration and trigger tests, on the JVM; never packaged.
    testImplementation(libs.sqlite.bundled.jvm)
    testImplementation(libs.kotlinx.coroutines.test)
    // The fake sync server builds its documents with the same JSON library the shared module reads them with.
    testImplementation(libs.kotlinx.serialization.json)
    debugImplementation(libs.compose.ui.tooling)
}

tasks.named<VerifyReleaseSigning>("verifyReleaseSigning") {
    keystoreProperties.set(keystorePropertiesFile)
}

tasks.named<VerifyComposableLength>("verifyComposableLength") {
    limit.set(120)
    // The composables allowed past the limit. One shortened to within it fails here until its entry goes.
    exceptions.set(
        listOf(
            "AppNavScaffold.kt: AppNavScaffold",
            "AppRoot.kt: AppRoot",
            "CheckInScreen.kt: CheckInScreen",
            "LicensesScreen.kt: LicensesScreen",
            "PresenceCheckScreen.kt: PresenceCheckScreen",
            "WelcomeScreen.kt: WelcomeScreen",
        ),
    )
}
