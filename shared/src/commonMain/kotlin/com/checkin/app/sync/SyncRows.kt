package com.checkin.app.sync

/**
 * How a device turns its own rows into a [SyncRecord], and what it still owes the server. Both apps
 * read their record through here, so a session's provenance is decided the same way on each.
 *
 * `known` is the server's last copy of the row, as the device's sync store holds it. The record has
 * no column for provenance, so it comes from there; a row the server has never seen was made here.
 */
object SyncRows {

    /**
     * [fresh] is the row as this device would describe it alone: checked in here, any close made
     * here, in the zone the device has for it. What [known] holds overrides that: who checked it in,
     * its zone, and who closed it, while the close is still the one the server has.
     */
    fun session(fresh: SyncSession, known: SyncSession?): SyncSession {
        if (known == null) return fresh
        val closeIsKnown = known.stoppedAt == fresh.stoppedAt && known.closedBy == fresh.closedBy
        return fresh.copy(
            zone = known.zone,
            startedOn = known.startedOn,
            closedOn = if (fresh.isOpen || !closeIsKnown) fresh.closedOn else known.closedOn,
        )
    }

    /**
     * [current] as the server should hold it: [known] when nothing but the edit stamp differs, else
     * edited now on [deviceId]. The stamp settles two devices' edits (`SyncMerge`).
     */
    fun habit(current: SyncHabit, known: SyncHabit?, deviceId: String, nowMs: Long): SyncHabit {
        if (known != null && current.copy(editedAt = known.editedAt, editedBy = known.editedBy) == known) return known
        return current.copy(editedAt = nowMs, editedBy = deviceId)
    }

    /**
     * The `known` copy of each row for reading a device's record: [synced], the server's copy as
     * this device last saved it, else [pulled], for a row this device has not saved yet. Never the
     * pulled copy over the saved one: a habit edited elsewhere would then differ from this device's
     * older copy, which would read as an edit made here, now, and undo it.
     */
    fun known(synced: SyncRecord, pulled: SyncRecord): SyncRecord {
        val savedSessions = synced.sessions.map { it.uuid }.toSet()
        val savedHabits = synced.habits.map { it.uuid }.toSet()
        return SyncRecord(
            sessions = synced.sessions + pulled.sessions.filter { it.uuid !in savedSessions },
            habits = synced.habits + pulled.habits.filter { it.uuid !in savedHabits },
        )
    }

    /** The rows of [merged] the server does not already hold as [serverKnown] does: the next push. */
    fun changedSince(serverKnown: SyncRecord, merged: SyncRecord): SyncRecord {
        val knownSessions = serverKnown.sessions.toSet()
        val knownHabits = serverKnown.habits.toSet()
        return SyncRecord(
            sessions = merged.sessions.filter { it !in knownSessions },
            habits = merged.habits.filter { it !in knownHabits },
        )
    }

    /** A record with nothing in it: no push is owed. */
    fun isEmpty(record: SyncRecord): Boolean = record.sessions.isEmpty() && record.habits.isEmpty()
}
