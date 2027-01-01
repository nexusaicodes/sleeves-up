package com.checkin.app.testing

import com.checkin.app.data.local.Habit
import com.checkin.app.data.local.HabitDao
import com.checkin.app.data.local.HabitEntity
import com.checkin.app.record.HabitStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * In-memory habits table, seeded the way every real install starts: with the seed habit — the shape
 * `AppDatabase.seedIfEmpty` gives a fresh install. Named by default, since most tests are about a
 * habit past the naming step; pass a null [seedName] for one still owed it. Ordered as the real
 * queries are, by `created_at` then `id`.
 */
class FakeHabitDao(seedName: String? = "Seed", seedId: String = SEED_HABIT_ID) : HabitDao {
    private val store =
        MutableStateFlow(listOf(HabitEntity.of(Habit(id = seedId, name = seedName, createdAt = 0L).row())))

    val habits: List<Habit> get() = sorted(store.value).map(Habit::of)

    /** Makes every update throw, as a failed database write would. */
    var failWrites = false

    /** [id]'s habit as the app reads it, for assertions. */
    fun habit(id: String): Habit? = habits.firstOrNull { it.id == id }

    /** The active habits as the app reads them, in the shared order. */
    fun activeHabits(): List<Habit> = habits.filterNot { it.archived }

    /** Changes [id]'s row as it stands, for a test's setup: no rule is asked. */
    fun edit(id: String, change: (Habit) -> Habit) {
        store.value = store.value.map { if (it.id == id) HabitEntity.of(change(Habit.of(it)).row()) else it }
    }

    /** Adds [habit] as it stands, for a test's setup. */
    fun seed(habit: Habit) {
        store.value = store.value + HabitEntity.of(habit.row())
    }

    override suspend fun insert(habit: HabitEntity) {
        check(store.value.none { it.id == habit.id }) { "UNIQUE constraint failed: habits.id" }
        store.value = store.value + habit
    }

    override suspend fun update(habit: HabitEntity): Int {
        check(!failWrites) { "write failed" }
        if (store.value.none { it.id == habit.id }) return 0
        store.value = store.value.map { if (it.id == habit.id) habit else it }
        return 1
    }

    override suspend fun put(habit: HabitEntity) {
        store.value = store.value.filterNot { it.id == habit.id } + habit
    }

    override suspend fun byId(id: String): HabitEntity? = store.value.firstOrNull { it.id == id }

    override suspend fun all(): List<HabitEntity> = sorted(store.value)

    override fun allFlow(): Flow<List<HabitEntity>> = store.map(::sorted)

    override suspend fun active(): List<HabitEntity> = sorted(store.value).filter { it.status == HabitStatus.ACTIVE }

    override fun activeFlow(): Flow<List<HabitEntity>> =
        store.map { list -> sorted(list).filter { it.status == HabitStatus.ACTIVE } }

    override fun archivedFlow(): Flow<List<HabitEntity>> =
        store.map { list -> sorted(list).filter { it.status == HabitStatus.ARCHIVED } }

    private fun sorted(list: List<HabitEntity>) = list.sortedWith(compareBy({ it.createdAt }, { it.id }))

    override suspend fun adopt(oldId: String, newId: String): Int {
        val held = store.value.firstOrNull { it.id == oldId } ?: return 0
        check(store.value.none { it.id == newId }) { "UNIQUE constraint failed: habits.id" }
        store.value = store.value.map { if (it === held) it.copy(id = newId) else it }
        return 1
    }
}
