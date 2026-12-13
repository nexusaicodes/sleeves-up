package com.checkin.app.ui.welcome

/**
 * The welcome tour's typed page as a function of time: each line types out a letter at a time,
 * holds once full, then rises out, and after an empty beat ([GAP_MS]) the next line types in its
 * place. Pure, so both apps play the
 * same sequence and the progress bar above it is exactly as long as the page.
 *
 * [letterCounts] holds each line's length in user-perceived characters (grapheme clusters, counted by
 * the platform), so an Arabic letter with its marks, or an emoji, types as one.
 */
class TypingTimeline(private val letterCounts: List<Int>) {

    init {
        require(letterCounts.isNotEmpty()) { "A typed page needs at least one line" }
        require(letterCounts.all { it >= 0 }) { "A line cannot have a negative length" }
    }

    /** One line on screen: its typing, its hold and its rise. */
    private fun lineMs(letters: Int): Long = letters * LETTER_MS + HOLD_MS + RISE_MS

    /** One line's slot: the line on screen, then the empty beat before the next; the last has none. */
    private fun slotMs(line: Int): Long = lineMs(letterCounts[line]) + if (line < letterCounts.lastIndex) GAP_MS else 0L

    /** The whole page, start to the last line's rise; the progress bar fills over exactly this. */
    val totalMs: Long = letterCounts.indices.sumOf { slotMs(it) }

    /**
     * What is on screen [elapsedMs] after the page started playing. Within a line, nothing shows at
     * first and one letter more every [LETTER_MS], the line full once its typing time has passed, so a
     * page resting at its start shows no stray letter; the line holds full for [HOLD_MS], then
     * [Frame.rise] runs linearly from 0 to 1 over [RISE_MS] (the caller eases it), and stays at 1
     * through the empty beat after it. Before the start the page is blank; past the
     * end the last line has risen out.
     */
    fun frameAt(elapsedMs: Long): Frame {
        var start = 0L
        val t = elapsedMs.coerceAtLeast(0L)
        letterCounts.forEachIndexed { line, letters ->
            val end = start + slotMs(line)
            if (t < end) {
                val local = t - start
                val typed = minOf(letters.toLong(), local / LETTER_MS).toInt()
                val riseFrom = letters * LETTER_MS + HOLD_MS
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
        return lineMs(letterCounts.last())
    }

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
    }
}
