package com.checkin.app.sync

/**
 * A device joining an account that already holds a record. Every install seeds a habit of its own
 * on first run, under its own uuid, so without this a second device would bring a second habit for
 * the same thing. A seed habit with no session is that placeholder and nothing more: it takes the
 * identity of the account's oldest active habit this device lacks (uuid, name, reminder time and
 * snooze length), so no habit is added and none is deleted. A seed habit with a session is a habit
 * of its own and joins the account as one.
 */
object SyncJoin {

    /** The account habit [seedUuid] becomes on joining, or null to keep it as it is. */
    fun seedTarget(seedUuid: String, local: SyncRecord, account: SyncRecord): SyncHabit? {
        if (local.sessions.any { it.habitUuid == seedUuid }) return null
        if (account.habits.any { it.uuid == seedUuid }) return null
        val here = local.habits.map { it.uuid }.toSet()
        return account.habits
            .filter { !it.archived && it.uuid !in here }
            .minWithOrNull(compareBy<SyncHabit>({ it.createdAt }, { it.uuid }))
    }
}
