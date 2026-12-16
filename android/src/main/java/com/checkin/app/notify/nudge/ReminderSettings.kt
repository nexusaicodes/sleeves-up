package com.checkin.app.notify.nudge

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * Each habit's reminder timing — the minute of the day its first ring is due (see [NudgeSchedule])
 * and its snooze length, the interval between rings (see [NudgeConfig]) — over its own
 * `reminder_prefs` namespace.
 *
 * Lives beside the rest of the nudge layer, like [NudgeSendLog], rather than among the
 * `platform/` seams: it is nudge state, and only the nudge layer and the screens that choose it
 * read it.
 *
 * **Timing, never consent.** Whether reminders are sent at all is each habit's notification
 * channel's question — see [NudgeEligibility] — so this holds when they arrive and how often they
 * ring again, and nothing about whether.
 *
 * **Keyed by the habit's uuid, never its row id, and backed up with `_app`.** Every value belongs to a
 * habit `_app` holds, and a cloud restore or a device-to-device transfer carries both files, so each
 * time lands beside its habit. The uuid key holds when only one survives: a row id restarts at 1 on
 * a database created anew and would hand one habit's time to whichever new
 * habit took its number; a uuid can only match the habit it was chosen for, and an orphaned one is
 * only ever counted by [earliestMinute]. Its own namespace rather than a key in `prompt_prefs`,
 * which records prompts already raised.
 *
 * **This is where a stored minute is held to the day, and the only place.** Both minute accessors
 * clamp into [NudgeSchedule.minuteRange], every minute of the day, which only a hand-edited or
 * corrupt value ever meets, and both snooze accessors pass through [NudgeConfig.snoozeMinutes], so
 * everything downstream — the schedule maths, the rules, the copy — can take both as valid.
 *
 * **No two active habits share a minute.** The screens refuse a taken minute before writing, and
 * [resolveClashes], run by `HabitSync` on every habits-table emission, repairs whatever slips past
 * them (habits from before the rule, a cloud restore, two editors saving at once). Nothing downstream
 * relies on it: two habits on one minute would simply ring together.
 *
 * `reminder_hour_<uuid>` (whole hours, an earlier build's key) must never be reused: installs that
 * ran that build still hold it.
 */
interface ReminderSettings {
    /** [habitUuid]'s reminder time as a minute of the day, 00:00 to 23:59. */
    fun reminderMinute(habitUuid: String): Int

    /** Stores [minute] for [habitUuid], clamped into the day. */
    fun setReminderMinute(habitUuid: String, minute: Int)

    /** [habitUuid]'s snooze length in minutes, always one of [NudgeConfig.SNOOZE_MINUTES]. */
    fun snoozeMinutes(habitUuid: String): Int

    /** Stores [minutes] for [habitUuid]; a value that is not a choice is stored as the default. */
    fun setSnoozeMinutes(habitUuid: String, minutes: Int)

    /**
     * The earliest time any active habit is reminded at. Read without the database, for the alarm's
     * fallback when the database cannot be, so it reads the active set [rememberActive] last stored;
     * before any is stored, every stored time and the default, since waking early is the harmless
     * direction to be wrong in.
     */
    fun earliestMinute(): Int

    /**
     * Records which habits are active, by uuid, for [earliestMinute] — so an archived habit keeps its
     * time for when it is brought back without pulling the fallback alarm earlier meanwhile.
     */
    fun rememberActive(habitUuids: Set<String>)

    /**
     * Moves every active habit sharing a reminder minute with an older one to the nearest free
     * minute ([NudgeSchedule.clashMoves]), so no two active habits share one; [activeInCreationOrder]
     * is the active habits' uuids, oldest first, and the oldest holder of a minute keeps it. Reads,
     * decides and writes under the same lock as [setReminderMinute], so a time stored while it runs
     * is either seen by it or written after it, never overwritten by a move computed before it.
     * Returns whether anything moved.
     */
    fun resolveClashes(activeInCreationOrder: List<String>): Boolean

    /**
     * Emits once on collection and again after any time or snooze length changes, so a screen listing
     * habits with their times can re-read them. SharedPreferences has no flow of its own.
     */
    fun changes(): Flow<Unit>
}

class SharedPrefsReminderSettings(private val prefs: SharedPreferences) : ReminderSettings {

    companion object {
        const val NAME = "reminder_prefs"

        private const val KEY_PREFIX = "reminder_minute_"

        // Frozen once shipped, and not under KEY_PREFIX, so the scan for times never reads one.
        private const val SNOOZE_KEY_PREFIX = "snooze_minutes_"

        // Not under KEY_PREFIX, so the scan for times never reads it as one.
        private const val KEY_ACTIVE = "active_habit_uuids"

        /**
         * The reminder minutes in [all] (a prefs file's entries), by uuid: only keys under the minute
         * prefix, so a snooze length or the active set is never read as a time. Pure, so it is tested
         * without prefs.
         */
        fun storedMinutes(all: Map<String, *>): Map<String, Int> = all.entries
            .filter { it.key.startsWith(KEY_PREFIX) }
            .mapNotNull { (key, value) -> (value as? Int)?.let { key.removePrefix(KEY_PREFIX) to it } }
            .toMap()

        /** The minute key for [habitUuid], for a test building a prefs file's entries. */
        internal fun minuteKey(habitUuid: String) = KEY_PREFIX + habitUuid

        /** The snooze length key for [habitUuid], for a test building a prefs file's entries. */
        internal fun snoozeKey(habitUuid: String) = SNOOZE_KEY_PREFIX + habitUuid

        /**
         * [ReminderSettings.earliestMinute] over [stored] times by uuid: the earliest over the
         * [active] habits (the default for one with no time stored), or over every stored time and
         * the default when the active set is unknown. Pure, so it is tested without prefs.
         */
        fun earliest(stored: Map<String, Int>, active: Set<String>?): Int {
            val minutes = if (active == null) {
                stored.values + NudgeSchedule.DEFAULT_MINUTE
            } else {
                active.map { stored[it] ?: NudgeSchedule.DEFAULT_MINUTE }
            }
            return minutes.map(NudgeSchedule::clampMinute).minOrNull() ?: NudgeSchedule.DEFAULT_MINUTE
        }

        fun create(context: Context) = SharedPrefsReminderSettings(
            context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE),
        )
    }

    // Clamped on read as well as on write: a hand-edited file must not hand the schedule a minute
    // outside the day, which `LocalTime` refuses.
    override fun reminderMinute(habitUuid: String): Int = NudgeSchedule.clampMinute(
        prefs.getInt(KEY_PREFIX + habitUuid, NudgeSchedule.DEFAULT_MINUTE),
    )

    // Guards every minute write against resolveClashes' read-decide-write.
    private val lock = Any()

    override fun setReminderMinute(habitUuid: String, minute: Int) {
        synchronized(lock) {
            prefs.edit { putInt(KEY_PREFIX + habitUuid, NudgeSchedule.clampMinute(minute)) }
        }
    }

    // Read through the choices too, so a hand-edited or future value cannot set an interval the
    // alarm quotas were never checked against.
    override fun snoozeMinutes(habitUuid: String): Int = NudgeConfig.snoozeMinutes(
        prefs.getInt(SNOOZE_KEY_PREFIX + habitUuid, NudgeConfig.DEFAULT_SNOOZE_MINUTES),
    )

    override fun setSnoozeMinutes(habitUuid: String, minutes: Int) {
        prefs.edit { putInt(SNOOZE_KEY_PREFIX + habitUuid, NudgeConfig.snoozeMinutes(minutes)) }
    }

    override fun earliestMinute(): Int = earliest(storedMinutes(prefs.all), prefs.getStringSet(KEY_ACTIVE, null))

    // One edit for every move, so a listener re-reads the times once and never sees half of them.
    override fun resolveClashes(activeInCreationOrder: List<String>): Boolean = synchronized(lock) {
        val moves = NudgeSchedule.clashMoves(
            activeInCreationOrder.map { ReminderSlot(it, reminderMinute(it)) },
        )
        if (moves.isNotEmpty()) {
            prefs.edit { moves.forEach { putInt(KEY_PREFIX + it.habitUuid, it.minute) } }
        }
        moves.isNotEmpty()
    }

    // Written only on a change: every write wakes changes(), and the habits table emits far more often
    // than the active set moves.
    override fun rememberActive(habitUuids: Set<String>) {
        if (prefs.getStringSet(KEY_ACTIVE, null) == habitUuids) return
        prefs.edit { putStringSet(KEY_ACTIVE, habitUuids.toSet()) }
    }

    override fun changes(): Flow<Unit> = callbackFlow {
        // Held in a local for the life of the collection: SharedPreferences keeps its listeners
        // weakly, so one created inline would be collected and stop firing.
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(Unit) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(Unit)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
}

/**
 * Stores [minute] and [snoozeMinutes] for [habitUuid] and asks for the checkpoint alarm to be re-armed
 * against them — once, and only if either changed. Choosing what is already stored re-arms nothing.
 *
 * The one path every reminder chooser takes for a habit that already exists — the naming step and
 * the Habits screen's editor — so none can store a new time or snooze length and leave the alarm
 * armed for the old one, which would ring at a time the user just moved away from or keep a ladder's
 * old interval. It stores whatever it is given: refusing a minute another active habit holds is the
 * caller's check, made before anything is written. [rearm] is expected to be
 * `GuardedNudges.launchRearm`, which runs [NudgeDispatcher.rearm] off the main thread: that call
 * reads the day's rings and responses, so the re-arm keeps a ladder's next ring and arms a band the
 * new time has just opened (put off one snooze length, so it does not ring over the screen the time
 * was chosen on), and it re-reads the settings under the dispatcher's lock, so it arms for the values
 * stored here even when a checkpoint pass is running alongside.
 */
fun ReminderSettings.chooseReminder(habitUuid: String, minute: Int, snoozeMinutes: Int, rearm: () -> Unit) {
    val minuteChanged = NudgeSchedule.clampMinute(minute) != reminderMinute(habitUuid)
    val snoozeChanged = NudgeConfig.snoozeMinutes(snoozeMinutes) != snoozeMinutes(habitUuid)
    if (minuteChanged) setReminderMinute(habitUuid, minute)
    if (snoozeChanged) setSnoozeMinutes(habitUuid, snoozeMinutes)
    if (minuteChanged || snoozeChanged) rearm()
}
