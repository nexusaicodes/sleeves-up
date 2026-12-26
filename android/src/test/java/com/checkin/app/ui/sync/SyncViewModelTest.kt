package com.checkin.app.ui.sync

import android.app.Activity
import com.checkin.app.data.local.CheckInSession
import com.checkin.app.data.local.ClosedBy
import com.checkin.app.data.repository.CheckInRepository
import com.checkin.app.notify.StringResolver
import com.checkin.app.session.SessionLifecycle
import com.checkin.app.sync.ApiErrors
import com.checkin.app.sync.ApiResult
import com.checkin.app.sync.LocalRecord
import com.checkin.app.sync.NoAnswer
import com.checkin.app.sync.PurchaseSettler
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
import com.checkin.app.ui.sync.SyncViewModel.Action
import com.checkin.app.ui.sync.SyncViewModel.Problem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import kotlin.time.Duration.Companion.seconds

/**
 * The Sync screen's flow from Settings: what each failure says and offers, the wait on a new code,
 * Cancel before setup finishes, and the finished page's status and devices.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SyncViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private val server = FakeSyncServer()

    /** The server, with a code request that can be held open until released. */
    private class Held(private val inner: FakeSyncServer) : SyncApi by inner {
        var code: CompletableDeferred<Unit>? = null

        override suspend fun sendCode(email: String): ApiResult<Unit> {
            code?.await()
            return inner.sendCode(email)
        }
    }

    private class Purchases : SyncPurchases {
        override suspend fun price(): String = "₹499"
        override suspend fun buy(activity: Activity, accountId: String) = SyncPurchases.Bought.Cancelled
        override suspend fun owned(): String? = null
        override suspend fun unacknowledged(): String? = null
        override val completed: Flow<String> = emptyFlow()
        override suspend fun acknowledge(purchaseToken: String) = Unit
    }

    private val zone: ZoneId = ZoneId.of("UTC")
    private val time = FakeTimeSource(NINE, LocalDate.of(2026, 6, 15), zone)
    private val habitDao = FakeHabitDao(seedName = "Run")
    private val repo = CheckInRepository(FakeCheckInSessionDao(), time)
    private val zones = FakeSessionZones()
    private val lifecycle =
        SessionLifecycle(repo, FakeNotifier(), StringResolver { "" }, FakeSessionAlarms(), zones, time) { zone }
    private val store = SyncStore(FakeSyncDao().apply { meta[SyncMeta.DEVICE_ID] = "this" }, PlainSecretBox())
    private val api = Held(server)
    private val runner = SyncRunner(
        api,
        store,
        LocalRecord(
            repo,
            habitDao,
            FakeReminderSettings(),
            zones,
            object : LocalRecord.SessionWrites {
                override suspend fun adopt(session: CheckInSession, zone: ZoneId) = lifecycle.adoptSynced(session, zone)

                override suspend fun close(uuid: String, atMillis: Long, closedBy: ClosedBy) =
                    lifecycle.closeSynced(uuid, atMillis, closedBy)
            },
            { zone },
            time::nowMillis,
        ),
        nowMs = time::nowMillis,
    ) { }
    private val purchases = Purchases()

    private fun TestScope.viewModel(): SyncViewModel {
        val vm = SyncViewModel(api, store, runner, purchases, PurchaseSettler(api, store, purchases, backgroundScope))
        vm.onResumed()
        advanceUntilIdle()
        return vm
    }

    private fun TestScope.signIn(vm: SyncViewModel) {
        vm.submitEmail("a@b.c")
        advanceUntilIdle()
        vm.submitCode(FakeSyncServer.CODE)
        advanceUntilIdle()
    }

    @Test
    fun `a call with no answer says why and leaves the step where it was`() = runTest {
        val vm = viewModel()
        server.reachable = false
        for ((why, problem) in listOf(
            NoAnswer.OFFLINE to Problem.OFFLINE,
            NoAnswer.TIMEOUT to Problem.TIMEOUT,
            NoAnswer.SERVER to Problem.SERVER,
        )) {
            server.unreachableAs = why
            vm.submitEmail("a@b.c")
            advanceUntilIdle()
            assertEquals(problem, vm.uiState.value.problem)
            assertEquals(SetupStep.EMAIL, vm.uiState.value.progress.step)
            assertNull(vm.uiState.value.working)
        }
    }

    @Test
    fun `a running call names its action until it answers`() = runTest {
        val vm = viewModel()
        val held = CompletableDeferred<Unit>()
        api.code = held

        vm.submitEmail("a@b.c")
        runCurrent()
        assertEquals(Action.SEND_CODE, vm.uiState.value.working)

        held.complete(Unit)
        runCurrent()
        assertNull(vm.uiState.value.working)
        assertEquals(SetupStep.CODE, vm.uiState.value.progress.step)
    }

    @Test
    fun `a sent code holds a new one for a minute, then sends it on the same step`() = runTest {
        val vm = viewModel()
        vm.submitEmail("a@b.c")
        runCurrent()
        assertEquals(SyncViewModel.RESEND_WAIT_SECONDS, vm.uiState.value.codeWait)

        vm.resendCode()
        runCurrent()
        assertEquals(1, server.codesSent)

        advanceTimeBy((SyncViewModel.RESEND_WAIT_SECONDS + 1).seconds)
        assertEquals(0, vm.uiState.value.codeWait)
        vm.resendCode()
        runCurrent()
        assertEquals(2, server.codesSent)
        assertEquals(SetupStep.CODE, vm.uiState.value.progress.step)
    }

    @Test
    fun `too many codes says so and holds the next for a minute`() = runTest {
        val vm = viewModel()
        server.codeRefusal = ApiErrors.RATE_LIMITED

        vm.submitEmail("a@b.c")
        runCurrent()

        assertEquals(Problem.RATE_LIMITED, vm.uiState.value.problem)
        assertEquals(SyncViewModel.RESEND_WAIT_SECONDS, vm.uiState.value.codeWait)
        server.codeRefusal = null
        vm.submitEmail("a@b.c")
        runCurrent()
        assertEquals(0, server.codesSent)
    }

    @Test
    fun `cancel before setup finishes signs out and starts over`() = runTest {
        server.entitled = false
        val vm = viewModel()
        signIn(vm)
        assertEquals(SetupStep.PURCHASE, vm.uiState.value.progress.step)

        vm.cancelSetup()
        advanceUntilIdle()

        assertEquals(SetupStep.EMAIL, vm.uiState.value.progress.step)
        assertEquals(SetupStep.EMAIL, store.progress().step)
        assertNull(store.token())
        assertEquals(1, server.signOuts)
    }

    @Test
    fun `once on there is no way out`() = runTest {
        val vm = viewModel()
        signIn(vm)
        assertEquals(SetupStep.DONE, vm.uiState.value.progress.step)

        vm.cancelSetup()
        advanceUntilIdle()

        assertEquals(SetupStep.DONE, vm.uiState.value.progress.step)
        assertTrue(store.isOn())
        assertEquals(0, server.signOuts)
    }

    @Test
    fun `the finished page shows the last sync and the account's devices, this one first`() = runTest {
        server.now = 5L
        server.devices["other"] = SyncWire.Device("other", "iPhone", "ios", 9L)
        val vm = viewModel()
        signIn(vm)

        val state = vm.uiState.value
        assertEquals(time.nowMillis(), state.status?.lastSyncedAt)
        assertNull(state.status?.problem)
        assertFalse(state.status!!.owesPush)
        assertEquals(listOf(true, false), state.devices?.map { it.isThisDevice })
        assertEquals("iPhone", state.devices?.last()?.name)
    }

    @Test
    fun `a round that fails is kept as the page's problem until one syncs`() = runTest {
        val vm = viewModel()
        signIn(vm)
        val synced = vm.uiState.value.status?.lastSyncedAt

        server.reachable = false
        server.unreachableAs = NoAnswer.TIMEOUT
        vm.syncNow()
        advanceUntilIdle()
        assertEquals(Problem.TIMEOUT, vm.uiState.value.status?.problem)
        assertEquals(synced, vm.uiState.value.status?.lastSyncedAt)
        assertNull(vm.uiState.value.devices)

        server.reachable = true
        vm.syncNow()
        advanceUntilIdle()
        assertNull(vm.uiState.value.status?.problem)
    }

    @Test
    fun `changes made here wait on a push until a round sends them`() = runTest {
        val vm = viewModel()
        signIn(vm)
        server.reachable = false
        habitDao.habits.first().let { habitDao.rename(it.id, "Swim") }
        vm.syncNow()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.status!!.owesPush)

        server.reachable = true
        vm.syncNow()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.status!!.owesPush)
    }

    @Test
    fun `a sign-in the server dropped starts over and says why`() = runTest {
        val vm = viewModel()
        signIn(vm)

        server.revoked = true
        vm.syncNow()
        advanceUntilIdle()

        assertEquals(SetupStep.EMAIL, vm.uiState.value.progress.step)
        assertEquals(Problem.SIGNED_OUT, vm.uiState.value.problem)
        assertNull(store.token())
    }

    @Test
    fun `a round started elsewhere that finds the sign-in gone starts the open page over`() = runTest {
        val vm = viewModel()
        signIn(vm)

        server.revoked = true
        runner.sync()
        advanceUntilIdle()

        assertEquals(SetupStep.EMAIL, vm.uiState.value.progress.step)
        assertEquals(Problem.SIGNED_OUT, vm.uiState.value.problem)
        assertNull(vm.uiState.value.status)
    }

    @Test
    fun `a round started elsewhere refreshes the finished page`() = runTest {
        val vm = viewModel()
        signIn(vm)
        server.devices["other"] = SyncWire.Device("other", "Pixel", "android", lastSeenAt = 9)

        runner.sync()
        advanceUntilIdle()

        assertEquals(listOf(true, false), vm.uiState.value.devices!!.map { it.isThisDevice })
    }

    private companion object {
        /** 2026-06-15 09:00 UTC. */
        const val NINE = 1_781_514_000_000L
    }
}
