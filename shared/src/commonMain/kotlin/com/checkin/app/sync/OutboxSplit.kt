package com.checkin.app.sync

import com.checkin.app.record.ChangeSet
import com.checkin.app.record.HabitRow
import com.checkin.app.record.NudgeEventRow
import com.checkin.app.record.NudgeRow
import com.checkin.app.record.RecordCodec
import com.checkin.app.record.SessionWithMeta

/**
 * Cutting a large change (a device's whole record at setup or a rejoin) into change sets that each
 * stay within an entry's 160 KiB, and cutting the outbox into push pages that stay within a push's
 * 256 KiB and 500 entries (api.md §4).
 *
 * **The split never separates rows that apply together**: each session stays with its meta and each
 * nudge with its events, and habits come first, since a receiving device drops an event whose nudge
 * is in neither its record nor the same entry.
 */
object OutboxSplit {

    /** An entry's change set, at most, in UTF-8 bytes. */
    const val MAX_CHANGE_SET_BYTES = 160 * 1024

    /** A push's body, at most, after decompression. */
    const val MAX_PUSH_BYTES = 256 * 1024

    const val MAX_PUSH_ENTRIES = 500

    /** Room left for the JSON around the rows of one change set, and for the push body's own JSON. */
    private const val CHANGE_SET_MARGIN = 1024
    private const val PUSH_MARGIN = 4 * 1024

    /** One nudge and the events that name it. */
    data class NudgeGroup(val nudge: NudgeRow?, val events: List<NudgeEventRow>)

    /** [habits], [sessions] and [nudges] as change sets in apply order, each within [maxBytes]. */
    @Throws(IllegalArgumentException::class)
    fun split(
        habits: List<HabitRow>,
        sessions: List<SessionWithMeta>,
        nudges: List<NudgeGroup>,
        maxBytes: Int = MAX_CHANGE_SET_BYTES,
    ): List<ChangeSet> {
        val units: List<ChangeSet> = habits.map { ChangeSet(habits = listOf(it)) } +
            sessions.map { ChangeSet.of(listOf(it)) } +
            nudges.map { ChangeSet(nudges = listOfNotNull(it.nudge), nudgeEvents = it.events) }
        val budget = maxBytes - CHANGE_SET_MARGIN
        val out = mutableListOf<ChangeSet>()
        var current = ChangeSet()
        var size = 0
        units.forEach { unit ->
            val unitSize = RecordCodec.encode(unit).encodeToByteArray().size
            require(unitSize <= budget) { "one row group is past an entry's limit: $unitSize bytes" }
            if (size + unitSize > budget && !current.isEmpty) {
                out += current
                current = ChangeSet()
                size = 0
            }
            current += unit
            size += unitSize
        }
        if (!current.isEmpty) out += current
        return out
    }

    /** All of [changes], each change set within an entry's limit. */
    @Throws(IllegalArgumentException::class)
    fun split(changes: ChangeSet): List<ChangeSet> =
        split(changes.habits, changes.sessionsWithMeta, groupNudges(changes.nudges, changes.nudgeEvents))

    /** Groups [events] under their [nudges], keeping the nudges' order; events of absent nudges go last, alone. */
    fun groupNudges(nudges: List<NudgeRow>, events: List<NudgeEventRow>): List<NudgeGroup> {
        val byKey = events.groupBy { it.nudgeKey }
        val keys = nudges.map { it.key }.toSet()
        return nudges.map { NudgeGroup(it, byKey[it.key].orEmpty()) } +
            byKey.filterKeys { it !in keys }.values.map { NudgeGroup(null, it) }
    }

    /** [entries], oldest first, cut into push pages within a push's size and count. */
    fun pages(entries: List<OutgoingEntry>, maxBytes: Int = MAX_PUSH_BYTES): List<List<OutgoingEntry>> {
        val budget = maxBytes - PUSH_MARGIN
        val pages = mutableListOf<List<OutgoingEntry>>()
        var page = mutableListOf<OutgoingEntry>()
        var size = 0
        entries.forEach { entry ->
            val entrySize = escapedSize(entry.changeSet) + ENTRY_OVERHEAD
            if (page.isNotEmpty() && (size + entrySize > budget || page.size >= MAX_PUSH_ENTRIES)) {
                pages += page
                page = mutableListOf()
                size = 0
            }
            page += entry
            size += entrySize
        }
        if (page.isNotEmpty()) pages += page
        return pages
    }

    /** The members around one entry's change set in a push body: its id, version and keys. */
    private const val ENTRY_OVERHEAD = 120

    /**
     * [text]'s UTF-8 bytes as written inside a JSON string: a quote or backslash takes two, and a
     * control character is counted at the six of `\u00XX`.
     */
    fun escapedSize(text: String): Int = text.encodeToByteArray().size + text.sumOf { char ->
        when {
            char == '"' || char == '\\' -> 1
            char < ' ' -> CONTROL_ESCAPE_EXTRA
            else -> 0
        }
    }

    private const val CONTROL_ESCAPE_EXTRA = 5
}
