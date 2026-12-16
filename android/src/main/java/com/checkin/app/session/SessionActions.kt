package com.checkin.app.session

import com.checkin.app.data.local.CheckInSession
import com.checkin.app.data.local.ClosedBy
import com.checkin.app.data.repository.CheckInRepository
import com.checkin.app.data.repository.CheckInResult
import com.checkin.app.notify.nudge.PostedNudges
import com.checkin.app.service.ServiceController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The gated check-in and check-out with their side effects in order, shared by the Check-In screen
 * and `MainActivity`'s root gate.
 *
 * Runs on the application [scope], so leaving the screen cannot cancel the work between the write
 * and its alarms, and **never throws** (that scope has no handler); what a failure leaves half-done,
 * `SessionWatchdog` repairs at the next start. The un-gated day-boundary close lives in
 * [SessionLifecycle.onDayBoundaryFired].
 *
 * Both writes end by re-arming habit reminders: a check-in ends that habit's ladder and holds every
 * other habit's re-rings, and a check-out releases them, so the alarm is moved off a wake it no
 * longer needs and onto the one it now does.
 *
 * A check-in's re-arm also clears the reminder of every habit checked into today, since a pass that
 * read the day before the row was written can post its ring after the retire. The check-out's
 * re-arm runs before the celebration, so a celebration that throws cannot keep the hold; an
 * unneeded wake would spend a standby-quota slot a real ring may need. Neither re-arm runs inside
 * `SessionLifecycle`'s lock.
 */
// Each parameter is its own seam, stood up separately by the tests.
@Suppress("LongParameterList")
class SessionActions(
    private val repository: CheckInRepository,
    private val serviceController: ServiceController,
    private val lifecycle: SessionLifecycle,
    private val postedNudges: PostedNudges,
    /** Re-arms the habit-reminder alarm in the background; never throws. */
    private val rearmHabitReminders: () -> Unit,
    private val scope: CoroutineScope,
    /** Called with the row a person closed, for the celebration. */
    private val onCheckedOut: suspend (CheckInSession) -> Unit,
    /** Asked before each write while sync is on; [SessionSync.Off] answers yes at once. */
    private val sync: SessionSync = SessionSync.Off,
) {

    /** Starts a session for [habitId] in the background; see [open]. */
    fun checkIn(habitId: Long) = checkIn { habitId }

    /** As [checkIn], resolving the habit on the application scope too. */
    fun checkIn(resolveHabit: suspend () -> Long) {
        launchGuarded { open(resolveHabit()) }
    }

    /** Closes the open session in the background, recording [closedBy]; see [close]. */
    fun checkOut(closedBy: ClosedBy) {
        launchGuarded { close(closedBy) }
    }

    /**
     * Opens a session for [habitId] and arms it. A session already open (this habit's or another's)
     * is left alone: re-arming would reset its reminder count.
     */
    suspend fun open(habitId: Long): CheckInResult {
        val result = write(habitId)
        if (result !is CheckInResult.Opened) return result
        val session = result.session
        serviceController.startTimer(session.id, session.startedAt)
        // Armed here, not in the service: `startTimer` can be refused, and an unarmed session has no
        // day-boundary close.
        lifecycle.arm(session.startedAt)
        // A habit reminder asking for a check-in is stale however the check-in was made; the re-arm
        // ends its ladder and holds every other habit's re-rings.
        postedNudges.retire(habitId)
        rearmHabitReminders()
        return result
    }

    /** The check-in's write, asking sync first unless a session is already open here (then refused below). */
    private suspend fun write(habitId: Long): CheckInResult {
        if (repository.getActiveSession() != null) return repository.checkIn(habitId)
        val uuid = sync.beforeCheckIn() ?: return CheckInResult.OpenElsewhere
        return repository.checkIn(habitId, uuid).also { sync.afterCheckIn(uuid, opened = it is CheckInResult.Opened) }
    }

    /** Closes the open session and returns it; null when nothing was open or another closer won. */
    suspend fun close(closedBy: ClosedBy): CheckInSession? {
        val open = repository.getActiveSession() ?: return null
        // The runner cancels the alarms with the write; `stop()` is a no-op on a dead service.
        val closed = when (val permit = sync.beforeCheckOut(open, closedBy)) {
            SessionSync.CheckOutPermit.Now -> lifecycle.close(closedBy)
            // The session the server holds this close for, by uuid: a round during the push may
            // have closed it and adopted another, which this close must not touch.
            is SessionSync.CheckOutPermit.At -> lifecycle.closeSynced(open.uuid, permit.atMillis, closedBy)
            SessionSync.CheckOutPermit.Refused -> null
        } ?: return null
        sync.afterCheckOut(closed)
        serviceController.stop()
        // Releases the hold this session put on other habits' re-rings. Before the celebration, which
        // can throw, so a failed celebration cannot leave the hold in place.
        rearmHabitReminders()
        onCheckedOut(closed)
        return closed
    }

    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private fun launchGuarded(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // See the class KDoc.
            }
        }
    }
}
