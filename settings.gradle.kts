pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "CheckInApp"
// The Android app lives in android/ but keeps the project path :app, which every task name and CI step
// is written against.
include(":app")
project(":app").projectDir = file("android")
include(":shared")
