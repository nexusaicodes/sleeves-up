package com.checkin.buildlogic

import org.junit.Assert.assertEquals
import org.junit.Test

class VerifyLicenseCoverageTest {
    private val coordinates = listOf("androidx.*", "org.jspecify:jspecify", "font:outfit_*", "font:mark")
    private val groups = setOf("androidx", "androidx.core", "org.jspecify")
    private val fonts = listOf("mark", "outfit_bold")

    private fun compare(
        coordinates: List<String> = this.coordinates,
        groups: Set<String> = this.groups,
        fonts: List<String> = this.fonts,
    ) = compareLicenseCoverage("List.kt", coordinates, Shipped("group ids", groups, ::isGroupCoveredBy), fonts)

    @Test
    fun `a wildcard covers its group and everything beneath it`() {
        assertEquals("Licence coverage: 3 group ids and 2 fonts, all covered by 4 entries.", compare())
    }

    @Test
    fun `a group no entry covers fails`() = assertFailsNaming("androidxtra", "org.jspecify.more") {
        compare(groups = groups + "androidxtra" + "org.jspecify.more")
    }

    @Test
    fun `a font no entry covers fails`() = assertFailsNaming("res/font/mark_two") {
        compare(fonts = fonts + "mark_two")
    }

    @Test
    fun `an entry covering nothing shipped fails`() {
        assertFailsNaming("com.gone:*") { compare(coordinates + "com.gone:*") }
        assertFailsNaming("font:outfit_*") { compare(fonts = listOf("mark")) }
    }

    @Test
    fun `a list that parses to nothing fails`() = assertFailsNaming("Parsed no coordinates") { compare(emptyList()) }

    @Test
    fun `iOS modules are matched one by one, a Swift package by its identity`() {
        val list = "coordinates: \"org.k:time*\", coordinates: \"swift:db\", let coordinates: String"
        fun compare(vararg names: String) = compareLicenseCoverage(
            "List.swift",
            licenseCoordinates(list),
            Shipped("iOS modules", names.toSet(), ::isNamedBy),
            fonts = emptyList(),
        )
        assertEquals(setOf("swift:db"), swiftPackageNames("{ \"identity\" : \"db\" }"))
        compare("org.k:time", "org.k:time-iosarm64", "swift:db")
        assertFailsNaming("ship in the app", "org.k:json") { compare("org.k:time", "org.k:json", "swift:db") }
        assertFailsNaming("cover nothing", "swift:db") { compare("org.k:time") }
    }

    @Test
    fun `coordinates are read from the source and only packaged fonts count`() {
        assertEquals(listOf("a:*", "font:b"), licenseCoordinates("coordinates = \"a:*\", x\ncoordinates=\"font:b\""))
        assertEquals(listOf("outfit", "plex"), packagedFontNames(listOf("plex.TTF", ".DS_Store", "outfit.xml")))
    }
}
