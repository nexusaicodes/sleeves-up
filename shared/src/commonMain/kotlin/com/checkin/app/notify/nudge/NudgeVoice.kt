package com.checkin.app.notify.nudge

import com.checkin.app.util.MILLIS_PER_HOUR
import kotlinx.datetime.LocalDate

/** A wording a nudge can take, identified by the stable [key] the send ledger records. */
interface NudgeVariant {
    /** Persisted in the ledger, so frozen once shipped: a renamed key loses its history. */
    val key: String
}

/** The ledger keys of the title and body a habit's rings carry on one day. */
data class RingWording(val titleKey: String, val bodyKey: String)

/**
 * Which tone a habit's reminder takes, and which wording within it — pure, so both are pinned by
 * `NudgeVoiceTest`.
 *
 * The voice is read from one fact, the habit's last session day before today, and picks a pool of
 * copy, nothing more. **The text never states it**: no line says how long it has been, names a
 * missed day or counts. A returning line may say nothing is owed, which reads as reassurance, so
 * any line from any pool reads naturally to anyone. A
 * lapse gets gentler, smaller asks, never louder ones — the user who has drifted is the one guilt
 * sends away. Nothing here sees hours or counts, and nothing it returns is displayed.
 */
object NudgeVoice {

    enum class Voice {
        /** The habit has never had a session. */
        NOT_STARTED,

        /** A session within the last [RETURNING_AFTER_DAYS] days. */
        STEADY,

        /** The last session was [RETURNING_AFTER_DAYS] or more days ago. */
        RETURNING,
    }

    /** One empty day is ordinary life; from three, the copy lowers the ask. */
    const val RETURNING_AFTER_DAYS = 3L

    /**
     * How far back [pick] is told what was shown, and so how long the ledger keeps a send. A habit's
     * reminder takes one wording a day, however many times it rings, and only on a day without a
     * session, so the pool turns at most once a day and this spans several turns of the largest pool
     * even for a habit reminded every day.
     */
    const val HISTORY_MS = 60L * 24L * MILLIS_PER_HOUR

    /**
     * The voice for a habit whose last session before [today] was on [lastSessionDay]. A nudge is
     * only sent on a day with no session, so the gap is at least one day; a later date (a clock moved
     * back) reads as steady.
     */
    fun voiceFor(lastSessionDay: LocalDate?, today: LocalDate): Voice = when {
        lastSessionDay == null -> Voice.NOT_STARTED
        today.toEpochDays() - lastSessionDay.toEpochDays() < RETURNING_AFTER_DAYS -> Voice.STEADY
        else -> Voice.RETURNING
    }

    /**
     * The least recently shown variant of [pool]: one never shown first, otherwise the one shown
     * longest ago, per [lastShownAt] (key → when it was last shown). Repeats are therefore as far apart
     * as the pool allows, with no window constant to fall out of step with its size. Ties fall to
     * [seed], so habits sharing a day, or a fresh install, do not all open on the first variant.
     */
    fun <T : NudgeVariant> pick(pool: List<T>, lastShownAt: Map<String, Long>, seed: Long): T {
        require(pool.isNotEmpty()) { "Empty nudge pool" }
        val oldest = pool.minOf { lastShownAt[it.key] ?: Long.MIN_VALUE }
        val candidates = pool.filter { (lastShownAt[it.key] ?: Long.MIN_VALUE) == oldest }
        return candidates[seed.mod(candidates.size.toLong()).toInt()]
    }

    /**
     * The title and body for [habitUuid]'s rings on [day]. [todays] — the keys today's first ring
     * carried — is kept while both keys are still in [titles] and [bodies], so every ring of a day
     * says the same thing. Otherwise it is a fresh pick: the least recently shown title and body per
     * [history], ties broken by [seedFor] and [bodySeed].
     */
    @Suppress("LongParameterList") // One argument per input the pick reads; a holder type would only rename them.
    fun <T : NudgeVariant, B : NudgeVariant> word(
        habitUuid: String,
        day: LocalDate,
        titles: List<T>,
        bodies: List<B>,
        history: Map<String, Long>,
        todays: RingWording?,
    ): Pair<T, B> {
        if (todays != null) {
            val title = titles.firstOrNull { it.key == todays.titleKey }
            val body = bodies.firstOrNull { it.key == todays.bodyKey }
            if (title != null && body != null) return title to body
        }
        val seed = seedFor(habitUuid, day)
        return pick(titles, history, seed) to pick(bodies, history, bodySeed(seed, titles.size))
    }

    /** The tie-break for [habitUuid]'s nudge on [today]: stable within the day, different across days. */
    fun seedFor(habitUuid: String, today: LocalDate): Long =
        habitUuid.hashCode().toLong() * SEED_PRIME + today.toEpochDays()

    /**
     * The body's tie-break, from the title's [seed] and the title pool's size: the title takes the
     * seed's remainder and the body its quotient, so tied histories open on every title/body pairing
     * rather than the bodies congruent to the title's index.
     */
    fun bodySeed(seed: Long, titleCount: Int): Long = seed.floorDiv(titleCount.toLong())

    private const val SEED_PRIME = 31L
}
