package com.checkin.app.notify.nudge

import com.checkin.app.data.local.Habit
import com.checkin.app.record.NudgeEventKind
import com.checkin.app.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The guarded facade over [NudgeDispatcher], which does the work: everything outside the nudge layer
 * calls this, never the dispatcher.
 *
 * The fire-and-forget entry points to the nudge layer: the receiver and worker run a pass, the
 * habits collector, reminder choosers and session writers re-arm, and a reminder's answers and taps
 * respond. Each **never throws except to cancel** — callers launch on the application scope, which
 * has no handler.
 *
 * [runOnce], [rearm], [recordResponse] and [retireNow] are `NudgeDispatcher`'s, deferred because
 * building it over both databases can throw. A pass or re-arm that fails runs [armFallback] instead,
 * so the checkpoint alarm's chain never ends. A response that fails arms nothing: the alarm in place
 * was armed from a good read, and an answer that was not recorded changed nothing it was derived
 * from, so the fallback, which knows less, would only replace it. Each is named apart from the
 * member that calls it: a member call resolves before a function-typed property's `invoke`, so a
 * parameter sharing the member's name would make the member call itself.
 *
 * A pass first runs [catchUp], which the container makes a bounded sync when sync is on, so a
 * check-in made on another device is here before the pass decides whether to ring. The nudge layer
 * knows nothing of sync: a [catchUp] that fails or gives up still lets the pass run.
 *
 * **Nothing runs, responds or is armed while [firstRunPending]**: the launch-time notification ask
 * is still owed and the permission is not held, so a post would be refused for want of a permission
 * never asked, and the refusal recorded, ending the habit's ladder for the day under the tour. Below
 * API 33 there is nothing to ask and it never holds. First run's end calls [launchRearm], which
 * starts the chain.
 */
@Suppress("LongParameterList") // One seam per parameter; GuardedNudgesTest fakes each on its own.
class GuardedNudges(
    private val runOnce: suspend () -> Unit,
    private val rearm: suspend () -> Unit,
    private val recordResponse: suspend (habitId: String, kind: NudgeEventKind, day: String?, step: Int?) -> Unit,
    private val retireNow: (habitId: String) -> Unit,
    private val alarms: NudgeAlarms,
    private val earliestMinute: () -> Int,
    private val timeSource: TimeSource,
    private val scope: CoroutineScope,
    private val firstRunPending: () -> Boolean,
    private val catchUp: suspend () -> Unit = {},
) : NudgeResponses {

    /** One dispatcher pass, for the checkpoint receiver and the hourly worker. */
    suspend fun runPass() = guarded {
        try {
            catchUp()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A pass that could not catch up rings from what is here.
        }
        runOnce()
    }

    /** Re-arms the checkpoint alarm from the current habits, times, rings and responses. */
    suspend fun rearmNow() = guarded(call = rearm)

    /**
     * Records [response] to [habitUuid]'s reminder for the ring of [day] (`yyyy-MM-dd`, or null for a
     * tap), then clears it and re-arms; see `NudgeDispatcher.respond`.
     */
    suspend fun respond(habitId: String, kind: NudgeEventKind, day: String?, step: Int?) =
        guarded(fallBack = false) { recordResponse(habitId, kind, day, step) }

    /**
     * Retires [habit]'s reminder at once, on the caller's thread, so it is gone before the gate the
     * tap opens; the snooze is recorded on the application scope. Cancelling a posted notification
     * needs no permission, so the retire is not gated on [firstRunPending]; the record is.
     */
    override fun tapped(habit: Habit) {
        runCatching { retireNow(habit.id) }
        scope.launch { respond(habit.id, NudgeEventKind.TAPPED, null, null) }
    }

    /**
     * Launches [rearmNow]; what every reminder chooser hands to `chooseReminder`, and every session
     * writer calls.
     */
    fun launchRearm() {
        scope.launch { rearmNow() }
    }

    /** Arms the earliest band any habit could have, which needs no database. */
    fun armFallback() {
        if (firstRunPending()) return
        runCatching { alarms.armFallback(timeSource.nowMillis(), timeSource.zone(), earliestMinute()) }
    }

    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun guarded(fallBack: Boolean = true, call: suspend () -> Unit) {
        if (firstRunPending()) return
        try {
            call()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (fallBack) armFallback()
        }
    }
}
