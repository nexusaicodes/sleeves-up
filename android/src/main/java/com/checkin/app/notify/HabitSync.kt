package com.checkin.app.notify

import com.checkin.app.data.local.Habit
import com.checkin.app.notify.nudge.GuardedNudges
import com.checkin.app.notify.nudge.ReminderSettings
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
 * Keeps every habit's notification channel, the reminder fallback's active set and the same-minute
 * rule in step with the habits table, and re-arms the nudge alarm whenever the set of habits
 * changes — for the life of the process, from its start.
 *
 * The same-minute reconcile ([ReminderSettings.resolveClashes]) runs on every emission, over the
 * active habits in creation order ([Habit.inSharedOrder], the same on every synced device), so the
 * oldest holder of a shared minute keeps its time and each later one moves to the nearest free
 * time. The screens already refuse a taken minute; this repairs what reaches the prefs some other
 * way — habits that shared a minute before the rule, a cloud restore, a sync merge, two editors
 * saving at once — and it moves nothing when no minute is shared. It runs
 * before the re-arm, so the alarm is armed for the times it leaves.
 *
 * Driven off the table rather than called by each write, so no write path can forget any of it: a habit
 * created, renamed, archived or restored is one emission, and the first emission is the process start
 * itself, which is what puts the alarm back after a boot or a force stop (which clear alarms) and
 * after an update (which keeps them, but not one armed under a receiver path that has since moved).
 *
 * Never throws: a database that will not open still arms the fallback, and a failed channel write
 * costs that emission's channels, which the dispatcher re-ensures before it posts. A failed read
 * re-subscribes with backoff ([syncRetryDelayMs]) rather than ending the sync.
 */
class HabitSync(
    /**
     * Every habit, archived ones included: an archived habit's channel is deleted. Called on the
     * collector, so opening the database stays off the main thread and inside the retry.
     */
    private val habits: () -> Flow<List<Habit>>,
    private val channels: HabitChannels,
    private val reminderSettings: ReminderSettings,
    private val nudges: GuardedNudges,
    private val scope: CoroutineScope,
    private val retryDelayMs: (attempt: Long) -> Long = ::syncRetryDelayMs,
) {

    /** Starts following the table; call once, at process start. */
    fun start(): Job = scope.launch {
        flow { emitAll(habits()) }
            .retryWhen { cause, attempt ->
                if (cause is CancellationException) return@retryWhen false
                nudges.armFallback()
                delay(retryDelayMs(attempt))
                true
            }
            .collect { all ->
                runCatching { channels.sync(all) }
                val active = all.filterNot { it.archived }.mapTo(mutableSetOf()) { it.uuid }
                runCatching { reminderSettings.rememberActive(active) }
                runCatching {
                    reminderSettings.resolveClashes(Habit.inSharedOrder(all.filterNot { it.archived }).map { it.uuid })
                }
                nudges.rearmNow()
            }
    }
}
