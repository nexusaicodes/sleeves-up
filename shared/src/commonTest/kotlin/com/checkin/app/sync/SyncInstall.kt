package com.checkin.app.sync

import com.checkin.app.record.ChangeSet
import com.checkin.app.record.EndReason
import com.checkin.app.record.EndSource
import com.checkin.app.record.HabitRow
import com.checkin.app.record.NudgeEventKind
import com.checkin.app.record.NudgeEventRow
import com.checkin.app.record.NudgeRow
import com.checkin.app.record.RecordFixtures
import com.checkin.app.record.SessionMetaRow
import com.checkin.app.record.SessionRow
import com.checkin.app.record.SessionWithMeta
import com.checkin.app.record.StartSource
import com.checkin.app.record.Uuid7
import com.checkin.app.testing.FakeSyncServer
import kotlinx.coroutines.CoroutineScope
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** The time every device of a test reads, moved by hand. */
class TestTime(var now: Long = NOON) {
    companion object {
        /** 2026-12-21T12:00:00Z */
        const val NOON = 1_797_854_400_000L
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
    }
}

/** Carries bytes as they are: the shared code never looks inside, and each app tests its own gzip. */
object PlainCompressor : SnapshotCompressor {
    override suspend fun pack(bytes: ByteArray): ByteArray? = bytes

    override suspend fun unpack(bytes: ByteArray, limit: Int): ByteArray? = bytes.takeIf { it.size <= limit }
}

/** What a device's sync set moving, in order. */
class RecordingEffects : SyncEffects {
    val applied = mutableListOf<AppliedChanges>()
    val rounds = mutableListOf<RoundOutcome>()
    val failures = mutableListOf<Pair<String, Throwable>>()

    /** Each habit a join gave an account habit's id, from its own. */
    val moved = mutableListOf<Pair<String, String>>()

    override suspend fun onApplied(changes: AppliedChanges) {
        applied += changes
    }

    override suspend fun onHabitMoved(oldId: String, newId: String) {
        moved += oldId to newId
    }

    override fun onRound(outcome: RoundOutcome) {
        rounds += outcome
    }

    override fun onFailure(place: String, failure: Throwable) {
        failures += place to failure
    }
}

/**
 * One install talking to [server]: a record and a `device` store in memory, and the real [SyncApi],
 * [SyncRunner] and [SyncAccount] over them. It starts with one unused seed habit, named [seedName].
 */
class SyncInstall(
    private val server: FakeSyncServer,
    private val time: TestTime,
    scope: CoroutineScope,
    seedName: String? = "Reading",
    compressor: SnapshotCompressor = PlainCompressor,
) {
    private val ids = Uuid7.Minter { time.now }
    val newId: () -> String = ids::next
    val seedId = newId()

    val store = MemorySyncStore(newId())
    val record = MemoryRecord(store.deviceId, newId) { time.now }
    val effects = RecordingEffects()
    val api = SyncApi(server.transport(), FakeSyncServer.ROOT, store, SyncPlatform.ANDROID, effects::onFailure)
    val runner = SyncRunner(api, store, record, compressor, effects, scope, newId) { time.now }
    val account = SyncAccount(api, store, record, runner, effects, scope, "Test phone")

    /** The zone a check-in is made in. */
    var zone = "Asia/Dubai"

    init {
        record.write(ChangeSet(habits = listOf(RecordFixtures.habit(seedId, seedName, createdAt = time.now))))
    }

    val habitNames: List<String?> get() = record.habits.filter { it.isActive }.map { it.name }

    // What the user does ------------------------------------------------------------------------------

    /** Opens a session of [habitId] and answers its id. */
    fun checkIn(habitId: String = seedId, id: String = newId()): String {
        val row = SessionRow(id, habitId, time.now, null, zone)
        val meta = SessionMetaRow.opened(id, StartSource.IN_APP, store.deviceId)
        record.write(ChangeSet.of(listOf(SessionWithMeta(row, meta))))
        return id
    }

    fun checkOut(id: String) {
        val open = record.sessions.single { it.id == id }
        val end = open.meta.copy(
            endReason = EndReason.CHECKED_OUT,
            endSource = EndSource.IN_APP,
            endDeviceId = store.deviceId,
        )
        record.write(ChangeSet.of(listOf(SessionWithMeta(open.session.copy(endedAt = time.now), end))))
    }

    /** A session of an hour, checked in and out. */
    fun useOnce(habitId: String = seedId): String {
        val id = checkIn(habitId)
        time.now += TestTime.HOUR
        checkOut(id)
        return id
    }

    fun rename(habitId: String, name: String) = edit(habitId) { it.copy(name = name) }

    fun edit(habitId: String, change: (HabitRow) -> HabitRow) {
        val habit = record.habits.single { it.id == habitId }
        record.write(ChangeSet(habits = listOf(change(habit).copy(updatedAt = time.now))))
    }

    /** A reminder of [habitId] that rang on [day] and was skipped. */
    fun ringAndSkip(habitId: String, day: String) {
        val key = NudgeRow(habitId, day, 0, time.now)
        val rang = NudgeEventRow(
            newId(), habitId, day, 0, NudgeEventKind.SHOWN, store.deviceId, "title", "body", time.now,
        )
        val skipped = rang.copy(id = newId(), kind = NudgeEventKind.SKIPPED, titleKey = null, bodyKey = null)
        record.write(ChangeSet(nudges = listOf(key), nudgeEvents = listOf(rang, skipped)))
    }

    // Setup -------------------------------------------------------------------------------------------

    /** Signs in with the server's code and reads the account, as the email and code steps do. */
    suspend fun signIn(email: String = "a@example.com") {
        assertIs<ApiResult.Ok<Unit>>(account.requestCode(email))
        assertIs<ApiResult.Ok<TokenRep>>(account.signIn(FakeSyncServer.CODE))
        assertIs<ApiResult.Ok<AccountRep?>>(account.refresh())
    }

    /** Sets sync up on an account that holds no record. */
    suspend fun setUpFirst() {
        signIn()
        assertEquals(SetupStage.UPLOAD, account.stage())
        assertEquals(UploadResult.Done, account.upload())
    }

    /** Signs in to an account that holds a record and downloads it. */
    suspend fun signInToJoin(): SyncAccount.JoinPlan {
        signIn()
        assertEquals(SetupStage.JOIN, account.stage())
        return assertIs<SyncAccount.Prepared.Ready>(account.prepareJoin()).plan
    }

    /** Joins an account that holds a record. */
    suspend fun join() = assertEquals(RoundOutcome.Synced, account.join(signInToJoin()))
}
