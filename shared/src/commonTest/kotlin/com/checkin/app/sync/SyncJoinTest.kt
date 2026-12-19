package com.checkin.app.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SyncJoinTest {

    private fun habit(uuid: String, createdAt: Long, archived: Boolean = false) =
        SyncHabit(uuid, "Gym", archived, createdAt, 540, 10, editedAt = 0L, editedBy = "a")

    private val seed = habit("seed", createdAt = 500L)
    private val older = habit("older", createdAt = 100L)
    private val newer = habit("newer", createdAt = 200L)

    @Test
    fun `an unused seed habit becomes the account's oldest active habit`() {
        val account = SyncRecord(habits = listOf(newer, older, habit("gone", 1L, archived = true)))
        assertEquals(older, SyncJoin.seedTarget("seed", SyncRecord(habits = listOf(seed)), account))
    }

    @Test
    fun `a seed habit with a session joins as a habit of its own`() {
        val session = SyncSession("s", "seed", 1L, "2026-06-15", "UTC", startedOn = "b")
        val local = SyncRecord(sessions = listOf(session), habits = listOf(seed))
        assertNull(SyncJoin.seedTarget("seed", local, SyncRecord(habits = listOf(older))))
    }

    @Test
    fun `nothing to become leaves the seed habit as it is`() {
        val local = SyncRecord(habits = listOf(seed, older))
        assertNull(SyncJoin.seedTarget("seed", local, SyncRecord(habits = listOf(older))))
        assertNull(SyncJoin.seedTarget("seed", SyncRecord(habits = listOf(seed)), SyncRecord()))
        assertNull(SyncJoin.seedTarget("seed", SyncRecord(habits = listOf(seed)), SyncRecord(habits = listOf(seed))))
    }
}
