package com.checkin.app.ui.welcome

import com.checkin.app.ui.components.BrandGridMotion
import com.checkin.app.ui.presence.PresenceCheckRules
import kotlin.math.PI
import kotlin.math.cos

/**
 * The typed page's one element above its three lines, as a function of page time: the week's tiles
 * lay out, then each fills from the bottom at its own pace, some swelling past the top before they
 * settle, every one ending full; then its line types; a short hold after its last letter, the week
 * squashes into its middle cell, which rounds into a brass dot, the line still on the page; then the
 * line rises as the dot grows into the habit reminder, and once the empty beat after it has passed
 * the reminder's line types; an empty beat ([TypingTimeline.GAP_MS]) after its last letter, Check In is
 * pressed ([TypingTimeline.TAP_MS]) and the card slides up and out with the line; the presence check
 * passes at once, as the gate plays it, and only then does the last line type. Each element plays
 * before its line, and moves gently while the line types and holds.
 *
 * Built over the tour's three lines in order (week, reminder, presence): it derives each line's lead
 * from the element's own motion, so a line types only once its element has played, and hands the
 * resulting [timeline] to the page. Every progress here is linear, 0 to 1; the caller eases it.
 */
class GlimpseStage(letterCounts: List<Int>) {

    init {
        require(letterCounts.size == LINES) { "The stage plays over the tour's three lines" }
    }

    val timeline = TypingTimeline(
        letterCounts = letterCounts,
        // The card grows as the week's line rises, so its line waits only for what of the card is
        // still to come once the line has gone and the empty beat passed.
        leadMs = listOf(
            WEEK_LEAD_MS,
            (CARD_LEAD_MS - TypingTimeline.RISE_MS - TypingTimeline.GAP_MS).coerceAtLeast(0L),
            PRESENCE_PASS_MS - TypingTimeline.GAP_MS,
        ),
        // Each of the first two lines waits out its element's motion before it rises: the week's fold
        // into the dot, the reminder's tap.
        beatMs = listOf(WEEK_FOLD_MS, TypingTimeline.TAP_MS, 0L),
        // The first two lines hold only briefly, since the motion that follows each is its element's.
        holdMs = listOf(CROSSFADE_MS, TypingTimeline.GAP_MS, TypingTimeline.HOLD_MS),
    )

    private val cardAt = timeline.riseStartMs(WEEK)
    private val weekSquashAt = cardAt - WEEK_FOLD_MS
    private val tapAt = timeline.riseStartMs(REMINDER) - TypingTimeline.TAP_MS
    private val cardOutAt = timeline.riseStartMs(REMINDER)
    private val presenceAt = cardOutAt + TypingTimeline.RISE_MS

    /** The week row [elapsedMs] into the page; shown until the dot becomes the card. */
    fun week(elapsedMs: Long): WeekFrame = WeekFrame(
        shown = elapsedMs < cardAt,
        tiles = List(DAYS) { progress(elapsedMs, it * BrandGridMotion.STAGGER_MS.toLong(), QUICK_MS) },
        fill = List(DAYS) { DAY_FILLS[it].levelAt(elapsedMs - fillStartMs(it)) },
        squash = progress(elapsedMs, weekSquashAt, TypingTimeline.RISE_MS),
        round = progress(elapsedMs, weekSquashAt + TypingTimeline.RISE_MS, TypingTimeline.GAP_MS),
        idle = idle(elapsedMs, WEEK, until = weekSquashAt),
    )

    /** The reminder card [elapsedMs] into the page; shown from the dot's growth until it has slid out. */
    fun card(elapsedMs: Long): CardFrame {
        val local = elapsedMs - cardAt
        val tap = elapsedMs - tapAt
        val press = when {
            tap < 0 || tap >= TypingTimeline.TAP_MS -> 0f
            tap < QUICK_MS -> tap.toFloat() / QUICK_MS
            tap < 2 * QUICK_MS -> 1f
            else -> 1f - (tap - 2 * QUICK_MS).toFloat() / QUICK_MS
        }
        return CardFrame(
            shown = local >= 0 && elapsedMs < presenceAt,
            morph = progress(local, 0L, CROSSFADE_MS),
            rows = List(CARD_ROWS) { progress(local, CROSSFADE_MS / 2 + it * BrandGridMotion.STAGGER_MS, QUICK_MS) },
            press = press,
            out = progress(elapsedMs, cardOutAt, TypingTimeline.RISE_MS),
            idle = idle(elapsedMs, REMINDER, until = tapAt),
        )
    }

    /** The presence check [elapsedMs] into the page; shown from the moment the card is gone. */
    fun presence(elapsedMs: Long): PresenceFrame = PresenceFrame(
        shown = elapsedMs >= presenceAt,
        clockMs = (elapsedMs - presenceAt).coerceAtLeast(0L),
        panelIn = progress(elapsedMs, presenceAt, QUICK_MS),
        idle = idle(elapsedMs, PRESENCE, until = timeline.riseStartMs(PRESENCE)),
    )

    /**
     * The gentle motion while [line] types and holds, up to [until] where its element moves on: the
     * time since the line began typing, and a strength that grows over [QUICK_MS] from the first letter
     * and fades over [QUICK_MS] before [until], so the motion never starts or stops with a jump.
     */
    private fun idle(elapsedMs: Long, line: Int, until: Long): Idle {
        val from = timeline.typingStartMs(line)
        val strength = minOf(progress(elapsedMs, from, QUICK_MS), 1f - progress(elapsedMs, until - QUICK_MS, QUICK_MS))
        return Idle(phaseMs = elapsedMs - from, strength = if (elapsedMs in from until until) strength else 0f)
    }

    /**
     * The week row: each tile laid out (0 to 1, its label fading up), each day's fill as a level of
     * its tile from the bottom (0 to 1, past 1 while it swells, exactly 1 once settled), the squash to
     * the middle cell and the rounding into the dot.
     */
    data class WeekFrame(
        val shown: Boolean,
        val tiles: List<Float>,
        val fill: List<Float>,
        val squash: Float,
        val round: Float,
        val idle: Idle,
    )

    /**
     * The reminder card: the dot growing into it ([morph]), its four rows filling in, Check In's press
     * (in over [QUICK_MS], held for as long, out over as long again) and the slide [out].
     */
    data class CardFrame(
        val shown: Boolean,
        val morph: Float,
        val rows: List<Float>,
        val press: Float,
        val out: Float,
        val idle: Idle,
    )

    /**
     * The presence check: its own clock from the moment the card is gone, the brackets turning brass
     * at [LOCK_AT_MS] on it, and the panel fading in over [QUICK_MS].
     */
    data class PresenceFrame(val shown: Boolean, val clockMs: Long, val panelIn: Float, val idle: Idle)

    /**
     * Gentle motion: [phaseMs] since its line began typing and its [strength], 0 when still. [wave] is
     * one breath, 0 to 1 and back over two [BREATH_MS], scaled by the strength; [offsetMs] runs it late,
     * for a cell's place in a wave.
     */
    data class Idle(val phaseMs: Long, val strength: Float) {
        fun wave(offsetMs: Long = 0L): Float =
            strength * (1f - cos((phaseMs - offsetMs).toFloat() / BREATH_MS * PI.toFloat())) / 2f
    }

    /**
     * One day's fill over [durationMs]: it rises over the first [RISE_FRAC] of it, easing out, to
     * [overshoot] past the top, then settles back to exactly full over the rest. With no overshoot it
     * rises to full and rests.
     */
    data class DayFill(val durationMs: Long, val overshoot: Float) {
        fun levelAt(localMs: Long): Float {
            val t = (localMs.toFloat() / durationMs).coerceIn(0f, 1f)
            if (t < RISE_FRAC) {
                val rise = t / RISE_FRAC
                return (1f + overshoot) * (1f - (1f - rise) * (1f - rise) * (1f - rise))
            }
            val settle = (t - RISE_FRAC) / (1f - RISE_FRAC)
            return 1f + overshoot * (1f + cos(settle * PI.toFloat())) / 2f
        }

        companion object {
            /** How much of a fill is the rise; the rest is the settle. */
            const val RISE_FRAC = 0.7f
        }
    }

    companion object {
        /** The week's days, the card's rows, the tour's lines. */
        const val DAYS = 7
        const val CARD_ROWS = 4
        const val LINES = 3

        /** The lines' places: the week's, the reminder's, the presence check's. */
        const val WEEK = 0
        const val REMINDER = 1
        const val PRESENCE = 2

        /** `quick` in the design system: a tile laid out, a row's fill, each part of the press, the panel's fade. */
        const val QUICK_MS = 200L

        /** `crossfade`: the dot growing into the card. */
        const val CROSSFADE_MS = 400L

        /** Breath: half of one cycle of the gentle motion, as the idle viewfinder breathes. */
        const val BREATH_MS = 1_400L

        /**
         * The brackets turn brass this far into the presence check: once they have found the face
         * (half a crossfade in, over the gate's lock) and scanned it for as long as the gate shows
         * looking at the least ([PresenceCheckRules.MIN_LOOKING_MS]).
         */
        const val LOCK_AT_MS: Long = CROSSFADE_MS / 2 + PresenceCheckRules.LOCK_MS + PresenceCheckRules.MIN_LOOKING_MS

        /** The week's tiles laid out, a tile a stagger after the last, before any fills. */
        const val TILES_MS: Long = (DAYS - 1) * BrandGridMotion.STAGGER_MS + QUICK_MS

        /** One day's fill starts this long after the one before. */
        const val FILL_STAGGER_MS = 150L

        /**
         * Each day's fill, in order from the start edge: its length and how far past the top it swells
         * before it settles, so the week fills by hand rather than by machine. Every one ends full.
         */
        val DAY_FILLS: List<DayFill> = listOf(
            DayFill(900L, 0.12f),
            DayFill(1_200L, 0f),
            DayFill(700L, 0.2f),
            DayFill(1_000L, 0.05f),
            DayFill(800L, 0f),
            DayFill(1_100L, 0.15f),
            DayFill(900L, 0.08f),
        )

        /** When day [index] starts filling: once the tiles are laid out, a fill stagger after the last. */
        fun fillStartMs(index: Int): Long = TILES_MS + index * FILL_STAGGER_MS

        /** The week laid out and every day settled full. */
        val WEEK_LEAD_MS: Long = DAY_FILLS.indices.maxOf { fillStartMs(it) + DAY_FILLS[it].durationMs }

        /** The week squashing into its middle cell, then that cell rounding into the dot. */
        const val WEEK_FOLD_MS: Long = TypingTimeline.RISE_MS + TypingTimeline.GAP_MS

        /** The dot grown into the card and its last row filled in. */
        const val CARD_LEAD_MS: Long = CROSSFADE_MS / 2 + (CARD_ROWS - 1) * BrandGridMotion.STAGGER_MS + QUICK_MS

        /** The presence check from the card's going to the mark settled: looking, brass, the settle. */
        val PRESENCE_PASS_MS: Long = LOCK_AT_MS + PresenceCheckRules.BRASS_MS + BrandGridMotion.SETTLED_MS.toLong()

        /** Every element at rest: the still page's frames, the week full, the card in, the mark settled. */
        val SettledWeek = WeekFrame(true, List(DAYS) { 1f }, List(DAYS) { 1f }, 0f, 0f, Idle(0L, 0f))
        val SettledCard = CardFrame(true, 1f, List(CARD_ROWS) { 1f }, 0f, 0f, Idle(0L, 0f))
        val SettledPresence = PresenceFrame(true, Long.MAX_VALUE / 2, 1f, Idle(0L, 0f))

        private fun progress(elapsedMs: Long, startMs: Long, durationMs: Long): Float =
            ((elapsedMs - startMs).toFloat() / durationMs).coerceIn(0f, 1f)
    }
}
