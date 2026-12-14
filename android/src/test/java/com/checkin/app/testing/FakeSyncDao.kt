package com.checkin.app.testing

import com.checkin.app.sync.SyncDao
import com.checkin.app.sync.SyncMeta
import com.checkin.app.sync.SyncedHabit
import com.checkin.app.sync.SyncedSession

/** `sync.db` in memory. */
class FakeSyncDao : SyncDao {
    val sessions = linkedMapOf<String, SyncedSession>()
    val habits = linkedMapOf<String, SyncedHabit>()
    val meta = mutableMapOf<String, String>()

    override suspend fun sessions(): List<SyncedSession> = sessions.values.toList()

    override suspend fun habits(): List<SyncedHabit> = habits.values.toList()

    override suspend fun putSessions(sessions: List<SyncedSession>) {
        sessions.forEach { this.sessions[it.uuid] = it }
    }

    override suspend fun putHabits(habits: List<SyncedHabit>) {
        habits.forEach { this.habits[it.uuid] = it }
    }

    override suspend fun meta(key: String): String? = meta[key]

    override suspend fun putMeta(meta: SyncMeta) {
        this.meta[meta.key] = meta.value
    }

    override suspend fun deleteMeta(key: String) {
        meta.remove(key)
    }

    override suspend fun clearSessions() = sessions.clear()

    override suspend fun clearHabits() = habits.clear()
}
