package com.checkin.app.ui.welcome

/**
 * The welcome tour's typed page as a function of time: each line waits out its lead ([leadMs], while
 * the element above it plays), types out a letter at a time, holds once full ([holdMs]), waits out
 * its beat ([beatMs]), then rises out, and after an empty beat ([GAP_MS]) the next line takes its
 * place. Pure, so both apps play the same sequence and the progress bar above it is exactly as long
 * as the page.
 *
 * [letterCounts] holds each line's length in user-perceived characters (grapheme clusters, counted by
 * the platform), so an Arabic letter with its marks, or an emoji, types as one. [leadMs], [holdMs] and
 * [beatMs] hold one time per line: no lead or beat, and a [HOLD_MS] hold, by default.
 */
class TypingTimeline(
    private val letterCounts: List<Int>,
    private val leadMs: List<Long> = List(letterCounts.size) { 0L },
    private val beatMs: List<Long> = List(letterCounts.size) { 0L },
    private val holdMs: List<Long> = List(letterCounts.size) { HOLD_MS },
) {

    init {
        require(letterCounts.isNotEmpty()) { "A typed page needs at least one line" }
        require(letterCounts.all { it >= 0 }) { "A line cannot have a negative length" }
        require(
            leadMs.size == letterCounts.size && beatMs.size == letterCounts.size && holdMs.size == letterCounts.size,
        ) {
            "A lead, a hold and a beat for every line"
        }
        require(leadMs.all { it >= 0 } && beatMs.all { it >= 0 } && holdMs.all { it >= 0 }) {
            "A lead, a hold or a beat cannot be negative"
        }
    }

    /** From a line's start to its rise: its lead, its typing, its hold and its beat. */
    private fun riseFromMs(line: Int): Long =
        leadMs[line] + letterCounts[line] * LETTER_MS + holdMs[line] + beatMs[line]

    /** One line on screen: everything before its rise, then the rise. */
    private fun lineMs(line: Int): Long = riseFromMs(line) + RISE_MS

    /** One line's slot: the line on screen, then the empty beat before the next; the last has none. */
    private fun slotMs(line: Int): Long = lineMs(line) + if (line < letterCounts.lastIndex) GAP_MS else 0L

    /** The whole page, start to the last line's rise; the progress bar fills over exactly this. */
    val totalMs: Long = letterCounts.indices.sumOf { slotMs(it) }

    /**
     * What is on screen [elapsedMs] after the page started playing. Within a line, nothing shows
     * through its lead, then one letter more every [LETTER_MS], the line full once its typing time has
     * passed, so a page resting at its start shows no stray letter; the line holds full for its hold
     * and its beat, then [Frame.rise] runs linearly from 0 to 1 over [RISE_MS] (the caller eases it),
     * and stays at 1 through the empty beat after it. Before the start the page is blank; past the
     * end the last line has risen out.
     */
    fun frameAt(elapsedMs: Long): Frame {
        var start = 0L
        val t = elapsedMs.coerceAtLeast(0L)
        letterCounts.forEachIndexed { line, letters ->
            val end = start + slotMs(line)
            if (t < end) {
                val local = t - start
                val typing = local - leadMs[line]
                val typed = if (typing < 0) 0 else minOf(letters.toLong(), typing / LETTER_MS).toInt()
                val riseFrom = riseFromMs(line)
                val rise = if (local < riseFrom) 0f else minOf(1f, (local - riseFrom).toFloat() / RISE_MS)
                return Frame(line = line, letters = typed, rise = rise)
            }
            start = end
        }
        return Frame(line = letterCounts.lastIndex, letters = letterCounts.last(), rise = 1f)
    }

    /**
     * How long the line on screen at [elapsedMs] has been playing, from its start: what a line's
     * companion element times itself by. Past the end it is the last line's whole span.
     */
    fun lineElapsedAt(elapsedMs: Long): Long {
        var start = 0L
        val t = elapsedMs.coerceAtLeast(0L)
        letterCounts.indices.forEach { line ->
            val end = start + slotMs(line)
            if (t < end) return t - start
            start = end
        }
        return lineMs(letterCounts.lastIndex)
    }

    /** When [line]'s slot starts, from the page's start. */
    fun slotStartMs(line: Int): Long = (0 until line).sumOf { slotMs(it) }

    /** When [line]'s first letter shows, its lead past its slot's start. */
    fun typingStartMs(line: Int): Long = slotStartMs(line) + leadMs[line]

    /** When [line] starts to rise out, past its hold and its beat. */
    fun riseStartMs(line: Int): Long = slotStartMs(line) + riseFromMs(line)

    /** The index of the page's last line. */
    val lastLine: Int get() = letterCounts.lastIndex

    /** How long [line] takes to type out, from its start to its last letter. */
    fun typingMs(line: Int): Long = letterCounts[line] * LETTER_MS

    /** How far through the page [elapsedMs] is, 0 to 1. */
    fun progressAt(elapsedMs: Long): Float = (elapsedMs.coerceIn(0L, totalMs).toFloat() / totalMs)

    /** Whether the page has played through, so the tour moves on. */
    fun isDone(elapsedMs: Long): Boolean = elapsedMs >= totalMs

    /** The line on screen, how many of its letters show, and how far it has risen out (0 to 1, linear). */
    data class Frame(val line: Int, val letters: Int, val rise: Float)

    companion object {
        /** One letter's time: `typeLetter` in the design system. */
        const val LETTER_MS = 30L

        /** How long a full line stays before it rises: `typeHold`. */
        const val HOLD_MS = 1_500L

        /** A line rising out, eased FastOutSlowIn by the caller: `typeRise`. */
        const val RISE_MS = 400L

        /** The empty page between one line rising out and the next typing in: `typeGap`. */
        const val GAP_MS = 400L

        /** A tap shown on screen, pressed in, held and let go, each over `quick`: `typeTap`. */
        const val TAP_MS = 600L
    }
}
