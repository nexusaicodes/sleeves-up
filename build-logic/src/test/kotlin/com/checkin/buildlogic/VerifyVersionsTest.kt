package com.checkin.buildlogic

import org.junit.Assert.assertEquals
import org.junit.Test

class VerifyVersionsTest {
    private val android = androidVersion("# VERSION_CODE: words\nVERSION_CODE=20261228\nVERSION_NAME=5.0\n")
    private val project = "    MARKETING_VERSION: \"5.0.1\"\n    CURRENT_PROJECT_VERSION: \"2026122802\" # day\n"

    @Test
    fun `both apps' versions are read and pass`() = assertEquals(
        "Versions: gradle.properties 5.0 (20261228), ios/project.yml 5.0.1 (2026122802).",
        checkVersions(android, iosVersion(project)),
    )

    @Test
    fun `an Android build number with a counter or no such day fails`() {
        listOf("2026122801", "20261331", "20260230", "2026-12-28", "").forEach { build ->
            val version = DeclaredVersion("android", BuildForm.DAY, build, "5.0")
            assertFailsNaming("android: build number $build, which is not YYYYMMDD\n") { checkVersions(version) }
        }
    }

    @Test
    fun `an iOS build number with no counter, a counter of none or no such day fails`() {
        listOf("20261228", "2026122800", "2026133101", "2026023001", "2026-12-28", "").forEach { build ->
            val version = DeclaredVersion("ios", BuildForm.DAY_AND_COUNTER, build, "5.0")
            assertFailsNaming("ios: build number $build, which is not YYYYMMDDNN") { checkVersions(version) }
        }
    }

    @Test
    fun `a label that is not a version fails, and so does one that is missing`() {
        val misnamed = DeclaredVersion("ios", BuildForm.DAY_AND_COUNTER, "2026122801", "v5")
        assertFailsNaming("ios: version v5") { checkVersions(misnamed) }
        assertFailsNaming("gradle.properties: build number null", "version null") { checkVersions(androidVersion("")) }
    }
}
