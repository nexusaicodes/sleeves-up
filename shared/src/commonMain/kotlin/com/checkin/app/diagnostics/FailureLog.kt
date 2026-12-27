package com.checkin.app.diagnostics

import com.checkin.app.util.MILLIS_PER_SECOND
import kotlin.time.Instant

/**
 * One failure the app carried on from: when it last happened, how many times, the [place] in the code
 * that met it, the error's [type] and its [code] (an SQLite result, an `NSError`'s domain and number).
 */
data class Failure(val lastAtMs: Long, val count: Int, val place: String, val type: String, val code: String?) {

    /** As the feedback email states it: `2025-12-21T09:40:00Z NudgeDispatcher.readDay SQLiteException 11 x3`. */
    val line: String
        get() = listOfNotNull(
            Instant.fromEpochMilliseconds(lastAtMs - lastAtMs.mod(MILLIS_PER_SECOND)).toString(),
            place,
            type,
            code,
            "x$count".takeIf { count > 1 },
        ).joinToString(" ")

    internal fun repeats(other: Failure) = place == other.place && type == other.type && code == other.code
}

/**
 * The failures kept on this device for the feedback email's "Recent problems": the last [CAPACITY]
 * different ones, oldest first, with repeats counted rather than listed. Pure; each app keeps the text
 * [encode] gives in a file that is never backed up.
 *
 * **It holds nothing about the user.** An error's message can carry a URL, an email or a habit's name,
 * so there is no field for one, and a place, type or code that is not a plain identifier ([IDENTIFIER])
 * is kept as [UNNAMED] rather than trusted.
 */
data class FailureLog(val failures: List<Failure>) {

    fun record(atMs: Long, place: String, type: String, code: String?): FailureLog =
        with(Failure(atMs, 1, plain(place), plain(type), code?.takeIf { it.isNotEmpty() }?.let(::plain)))

    /** This log with [other]'s failures added, in the order they last happened. */
    fun merged(other: FailureLog): FailureLog {
        val all = other.failures.fold(this) { log, failure -> log.with(failure) }
        return FailureLog(all.failures.sortedBy { it.lastAtMs })
    }

    /** The newest [count] failures, newest first. */
    fun recent(count: Int = RECENT): List<Failure> = failures.takeLast(count).asReversed()

    /** One line per failure, its fields between tabs; iOS's widget extension writes this form by hand. */
    fun encode(): String = failures.joinToString("") {
        "${it.lastAtMs}\t${it.count}\t${it.place}\t${it.type}\t${it.code.orEmpty()}\n"
    }

    private fun with(failure: Failure): FailureLog {
        val earlier = failures.firstOrNull(failure::repeats)
        val counted = failure.copy(
            lastAtMs = maxOf(failure.lastAtMs, earlier?.lastAtMs ?: failure.lastAtMs),
            count = failure.count + (earlier?.count ?: 0),
        )
        return FailureLog((failures.filterNot(failure::repeats) + counted).takeLast(CAPACITY))
    }

    companion object {
        const val CAPACITY = 200
        const val RECENT = 20

        /** What stands for a value that is not a plain identifier. */
        const val UNNAMED = "unnamed"

        val EMPTY = FailureLog(emptyList())

        /** How many fields [encode] writes to a line, and which one is the count. */
        private const val FIELDS = 5
        private const val COUNT = 1
        private const val MAX_LENGTH = 120

        /** Letters, digits and the punctuation of type names and error domains: no space, `@` or `/`. */
        private val IDENTIFIER = Regex("[A-Za-z0-9._$:-]{1,$MAX_LENGTH}")

        /** The log [encode] wrote. A line it did not write is dropped, so a damaged file loses only itself. */
        fun decode(text: String?): FailureLog = text.orEmpty().lineSequence().mapNotNull(::failureIn)
            .fold(EMPTY) { log, failure -> log.with(failure) }

        private fun failureIn(line: String): Failure? {
            val fields = line.split('\t')
            val at = fields.first().toLongOrNull()
            val count = fields.getOrNull(COUNT)?.toIntOrNull()?.takeIf { it > 0 }
            if (fields.size != FIELDS || at == null || count == null) return null
            val (place, type, code) = fields.drop(COUNT + 1)
            return Failure(at, count, plain(place), plain(type), code.takeIf { it.isNotEmpty() }?.let(::plain))
        }

        private fun plain(value: String): String = value.takeIf(IDENTIFIER::matches) ?: UNNAMED
    }
}
