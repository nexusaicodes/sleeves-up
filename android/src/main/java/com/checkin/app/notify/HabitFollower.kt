package com.checkin.app.notify

import com.checkin.app.data.local.Habit
import com.checkin.app.notify.nudge.GuardedNudges
import com.checkin.app.notify.nudge.NudgeSchedule
import com.checkin.app.platform.Diagnostics
import com.checkin.app.platform.guarded
import com.checkin.app.util.syncRetryDelayMs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch

/**
 * Keeps every habit's notification channel and the reminder fallback's earliest minute in step with
 * the habits table, and re-arms the nudge alarm whenever the set of habits changes — for the life of
 * the process, from its start.
 *
 * No two active habits share a reminder minute: each write checks it in its own transaction, and the
 * merge repairs what arrives from another device (`RecordMerge.separateReminders`), so nothing here
 * moves a minute.
 *
 * Driven off the table rather than called by each write, so no write path can forget any of it: a habit
 * created, renamed, archived or restored is one emission, and the first emission is the process start
 * itself, which is what puts the alarm back after a boot or a force stop (which clear alarms) and
 * after an update (which keeps them, but not one armed under a receiver path that has since moved).
 *
 * Never throws: a database that will not open still arms the fallback, and a failed channel write
 * costs that emission's channels, which the dispatcher re-ensures before it posts. A failed read
 * re-subscribes with backoff ([syncRetryDelayMs]) rather than ending the watch.
 */
class HabitFollower(
    /**
     * Every habit, archived ones included: an archived habit's channel is deleted. Called on the
     * collector, so opening the database stays off the main thread and inside the retry.
     */
    private val habits: () -> Flow<List<Habit>>,
    private val channels: HabitChannels,
    private val nudges: GuardedNudges,
    private val scope: CoroutineScope,
    private val retryDelayMs: (attempt: Long) -> Long = ::syncRetryDelayMs,
) {

    /**
     * The earliest reminder minute among the active habits, as last read: the fallback alarm's input
     * when the habits cannot be read. Before the first read, midnight, so the fallback wakes early;
     * with no habit active, the default minute.
     */
    @Volatile
    var earliest: Int = 0
        private set

    /** Starts following the table; call once, at process start. */
    fun start(): Job = scope.launch {
        flow { emitAll(habits()) }
            .retryWhen { cause, attempt ->
                if (cause is CancellationException) return@retryWhen false
                Diagnostics.record("HabitFollower.habits", cause)
                nudges.armFallback()
                delay(retryDelayMs(attempt))
                true
            }
            .collect { all ->
                guarded("HabitFollower.channels") { channels.sync(all) }
                earliest =
                    all.filterNot { it.archived }.minOfOrNull { it.reminderMinute } ?: NudgeSchedule.DEFAULT_MINUTE
                nudges.rearmNow()
            }
    }
}
