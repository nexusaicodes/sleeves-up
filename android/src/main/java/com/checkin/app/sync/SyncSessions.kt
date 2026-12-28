package com.checkin.app.sync

import com.checkin.app.R
import com.checkin.app.data.local.CheckInSession
import com.checkin.app.data.local.ClosedBy
import com.checkin.app.notify.NotificationChannels
import com.checkin.app.notify.NotificationIds
import com.checkin.app.notify.NotificationSpec
import com.checkin.app.notify.Notifier
import com.checkin.app.notify.StringResolver
import com.checkin.app.session.SessionSync
import com.checkin.app.session.SessionSync.CheckOutPermit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** [SessionSync] while sync may be on: the shared [LeasedSessionSync], in this app's own terms. */
class SyncSessions(
    private val leased: LeasedSessionSync,
    private val runner: SyncRunner,
    private val scope: CoroutineScope,
    private val newId: () -> String,
) : SessionSync {

    override suspend fun beforeCheckIn(): String? = leased.beforeCheckIn(newId())

    override fun afterCheckIn(uuid: String, opened: Boolean) = leased.afterCheckIn(opened)

    override suspend fun beforeCheckOut(session: CheckInSession, closedBy: ClosedBy): CheckOutPermit =
        when (val close = leased.beforeCheckOut(session.row, closedBy)) {
            SessionClose.Now -> CheckOutPermit.Now
            is SessionClose.At -> CheckOutPermit.At(close.atMs)
            SessionClose.Refused -> CheckOutPermit.Refused
        }

    override fun afterCheckOut(closed: CheckInSession) = leased.afterCheckOut()

    /** An app returning to the foreground: the launch's account read, then a round, in the background. */
    fun syncSoon(account: SyncAccount) {
        scope.launch {
            account.readAtLaunch()
            runner.requestRound()
        }
    }
}

/**
 * Says why sync refused a check-in or check-out, as a notification on its own channel, never a
 * snackbar: the write it answers is often a widget or tray tap with no screen left to show it, and
 * the answer comes seconds after the gate passed. Each replaces the last; a write that goes through
 * clears it. The body is the server's message, when it sent one in the app's language.
 */
class RefusalNotices(private val notifier: Notifier, private val strings: StringResolver) : SyncRefusals {

    override fun show(refusal: SyncRefusal, message: ServerMessage?) {
        val (title, body) = when (refusal) {
            SyncRefusal.OPEN_ELSEWHERE ->
                R.string.sync_notice_open_elsewhere_title to R.string.sync_notice_open_elsewhere
            SyncRefusal.CHECK_OUT_ON_OTHER_DEVICE ->
                R.string.sync_notice_check_out_elsewhere_title to R.string.sync_notice_check_out_elsewhere
        }
        notifier.show(
            NotificationSpec(
                id = NotificationIds.SYNC_REFUSAL,
                channelId = NotificationChannels.SYNC,
                title = strings.get(title),
                body = message?.textIn(strings.get(R.string.language_code)) ?: strings.get(body),
            ),
        )
    }

    override fun clear() = notifier.cancel(NotificationIds.SYNC_REFUSAL)
}
