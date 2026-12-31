package com.checkin.app.notify.nudge

import androidx.core.app.NotificationCompat
import com.checkin.app.R
import com.checkin.app.data.HabitDraft
import com.checkin.app.data.local.Habit
import com.checkin.app.data.repository.HabitEdit
import com.checkin.app.notify.LaunchExtras
import com.checkin.app.notify.NotificationAction
import com.checkin.app.notify.StringResolver
import com.checkin.app.notify.notificationIdFor
import com.checkin.app.notify.nudge.NudgeVoice.Voice
import com.checkin.app.record.NudgeEventKind
import com.checkin.app.testing.FakeCheckInSessionDao
import com.checkin.app.testing.FakeHabitChannels
import com.checkin.app.testing.FakeHabitDao
import com.checkin.app.testing.FakeNotifier
import com.checkin.app.testing.FakeNudgeAlarms
import com.checkin.app.testing.FakeNudgeLog
import com.checkin.app.testing.FakeNudgeLog.Answer
import com.checkin.app.testing.FakeNudgeLog.Ring
import com.checkin.app.testing.FakeTimeSource
import com.checkin.app.testing.SEED_HABIT_ID
import com.checkin.app.testing.create
import com.checkin.app.testing.testCheckInRepository
import com.checkin.app.testing.testHabitRepository
import com.checkin.app.testing.testSettings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * The dispatcher's failure modes are silent: a ring recorded for a notification that never reached
 * the tray, or recorded against the wrong habit, moves or ends a ladder nobody heard, and a response
 * applied to the wrong day skips or delays a reminder it was never about. These pin that the ledger
 * records exactly what the platform took, for exactly the habit it was about, and that each habit's
 * day rings again, holds and stops as `NudgeDay` says.
 *
 * Copy resolution sits behind [StringResolver], which is what keeps the dispatcher reachable from a
 * JVM-only suite — a `Context` for `getString` would put it out of reach.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NudgeDispatcherTest {

    // The seed habit's chosen hour, local, on a day it has no session. Deliberately not the default,
    // so a dispatcher that ignored the stored time would fail here rather than pass by coincidence.
    private val chosenHour = 8
    private val today = LocalDate.of(2026, 6, 15)
    private val todayKey = today.toString()
    private val triggerHour = at(chosenHour)
    private val tomorrowsBand = at(chosenHour, date = today.plusDays(1))
    private val minute = 60_000L
    private val snooze = NudgeConfig.DEFAULT_SNOOZE_MINUTES * minute

    private val time = FakeTimeSource(triggerHour, today)
    private val notifier = FakeNotifier()
    private val log = FakeNudgeLog()
    private val dao = FakeCheckInSessionDao()
    private val habitDao = FakeHabitDao().apply { edit(SEED_HABIT_ID) { it.copy(reminderMinute = chosenHour * 60) } }
    private val reminderSettings = Reminders(habitDao)
    private val habits =
        testHabitRepository(habitDao, dao, time, settings = testSettings()) { "uuid-${habitDao.habits.size}" }
    private val alarms = FakeNudgeAlarms()
    private val channels = FakeHabitChannels()

    private val seed: Habit get() = habitDao.habits.first { it.id == SEED_HABIT_ID }
    private val seedReminderId get() = Nudge.NOT_CHECKED_IN.notificationIdFor(SEED_HABIT_ID)

    private fun dispatcher(
        clock: FakeTimeSource = time,
        nudgeLog: () -> NudgeLog = { log },
        strings: StringResolver = StringResolver { "copy-$it" },
    ): NudgeDispatcher = NudgeDispatcher(
        strings = strings,
        repository = testCheckInRepository(dao, clock),
        habits = habits,
        notifier = notifier,
        log = nudgeLog,
        timeSource = clock,
        earliestMinute = reminderSettings::earliest,
        alarms = alarms,
        channels = channels,
    )

    /** A dispatcher whose clock reads [hour]:[min] on [date]. */
    private fun dispatcherAt(hour: Int, min: Int = 0, date: LocalDate = today) =
        dispatcher(FakeTimeSource(at(hour, min, date), date))

    private fun at(hour: Int, minute: Int = 0, date: LocalDate = today): Long =
        date.atTime(hour, minute).atZone(ZoneOffset.UTC).toInstant().toEpochMilli()

    private suspend fun shownCount() = log.attemptsSince(0L).count { it.posted }

    private fun Ring.withoutWording() = copy(titleKey = null, bodyKey = null)

    private fun pool(voice: Voice) = NudgeCatalog.copyFor(Nudge.NOT_CHECKED_IN, voice)

    private suspend fun newHabit(name: String, hour: Int, minuteOfHour: Int = 0): Habit {
        val habit = (habits.create(name) as HabitEdit.Saved).habit
        reminderSettings.setReminderMinute(habit.id, hour * 60 + minuteOfHour)
        return habit
    }

    /** A posted ring of [habit]'s at [atMs], carrying wording keys as a real ring does. */
    private suspend fun rang(habit: Habit, atMs: Long, posted: Boolean = true) =
        log.record(habit.id, atMs, posted, "steady.t1", "steady.b1")

    @Test
    fun `an eligible nudge is posted and logged against its habit`() = runTest {
        val reminded = dispatcher().runOnce()

        assertEquals(listOf(SEED_HABIT_ID), reminded.map { it.id })
        assertEquals(1, notifier.shown.size)
        assertEquals(
            Ring(seed.id, triggerHour, posted = true),
            log.sends.single().withoutWording(),
        )
    }

    /**
     * POST_NOTIFICATIONS is revocable at any time. A refused ring is still recorded, flagged, because
     * a refusal ends the habit's ladder for the day: see the arm tests below.
     */
    @Test
    fun `a refused post is recorded as unposted`() = runTest {
        notifier.refuse = true

        val reminded = dispatcher().runOnce()

        assertTrue(reminded.isEmpty())
        assertEquals(0, shownCount())
        assertEquals(
            Ring(seed.id, triggerHour, posted = false),
            log.sends.single().withoutWording(),
        )
    }

    /**
     * Ineligibility is decided by the rules alone — there is no opt-out pref, since a habit's opt-out
     * is its channel and a blocked one is refused at [FakeNotifier] instead. The load-bearing
     * assertion is the log one: nothing due must record nothing, or the ladder moves on a ring that
     * never happened.
     */
    @Test
    fun `nothing is posted when no nudge is eligible`() = runTest {
        val reminded = dispatcherAt(chosenHour - 1).runOnce()

        assertTrue(reminded.isEmpty())
        assertTrue(notifier.shown.isEmpty())
        assertTrue(log.sends.isEmpty())
    }

    /**
     * A session still open from an earlier day is not evidence the user is present — it is one whose
     * day-boundary close was lost to a force stop or a package replace. Suppressing on it would let
     * such a session silence every reminder indefinitely — see [NudgeFacts.hasCheckedInToday].
     */
    @Test
    fun `an open session from an earlier day does not suppress`() = runTest {
        dao.seedOpen(dateKey = today.minusDays(1).toString(), startedAt = triggerHour - 24 * 60 * minute)

        assertEquals(1, dispatcher().runOnce().size)
    }

    /** The mirror image: a session opened today is a check-in, and that habit's day is done. */
    @Test
    fun `a session opened today suppresses`() = runTest {
        dao.seedOpen(dateKey = todayKey, startedAt = triggerHour)

        assertTrue(dispatcher().runOnce().isEmpty())
        assertEquals(0, shownCount())
    }

    /** Checking in to one habit says nothing about another, so it does not quieten its reminder. */
    @Test
    fun `a session for one habit does not suppress another's nudge`() = runTest {
        val gym = newHabit("Gym", chosenHour)
        dao.seedCompleted(todayKey, startedAt = triggerHour - minute, durationMs = 30_000L, habitId = SEED_HABIT_ID)

        assertEquals(listOf(gym.id), dispatcher().runOnce().map { it.id })
    }

    /** The spec is what reaches the tray; a wrong id, channel or habit is invisible until a device shows it. */
    @Test
    fun `the posted spec carries the habit's own id, channel and tap target`() = runTest {
        dispatcher().runOnce()

        val spec = notifier.shown.single()
        assertEquals(seedReminderId, spec.id)
        assertEquals(seed.channelId, spec.channelId)
        assertEquals(LaunchExtras.NUDGE_TAP, spec.launchExtra)
        assertEquals(seed.id, spec.launchHabitUuid)
    }

    /**
     * What makes a ring answerable from the shade: Check In is the tap's own intent, Snooze and Skip
     * today answer in the background, a dismissal snoozes, and the ring leaves the tray at midnight
     * carrying its day, so the dismissal that timeout sends can be told apart.
     */
    @Test
    fun `the posted spec carries the actions and a timeout to midnight`() = runTest {
        dispatcher().runOnce()

        val spec = notifier.shown.single()
        assertEquals(
            listOf(
                NotificationAction.SameAsTap(R.drawable.ic_stat_check_in, "copy-${R.string.check_in}"),
                NotificationAction.Respond(
                    R.drawable.ic_stat_check_in,
                    "copy-${R.string.nudge_action_snooze}",
                    NudgeResponse.SNOOZE,
                ),
                NotificationAction.Respond(
                    R.drawable.ic_stat_check_in,
                    "copy-${R.string.nudge_action_skip_today}",
                    NudgeResponse.SKIP,
                ),
            ),
            spec.actions,
        )
        assertEquals(at(0, date = today.plusDays(1)) - triggerHour, spec.timeoutAfterMs)
        assertEquals(todayKey, spec.responseDay)
        assertEquals(NotificationCompat.CATEGORY_REMINDER, spec.category)
        assertFalse(spec.silent)
    }

    /**
     * Every ring today reaches the facts, so a ladder left alone backs off: 10 minutes, then 20. A
     * swipe sends nothing, so it is the same as leaving the ring alone.
     */
    @Test
    fun `an ignored ladder backs off`() = runTest {
        dispatcher().runOnce()
        assertEquals(listOf(SEED_HABIT_ID), dispatcherAt(chosenHour, 10).runOnce().map { it.id })

        assertEquals(at(chosenHour, 30), alarms.armed.last())
        assertTrue(dispatcherAt(chosenHour, 20).runOnce().isEmpty())
        assertEquals(listOf(SEED_HABIT_ID), dispatcherAt(chosenHour, 30).runOnce().map { it.id })
        assertEquals(at(chosenHour + 1, 10), alarms.armed.last())
        assertTrue(log.responses.isEmpty())
    }

    /** A post to a channel not yet created is discarded, and recorded as a refusal; it is ensured first. */
    @Test
    fun `the habit's channel is ensured before posting to it`() = runTest {
        dispatcher().runOnce()

        assertEquals(listOf(listOf(seed)), channels.synced)
    }

    /**
     * The catalog is the only source of a reminder's wording, and the title names the habit, so a user
     * with two can tell which one it is about.
     */
    @Test
    fun `the posted copy is from the voice's registered pools, naming the habit`() = runTest {
        val copy = pool(Voice.NOT_STARTED)
        val titles = copy.titles.map { it.titleRes }.toSet()
        val strings = StringResolver { if (it in titles) "%1\$s: title" else "copy-$it" }

        dispatcher(strings = strings).runOnce()

        val spec = notifier.shown.single()
        assertEquals("Seed: title", spec.title)
        assertTrue(spec.body in copy.bodies.map { "copy-${it.bodyRes}" })
    }

    /** The voice is read from the habit's last session before today, and only picks the pool. */
    @Test
    fun `the voice follows the habit's last session`() = runTest {
        // Each step adds a later session, so the latest is the one given; the log is cleared so the
        // day's first ring is due again.
        suspend fun bodyKeyAfter(lastSessionDaysAgo: Long?): String {
            log.sends.clear()
            lastSessionDaysAgo?.let { dao.seedOpen(dateKey = today.minusDays(it).toString()) }
            dispatcher().runOnce()
            return log.sends.single().bodyKey!!
        }

        assertTrue(bodyKeyAfter(null).startsWith("not_started."))
        assertTrue(bodyKeyAfter(40).startsWith("returning."))
        assertTrue(bodyKeyAfter(3).startsWith("returning."))
        assertTrue(bodyKeyAfter(2).startsWith("steady."))
        assertTrue(bodyKeyAfter(1).startsWith("steady."))
    }

    /** One first ring a day for a pool's length of days carries every wording once, titles as bodies. */
    @Test
    fun `consecutive days rotate through the whole pool before repeating`() = runTest {
        val bodies = pool(Voice.NOT_STARTED).bodies.size
        repeat(bodies) { day ->
            dispatcherAt(chosenHour, date = today.plusDays(day.toLong())).runOnce()
        }

        val posted = log.sends.filter { it.posted }
        assertEquals(bodies, posted.size)
        assertEquals(bodies, posted.mapNotNull { it.bodyKey }.toSet().size)
        val titles = pool(Voice.NOT_STARTED).titles.size
        assertEquals(titles, posted.take(titles).mapNotNull { it.titleKey }.toSet().size)
    }

    /** Wording is never worth the reminder: a history that cannot be read still yields a post. */
    @Test
    fun `an unreadable wording history still posts`() = runTest {
        val blind = object : NudgeLog by log {
            override suspend fun shownSince(habitId: String, sinceMs: Long) = error("disk read")
        }

        assertEquals(listOf(SEED_HABIT_ID), dispatcher(nudgeLog = { blind }).runOnce().map { it.id })
        assertTrue(log.sends.single().bodyKey!!.startsWith("not_started."))
    }

    /** A wording nobody was shown has not been used, so a refusal does not push it to the back. */
    @Test
    fun `a refused post leaves its wording unused`() = runTest {
        val bodies = pool(Voice.NOT_STARTED).bodies
        bodies.dropLast(1).forEachIndexed { i, body ->
            log.record(
                seed.id,
                at(chosenHour, date = today.minusDays(20L - i)),
                true,
                null,
                body.key,
            )
        }
        log.record(
            seed.id,
            at(chosenHour, date = today.minusDays(1)),
            false,
            null,
            bodies.last().key,
        )

        dispatcher().runOnce()

        assertEquals(bodies.last().key, log.sends.last().bodyKey)
    }

    /** A habit still owed a name — an updated install not yet opened — is reminded as before the update. */
    @Test
    fun `an unnamed habit gets the unnamed title`() = runTest {
        val unnamed = FakeHabitDao(seedName = null).apply {
            edit(SEED_HABIT_ID) {
                it.copy(
                    reminderMinute =
                    chosenHour * 60,
                )
            }
        }
        val dispatcher = NudgeDispatcher(
            strings = StringResolver { "copy-$it" },
            repository = testCheckInRepository(dao, time),
            habits = testHabitRepository(unnamed, dao, time, settings = testSettings()),
            notifier = notifier,
            log = { log },
            timeSource = time,
            earliestMinute = reminderSettings::earliest,
            alarms = alarms,
            channels = channels,
        )

        dispatcher.runOnce()

        val unnamedTitles = pool(Voice.NOT_STARTED).titles.map { "copy-${it.unnamedTitleRes}" }
        assertTrue(notifier.shown.single().title in unnamedTitles)
    }

    /** Retiring clears a stale reminder; only that habit's, since another habit's is still true. */
    @Test
    fun `retire cancels only the habit's reminder id`() = runTest {
        dispatcher().retire("habit-2")

        assertEquals(Nudge.entries.map { it.notificationIdFor("habit-2") }, notifier.cancelled)
        assertTrue(seedReminderId !in notifier.cancelled)
    }

    /** The reminder time is read at every pass, so a change takes effect without rebuilding anything. */
    @Test
    fun `the facts follow the stored hour`() = runTest {
        reminderSettings.setReminderMinute(seed.id, (chosenHour + 1) * 60)

        assertTrue(dispatcher().runOnce().isEmpty())
    }

    /** Archived habits send no nudges: the dispatcher reads active habits and nothing else. */
    @Test
    fun `an archived habit is never reminded`() = runTest {
        val gym = newHabit("Gym", chosenHour)
        habits.archive(gym.id)
        dao.seedOpen(todayKey, startedAt = triggerHour, habitId = SEED_HABIT_ID)

        assertTrue(dispatcher().runOnce().isEmpty())
        assertTrue(log.sends.isEmpty())
    }

    /** A pass arms from the ledger and the record as they stand after it: a done day waits for tomorrow. */
    @Test
    fun `a pass arms tomorrow once every habit is done`() = runTest {
        dao.seedCompleted(todayKey, startedAt = triggerHour - 30 * minute, durationMs = 10 * minute)

        assertTrue(dispatcher().runOnce().isEmpty())
        assertEquals(listOf(tomorrowsBand), alarms.armed)
    }

    /** The shared alarm is armed for whichever ring is due soonest, a re-ring or another habit's first. */
    @Test
    fun `the alarm is armed for the soonest habit`() = runTest {
        newHabit("Gym", chosenHour, minuteOfHour = 5)

        dispatcher().runOnce()

        assertEquals(listOf(at(chosenHour, 5)), alarms.armed)
    }

    /**
     * A refused ring ends the habit's ladder: arming for it again would fire, be refused again, and
     * repeat into a channel the user has blocked.
     */
    @Test
    fun `a refused post arms tomorrow rather than now`() = runTest {
        notifier.refuse = true

        dispatcher().runOnce()

        assertEquals(listOf(tomorrowsBand), alarms.armed)
    }

    /**
     * A refusal recorded by an earlier process is still a refusal: were only posts recorded, every
     * process start would read the band as unrung and wake the device for a pass into a blocked channel.
     */
    @Test
    fun `rearm does not retry a nudge whose post was refused`() = runTest {
        rang(seed, triggerHour, posted = false)

        dispatcher(FakeTimeSource(triggerHour + 10 * minute, today)).rearm()

        assertEquals(listOf(tomorrowsBand), alarms.armed)
    }

    /**
     * A pass that throws before recording leaves its ring due. Arming for now would refire into the
     * same failure at the alarm's minimum futurity; it is put off one snooze length instead.
     */
    @Test
    fun `a pass that throws arms one snooze length later`() = runTest {
        val throwing = object : NudgeLog by log {
            override suspend fun ring(
                habitId: String,
                day: String,
                step: Int,
                atMillis: Long,
                posted: Boolean,
                titleKey: String?,
                bodyKey: String?,
            ) = error("disk full")
        }

        assertTrue(dispatcher(nudgeLog = { throwing }).runOnce().isEmpty())
        assertEquals(listOf(triggerHour + snooze), alarms.armed)
    }

    /**
     * The day, the ledger's start and the record's key all come from the one clock read. Read
     * separately, a pass in the last millisecond of the day could take the date from after midnight:
     * tomorrow's empty ledger and rows against today's band, so a skipped or done habit would ring.
     */
    @Test
    fun `a pass straddling midnight reads one day`() = runTest {
        val lastMillisecond = at(0, date = today.plusDays(1)) - 1
        val straddling = FakeTimeSource(lastMillisecond, today.plusDays(1))
        rang(seed, at(20))
        log.recordResponse(seed.id, NudgeResponse.SKIP, at(20, 1))
        val gym = newHabit("Gym", chosenHour)
        dao.seedCompleted(todayKey, startedAt = at(21), durationMs = 10 * minute, habitId = gym.id)

        assertTrue(dispatcher(straddling).runOnce().isEmpty())
    }

    /** A check-in ends the habit's day, so the alarm goes to tomorrow rather than waking for nothing. */
    @Test
    fun `rearm after a check-in arms tomorrow's band`() = runTest {
        dao.seedOpen(dateKey = todayKey, startedAt = triggerHour)

        dispatcher().rearm()

        assertEquals(listOf(tomorrowsBand), alarms.armed)
    }

    /** Reminders are chosen to the minute: a pass before it posts nothing, and the alarm is armed on it. */
    @Test
    fun `a reminder off the hour is due on its minute, not its hour`() = runTest {
        reminderSettings.setReminderMinute(seed.id, chosenHour * 60 + 40)

        assertTrue(dispatcherAt(chosenHour, 39).runOnce().isEmpty())
        assertEquals(listOf(at(chosenHour, 40)), alarms.armed)
        assertEquals(listOf(SEED_HABIT_ID), dispatcherAt(chosenHour, 40).runOnce().map { it.id })
    }

    /** Arming reads the stored time under the lock, so a new time is armed for, not the old one. */
    @Test
    fun `rearm arms for the time stored before it`() = runTest {
        reminderSettings.setReminderMinute(seed.id, (chosenHour + 3) * 60)

        dispatcherAt(chosenHour - 2).rearm()

        assertEquals(listOf(at(chosenHour + 3)), alarms.armed)
    }

    /**
     * A ledger that cannot be read must not end the chain: the fallback is armed — the earliest band
     * any habit could have, which knows nothing of the day's rings but keeps the alarm alive.
     */
    @Test
    fun `an unreadable ledger still arms the fallback`() = runTest {
        val broken =
            dispatcher(clock = FakeTimeSource(at(chosenHour - 2), today), nudgeLog = {
                error("database will not open")
            })

        assertTrue(broken.runOnce().isEmpty())
        broken.rearm()

        assertEquals(listOf(at(chosenHour), at(chosenHour)), alarms.armed)
    }

    /** A refused arm is absorbed, so it cannot take the pass — or its caller — down with it. */
    @Test
    fun `a throwing arm does not fail the pass`() = runTest {
        alarms.throwOnArm = true

        assertEquals(1, dispatcher().runOnce().size)
    }

    // --- the ladder ---

    @Test
    fun `a pass before the next slot rings nothing`() = runTest {
        dispatcher().runOnce()

        assertTrue(dispatcherAt(chosenHour, 9).runOnce().isEmpty())
        assertEquals(1, notifier.shown.size)
        assertEquals(at(chosenHour, 10), alarms.armed.last())
    }

    /** One wording a day: every re-ring repeats the first ring's title and body, under the same id. */
    @Test
    fun `a pass at the next slot rings again in place with the same wording`() = runTest {
        dispatcher().runOnce()

        assertEquals(listOf(SEED_HABIT_ID), dispatcherAt(chosenHour, 10).runOnce().map { it.id })

        val (first, again) = notifier.shown
        assertEquals(first.id, again.id)
        assertEquals(first.title, again.title)
        assertEquals(first.body, again.body)
        val (firstRow, againRow) = log.sends
        assertEquals(firstRow.titleKey to firstRow.bodyKey, againRow.titleKey to againRow.bodyKey)
        assertEquals(at(chosenHour, 10), againRow.atMillis)
    }

    @Test
    fun `after a ring the alarm is armed one snooze length later`() = runTest {
        dispatcher().runOnce()

        assertEquals(listOf(triggerHour + snooze), alarms.armed)
    }

    @Test
    fun `a snooze moves the next ring to one interval after it`() = runTest {
        rang(seed, triggerHour)

        dispatcherAt(chosenHour, 5).respond(seed.id, NudgeResponse.SNOOZE.eventKind, todayKey, null)

        assertEquals(listOf(at(chosenHour, 15)), alarms.armed)
        assertTrue(dispatcherAt(chosenHour, 10).runOnce().isEmpty())
        assertEquals(listOf(SEED_HABIT_ID), dispatcherAt(chosenHour, 15).runOnce().map { it.id })
    }

    @Test
    fun `a skip silences the habit until tomorrow's band`() = runTest {
        rang(seed, triggerHour)

        dispatcherAt(chosenHour, 5).respond(seed.id, NudgeResponse.SKIP.eventKind, todayKey, null)

        assertEquals(listOf(tomorrowsBand), alarms.armed)
        assertTrue(dispatcherAt(chosenHour + 3).runOnce().isEmpty())
        assertEquals(
            listOf(Answer(seed.id, NudgeResponse.SKIP.eventKind.key, at(chosenHour, 5))),
            log.responses,
        )
    }

    /**
     * A ring's actions carry the day they were posted on, so an answer to a ring still showing from an earlier day is
     * told apart; applied today, it would skip or move a ladder it was never about. The reminder it came from is still
     * cleared, so a button pressed on one left showing past a zone or clock change does something visible.
     */
    @Test
    fun `a response stamped for an earlier day is dropped but clears its reminder`() = runTest {
        dispatcher().respond(seed.id, NudgeResponse.SKIP.eventKind, today.minusDays(1).toString(), null)

        assertTrue(log.responses.isEmpty())
        assertEquals(listOf(seedReminderId), notifier.cancelled)
        assertTrue(alarms.armed.isEmpty())
    }

    /**
     * A ring posted just after midnight, then a westward zone change, carries tomorrow's day while
     * today's ledger already counts it; dropping its Skip today would leave the ladder ringing.
     */
    @Test
    fun `a response stamped for a later day counts as todays`() = runTest {
        rang(seed, triggerHour)

        dispatcherAt(chosenHour, 5).respond(seed.id, NudgeResponse.SKIP.eventKind, today.plusDays(1).toString(), null)

        assertEquals(
            listOf(Answer(seed.id, NudgeResponse.SKIP.eventKind.key, at(chosenHour, 5))),
            log.responses,
        )
        assertEquals(listOf(tomorrowsBand), alarms.armed)
    }

    /**
     * A check-in retires its habit's reminder outside the pass lock, so a pass that read the day
     * before the row existed can post the ring after that retire. The writer's re-arm runs after the
     * pass and must clear it, or a tap on it runs the gate for nothing.
     */
    @Test
    fun `a rearm clears the reminder of a habit checked into today`() = runTest {
        val gym = newHabit("Gym", chosenHour)
        dao.seedOpen(dateKey = todayKey, startedAt = triggerHour)

        dispatcher().rearm()

        assertEquals(listOf(seedReminderId), notifier.cancelled)
        assertTrue(Nudge.NOT_CHECKED_IN.notificationIdFor(gym.id) !in notifier.cancelled)
    }

    /** A write that fails must leave the reminder posted rather than clear a ring whose answer was lost. */
    @Test
    fun `a response cancels the notification only after it is recorded`() = runTest {
        val cancelledAtRecord = mutableListOf<List<Int>>()
        val watching = object : NudgeLog by log {
            override suspend fun answer(
                habitId: String,
                day: String,
                step: Int?,
                kind: NudgeEventKind,
                atMillis: Long,
            ) {
                cancelledAtRecord += notifier.cancelled.toList()
                log.answer(habitId, day, step, kind, atMillis)
            }
        }

        dispatcher(nudgeLog = { watching }).respond(seed.id, NudgeResponse.SNOOZE.eventKind, todayKey, null)

        assertEquals(listOf(emptyList<Int>()), cancelledAtRecord)
        assertEquals(listOf(seedReminderId), notifier.cancelled)
    }

    @Test
    fun `a response for an archived habit records nothing`() = runTest {
        val gym = newHabit("Gym", chosenHour)
        habits.archive(gym.id)

        dispatcher().respond(gym.id, NudgeResponse.SNOOZE.eventKind, todayKey, null)

        assertTrue(log.responses.isEmpty())
        assertTrue(notifier.cancelled.isEmpty())
    }

    /** The tap path: no day, since a tap is always about today; it counts as a snooze. */
    @Test
    fun `tapped records a snooze retires and rearms`() = runTest {
        rang(seed, triggerHour)

        dispatcherAt(chosenHour, 5).respond(seed.id, NudgeResponse.SNOOZE.eventKind, null, null)

        assertEquals(listOf(Answer(seed.id, NudgeResponse.SNOOZE.eventKind.key, at(chosenHour, 5))), log.responses)
        assertEquals(listOf(seedReminderId), notifier.cancelled)
        assertEquals(listOf(at(chosenHour, 15)), alarms.armed)
    }

    /** The hold is on re-rings only: a habit that has not rung today still gets its first ring. */
    @Test
    fun `the first ring still rings while another habit's session is open today`() = runTest {
        val gym = newHabit("Gym", chosenHour - 1)
        dao.seedOpen(todayKey, startedAt = triggerHour - 30 * minute, habitId = gym.id)

        assertEquals(listOf(SEED_HABIT_ID), dispatcher().runOnce().map { it.id })
    }

    @Test
    fun `re-rings are held while another habit's session is open today`() = runTest {
        val gym = newHabit("Gym", chosenHour + 1)
        rang(seed, triggerHour)
        dao.seedOpen(todayKey, startedAt = at(chosenHour, 2), habitId = gym.id)

        assertTrue(dispatcherAt(chosenHour, 30).runOnce().isEmpty())
        // Held arms nothing today: the other habit's check-out re-arms.
        assertEquals(listOf(tomorrowsBand), alarms.armed)
    }

    @Test
    fun `the ladder resumes one interval after the other habit's check-out`() = runTest {
        val gym = newHabit("Gym", chosenHour - 1)
        rang(seed, triggerHour)
        dao.seedCompleted(todayKey, startedAt = at(chosenHour, 2), durationMs = 18 * minute, habitId = gym.id)

        dispatcherAt(chosenHour, 25).rearm()

        assertEquals(listOf(at(chosenHour, 30)), alarms.armed)
        assertEquals(listOf(SEED_HABIT_ID), dispatcherAt(chosenHour, 30).runOnce().map { it.id })
    }

    /** A session left open from an earlier day is a lost day-boundary close, so it holds nothing today. */
    @Test
    fun `an earlier day's open session holds nothing`() = runTest {
        val gym = newHabit("Gym", chosenHour - 1)
        rang(seed, triggerHour)
        dao.seedOpen(today.minusDays(1).toString(), startedAt = triggerHour - 20 * 60 * minute, habitId = gym.id)

        assertTrue(SEED_HABIT_ID in dispatcherAt(chosenHour, 10).runOnce().map { it.id })
    }

    @Test
    fun `a refused re-ring ends only that habit's ladder`() = runTest {
        val gym = newHabit("Gym", chosenHour)
        rang(seed, triggerHour)
        rang(gym, triggerHour)
        rang(seed, at(chosenHour, 10), posted = false)

        assertEquals(listOf(gym.id), dispatcherAt(chosenHour, 10).runOnce().map { it.id })
        // Gym's second ring left alone doubles its gap to 20 minutes.
        assertEquals(listOf(at(chosenHour, 30)), alarms.armed)
    }

    /** No gap between habits: two habits at one minute both ring in the same pass. */
    @Test
    fun `two habits due at the same minute both ring in one pass`() = runTest {
        val gym = newHabit("Gym", chosenHour)

        assertEquals(listOf(SEED_HABIT_ID, gym.id), dispatcher().runOnce().map { it.id })
    }

    /** One habit's failure costs only its own ring, or a habit that keeps failing starves the rest. */
    @Test
    fun `a habit whose ring fails does not hold back the habits after it`() = runTest {
        val gym = newHabit("Gym", chosenHour)
        log.failingRecords += seed.id

        assertEquals(listOf(gym.id), dispatcher().runOnce().map { it.id })
        assertEquals(listOf(gym.id), log.sends.map { it.habitId })
    }

    @Test
    fun `each habit's snooze length sets its own ladder`() = runTest {
        val gym = newHabit("Gym", chosenHour)
        reminderSettings.setSnoozeMinutes(seed.id, 45)
        dispatcher().runOnce()

        assertEquals(listOf(gym.id), dispatcherAt(chosenHour, 10).runOnce().map { it.id })
        assertEquals(at(chosenHour, 30), alarms.armed.last())
        assertEquals(listOf(gym.id), dispatcherAt(chosenHour, 30).runOnce().map { it.id })
        assertEquals(listOf(SEED_HABIT_ID), dispatcherAt(chosenHour, 45).runOnce().map { it.id })
    }

    @Test
    fun `the ladder ends at midnight`() = runTest {
        reminderSettings.setReminderMinute(seed.id, 21 * 60)
        rang(seed, at(23, 55))

        assertTrue(dispatcherAt(23, 59).runOnce().isEmpty())
        assertEquals(listOf(at(21, date = today.plusDays(1))), alarms.armed)
    }

    @Test
    fun `a habit saved past its minute posts nothing, clears its reminder and arms tomorrow`() = runTest {
        rang(seed, at(chosenHour))
        habitDao.edit(SEED_HABIT_ID) { it.copy(updatedAt = at(chosenHour, 30)) }

        assertEquals(emptyList<Habit>(), dispatcherAt(chosenHour + 2).runOnce())

        assertEquals(1, shownCount())
        assertTrue(seedReminderId in notifier.cancelled)
        assertEquals(tomorrowsBand, alarms.armed.last())
    }

    /** Skipped on another device, the ring is in the record while this device's reminder still shows. */
    @Test
    fun `a rearm clears the reminder of a habit skipped elsewhere`() = runTest {
        rang(seed, triggerHour)
        log.recordResponse(seed.id, NudgeResponse.SKIP, at(chosenHour, 5))

        dispatcherAt(chosenHour, 6).rearm()

        assertEquals(listOf(seedReminderId), notifier.cancelled)
        assertEquals(listOf(tomorrowsBand), alarms.armed)
    }

    @Test
    fun `a habit created past its minute first rings tomorrow`() = runTest {
        val late = FakeTimeSource(at(chosenHour + 5), today)
        val created = testHabitRepository(habitDao, dao, late, settings = testSettings()) { "late" }
            .create(HabitDraft("Gym", chosenHour * 60 + 5, 10)) as HabitEdit.Saved

        assertFalse(created.habit in dispatcherAt(chosenHour + 6).runOnce())
        assertTrue(created.habit in dispatcherAt(chosenHour + 1, date = today.plusDays(1)).runOnce())
    }

    @Test
    fun `a habit restored past its minute first rings tomorrow`() = runTest {
        val gym = newHabit("Gym", chosenHour, 5)
        val late = FakeTimeSource(at(chosenHour + 5), today)
        val lateHabits = testHabitRepository(habitDao, dao, late, settings = testSettings()) { "unused" }
        lateHabits.archive(gym.id)
        lateHabits.restore(gym.id)

        assertFalse(dispatcherAt(chosenHour + 6).runOnce().any { it.id == gym.id })
        assertTrue(dispatcherAt(chosenHour + 1, date = today.plusDays(1)).runOnce().any { it.id == gym.id })
    }

    /** Each habit's reminder columns, set straight on the table as a test's setup. */
    private class Reminders(private val dao: FakeHabitDao) {
        /** Dated long before the day, so the minute is in force whatever the clock reads. */
        fun setReminderMinute(id: String, minute: Int) =
            dao.edit(id) { it.copy(reminderMinute = minute, updatedAt = 0L) }

        fun setSnoozeMinutes(id: String, minutes: Int) = dao.edit(id) { it.copy(snoozeMinutes = minutes) }

        fun earliest(): Int = dao.activeHabits().minOf { it.reminderMinute }
    }
}
