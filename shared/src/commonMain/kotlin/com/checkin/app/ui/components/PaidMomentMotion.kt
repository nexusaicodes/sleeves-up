package com.checkin.app.ui.components

import com.checkin.app.ui.welcome.TypingTimeline

/**
 * The moment after paying, as numbers for both apps' drawings of it: a card rises in, the crown settles
 * on it as the brand mark's last cell does, the words rise in, all of it holds to be read, then rises
 * out. The page after it arrives a part at a time, each rising for [RISE_MS] after its [partDelayMs].
 *
 * Every progress is linear, 0 to 1, for the caller to ease.
 */
object PaidMomentMotion {
    /** One rise, in or out: `crossfade`. */
    const val RISE_MS = 400

    private const val CROWN_AT_MS = RISE_MS
    private const val WORDS_AT_MS = CROWN_AT_MS + BrandGridMotion.CELL_MS
    private const val READ_AT_MS = WORDS_AT_MS + RISE_MS

    /** When the card starts to leave. */
    const val LEAVES_AT_MS = READ_AT_MS + TypingTimeline.HOLD_MS.toInt()
    const val TOTAL_MS = LEAVES_AT_MS + RISE_MS

    fun card(elapsedMs: Float): Float = progress(elapsedMs, 0, RISE_MS)

    fun crown(elapsedMs: Float): Float = progress(elapsedMs, CROWN_AT_MS, BrandGridMotion.CELL_MS)

    fun words(elapsedMs: Float): Float = progress(elapsedMs, WORDS_AT_MS, RISE_MS)

    fun leaving(elapsedMs: Float): Float = progress(elapsedMs, LEAVES_AT_MS, RISE_MS)

    /** How long the page's part at [index], from the top, waits before it rises. */
    fun partDelayMs(index: Int): Int = index * BrandGridMotion.STAGGER_MS

    /** How far the page's part at [index], from the top, has risen into place. */
    fun partProgress(index: Int, elapsedMs: Float): Float = progress(elapsedMs, partDelayMs(index), RISE_MS)

    /** When the last of [parts] parts is in place. */
    fun arrivedMs(parts: Int): Int = partDelayMs(parts - 1) + RISE_MS

    private fun progress(elapsedMs: Float, startMs: Int, durationMs: Int): Float =
        ((elapsedMs - startMs) / durationMs).coerceIn(0f, 1f)
}
