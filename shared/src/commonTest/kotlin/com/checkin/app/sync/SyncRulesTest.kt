package com.checkin.app.sync

import com.checkin.app.record.ChangeSet
import com.checkin.app.record.HabitStatus
import com.checkin.app.record.RecordCodec
import com.checkin.app.record.RecordFixtures.HABIT_1
import com.checkin.app.record.RecordFixtures.HABIT_2
import com.checkin.app.record.RecordFixtures.HABIT_3
import com.checkin.app.record.RecordFixtures.T0
import com.checkin.app.record.RecordFixtures.event
import com.checkin.app.record.RecordFixtures.habit
import com.checkin.app.record.RecordFixtures.id
import com.checkin.app.record.RecordFixtures.nudge
import com.checkin.app.record.RecordFixtures.session
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SyncRulesTest {

    // Joining (docs/app-data.md §9's matrix)

    private val account = listOf(
        habit(id(10), name = "Guitar", createdAt = T0),
        habit(id(11), name = "Run", createdAt = T0 + 1),
        habit(id(12), name = "Read", createdAt = T0 + 2),
    )

    @Test
    fun `an unused named habit takes the account habit of its name`() {
        val local = listOf(AccountJoin.LocalHabit(habit(HABIT_1, name = " run "), hasSessions = false))
        assertEquals(mapOf(HABIT_1 to account[1]), AccountJoin.matches(local, account))
    }

    @Test
    fun `the unnamed seed takes the oldest active habit not yet taken or held`() {
        val local = listOf(
            AccountJoin.LocalHabit(habit(HABIT_1, name = "Guitar"), hasSessions = false),
            AccountJoin.LocalHabit(habit(HABIT_2, name = null, createdAt = T0 + 5), hasSessions = false),
        )
        val matches = AccountJoin.matches(local, account)
        assertEquals(account[0], matches[HABIT_1])
        assertEquals(account[1], matches[HABIT_2])
    }

    @Test
    fun `a habit with sessions or already the account's is never matched`() {
        val local = listOf(
            AccountJoin.LocalHabit(habit(HABIT_1, name = "Guitar"), hasSessions = true),
            AccountJoin.LocalHabit(account[1], hasSessions = false),
        )
        assertTrue(AccountJoin.matches(local, account).isEmpty())
    }

    @Test
    fun `a named habit never takes an account habit this device already holds`() {
        val renamedHere = AccountJoin.LocalHabit(account[1].copy(name = "Jog"), hasSessions = true)
        val local = listOf(renamedHere, AccountJoin.LocalHabit(habit(HABIT_1, name = "Run"), hasSessions = false))
        assertTrue(AccountJoin.matches(local, account).isEmpty())

        val twin = habit(id(13), name = "Run", createdAt = T0 + 3)
        assertEquals(mapOf(HABIT_1 to twin), AccountJoin.matches(local, account + twin))
    }

    @Test
    fun `with nothing to take a habit joins as its own`() {
        val archived = account.map { it.copy(status = HabitStatus.ARCHIVED) }
        val local = listOf(AccountJoin.LocalHabit(habit(HABIT_3, name = null), hasSessions = false))
        assertTrue(AccountJoin.matches(local, archived).isEmpty())
    }

    // Splitting

    @Test
    fun `a split keeps groups together with habits first and each within the limit`() {
        val habits = List(3) { habit(id(100 + it), name = "H$it") }
        val sessions = List(200) { session(id(1000 + it), endedAt = T0 + 1) }
        val groups = OutboxSplit.groupNudges(
            listOf(nudge()),
            listOf(event(), event(id(2), kind = com.checkin.app.record.NudgeEventKind.SNOOZED)),
        )
        val sets = OutboxSplit.split(habits, sessions, groups, maxBytes = 16 * 1024)
        assertTrue(sets.size > 1)
        assertTrue(sets.all { RecordCodec.encode(it).encodeToByteArray().size <= 16 * 1024 })
        assertEquals(habits, sets.first().habits)
        assertTrue(sets.all { it.sessions.map { s -> s.id } == it.sessionMeta.map { m -> m.sessionId } })
        val last = sets.last()
        assertEquals(1, last.nudges.size)
        assertEquals(2, last.nudgeEvents.size)
        assertEquals(sessions.size, sets.sumOf { it.sessions.size })
    }

    @Test
    fun `push pages keep within the size and count`() {
        val text = RecordCodec.encode(ChangeSet.of(listOf(session())))
        val entries = List(1200) { OutgoingEntry(id(it), 3, text) }
        val pages = OutboxSplit.pages(entries)
        assertTrue(pages.all { it.size <= OutboxSplit.MAX_PUSH_ENTRIES })
        assertTrue(pages.all { SyncBodies.push(it).encodeToByteArray().size <= OutboxSplit.MAX_PUSH_BYTES })
        assertEquals(entries, pages.flatten())
    }

    // Setup steps from facts

    private fun accountRep(entitled: Boolean, hasRecord: Boolean) = AccountRep(
        "a",
        if (entitled) "lifetime" else "none",
        hasRecord,
        0,
        null,
        HalDocument.parse("{}"),
    )

    @Test
    fun `setup resumes at the step its facts give`() {
        fun stage(
            isSetUp: Boolean = false,
            token: Boolean = false,
            email: String? = null,
            account: AccountRep? = null,
        ) = SyncSetupRules.stage(SetupFacts(isSetUp, token, email, account))
        assertEquals(SetupStage.EMAIL, stage())
        assertEquals(SetupStage.CODE, stage(email = "a@b.c"))
        assertEquals(SetupStage.READING_ACCOUNT, stage(token = true))
        assertEquals(SetupStage.PURCHASE, stage(token = true, account = accountRep(false, true)))
        assertEquals(SetupStage.JOIN, stage(token = true, account = accountRep(true, true)))
        assertEquals(SetupStage.UPLOAD, stage(token = true, account = accountRep(true, false)))
        assertEquals(SetupStage.DONE, stage(isSetUp = true, token = true))
    }

    @Test
    fun `first run's join shows only with a habit owed a name and a setup begun`() {
        assertTrue(
            SyncSetupRules.showsFirstRunJoin(
                habitOwedName = true,
                hasToken = false,
                pendingEmail = "a@b.c",
                isSetUp = false,
            ),
        )
        assertTrue(
            !SyncSetupRules.showsFirstRunJoin(
                habitOwedName = true,
                hasToken = false,
                pendingEmail = null,
                isSetUp = false,
            ),
        )
        assertTrue(
            !SyncSetupRules.showsFirstRunJoin(
                habitOwedName = false,
                hasToken = true,
                pendingEmail = null,
                isSetUp = false,
            ),
        )
        assertTrue(SyncSetupRules.skipsPreview(0, snapshotIsOwn = false, logAfterSnapshotEmpty = false))
        assertTrue(SyncSetupRules.skipsPreview(4, snapshotIsOwn = true, logAfterSnapshotEmpty = true))
    }

    // Round and lease rules

    @Test
    fun `each refusal maps to the round's action`() {
        assertEquals(RoundAction.FORGET, RoundRules.actionFor(SyncProblem.Code.SIGNED_OUT, RoundRules.Step.PULL))
        assertEquals(RoundAction.SPLIT, RoundRules.actionFor(SyncProblem.Code.TOO_LARGE, RoundRules.Step.PUSH))
        assertEquals(
            RoundAction.SNAPSHOT_TOO_LARGE,
            RoundRules.actionFor(SyncProblem.Code.TOO_LARGE, RoundRules.Step.SNAPSHOT_UPLOAD),
        )
        assertEquals(RoundAction.REJOIN, RoundRules.actionFor(SyncProblem.Code.LOG_DIVERGED, RoundRules.Step.PUSH))
        assertEquals(RoundAction.CATCH_UP, RoundRules.actionFor(SyncProblem.Code.LOG_TRIMMED, RoundRules.Step.PULL))
        assertEquals(RoundAction.CLIENT_ERROR, RoundRules.actionFor(SyncProblem.Code.BAD_REQUEST, RoundRules.Step.PUSH))
        assertEquals(60_000L, RoundRules.holdMs(null))
    }

    @Test
    fun `a lease refusal decides by what this record shows`() {
        val heldProblem = SyncProblem(SyncProblem.Code.LEASE_HELD, 409, heldSessionId = "s1")
        assertIs<LeaseRules.CheckInDecision.Refuse>(LeaseRules.onRefusal(heldProblem, { false }, afterTakeover = false))
        assertIs<LeaseRules.CheckInDecision.TakeOver>(
            LeaseRules.onRefusal(heldProblem, {
                it == "s1"
            }, afterTakeover = false),
        )
        assertIs<LeaseRules.CheckInDecision.Refuse>(LeaseRules.onRefusal(heldProblem, { true }, afterTakeover = true))
        val changedNone = SyncProblem(SyncProblem.Code.LEASE_CHANGED, 412, null)
        assertEquals(
            LeaseRules.CheckInDecision.AskAgain,
            LeaseRules.onRefusal(changedNone, {
                true
            }, afterTakeover = true),
        )
        assertEquals("\"s1\"", LeaseRules.etagOf("s1"))
        assertEquals(HABIT_1, session().session.habitId)
    }
}
