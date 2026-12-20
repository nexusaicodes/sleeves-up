package com.checkin.app.ui.sync

import android.app.Activity
import com.checkin.app.data.local.CheckInSession
import com.checkin.app.data.local.ClosedBy
import com.checkin.app.data.repository.CheckInRepository
import com.checkin.app.notify.StringResolver
import com.checkin.app.session.SessionLifecycle
import com.checkin.app.sync.ApiResult
import com.checkin.app.sync.LocalRecord
import com.checkin.app.sync.PurchaseSettler
import com.checkin.app.sync.SetupProgress
import com.checkin.app.sync.SetupStep
import com.checkin.app.sync.SyncApi
import com.checkin.app.sync.SyncMeta
import com.checkin.app.sync.SyncPurchases
import com.checkin.app.sync.SyncRunner
import com.checkin.app.sync.SyncStore
import com.checkin.app.sync.SyncWire
import com.checkin.app.testing.FakeCheckInSessionDao
import com.checkin.app.testing.FakeHabitDao
import com.checkin.app.testing.FakeNotifier
import com.checkin.app.testing.FakeReminderSettings
import com.checkin.app.testing.FakeSessionAlarms
import com.checkin.app.testing.FakeSessionZones
import com.checkin.app.testing.FakeSyncDao
import com.checkin.app.testing.FakeSyncServer
import com.checkin.app.testing.FakeTimeSource
import com.checkin.app.testing.MainDispatcherRule
import com.checkin.app.testing.PlainSecretBox
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * First run's sign-in from the naming page: the setup flow runs without the merge preview, and the
 * join holds until the account's record has arrived.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class JoinAccountTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private val server = FakeSyncServer()

    /** The server, with pulls that can be made to fail while every other call still answers. */
    private class Pulls(private val inner: FakeSyncServer) : SyncApi by inner {
        var failing = false

        /** While set, an entitlement question waits on it and then finds the server unreachable. */
        var heldEntitlement: CompletableDeferred<Unit>? = null

        /** While set, a sign-in waits on it before the server answers. */
        var heldSignIn: CompletableDeferred<Unit>? = null

        override suspend fun signIn(email: String, code: String, deviceId: String): ApiResult<SyncWire.SignInReply> {
            heldSignIn?.await()
            return inner.signIn(email, code, deviceId)
        }

        override suspend fun pull(token: String, after: Long): ApiResult<SyncWire.BatchesReply> =
            if (failing) ApiResult.Unreachable() else inner.pull(token, after)

        override suspend fun entitlement(token: String): ApiResult<Boolean> {
            val held = heldEntitlement ?: return inner.entitlement(token)
            held.await()
            return ApiResult.Unreachable()
        }
    }

    private class Purchases(var owned: String? = null) : SyncPurchases {
        override suspend fun price(): String? = null
        override suspend fun buy(activity: Activity, accountId: String) = SyncPurchases.Bought.Cancelled
        override suspend fun owned(): String? = owned
        override suspend fun unacknowledged(): String? = null
        override val completed: Flow<String> = emptyFlow()
        override suspend fun acknowledge(purchaseToken: String) = Unit
    }

    private inner class Device(id: String, seedName: String?, seedUuid: String = FakeHabitDao.SEED_UUID) {
        val zone: ZoneId = ZoneId.of("UTC")
        val time = FakeTimeSource(NINE, LocalDate.of(2026, 6, 15), zone)
        val habitDao = FakeHabitDao(seedName = seedName, seedUuid = seedUuid)
        val repo = CheckInRepository(FakeCheckInSessionDao(), time)
        val zones = FakeSessionZones()
        val lifecycle =
            SessionLifecycle(repo, FakeNotifier(), StringResolver { "" }, FakeSessionAlarms(), zones, time) { zone }
        val syncDao = FakeSyncDao().apply { meta[SyncMeta.DEVICE_ID] = id }
        val store = SyncStore(syncDao, PlainSecretBox())
        val api = Pulls(server)
        val runner = SyncRunner(
            api,
            store,
            LocalRecord(
                repo,
                habitDao,
                FakeReminderSettings(),
                zones,
                object : LocalRecord.SessionWrites {
                    override suspend fun adopt(session: CheckInSession, zone: ZoneId) =
                        lifecycle.adoptSynced(session, zone)

                    override suspend fun close(uuid: String, atMillis: Long, closedBy: ClosedBy) =
                        lifecycle.closeSynced(uuid, atMillis, closedBy)
                },
                { zone },
                time::nowMillis,
            ),
        ) { }
        val purchases = Purchases()
        lateinit var settler: PurchaseSettler

        fun viewModel(scope: CoroutineScope): SyncViewModel {
            settler = PurchaseSettler(api, store, purchases, scope)
            return SyncViewModel(api, store, runner, purchases, settler)
        }
    }

    /** Device A, set up with a named habit, has pushed the account's first record. */
    private suspend fun accountWithRecord() {
        val a = Device("a", seedName = "Morning run", seedUuid = "a-seed")
        a.store.setToken(FakeSyncServer.TOKEN)
        a.store.saveProgress(SetupProgress(SetupStep.DONE, "a@b.c"))
        assertEquals(SyncRunner.Outcome.Synced, a.runner.sync())
    }

    private fun TestScope.signIn(vm: SyncViewModel) {
        vm.startJoin()
        advanceUntilIdle()
        vm.submitEmail("a@b.c")
        advanceUntilIdle()
        vm.submitCode(FakeSyncServer.CODE)
        advanceUntilIdle()
    }

    @Test
    fun `signing in brings the account's habits and ends the join`() = runTest {
        accountWithRecord()
        val b = Device("b", seedName = null)
        val vm = b.viewModel(backgroundScope)

        signIn(vm)

        val habit = b.habitDao.habits.single()
        assertEquals("a-seed", habit.uuid)
        assertEquals("Morning run", habit.name)
        assertEquals(false, vm.uiState.value.joining)
        assertFalse(b.store.joiningFromFirstRun())
        assertEquals(SetupStep.DONE, vm.uiState.value.progress.step)
        assertNull(vm.uiState.value.preview)
    }

    @Test
    fun `an account that has not paid goes through the purchase step first`() = runTest {
        accountWithRecord()
        server.entitled = false
        val b = Device("b", seedName = null)
        val vm = b.viewModel(backgroundScope)

        signIn(vm)
        assertEquals(SetupStep.PURCHASE, vm.uiState.value.progress.step)
        assertEquals(true, vm.uiState.value.joining)

        b.purchases.owned = "purchase"
        vm.restore()
        advanceUntilIdle()

        assertEquals("Morning run", b.habitDao.habits.single().name)
        assertEquals(false, vm.uiState.value.joining)
    }

    @Test
    fun `a payment settling while another step runs moves the flow on once that step ends`() = runTest {
        accountWithRecord()
        server.entitled = false
        val b = Device("b", seedName = null)
        val vm = b.viewModel(backgroundScope)
        signIn(vm)
        val held = CompletableDeferred<Unit>()
        b.api.heldEntitlement = held

        vm.restore()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.busy)
        assertTrue(b.settler.settle("purchase"))
        held.complete(Unit)
        advanceUntilIdle()

        assertEquals("Morning run", b.habitDao.habits.single().name)
        assertEquals(false, vm.uiState.value.joining)
    }

    @Test
    fun `a download that keeps failing holds the join and counts each try`() = runTest {
        accountWithRecord()
        val b = Device("b", seedName = null)
        val vm = b.viewModel(backgroundScope)
        b.api.failing = true

        signIn(vm)
        repeat(3) {
            vm.retryDownload()
            advanceUntilIdle()
        }

        val state = vm.uiState.value
        assertEquals(4, state.downloadFailures)
        assertTrue(state.downloading)
        assertEquals(SyncViewModel.Problem.OFFLINE, state.problem)
        assertTrue(b.store.joiningFromFirstRun())

        // No way back once the download has begun.
        vm.leaveJoin()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.downloading)
        assertEquals(FakeSyncServer.TOKEN, b.store.token())

        b.api.failing = false
        vm.retryDownload()
        advanceUntilIdle()
        assertEquals(false, vm.uiState.value.joining)
        assertEquals("Morning run", b.habitDao.habits.single().name)
    }

    @Test
    fun `a join cut short by a relaunch picks the download up again`() = runTest {
        accountWithRecord()
        val b = Device("b", seedName = null)
        b.api.failing = true
        signIn(b.viewModel(backgroundScope))
        b.api.failing = false

        val relaunched = b.viewModel(backgroundScope)
        advanceUntilIdle()
        assertEquals(true, relaunched.uiState.value.joining)
        relaunched.onResumed()
        advanceUntilIdle()

        assertEquals(false, relaunched.uiState.value.joining)
        assertEquals("Morning run", b.habitDao.habits.single().name)
    }

    @Test
    fun `backing out before the download signs out and returns to naming`() = runTest {
        server.entitled = false
        val b = Device("b", seedName = null)
        val vm = b.viewModel(backgroundScope)

        signIn(vm)
        assertEquals(SetupStep.PURCHASE, vm.uiState.value.progress.step)
        vm.leaveJoin()
        advanceUntilIdle()

        assertEquals(false, vm.uiState.value.joining)
        assertFalse(b.store.joiningFromFirstRun())
        assertNull(b.store.token())
        assertEquals(SetupStep.EMAIL, b.store.progress().step)
    }

    @Test
    fun `backing out while a call is under way stops it and signs out`() = runTest {
        val b = Device("b", seedName = null)
        val vm = b.viewModel(backgroundScope)
        vm.startJoin()
        advanceUntilIdle()
        vm.submitEmail("a@b.c")
        advanceUntilIdle()
        b.api.heldSignIn = CompletableDeferred()

        vm.submitCode(FakeSyncServer.CODE)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.busy)
        vm.leaveJoin()
        advanceUntilIdle()

        assertEquals(false, vm.uiState.value.joining)
        assertFalse(vm.uiState.value.busy)
        assertNull(b.store.token())
        assertEquals(SetupStep.EMAIL, b.store.progress().step)
    }

    @Test
    fun `an account with no record yet ends the join with the habit still to name`() = runTest {
        val b = Device("b", seedName = null)
        val vm = b.viewModel(backgroundScope)

        signIn(vm)

        assertEquals(false, vm.uiState.value.joining)
        assertNull(b.habitDao.habits.single().name)
        assertEquals(1, server.batches.size)
    }

    private companion object {
        // 2026-06-15 09:00 UTC.
        const val NINE = 1_781_514_000_000L
    }
}
