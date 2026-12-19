package com.checkin.app.session

import com.checkin.app.R
import com.checkin.app.data.local.CheckInSession
import com.checkin.app.data.local.CheckInSessionDao
import com.checkin.app.data.local.ClosedBy
import com.checkin.app.data.repository.CheckInRepository
import com.checkin.app.notify.LaunchExtras
import com.checkin.app.notify.NotificationAction
import com.checkin.app.notify.NotificationIds
import com.checkin.app.notify.StringResolver
import com.checkin.app.session.SessionLifecycle
import com.checkin.app.session.SessionSchedule
import com.checkin.app.testing.FakeCheckInSessionDao
import com.checkin.app.testing.FakeNotifier
import com.checkin.app.testing.FakeSessionAlarms
import com.checkin.app.testing.FakeSessionZones
import com.checkin.app.testing.FakeTimeSource
import com.checkin.app.testing.open
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * The reminder and the day-boundary close both run from an alarm, in whatever process the broadcast
 * lands in, with no UI and no service behind them. Every failure down there is silent — which is why
 * the behaviour is pinned here rather than left to be discovered as a wrong number.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionLifecycleTest {

    private val zone = ZoneId.of("UTC")
    private val today = LocalDate.of(2026, 6, 15)
    private val now = LocalDateTime.of(2026, 6, 15, 9, 0).atZone(zone).toInstant().toEpochMilli()

    /** The midnight that ends the session's day — what a boundary close must always stamp. */
    private val boundary = LocalDateTime.of(2026, 6, 16, 0, 0).atZone(zone).toInstant().toEpochMilli()

    private val time = FakeTimeSource(now, today)
    private val dao = FakeCheckInSessionDao()
    private val repository = CheckInRepository(dao, time)
    private val notifier = FakeNotifier()
    private val alarms = FakeSessionAlarms()
    private val zones = FakeSessionZones()

    private fun runner() = SessionLifecycle(
        repository = repository,
        notifier = notifier,
        strings = StringResolver { "copy-$it" },
        alarms = alarms,
        zones = zones,
        timeSource = time,
        zone = { zone },
    )

    // --- Arming ---

    @Test
    fun `arming schedules both the reminder and the session's own day boundary`() = runTest {
        repository.open()

        runner().arm(now)

        assertEquals(SessionSchedule.nextReminderAt(now), alarms.lastReminder)
        assertEquals(boundary, alarms.lastDayBoundary)
    }

    /** Nothing open means nothing to remind about; arming must not leave a wake-up standing. */
    @Test
    fun `arming with no open session schedules nothing`() = runTest {
        runner().arm(now)

        assertNull(alarms.lastReminder)
        assertNull(alarms.lastDayBoundary)
    }

    /**
     * The boundary comes from the session's `date_key`, not from the anchor. A session revived after
     * a reboot on a later day must still close where its own day ended, not a day late.
     */
    @Test
    fun `a revive on a later day still targets the session's original boundary`() = runTest {
        repository.open()
        val nextDay = LocalDateTime.of(2026, 6, 16, 8, 0).atZone(zone).toInstant().toEpochMilli()

        runner().arm(nextDay)

        assertEquals(boundary, alarms.lastDayBoundary)
        // Already past — the platform delivers a past-due alarm immediately, which is what closes a
        // session that outlived its boundary while the process was dead.
        assertTrue(alarms.lastDayBoundary!! < nextDay)
    }

    // --- Ensuring, after something cleared the alarms ---

    /**
     * A force stop and a package replace both cancel a package's alarms while leaving the row open.
     * Re-arming has to reinstate what was standing, not derive it again: re-deriving would push the
     * reminder a full interval past every repair, so a user who opens the app more often than the
     * cadence would never receive one.
     */
    @Test
    fun `ensuring reinstates the instants that were already armed`() = runTest {
        repository.open()
        val armedReminder = now + 30 * 60 * 1000L
        alarms.seedArmed(reminderAt = armedReminder, boundaryAt = boundary)

        assertTrue(runner().ensureArmed(now))

        assertEquals(armedReminder, alarms.lastReminder)
        assertEquals(boundary, alarms.lastDayBoundary)
    }

    /** A reminder instant already missed is re-derived, or a device coming back buzzes immediately. */
    @Test
    fun `ensuring re-derives a reminder whose instant has passed`() = runTest {
        repository.open()
        alarms.seedArmed(reminderAt = now - 1, boundaryAt = boundary)

        runner().ensureArmed(now)

        assertEquals(SessionSchedule.nextReminderAt(now), alarms.lastReminder)
    }

    /**
     * The opposite rule for the boundary, and deliberately so: the platform delivers a past-due alarm
     * immediately, which is exactly what closes a session that outlived its boundary while nothing
     * was armed to notice.
     */
    @Test
    fun `ensuring re-arms a boundary whose instant has passed rather than moving it`() = runTest {
        repository.open()
        alarms.seedArmed(reminderAt = 0L, boundaryAt = boundary)
        val nextDay = LocalDateTime.of(2026, 6, 16, 8, 0).atZone(zone).toInstant().toEpochMilli()

        runner().ensureArmed(nextDay)

        assertEquals(boundary, alarms.lastDayBoundary)
    }

    /** The alert ladder belongs to the session, not to whichever process noticed the alarms were gone. */
    @Test
    fun `ensuring leaves the reminder count alone`() = runTest {
        repository.open()
        alarms.remindersSent = 2

        runner().ensureArmed(now)

        assertEquals(2, alarms.remindersSent)
    }

    /** Nothing stored at all — an upgrade over a session that was already open. */
    @Test
    fun `ensuring derives both instants when nothing was stored`() = runTest {
        repository.open()

        runner().ensureArmed(now)

        assertEquals(SessionSchedule.nextReminderAt(now), alarms.lastReminder)
        assertEquals(boundary, alarms.lastDayBoundary)
    }

    @Test
    fun `ensuring with no open session drops the alarms and reports false`() = runTest {
        alarms.seedArmed(reminderAt = now + 1, boundaryAt = boundary)

        assertFalse(runner().ensureArmed(now))

        assertTrue(alarms.cancelCount > 0)
        assertEquals(0L, alarms.dayBoundaryAt)
    }

    // --- The reminder ---

    @Test
    fun `a fired reminder posts and arms the next one`() = runTest {
        repository.open()

        val outcome = runner().onReminderFired()

        assertTrue(outcome is SessionLifecycle.Outcome.Reminded)
        assertEquals(NotificationIds.SESSION_REMINDER, notifier.shown.single().id)
        assertEquals(SessionSchedule.nextReminderAt(now), alarms.lastReminder)
    }

    /** Dismiss first, then Check Out, which opens the gate; neither is answered by the lifecycle. */
    @Test
    fun `the reminder offers dismiss then a gated check-out`() = runTest {
        repository.open()

        runner().onReminderFired()

        val actions = notifier.shown.single().actions
        assertEquals(NotificationAction.Dismiss("copy-${R.string.notification_action_dismiss}"), actions[0])
        assertEquals(LaunchExtras.CHECK_OUT_FROM_REMINDER, (actions[1] as NotificationAction.Launch).launchExtra)
        assertEquals(2, actions.size)
    }

    /** The first alerts; the rest accumulate on the shade rather than buzzing every two hours. */
    @Test
    fun `only the first reminder of a session alerts`() = runTest {
        repository.open()
        val runner = runner()

        runner.onReminderFired()
        runner.onReminderFired()
        runner.onReminderFired()

        assertFalse("the first reminder must alert", notifier.shown[0].silent)
        assertTrue(notifier.shown[1].silent)
        assertTrue(notifier.shown[2].silent)
    }

    /** A stale alarm over a session that already closed drops itself instead of firing again. */
    @Test
    fun `a reminder with no open session cancels`() = runTest {
        val outcome = runner().onReminderFired()

        assertEquals(SessionLifecycle.Outcome.NoSession, outcome)
        assertTrue(notifier.shown.isEmpty())
        assertTrue(alarms.cancelCount > 0)
    }

    /**
     * A refused post is not an ignored reminder. The count must not advance, or restoring
     * notifications would resume mid-ladder and the first reminder the user can actually see would
     * arrive silently.
     */
    @Test
    fun `a refused post re-arms without consuming the alert`() = runTest {
        repository.open()
        notifier.refuse = true
        val runner = runner()

        val outcome = runner.onReminderFired()

        assertEquals(SessionLifecycle.Outcome.Refused, outcome)
        assertEquals(0, alarms.remindersSent)
        assertNotNull("a refusal must still leave a reminder armed", alarms.lastReminder)

        notifier.refuse = false
        runner.onReminderFired()
        assertFalse("the first visible reminder still alerts", notifier.shown.single().silent)
    }

    // --- The day boundary ---

    @Test
    fun `the boundary closes the session stamped at midnight, not at the fire time`() = runTest {
        val session = repository.open()
        // The alarm lands late — well into the following day.
        val late = FakeTimeSource(boundary + 3 * 60 * 60 * 1000L, today.plusDays(1))
        val runner = SessionLifecycle(
            repository = CheckInRepository(dao, late),
            notifier = notifier,
            strings = StringResolver { "copy-$it" },
            alarms = alarms,
            zones = zones,
            timeSource = late,
            zone = { zone },
        )

        val outcome = runner.onDayBoundaryFired()

        assertEquals(SessionLifecycle.Outcome.Closed(boundary), outcome)
        val closed = dao.getSessionById(session.id)!!
        assertEquals(boundary, closed.stoppedAt)
        assertEquals(boundary - closed.startedAt, closed.duration)
        // The one writer that flags a close as the boundary's rather than the user's. The CSV is the
        // only thing that reads it; nothing about the row's duration or immutability changes.
        assertEquals(ClosedBy.DAY_BOUNDARY, closed.closedBy)
    }

    @Test
    fun `the boundary drops both alarms and the reminder notification`() = runTest {
        repository.open()

        runner().onDayBoundaryFired()

        assertTrue(alarms.cancelCount > 0)
        assertTrue(NotificationIds.SESSION_REMINDER in notifier.cancelled)
    }

    /**
     * The close instant comes from what was armed, not from a fresh calculation, because a fresh one
     * reads the device's *current* zone while the alarm was set from the zone at check-in — the zone
     * the session's own `date_key` names.
     */
    @Test
    fun `the boundary closes at the instant it was armed for, not the current zone's midnight`() = runTest {
        val session = repository.open()
        alarms.seedArmed(reminderAt = 0L, boundaryAt = boundary)
        // The device has moved five hours east: recomputing here would land well before the armed
        // instant and silently delete hours the user worked.
        val moved = SessionLifecycle(
            repository = repository,
            notifier = notifier,
            strings = StringResolver { "copy-$it" },
            alarms = alarms,
            zones = zones,
            timeSource = FakeTimeSource(boundary + 60_000L, today.plusDays(1)),
            zone = { ZoneId.of("Asia/Karachi") },
        )

        moved.onDayBoundaryFired()

        assertEquals(boundary, dao.getSessionById(session.id)!!.stoppedAt)
    }

    /** Travelling the other way puts the recomputed midnight in the future; a stop instant never is. */
    @Test
    fun `the boundary never stamps a stop in the future`() = runTest {
        val session = repository.open()
        val fireAt = boundary - 4 * 60 * 60 * 1000L
        alarms.seedArmed(reminderAt = 0L, boundaryAt = boundary)
        val early = SessionLifecycle(
            repository = repository,
            notifier = notifier,
            strings = StringResolver { "copy-$it" },
            alarms = alarms,
            zones = zones,
            timeSource = FakeTimeSource(fireAt, today),
            zone = { zone },
        )

        early.onDayBoundaryFired()

        assertEquals(fireAt, dao.getSessionById(session.id)!!.stoppedAt)
    }

    /**
     * A cloud restore brings the sessions table but not `checkin_timer_prefs`, so a session open when
     * the backup was taken arrives days later with no armed instant. The first app open must close
     * it at its own midnight, as the day boundary, not leave it running or stamp the open's time.
     */
    @Test
    fun `a session restored open with no stored instants closes at its own midnight`() = runTest {
        val session = repository.open()
        val restoredAt = boundary + 3 * 24 * 60 * 60 * 1000L
        val later = FakeTimeSource(restoredAt, today.plusDays(3))
        val restored = SessionLifecycle(
            repository = CheckInRepository(dao, later),
            notifier = notifier,
            strings = StringResolver { "copy-$it" },
            alarms = alarms,
            zones = zones,
            timeSource = later,
            zone = { zone },
        )

        assertTrue(restored.ensureArmed(restoredAt))
        assertEquals(boundary, alarms.lastDayBoundary)

        restored.onDayBoundaryFired()

        val closed = dao.getSessionById(session.id)!!
        assertEquals(boundary, closed.stoppedAt)
        assertEquals(ClosedBy.DAY_BOUNDARY, closed.closedBy)
    }

    /**
     * A session with no recorded zone (opened by a build that kept none) restored far to the east
     * reads its fallback midnight in the new zone, which can fall before a late-evening check-in.
     * The stop is held at the start.
     */
    @Test
    fun `the boundary never stamps a stop before the check-in`() = runTest {
        val evening = LocalDateTime.of(2026, 6, 15, 22, 0).atZone(zone).toInstant().toEpochMilli()
        val session = CheckInRepository(dao, FakeTimeSource(evening, today)).open()
        val east = SessionLifecycle(
            repository = repository,
            notifier = notifier,
            strings = StringResolver { "copy-$it" },
            alarms = alarms,
            zones = zones,
            timeSource = FakeTimeSource(boundary + 24 * 60 * 60 * 1000L, today.plusDays(1)),
            // The midnight ending 15 June here is 15:00 UTC, seven hours before the check-in.
            zone = { ZoneId.of("Asia/Tokyo") },
        )

        east.onDayBoundaryFired()

        val closed = dao.getSessionById(session.id)!!
        assertEquals(evening, closed.stoppedAt)
        assertEquals(0L, closed.duration)
    }

    @Test
    fun `arming records the zone the session began in`() = runTest {
        val session = repository.open()

        runner().arm(now)

        assertEquals(zone, zones.zoneOf(session.id))
    }

    /**
     * A restore carries the row and its recorded zone but no armed instant. A 23:00 check-in in
     * Tokyo is 07:00 the same date in Los Angeles, so LA's midnight would close it 17 hours on;
     * the recorded zone closes it at Tokyo's, one hour on.
     */
    @Test
    fun `a session restored further west closes at the midnight of the zone it began in`() = runTest {
        val tokyo = ZoneId.of("Asia/Tokyo")
        val checkIn = LocalDateTime.of(2026, 6, 15, 23, 0).atZone(tokyo).toInstant().toEpochMilli()
        val tokyoTime = FakeTimeSource(checkIn, today)
        val session = CheckInRepository(dao, tokyoTime).open()
        SessionLifecycle(
            repository = CheckInRepository(dao, tokyoTime),
            notifier = notifier,
            strings = StringResolver { "copy-$it" },
            alarms = FakeSessionAlarms(),
            zones = zones,
            timeSource = tokyoTime,
            zone = { tokyo },
        ).arm(checkIn)

        val restoredAt = checkIn + 3 * 24 * 60 * 60 * 1000L
        val laTime = FakeTimeSource(restoredAt, today.plusDays(3))
        val restored = SessionLifecycle(
            repository = CheckInRepository(dao, laTime),
            notifier = notifier,
            strings = StringResolver { "copy-$it" },
            alarms = alarms,
            zones = zones,
            timeSource = laTime,
            zone = { ZoneId.of("America/Los_Angeles") },
        )

        assertTrue(restored.ensureArmed(restoredAt))
        restored.onDayBoundaryFired()

        val tokyoMidnight = LocalDateTime.of(2026, 6, 16, 0, 0).atZone(tokyo).toInstant().toEpochMilli()
        val closed = dao.getSessionById(session.id)!!
        assertEquals(tokyoMidnight, closed.stoppedAt)
        assertEquals(60 * 60 * 1000L, closed.duration)
        assertEquals(null, zones.zoneOf(session.id))
    }

    /** A zone recorded for an earlier session says nothing about this one. */
    @Test
    fun `a zone recorded for another session is ignored`() = runTest {
        val session = repository.open()
        zones.record(session.id + 1, ZoneId.of("Asia/Tokyo"))

        runner().ensureArmed(now)

        assertEquals(boundary, alarms.lastDayBoundary)
    }

    @Test
    fun `closing clears the recorded zone`() = runTest {
        val session = repository.open()
        runner().arm(now)

        runner().close(session, ClosedBy.IN_APP)

        assertEquals(null, zones.zoneOf(session.id))
    }

    /** A boundary alarm that outlived its session must not close whatever opened after it. */
    @Test
    fun `a boundary with no open session closes nothing`() = runTest {
        val outcome = runner().onDayBoundaryFired()

        assertEquals(SessionLifecycle.Outcome.NoSession, outcome)
        assertTrue(dao.sessions.isEmpty())
    }

    // --- Closing ---

    /**
     * The boundary read the row as open, and another closer got there before its write. It wrote
     * nothing, so it must cancel nothing (the armed alarms may be a fresh session's) and must not
     * report Closed, which is what makes the receiver stop the service.
     */
    @Test
    fun `a boundary that finds its row already closed writes and cancels nothing`() = runTest {
        val session = repository.open()
        val racing = object : CheckInSessionDao by dao {
            override suspend fun getActiveSession(): CheckInSession? = dao.getActiveSession().also {
                // Another closer lands between this read and the boundary's write.
                dao.closeIfOpen(session.id, now, now - session.startedAt, ClosedBy.IN_APP)
            }
        }
        val runner = SessionLifecycle(
            repository = CheckInRepository(racing, time),
            notifier = notifier,
            strings = StringResolver { "copy-$it" },
            alarms = alarms,
            zones = zones,
            timeSource = time,
            zone = { zone },
        )
        val cancelsBefore = alarms.cancelCount

        val outcome = runner.onDayBoundaryFired()

        assertEquals(SessionLifecycle.Outcome.AlreadyClosed, outcome)
        assertEquals(cancelsBefore, alarms.cancelCount)
        assertEquals(ClosedBy.IN_APP, dao.getSessionById(session.id)!!.closedBy)
    }

    @Test
    fun `close writes the row and cancels both alarms`() = runTest {
        val session = repository.open()
        runner().arm(now)
        val cancelsBefore = alarms.cancelCount

        val closed = runner().close(session, ClosedBy.IN_APP)

        assertEquals(ClosedBy.IN_APP, closed!!.closedBy)
        assertEquals(cancelsBefore + 1, alarms.cancelCount)
    }

    @Test
    fun `a close of a session already closed cancels nothing`() = runTest {
        val session = repository.open()
        runner().close(session, ClosedBy.IN_APP)
        val cancelsBefore = alarms.cancelCount

        assertNull(runner().close(session, ClosedBy.IN_APP))
        assertEquals(cancelsBefore, alarms.cancelCount)
    }
}
