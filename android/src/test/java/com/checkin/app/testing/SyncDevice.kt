package com.checkin.app.testing

import com.checkin.app.data.repository.CheckInRepository
import com.checkin.app.data.repository.HabitRepository
import com.checkin.app.data.repository.RecordWriter
import com.checkin.app.platform.SettingsStore
import com.checkin.app.record.Uuid7
import com.checkin.app.sync.ApiResult
import com.checkin.app.sync.AppliedChanges
import com.checkin.app.sync.DeviceStore
import com.checkin.app.sync.GzipCompressor
import com.checkin.app.sync.LocalRecord
import com.checkin.app.sync.RoundOutcome
import com.checkin.app.sync.SyncAccount
import com.checkin.app.sync.SyncApi
import com.checkin.app.sync.SyncEffects
import com.checkin.app.sync.SyncPlatform
import com.checkin.app.sync.SyncRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import java.time.LocalDate

/** Seals nothing: the token as its own bytes, for a store under test. */
object PlainSecretBox : DeviceStore.SecretBox {
    override fun seal(plain: ByteArray): String = plain.decodeToString()

    override fun open(sealed: String): ByteArray = sealed.encodeToByteArray()
}

/**
 * One install talking to [server]: its own record over the fakes, its own `device` store, and the
 * real [SyncApi], [LocalRecord], [SyncRunner] and [SyncAccount] over them. Its seed habit carries a
 * UUIDv7, as every id the record codec accepts must.
 */
class SyncDevice(
    val server: FakeSyncServer,
    val time: FakeTimeSource,
    seedName: String? = null,
    /** Where a round runs: at once and in place, unless a test passes its own. */
    scope: CoroutineScope = CoroutineScope(Dispatchers.Unconfined),
) {
    private val ids = Uuid7.Minter(time::nowMillis)
    val newId: () -> String = ids::next

    val seedId: String = newId()
    val habits = FakeHabitDao(seedName = seedName, seedId = seedId)
    val sessions = FakeCheckInSessionDao()
    val nudges = FakeNudgeDao()
    val outbox = FakeOutboxDao()
    val store = DeviceStore(MemoryKeyValues(), PlainSecretBox, time::nowMillis)
    val settings = SettingsStore(MemoryKeyValues()).apply { setSelectedHabitId(seedId) }
    val posted = FakePostedNudges()

    /** What each merge set moving, in order. */
    val applied = mutableListOf<AppliedChanges>()

    private val effects = object : SyncEffects {
        override suspend fun onApplied(changes: AppliedChanges) {
            applied += changes
        }

        override suspend fun onHabitMoved(oldId: String, newId: String) {
            if (settings.selectedHabitId() == oldId) settings.setSelectedHabitId(newId)
            posted.retire(oldId)
        }

        override fun onRound(outcome: RoundOutcome) = Unit

        override fun onFailure(place: String, failure: Throwable) = throw AssertionError("$place failed", failure)
    }

    val api = SyncApi(server.transport(), FakeSyncServer.ROOT, store, SyncPlatform.ANDROID, effects::onFailure)
    val local =
        LocalRecord(DirectTransactions, habits, sessions, nudges, outbox, { store.deviceId }, time::nowMillis, newId)
    val runner = SyncRunner(api, store, local, GzipCompressor, effects, scope, newId, time::nowMillis)
    val account = SyncAccount(api, store, local, runner, effects, scope, "Test phone")

    private val writer = RecordWriter(DirectTransactions, outbox, newId)
    val checkIns = CheckInRepository(sessions, writer, { store.deviceId }, newId, time)
    val habitRepository = HabitRepository(habits, sessions, settings, writer, newId, time)

    /** Signs in with the server's code and reads the account, as the email and code steps do. */
    suspend fun signIn(email: String = "a@example.com") {
        check(account.requestCode(email) is ApiResult.Ok)
        check(account.signIn(FakeSyncServer.CODE) is ApiResult.Ok)
        check(account.refresh() is ApiResult.Ok)
    }

    companion object {
        val DAY: LocalDate = LocalDate.of(2026, 12, 21)
        const val NOON = 1_797_854_400_000L
    }
}
