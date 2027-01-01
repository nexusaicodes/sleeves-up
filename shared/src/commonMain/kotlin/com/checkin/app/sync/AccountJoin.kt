package com.checkin.app.sync

import com.checkin.app.record.HabitRow

/**
 * A joining device's unused habits take the account's habits instead of joining as duplicates
 * (docs/app-data.md §9, Joining). "Unused" is an active habit with no sessions whose id the account does
 * not hold. Each is matched against the latest copies of the account's habits, before any of them is
 * applied. Only an account habit this device does not hold, and no other local habit has taken, can be
 * taken: two rows cannot share an id.
 *
 * 1. **Named**, and such an active habit has the same name (trimmed, ignoring case): it takes the
 *    oldest one in shared order.
 * 2. **Unnamed** (the seed, owed a name): it takes the oldest such active habit.
 * 3. Otherwise it joins the account as its own habit.
 *
 * A habit with sessions is never matched: a session's `habit_id` never changes.
 */
object AccountJoin {

    /** A local habit and whether it has any session. */
    data class LocalHabit(val row: HabitRow, val hasSessions: Boolean)

    /** Local habit id → the account habit it becomes. */
    fun matches(local: List<LocalHabit>, account: List<HabitRow>): Map<String, HabitRow> {
        val accountIds = account.map { it.id }.toSet()
        val localIds = local.map { it.row.id }.toSet()
        val takeable = account.filter { it.isActive && it.id !in localIds }.sortedWith(HabitRow.SHARED_ORDER)
        val unused = local.filter { it.row.isActive && !it.hasSessions && it.row.id !in accountIds }
            .map { it.row }
            .sortedWith(HabitRow.SHARED_ORDER)
        val taken = mutableSetOf<String>()
        val result = linkedMapOf<String, HabitRow>()
        unused.filter { it.name != null }.forEach { habit ->
            val target = takeable.firstOrNull { it.id !in taken && sameName(it.name, habit.name) }
            if (target != null) {
                taken += target.id
                result[habit.id] = target
            }
        }
        unused.filter { it.name == null }.forEach { habit ->
            val target = takeable.firstOrNull { it.id !in taken }
            if (target != null) {
                taken += target.id
                result[habit.id] = target
            }
        }
        return result
    }

    /** The name rule's comparison: trimmed, ignoring case. */
    fun sameName(a: String?, b: String?): Boolean =
        a != null && b != null && a.trim().lowercase() == b.trim().lowercase()
}
