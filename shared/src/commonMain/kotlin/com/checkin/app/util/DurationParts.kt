package com.checkin.app.util

private const val SECONDS_PER_MINUTE = 60L
private const val MINUTES_PER_HOUR = 60L
private const val SECONDS_PER_HOUR = SECONDS_PER_MINUTE * MINUTES_PER_HOUR

/**
 * A duration as the two figures the apps print and the template they fill: hours and minutes when
 * [hoursAndMinutes], otherwise minutes and seconds. The figures are decided here so both apps print
 * the same ones; each app keeps its own templates, since the unit letters belong to the reader's
 * language.
 */
data class DurationParts(val first: Long, val second: Long, val hoursAndMinutes: Boolean) {

    companion object {
        /**
         * A running clock: "0m 0s" through "59m 59s", then "1h 0m" onward. Seconds are what make a
         * just-started session visibly move; past the hour they are noise, and the minute is the
         * unit everything else reports in. A negative reading counts as zero.
         */
        fun live(ms: Long): DurationParts {
            val totalSeconds = ms.coerceAtLeast(0L) / MILLIS_PER_SECOND
            val hours = totalSeconds / SECONDS_PER_HOUR
            return if (hours > 0) {
                DurationParts(hours, (totalSeconds % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE, hoursAndMinutes = true)
            } else {
                DurationParts(
                    totalSeconds / SECONDS_PER_MINUTE,
                    totalSeconds % SECONDS_PER_MINUTE,
                    hoursAndMinutes = false,
                )
            }
        }

        /** A settled duration, truncated to whole minutes and always hours and minutes: "0h 45m". */
        fun short(ms: Long): DurationParts {
            val totalMinutes = ms / MILLIS_PER_MINUTE
            return DurationParts(
                totalMinutes / MINUTES_PER_HOUR,
                totalMinutes % MINUTES_PER_HOUR,
                hoursAndMinutes = true,
            )
        }
    }
}
