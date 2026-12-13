package com.checkin.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every gap, padding and inset under `ui/` is a [Spacing] step or a role token, never a `dp` literal.
 *
 * Matched, for a value on the scale (2, 4, 8, 12, 16, 24, 32): the literal inside `padding(…)`,
 * `PaddingValues(…)` or `spacedBy(…)`, a `Spacer`'s `height`/`width`, and a `val` or parameter default
 * declared as one (`private val GAP = 16.dp`), since a named literal used as `padding(GAP)` is how
 * duplicate private gaps arose. A role constant is written `= Spacing.L`. `DesignTokens.kt`, which
 * declares the scale, is the one file exempt.
 *
 * A declared `dp` on the scale that is not spacing (a stroke, a corner) is listed in [notSpacing] by
 * file and name, and each listed declaration must still exist, so the list cannot outlive its entries.
 * Sizes are not matched: `size(…)`, chart heights and slots are not spacing.
 */
class SpacingLiteralsTest {

    private val ui = File("src/main/java/com/checkin/app/ui")
    private val tokens = File(ui, "components/DesignTokens.kt")
    private val scale = listOf(2, 4, 8, 12, 16, 24, 32)
    private val literal = Regex("""(?<![\d.])(${scale.joinToString("|")})\.dp\b""")

    private val spacingCall = Regex("""\b(padding|PaddingValues|spacedBy)\s*\(""")
    private val spacer = Regex("""\bSpacer\s*\(""")
    private val spacerSide = Regex("""\.(height|width)\s*\(\s*(${scale.joinToString("|")})\.dp\s*\)""")
    private val declared = Regex(
        """(?:\bval\s+(\w+)\s*(?::\s*Dp\s*)?|\b(\w+)\s*:\s*Dp\s*)=\s*(${scale.joinToString("|")})\.dp\b""",
    )

    /** `file:name` of a declared `dp` on the scale that is a stroke or a corner rather than spacing. */
    private val notSpacing = setOf(
        "habits/HabitForm.kt:FOCUSED_LINE",
        "welcome/TourProgressBar.kt:TOUR_BAR_HEIGHT",
        "welcome/ReminderGlimpse.kt:GLIMPSE_ICON_SIZE",
        "components/charts/DonutChartDefaults.kt:StrokeWidth",
        "components/charts/LineChart.kt:DASH",
        "components/charts/LineChart.kt:strokeWidth",
        "presence/PresenceViewfinder.kt:STROKE_WIDTH",
        "history/CalendarGrid.kt:SELECTION_RING",
    )

    private fun sources(): Sequence<File> {
        assertTrue("ui source root not found from ${File("").absolutePath}", ui.isDirectory)
        return ui.walkTopDown().filter { it.isFile && it.extension == "kt" && it != tokens }
    }

    private fun File.key() = relativeTo(ui).invariantSeparatorsPath

    /** The argument list of the call whose opening parenthesis is at [open], up to its matching close. */
    private fun argumentsAt(text: String, open: Int): String {
        var depth = 0
        for (i in open until text.length) {
            when (text[i]) {
                '(' -> depth++
                ')' -> if (--depth == 0) return text.substring(open + 1, i)
            }
        }
        return text.substring(open + 1)
    }

    private fun MatchResult.declaredName() = groupValues[1].ifEmpty { groupValues[2] }

    private fun lineOf(text: String, index: Int) = text.substring(0, index).count { it == '\n' } + 1

    @Test
    fun noSpacingLiteralInUi() {
        val found = mutableListOf<String>()
        sources().forEach { file ->
            val text = file.readText()
            spacingCall.findAll(text).forEach { call ->
                val args = argumentsAt(text, call.range.last)
                if (literal.containsMatchIn(args)) {
                    found +=
                        "${file.key()}:${lineOf(text, call.range.first)} ${call.value}"
                }
            }
            spacer.findAll(text).forEach { call ->
                if (spacerSide.containsMatchIn(argumentsAt(text, call.range.last))) {
                    found += "${file.key()}:${lineOf(text, call.range.first)} Spacer"
                }
            }
            declared.findAll(text).forEach { match ->
                if ("${file.key()}:${match.declaredName()}" !in notSpacing) {
                    found += "${file.key()}:${lineOf(text, match.range.first)} ${match.value}"
                }
            }
        }
        assertEquals("spacing literals; use a Spacing step or a role token", emptyList<String>(), found)
    }

    @Test
    fun everyNotSpacingEntryStillExists() {
        val present = sources().flatMap { file ->
            declared.findAll(file.readText()).map { "${file.key()}:${it.declaredName()}" }
        }.toSet()
        assertEquals("notSpacing entries with no declaration", emptySet<String>(), notSpacing - present)
    }

    @Test
    fun designTokensDeclaresEachStepOnce() {
        val body = tokens.readText().substringAfter("object Spacing {").substringBefore("\n}")
        val steps = Regex("""\bval\s+(\w+)\s*=\s*(\d+)\.dp""").findAll(body)
            .map { it.groupValues[1] to it.groupValues[2].toInt() }
            .toList()
        assertEquals(
            listOf("Xxs" to 2, "Xs" to 4, "S" to 8, "M" to 12, "L" to 16, "Xl" to 24, "Xxl" to 32),
            steps,
        )
    }
}
