package com.checkin.buildlogic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VerifyDocMapTest {
    private val clock = SourceFile("app/time/Clock.kt", "class Clock {\n    // See Clock.tick\n    fun tick() = 1\n}\n")
    private val map = "- **`time/`** — `Clock` tells the time\n"

    private fun compare(
        map: String = this.map,
        pages: List<String> = emptyList(),
        externalNames: Set<String> = emptySet(),
        packages: Set<String> = setOf("time"),
        commented: List<SourceFile> = listOf(clock),
        others: List<SourceFile> = emptyList(),
    ) = compareDocMap(Docs(map, pages, externalNames), packages, commented, others)

    @Test
    fun `docs that agree with the sources pass`() {
        val others = listOf(SourceFile("t/ClockTest.kt", ""), SourceFile("ios/Theme/Palette.swift", "enum Palette {}"))
        assertEquals(
            "Doc map: 1 packages all mapped in CLAUDE.md, 3 file paths and 4 type names all resolve " +
                "(1 external), no comment names a gone member.",
            compare(
                pages = listOf(
                    "`time/Clock.kt`, `ClockTest.kt`, `Theme/Palette.swift`",
                    "`Intent.ACTION`, `ClockTest`, `Palette`",
                ),
                externalNames = setOf("Intent"),
                others = others,
            ),
        )
    }

    @Test
    fun `a package with no line fails, wherever else it is named`() = assertFailsNaming("does not list", "launch") {
        compare(pages = listOf("- **`launch/`** — taps"), packages = setOf("time", "launch"))
    }

    @Test
    fun `packages are named from the app's own down, and one outside it by its whole path`() {
        val paths = listOf("com/checkin/app/Main.kt", "com/checkin/app/ui/sync/A.kt", "com/other/B.kt")
        assertEquals(setOf("ui/sync", "com/other"), packagesOf(paths))
    }

    @Test
    fun `a line for a package that is gone fails`() = assertFailsNaming("none of them holds a source", "time") {
        compare(packages = emptySet())
    }

    @Test
    fun `a path that resolves to nothing fails`() {
        listOf("time/Gone.kt", "lock.kt", "Theme/Gone.swift").forEach { path ->
            assertFailsNaming("none of them exists", path) { compare(pages = listOf("`$path`")) }
        }
    }

    @Test
    fun `a type no source declares fails, in the map and on a page`() {
        assertFailsNaming("no Kotlin or Swift source declares", "GoneType") { compare(map = "$map `GoneType.member`") }
        assertFailsNaming("GoneType") { compare(pages = listOf("`time/GoneType`")) }
    }

    @Test
    fun `an external name no page uses fails, and so does one a source declares`() {
        assertFailsNaming("no page uses", "Intent") { compare(externalNames = setOf("Intent")) }
        assertFailsNaming("a source here declares", "Clock") { compare(externalNames = setOf("Clock")) }
    }

    @Test
    fun `code inside a fence is not prose`() {
        compare(pages = listOf("text\n```\nrun `GoneType`\n```\n"))
    }

    @Test
    fun `a span names the type it opens with`() {
        val named = mapOf(
            "Habit" to "Habit",
            "Step.PENDING" to "Step",
            "util/TimeFormat" to "TimeFormat",
            "@Composable" to "Composable",
            "Res.*" to "Res",
            "SparkTheme { }" to "SparkTheme",
        )
        assertEquals(named, named.mapValues { typeNamedBy(it.key) })
        listOf(
            "Session*",
            "SYNC_BASE_URL",
            "dayColor()",
            "CLAUDE.md",
            "Package.resolved",
            "ios/SleevesUp/Theme/",
            "Common/Palette.swift",
            "./gradlew check",
        ).forEach { assertNull(it, typeNamedBy(it)) }
    }

    @Test
    fun `declarations are read from code alone, and a receiver is not one`() {
        val source = """
            // class Commented
            data class Row<T>(val x: T)
            fun Chart(x: Int) = x
            fun Window.show() = 1
            fun Map<String, Int>.total() = 1
            typealias Save = () -> Unit
            val text = "class Quoted"
        """.trimIndent()
        assertEquals(
            setOf("Row", "Chart", "Save", "File"),
            declaredNames(SourceFile("a/File.kt", source)).toSet(),
        )
    }

    @Test
    fun `a comment naming a gone member fails`() {
        val stale = SourceFile("b/build.gradle.kts", "// Clock.tock\nval x = 1\n")
        assertFailsNaming("Clock.tock") { compare(commented = listOf(clock, stale)) }
    }

    @Test
    fun `a gone member whose word lives on in another file fails, and an extension elsewhere does not`() {
        val other = SourceFile("b/B.kt", "// Clock.tock and Clock.wind\nfun tock() = 1\nfun Clock.wind() = 1\n")
        assertFailsNaming("Clock.tock") { compare(commented = listOf(clock, other)) }
        compare(commented = listOf(clock, other.copy(text = other.text.replace("Clock.tock and ", ""))))
    }

    @Test
    fun `a platform type's member in a comment is left alone`() {
        compare(commented = listOf(clock.copy(text = "// Intent.ACTION_SEND\n${clock.text}")))
    }
}
