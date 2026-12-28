package com.checkin.buildlogic

import org.junit.Assert.assertEquals
import org.junit.Test

class VerifyVersionsTest {
    private val android = androidVersion("# VERSION_CODE: words\nVERSION_CODE=2026122801\nVERSION_NAME=5.0\n")
    private val project = "    MARKETING_VERSION: \"5.0.1\"\n    CURRENT_PROJECT_VERSION: \"2026122802\" # day\n"

    @Test
    fun `both apps' versions are read and pass`() = assertEquals(
        "Versions: gradle.properties 5.0 (2026122801), ios/project.yml 5.0.1 (2026122802).",
        checkVersions(android, iosVersion(project)),
    )

    @Test
    fun `a build number with no counter, a counter of none or no such day fails`() {
        listOf("20261228", "2026122800", "2026133101", "2026023001", "2026-12-28", "").forEach { build ->
            assertFailsNaming("ios: build number $build") { checkVersions(DeclaredVersion("ios", build, "5.0")) }
        }
    }

    @Test
    fun `a label that is not a version fails, and so does one that is missing`() {
        assertFailsNaming("ios: version v5") { checkVersions(DeclaredVersion("ios", "2026122801", "v5")) }
        assertFailsNaming("gradle.properties: build number null", "version null") { checkVersions(androidVersion("")) }
    }
}
