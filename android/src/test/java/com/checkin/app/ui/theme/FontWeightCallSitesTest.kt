package com.checkin.app.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Each type role has one weight, baked into its token (`docs/design-system.md`), so nothing under `ui/`
 * but the theme's own type file names a `fontWeight`: emphasis is Spark's `.highlight`, and any other
 * weight is a style of its own in [AppTypography].
 */
class FontWeightCallSitesTest {

    private val ui = File("src/main/java/com/checkin/app/ui")
    private val tokens = File(ui, "theme/Type.kt")
    private val weight = Regex("""\bfontWeight\s*=""")

    @Test
    fun noFontWeightOutsideTheTypeTokens() {
        assertTrue("ui source root not found from ${File("").absolutePath}", ui.isDirectory)
        assertTrue("the type tokens moved, so this test exempts nothing", weight.containsMatchIn(tokens.readText()))
        val found = ui.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it != tokens }
            .flatMap { file ->
                file.readLines().withIndex().filter { weight.containsMatchIn(it.value) }
                    .map { "${file.relativeTo(ui).invariantSeparatorsPath}:${it.index + 1}" }
            }
            .toList()
        assertEquals("fontWeight at a call site; use a token", emptyList<String>(), found)
    }
}
