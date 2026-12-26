package com.checkin.app.service

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.checkin.app.service.CheckInService

/**
 * Seam over the [CheckInService] foreground-service intents, so the session code that starts,
 * revives and stops the service (`SessionActions`, `SessionWatchdog`, `SessionAlarmReceiver`) is
 * testable without a Context.
 */
interface ServiceController {
    /**
     * Starts the timer service for a session that has just begun. **Not the revive path** — see
     * [revive] for one already running; the two take their timing from different places and are not
     * interchangeable. Returns false when the platform refused the start, since background
     * foreground-service starts are restricted. Neither writer inspects it — the row is written
     * either way, and [com.checkin.app.session.SessionWatchdog] is what repairs a session left with no service.
     */
    fun startTimer(sessionId: String, startedAt: Long): Boolean

    /**
     * Restores the notification for a session that is **already** running, after its service was
     * killed; the service takes its timing from the DB row rather than from the intent (see
     * `CheckInService.handleRevive`). Returns false when the platform refused the start.
     */
    fun revive(sessionId: String, startedAt: Long): Boolean

    /** Asks a running service to end after a check-out; it ends only if the row shows nothing open. */
    fun stop()

    /** Tells a running service the session row changed underneath it, so it redraws from the DB. */
    fun refreshFromDb()
}

class AndroidServiceController(private val context: Context) : ServiceController {

    override fun startTimer(sessionId: String, startedAt: Long): Boolean =
        startForeground(CheckInService.ACTION_START, sessionId, startedAt)

    override fun revive(sessionId: String, startedAt: Long): Boolean =
        startForeground(CheckInService.ACTION_REVIVE, sessionId, startedAt)

    private fun startForeground(action: String, sessionId: String, startedAt: Long): Boolean {
        val intent = Intent(context, CheckInService::class.java).apply {
            this.action = action
            putExtra(CheckInService.EXTRA_SESSION_ID, sessionId)
            putExtra(CheckInService.EXTRA_START_TIME, startedAt)
        }
        return runCatching { ContextCompat.startForegroundService(context, intent) }.isSuccess
    }

    override fun stop() = send(CheckInService.ACTION_STOP)

    override fun refreshFromDb() = send(CheckInService.ACTION_REFRESH)

    /**
     * Delivers a command to an already-running service.
     *
     * Guarded because `startService` throws when the app is in the background and the service is not
     * already running — a real outcome for every one of these, since each is sent in response to
     * something (an alarm, a notification tap) that may arrive after the service has been killed.
     * There is nothing to command in that case, and the watchdog is what puts the service back.
     */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private fun send(action: String) {
        try {
            context.startService(
                Intent(context, CheckInService::class.java).apply { this.action = action },
            )
        } catch (e: Exception) {
            // No service to receive it. The command is advisory in every case; the DB row is truth.
        }
    }
}
