package com.checkin.buildlogic

import org.junit.Test

class VerifyDocMapTest {
    private val clock = SourceFile("app/time/Clock.kt", "class Clock {\n    // See Clock.tick\n    fun tick() = 1\n}\n")

    private fun compare(
        map: String = "`Clock` tells the time",
        pages: List<String> = emptyList(),
        main: List<SourceFile> = listOf(clock),
        tests: List<SourceFile> = emptyList(),
        build: List<SourceFile> = emptyList(),
    ) = compareDocMap(map, pages, main, tests, build)

    @Test
    fun `a map that agrees passes`() {
        compare(pages = listOf("`time/Clock.kt` and `ClockTest.kt`"), tests = listOf(SourceFile("t/ClockTest.kt", "")))
    }

    @Test
    fun `a file only a page names is undocumented`() = assertFailsNaming("app/time/Clock.kt") {
        compare(map = "nothing", pages = listOf("`Clock`"))
    }

    @Test
    fun `a path that resolves to nothing fails`() {
        assertFailsNaming("time/Gone.kt") { compare(pages = listOf("`time/Gone.kt`")) }
        assertFailsNaming("lock.kt") { compare(pages = listOf("`lock.kt`")) }
    }

    @Test
    fun `a comment naming a gone member fails in the app and in the build`() {
        val stale = SourceFile("b/build.gradle.kts", "// Clock.tock\nval x = 1\n")
        assertFailsNaming("Clock.tock") { compare(build = listOf(stale)) }
        assertFailsNaming("Clock.tock") {
            compare(main = listOf(clock.copy(text = "/** Clock.tock */\n${clock.text}")))
        }
    }

    @Test
    fun `a platform type's member is left alone`() {
        compare(main = listOf(clock.copy(text = "// Intent.ACTION_SEND\n${clock.text}")))
    }
}
