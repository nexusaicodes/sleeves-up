package com.checkin.app.notify.nudge

import androidx.core.app.NotificationCompat
import com.checkin.app.R
import com.checkin.app.data.local.Habit
import com.checkin.app.data.repository.CheckInRepository
import com.checkin.app.data.repository.HabitRepository
import com.checkin.app.notify.HabitChannels
import com.checkin.app.notify.LaunchExtras
import com.checkin.app.notify.NotificationAction
import com.checkin.app.notify.NotificationSpec
import com.checkin.app.notify.Notifier
import com.checkin.app.notify.StringResolver
import com.checkin.app.notify.notificationIdFor
import com.checkin.app.notify.nudge.ledger.NudgeSendLog
import com.checkin.app.notify.nudge.ledger.NudgeSending
import com.checkin.app.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.toKotlinLocalDate
import kotlinx.datetime.toKotlinTimeZone
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Gathers each active habit's [NudgeFacts], asks [NudgeEligibility] which rings are due, and posts
 * them. Callers outside the nudge layer reach it through [GuardedNudges], which never throws and
 * falls back to a fixed alarm when this cannot be built.
 *
 * [runOnce] is the only way a reminder is ever posted — there is no bypass and no forced send, so
 * what a device shows is whatever the rules produce. Each habit's day is a ladder (see [NudgeDay]):
 * a first ring at its minute, then one every snooze length, until a check-in, Skip today, a refused
 * ring or midnight. Every ring of a day carries the first ring's wording and replaces it in place.
 *
 * Every read here is a read-only observation of tracking state — this layer never writes to the
 * sessions table, and the decision itself stays in the pure rules. Archived habits are never read:
 * the habits asked about are the active ones, which is the whole of "an archived habit sends no
 * nudges". The one record read spanning habits, [CheckInRepository.sessionsOn], answers which habits
 * are done today and whether another habit's open session holds the re-rings; it is never displayed.
 *
 * It also implements [PostedNudges], because retiring a posted reminder is cancelling notification
 * ids this class already owns; a second holder of the [Notifier] and of `Nudge.entries` would be free
 * to disagree with `runOnce` about which ids exist.
 *
 * Nine constructor parameters, each a separate seam a test stands up on its own; bundling them into
 * a holder to pass the count would hide which of them a test is faking without removing any.
 */
@Suppress("LongParameterList")
class NudgeDispatcher(
    private val strings: StringResolver,
    private val repository: CheckInRepository,
    private val habits: HabitRepository,
    private val notifier: Notifier,
    /**
     * A provider, not the ledger: [retire] is a notification-only path called from both check-in
     * writers, and constructing this class must not build a database it will never read.
     */
    private val sendLog: () -> NudgeSendLog,
    private val timeSource: TimeSource,
    private val reminderSettings: ReminderSettings,
    private val alarms: NudgeAlarms,
    private val channels: HabitChannels,
) : PostedNudges {

    companion object {
        private val dateFormatter = DateTimeFormatter.ISO_LOCAL_DATE
    }

    /** One habit as a pass sees it, with the keys its first ring today carried, if it has rung. */
    private data class HabitState(val habit: Habit, val facts: NudgeFacts, val todaysWording: RingWording?)

    /** Every active habit's state, and the zone and day they were read in, from one clock read. */
    private data class Day(val zone: ZoneId, val today: LocalDate, val states: List<HabitState>)

    /**
     * One pass, response or arm at a time. A pass reads the day's rings and then records one, and
     * several triggers reach it — the checkpoint alarm, the hourly worker pass, a response and a tap
     * — so unserialised two passes both read the same last ring and both ring again, or a pass arms
     * from a ledger a response is about to change.
     */
    private val passLock = Mutex()

    /**
     * Runs one pass and arms the alarm for the next one. Returns the habits rung.
     *
     * Arms in a `finally`, so a pass that throws still schedules the next one — without that, one
     * bad pass would end the chain for good. The arm re-reads the ledger rather than adjusting the
     * facts by hand, so what it arms for is exactly what the next pass will see: a refused ring is
     * recorded and so ends the habit's ladder until tomorrow, a posted one moves its next ring one
     * snooze length on, and a pass that threw before recording anything leaves its ring due, which
     * [NudgeEligibility.nextRingAt] puts off one snooze length rather than re-firing at once.
     *
     * Never throws except to cancel: every caller is a background path with nothing above it to
     * report to, and the arm below has already run.
     */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    suspend fun runOnce(): List<Habit> = passLock.withLock {
        val day = readDay() ?: run {
            armFallback()
            return@withLock emptyList()
        }
        val rung = mutableListOf<Habit>()
        try {
            val zone = day.zone.toKotlinTimeZone()
            for (state in day.states) {
                val ring = NudgeEligibility.ringNow(state.facts, zone) ?: continue
                if (ringAlone(state, ring, day)) rung += state.habit
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Absorbed: the arm below runs regardless, so a thrown pass costs this pass's rings and
            // nothing after it. There is nowhere to report it to and nothing that would read it.
            // A single habit's failure is absorbed in ringAlone and costs only that habit's ring.
        } finally {
            armFromLedger()
        }
        rung
    }

    /**
     * Arms the alarm for [NudgeEligibility.nextRingAcross] without running a pass — for every site
     * that has just lost or moved the alarm: process start (which every boot, force stop and update
     * goes through), a new or changed reminder time or snooze length, every change to the habits
     * table, and every check-in and check-out. Serialised with [runOnce] on the same lock, so the
     * reads, the decision and the arm are one step: a choice stored before this is called cannot be
     * overwritten by an arm derived from the value it replaced.
     *
     * A ring already due when the alarm was lost is put off one snooze length rather than rung at
     * once: these sites are usually the user opening the app or changing a time, and a "you haven't
     * checked in" posted seconds later over that screen is noise. Never throws except to cancel — a
     * failed read arms the plain fallback, and a cancelled one arms nothing, leaving the alarm already
     * set in place rather than replacing it with one that knows less.
     */
    suspend fun rearm() = passLock.withLock { armFromLedger() }

    /**
     * Records [response] to [habitUuid]'s reminder, then clears the reminder and re-arms from the
     * ledger as it now stands. [day] is the `yyyy-MM-dd` of the ring answered, or null for a tap,
     * which is always about today. An answer to an earlier day's ring records nothing, since applying
     * it today would skip or move a ladder it was never about, but still clears that reminder, which
     * is still showing after a zone or clock change: its buttons must not look dead. That cannot clear
     * today's ring, since a re-ring replaces the entry with intents carrying today's day, and the
     * timeout's delete intent arrives at midnight, before any band opens. A ring dated after today
     * (posted before a westward zone change across midnight) is answered as today's: it rang before
     * now, so the ledger, which reads rings by instant, already counts it in today's ladder, and
     * dropping the answer would leave that ladder ringing after a Skip today. A habit no longer
     * active records nothing.
     *
     * The record comes first, so a failure to write leaves the reminder posted and the arm untouched
     * rather than clearing a ring whose answer was lost. Throws on a failed read or write; callers go
     * through [GuardedNudges.respond].
     */
    suspend fun respond(habitUuid: String, response: NudgeResponse, day: String?) = passLock.withLock {
        val now = timeSource.nowMillis()
        val todayKey = Instant.ofEpochMilli(now).atZone(timeSource.zone()).toLocalDate().format(dateFormatter)
        val habit = habits.activeHabits().firstOrNull { it.uuid == habitUuid } ?: return@withLock
        // ISO dates order as strings.
        if (day != null && day < todayKey) {
            retire(habit.id)
            return@withLock
        }
        sendLog().recordResponse(habitUuid, response, now)
        retire(habit.id)
        armFromLedger()
    }

    /**
     * Cancels [habitId]'s reminder: a reminder asking for a check-in is stale the moment that habit
     * gets one, and an answered one has done its job.
     */
    override fun retire(habitId: Long) {
        Nudge.entries.forEach { notifier.cancel(it.notificationIdFor(habitId)) }
    }

    /**
     * [ring], with a failure costing only this habit's ring: another habit's ring never holds this
     * one back, so one habit that keeps failing (a bad format string, a locked ledger) must not starve
     * every habit after it in id order, pass after pass.
     */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun ringAlone(state: HabitState, ring: NudgeDay.Ring, day: Day): Boolean = try {
        ring(state, ring, day)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    /**
     * Posts [ring] for the habit in [state] — the first ring with a fresh wording in the voice its
     * record calls for, or a re-ring repeating the first ring's wording — records it, and reports
     * whether it reached the tray. A re-ring is posted under the same id, replacing the last and
     * alerting again. Every ring carries Check In (the tap's own intent), Snooze and Skip today, a
     * delete intent that snoozes, and a timeout at [day]'s midnight.
     */
    private suspend fun ring(state: HabitState, ring: NudgeDay.Ring, day: Day): Boolean {
        val habit = state.habit
        val today = day.today
        val nowMillis = state.facts.nowMillis
        val nudge = Nudge.NOT_CHECKED_IN
        val copy = NudgeCatalog.copyFor(nudge, voiceOf(habit, today))
        val (title, body) = NudgeVoice.word(
            habitUuid = habit.uuid,
            day = today.toKotlinLocalDate(),
            titles = copy.titles,
            bodies = copy.bodies,
            history = shownWording(habit.uuid, nowMillis),
            todays = state.todaysWording.takeIf { ring == NudgeDay.Ring.AGAIN },
        )
        // A post to a channel that does not exist is discarded — and recorded below as a refusal,
        // ending the habit's ladder for the day. The channels are reconciled off the habits table,
        // but on a process this alarm just started that collector may not have run yet.
        runCatching { channels.ensure(habit) }
        val name = habit.name
        val midnight = today.plusDays(1).atStartOfDay(day.zone).toInstant().toEpochMilli()
        val posted = notifier.show(
            NotificationSpec(
                id = nudge.notificationIdFor(habit.id),
                channelId = habit.channelId,
                title = name?.let { strings.format(title.titleRes, it) } ?: strings.get(title.unnamedTitleRes),
                body = strings.get(body.bodyRes),
                launchExtra = LaunchExtras.NUDGE_TAP,
                launchHabitUuid = habit.uuid,
                actions = listOf(
                    // The tap itself: the gate for this habit, and a snooze should it be abandoned.
                    NotificationAction.SameAsTap(R.drawable.ic_stat_check_in, strings.get(R.string.check_in)),
                    NotificationAction.Respond(
                        R.drawable.ic_stat_check_in,
                        strings.get(R.string.nudge_action_snooze),
                        NudgeResponse.SNOOZE,
                    ),
                    NotificationAction.Respond(
                        R.drawable.ic_stat_check_in,
                        strings.get(R.string.nudge_action_skip_today),
                        NudgeResponse.SKIP,
                    ),
                ),
                // A swipe or Clear all is a snooze: dismissing a reminder is not settling its day.
                deleteResponse = NudgeResponse.SNOOZE,
                // Past midnight the reminder asks about a day that is over.
                timeoutAfterMs = midnight - nowMillis,
                responseDay = today.format(dateFormatter),
                // Lets Do Not Disturb's "Reminders" exception through, as the user set it.
                category = NotificationCompat.CATEGORY_REMINDER,
            ),
        )
        // Notifications can be refused (permission revoked, notifications off, the habit's channel or
        // their group blocked). The ring is recorded either way, flagged, so a refusal ends the
        // habit's ladder for the day rather than re-ringing into a channel that refuses it.
        sendLog().record(habit.uuid, nudge, nowMillis, posted, title.key, body.key)
        return posted
    }

    /**
     * The voice for [habit]'s reminder on [today]. A failed read falls back to the steady voice: the
     * wording is never worth the reminder itself. A session today makes the habit done, so the voice
     * cannot change between a day's rings.
     */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun voiceOf(habit: Habit, today: LocalDate): NudgeVoice.Voice = try {
        NudgeVoice.voiceFor(
            repository.lastSessionDayBefore(habit.id, today)?.toKotlinLocalDate(),
            today.toKotlinLocalDate(),
        )
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        NudgeVoice.Voice.STEADY
    }

    /**
     * When each wording [habitUuid]'s reminders carried was last shown, within
     * [NudgeVoice.HISTORY_MS]. Title and body keys share one map, since no key is both. A failed read
     * is an empty history, which still yields a seeded pick.
     */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun shownWording(habitUuid: String, nowMillis: Long): Map<String, Long> = try {
        sendLog().shownSince(habitUuid, nowMillis - NudgeVoice.HISTORY_MS)
            .flatMap { row -> listOfNotNull(row.titleKey, row.bodyKey).map { it to row.atMillis } }
            .groupingBy { it.first }
            .fold(Long.MIN_VALUE) { latest, (_, at) -> maxOf(latest, at) }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyMap()
    }

    /**
     * Must be called holding [passLock]. Reads afresh, so it sees whatever was just recorded.
     *
     * Also clears the reminder of every habit checked into today. A check-in retires its habit's
     * reminder outside the lock, so a pass that read the day before the row was written can post that
     * ring after the retire; the writer's re-arm waits for that pass to end and clears it here.
     */
    private suspend fun armFromLedger() {
        val day = readDay()
        day?.states?.forEach { if (it.facts.hasCheckedInToday) runCatching { retire(it.habit.id) } }
        if (day == null) {
            armFallback()
            return
        }
        // Null only with no active habit, which has nothing to remind: the habits collector re-arms
        // when one is added or restored.
        val at = NudgeEligibility.nextRingAcross(day.states.map { it.facts }, day.zone.toKotlinTimeZone())
        if (at != null) runCatching { alarms.arm(at) }
    }

    private fun armFallback() {
        runCatching { alarms.armFallback(timeSource.nowMillis(), timeSource.zone(), reminderSettings) }
    }

    /** Every active habit's state, or null when they cannot be read. Cancellation propagates. */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun readDay(): Day? = try {
        buildDay()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private suspend fun buildDay(): Day {
        val now = timeSource.nowMillis()
        val zone = timeSource.zone()
        // The day, the ledger's start and the record's key from the one clock read: a second read for
        // the date can land past midnight while `now` did not, reading tomorrow's empty ledger and
        // rows against today's band.
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val startOfDay = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val log = sendLog()
        // One read of each table answers every habit, so none can disagree about where the day
        // started. A row whose key is no longer a nudge is not a ring.
        val rings = log.attemptsSince(startOfDay).filter {
            Nudge.fromStoredKey(it.key) != null
        }.groupBy { it.habitUuid }
        val responses = log.responsesSince(startOfDay).groupBy { it.habitUuid }
        // Today's rows, every habit's, and deliberately not `getActiveSession()`: a session still
        // open from an earlier day is a lost day-boundary close, not a user who is present, so it
        // neither marks a habit done nor holds another's re-rings.
        val rows = repository.sessionsOn(today)
        val open = rows.firstOrNull { it.stoppedAt == null }
        val lastCheckOut = rows.mapNotNull { it.stoppedAt }.maxOrNull()

        val states = habits.activeHabits().map { habit ->
            val own = rings[habit.uuid].orEmpty()
            val answers = responses[habit.uuid].orEmpty()
            fun latest(response: NudgeResponse) =
                answers.filter { NudgeResponse.fromKey(it.key) == response }.maxOfOrNull { it.atMillis }
            HabitState(
                habit = habit,
                facts = NudgeFacts(
                    nowMillis = now,
                    reminderMinute = reminderSettings.reminderMinute(habit.uuid),
                    snoozeMinutes = reminderSettings.snoozeMinutes(habit.uuid),
                    hasCheckedInToday = rows.any { it.habitId == habit.id },
                    skippedToday = latest(NudgeResponse.SKIP) != null,
                    refusedToday = own.any { !it.posted },
                    lastRingAtMs = own.maxOfOrNull { it.atMillis },
                    lastSnoozeAtMs = latest(NudgeResponse.SNOOZE),
                    heldByOtherSession = open != null && open.habitId != habit.id,
                    lastCheckOutTodayMs = lastCheckOut,
                ),
                todaysWording = own.firstNotNullOfOrNull { it.wording() },
            )
        }
        return Day(zone, today, states)
    }

    private fun NudgeSending.wording(): RingWording? {
        val title = titleKey ?: return null
        val body = bodyKey ?: return null
        return RingWording(title, body)
    }
}
