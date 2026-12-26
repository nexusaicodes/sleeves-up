package com.checkin.app.record

import com.checkin.app.notify.nudge.NudgeConfig
import kotlinx.datetime.IllegalTimeZoneException
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * The one spelling of each formatted column, written and read the same way by both apps. SQLite
 * has no date, time or duration type, so these columns are ISO 8601 text; every writer goes through
 * the converters here, never a locale formatter, so the digits are always Latin.
 *
 * Each `parse` is strict: it answers null for anything that is not exactly the spelling the writer
 * produces, so `2025-2-1`, `9:05` or `PT60M` are refused, not normalised.
 */
object RecordFormats {

    private val DAY = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    private val TIME = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")

    /** `YYYY-MM-DD`. */
    fun day(date: LocalDate): String = date.toString()

    fun parseDay(text: String?): LocalDate? {
        if (text == null || !DAY.matches(text)) return null
        return runCatching { LocalDate.parse(text) }.getOrNull()?.takeIf { it.toString() == text }
    }

    /** A minute of the day as `HH:MM`, 24-hour, zero-padded. */
    fun reminderTime(minuteOfDay: Int): String {
        require(minuteOfDay in 0 until MINUTES_PER_DAY) { "not a minute of the day: $minuteOfDay" }
        return "${pad(minuteOfDay / MINUTES_PER_HOUR)}:${pad(minuteOfDay % MINUTES_PER_HOUR)}"
    }

    /** The minute of the day an `HH:MM` names, or null when it is not one. */
    fun parseReminderTime(text: String?): Int? {
        if (text == null || !TIME.matches(text)) return null
        val (hours, minutes) = text.split(':').map(String::toInt)
        return hours * MINUTES_PER_HOUR + minutes
    }

    /** A snooze length in minutes as `Duration.toIsoString()` spells it: `PT10M`, `PT45M`. */
    fun snoozeDuration(minutes: Int): String = minutes.minutes.toIsoString()

    /** The snooze choices, as stored. The validation triggers hold this exact list. */
    val SNOOZE_DURATIONS: List<String> get() = NudgeConfig.SNOOZE_MINUTES.map(::snoozeDuration)

    /** The minutes a stored snooze length names, or null when it is not one of the choices. */
    fun parseSnoozeDuration(text: String?): Int? {
        if (text == null || text !in SNOOZE_DURATIONS) return null
        return runCatching { Duration.parseIsoString(text).inWholeMinutes.toInt() }.getOrNull()
    }

    /** Whether [id] names a zone this platform knows: an IANA id, never an offset. */
    /**
     * A stored name as the record holds it: control characters become spaces, the ends are trimmed,
     * and a blank name becomes null, owed a name. The migration maps today's names through this,
     * since the validation triggers refuse an empty one.
     */
    fun habitName(raw: String?): String? =
        raw?.map { if (it.isISOControl()) ' ' else it }?.joinToString("")?.trim()?.takeIf { it.isNotEmpty() }

    fun isZone(id: String?): Boolean {
        if (id.isNullOrEmpty()) return false
        return try {
            TimeZone.of(id)
            true
        } catch (_: IllegalTimeZoneException) {
            false
        }
    }

    /** [id]'s zone, or UTC for one no device should have written, so a merge never stops on it. */
    fun zoneOf(id: String): TimeZone = try {
        TimeZone.of(id)
    } catch (_: IllegalTimeZoneException) {
        TimeZone.UTC
    }

    private fun pad(value: Int): String = value.toString().padStart(2, '0')

    private const val MINUTES_PER_HOUR = 60
    private const val MINUTES_PER_DAY = 24 * MINUTES_PER_HOUR
}
