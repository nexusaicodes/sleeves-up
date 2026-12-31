package com.checkin.app.ui.sync

import android.app.Activity
import com.checkin.app.sync.CodeWait
import com.checkin.app.sync.NoAnswer
import com.checkin.app.sync.PurchaseSettler
import com.checkin.app.sync.ServerMessage
import com.checkin.app.sync.SyncPurchases
import com.checkin.app.sync.SyncReply
import com.checkin.app.sync.SyncTrouble
import com.checkin.app.sync.isOn
import com.checkin.app.testing.FakeSyncServer
import com.checkin.app.testing.FakeTimeSource
import com.checkin.app.testing.MainDispatcherRule
import com.checkin.app.testing.SyncDevice
import com.checkin.app.testing.SyncDevice.Companion.DAY
import com.checkin.app.testing.SyncDevice.Companion.NOON
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SyncViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val time = FakeTimeSource(NOON, DAY)
    private val server = FakeSyncServer(NOON)

    /** The store's side: a price, and nothing bought unless a test says so. */
    private class FakePurchases(var held: String? = null) : SyncPurchases {
        val acknowledged = mutableListOf<String>()

        override suspend fun price(): String = "₹199"

        override suspend fun buy(activity: Activity, accountId: String) = SyncPurchases.Bought.Cancelled

        override suspend fun owned(): String? = held

        /** Held open to keep the purchase step's own check running. */
        var checking: CompletableDeferred<Unit>? = null

        override suspend fun unacknowledged(): String? {
            checking?.await()
            return null
        }

        override val completed: Flow<String> = emptyFlow()

        override suspend fun acknowledge(purchaseToken: String) {
            acknowledged += purchaseToken
        }
    }

    private fun viewModel(device: SyncDevice, purchases: SyncPurchases, scope: CoroutineScope) = SyncViewModel(
        device.account,
        device.store,
        device.runner,
        purchases,
        PurchaseSettler(device.account, device.store, purchases, scope),
        device.local.isOnFlow(),
        habitOwedName = { false },
        nowMs = time::nowMillis,
    )

    /** `AppRoot` holds the whole app on this answer, before any sync screen has been shown. */
    @Test
    fun `whether first run is joining is known with no screen shown and no call made`() = runTest {
        val vm = viewModel(SyncDevice(server, time), FakePurchases(), backgroundScope)
        runCurrent()

        assertEquals(false, vm.uiState.value.joining)
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun `setup runs from the email to sync on`() = runTest {
        server.entitled = true
        val phone = SyncDevice(server, time, "Reading")
        val vm = viewModel(phone, FakePurchases(), backgroundScope)

        vm.onResumed()
        runCurrent()
        assertEquals(SetupStep.EMAIL, vm.uiState.value.progress.step)

        vm.submitEmail("a@example.com")
        runCurrent()
        assertEquals(SetupProgress(SetupStep.CODE, "a@example.com"), vm.uiState.value.progress)
        assertEquals(CodeWait.DEFAULT_SECONDS, vm.uiState.value.codeWait)

        vm.submitCode("000000")
        runCurrent()
        assertEquals(SyncViewModel.Problem.BAD_CODE, vm.uiState.value.problem)
        assertEquals(SetupStep.CODE, vm.uiState.value.progress.step)

        vm.submitCode(FakeSyncServer.CODE)
        runCurrent()
        // Entitled and empty: the record uploads by itself and sync is on.
        assertEquals(SetupProgress(SetupStep.DONE, "a@example.com"), vm.uiState.value.progress)
        assertTrue(phone.local.isOn())
        assertEquals(1, vm.uiState.value.devices?.size)
    }

    @Test
    fun `the server words only a code this build does not know`() = runTest {
        val phone = SyncDevice(server, time, "Reading")
        val vm = viewModel(phone, FakePurchases(), backgroundScope)
        vm.onResumed()
        runCurrent()
        vm.submitEmail("a@example.com")
        runCurrent()

        val message = ServerMessage("Ese código no es correcto.", "es")
        server.intercept = { FakeSyncServer.problem(400, "bad_code", message) }
        vm.submitCode("000000")
        runCurrent()
        assertEquals(SyncViewModel.Problem.BAD_CODE, vm.uiState.value.problem)
        assertNull(vm.uiState.value.message)

        server.intercept = { FakeSyncServer.problem(400, "a_new_code", message) }
        vm.submitCode("000001")
        runCurrent()
        assertEquals(SyncViewModel.Problem.SERVER, vm.uiState.value.problem)
        assertEquals(message, vm.uiState.value.message)

        server.intercept = { SyncReply.Unanswered(NoAnswer.OFFLINE) }
        vm.submitCode("000002")
        runCurrent()
        assertEquals(SyncViewModel.Problem.OFFLINE, vm.uiState.value.problem)
        assertNull(vm.uiState.value.message)
    }

    @Test
    fun `too many codes hold the refused email for the server's time and no other`() = runTest {
        val vm = viewModel(SyncDevice(server, time, "Reading"), FakePurchases(), backgroundScope)
        vm.onResumed()
        runCurrent()
        server.intercept = { FakeSyncServer.problem(429, "rate_limited", retryAfter = 720) }
        vm.submitEmail("a@example.com")
        runCurrent()
        assertEquals(SyncViewModel.Problem.RATE_LIMITED, vm.uiState.value.problem)
        assertEquals(720, vm.uiState.value.codeWaitFor("A@example.com"))
        assertEquals(0, vm.uiState.value.codeWaitFor("b@example.com"))

        server.intercept = { null }
        val asked = server.requests.size
        vm.submitEmail("a@example.com")
        runCurrent()
        assertEquals(asked, server.requests.size)

        time.now += 600_000
        advanceTimeBy(1_001)
        assertEquals("ten minutes asleep are counted", 120, vm.uiState.value.codeWait)

        vm.submitEmail("b@example.com")
        runCurrent()
        assertEquals(SetupProgress(SetupStep.CODE, "b@example.com"), vm.uiState.value.progress)
        assertEquals(CodeWait.DEFAULT_SECONDS, vm.uiState.value.codeWaitFor("b@example.com"))
    }

    @Test
    fun `restore registers a purchase the store already holds`() = runTest {
        val purchases = FakePurchases(held = "play-token")
        val phone = SyncDevice(server, time, "Reading")
        val vm = viewModel(phone, purchases, backgroundScope)
        phone.signIn()
        vm.onResumed()
        runCurrent()
        assertEquals(SetupStep.PURCHASE, vm.uiState.value.progress.step)
        assertEquals("the step names its account", "a@example.com", vm.uiState.value.progress.email)
        assertEquals("₹199", vm.uiState.value.price)

        vm.restore()
        runCurrent()

        assertEquals(listOf("play-token"), purchases.acknowledged)
        assertEquals(SetupStep.DONE, vm.uiState.value.progress.step)
    }

    /** Settings' crown: signing in alone or cancelling leaves it, setup lifts it, and a sign-out brings it back. */
    @Test
    fun `whether sync is on follows setup and a sign-out`() = runTest {
        val phone = SyncDevice(server, time, "Reading")
        val vm = viewModel(phone, FakePurchases(held = "play-token"), backgroundScope)
        phone.signIn()
        vm.onResumed()
        runCurrent()
        assertEquals(SetupStep.PURCHASE, vm.uiState.value.progress.step)
        assertEquals(false, vm.uiState.value.isOn)

        vm.cancelSetup()
        runCurrent()
        assertEquals(false, vm.uiState.value.isOn)

        phone.signIn()
        vm.onResumed()
        runCurrent()
        vm.restore()
        runCurrent()
        assertEquals(true, vm.uiState.value.isOn)

        server.intercept = { FakeSyncServer.problem(401, "signed_out") }
        phone.runner.sync()
        runCurrent()
        assertEquals(false, vm.uiState.value.isOn)
    }

    @Test
    fun `an account can be deleted and kept before the purchase`() = runTest {
        val phone = SyncDevice(server, time, "Reading")
        val vm = viewModel(phone, FakePurchases(), backgroundScope)
        vm.onResumed()
        runCurrent()
        assertFalse(vm.uiState.value.offersDeletion)

        phone.signIn()
        vm.onResumed()
        runCurrent()
        assertEquals(SetupStep.PURCHASE, vm.uiState.value.progress.step)
        assertTrue(vm.uiState.value.offersDeletion)

        vm.deleteAccount()
        runCurrent()
        assertNotNull(server.deletionDueAt)
        assertEquals(server.deletionDueAt, vm.uiState.value.deletionDueAt)

        vm.keepAccount()
        runCurrent()
        assertNull(server.deletionDueAt)
        assertNull(vm.uiState.value.deletionDueAt)
    }

    @Test
    fun `a deletion confirmed while a step runs waits for it`() = runTest {
        val phone = SyncDevice(server, time, "Reading")
        val purchases = FakePurchases().apply { checking = CompletableDeferred() }
        val vm = viewModel(phone, purchases, backgroundScope)
        phone.signIn()
        vm.onResumed()
        runCurrent()

        vm.deleteAccount()
        runCurrent()
        assertNull(server.deletionDueAt)

        purchases.checking?.complete(Unit)
        runCurrent()
        assertNotNull(server.deletionDueAt)
    }

    @Test
    fun `cancel on the purchase step signs out and keeps no note`() = runTest {
        val phone = SyncDevice(server, time, "Reading")
        val vm = viewModel(phone, FakePurchases(), backgroundScope)
        phone.signIn()
        vm.onResumed()
        runCurrent()

        vm.cancelSetup()
        runCurrent()

        assertEquals(SetupStep.EMAIL, vm.uiState.value.progress.step)
        assertNull(phone.store.token)
        assertNull(phone.store.signedInEmail)
        assertNull(vm.uiState.value.progress.email)
        assertNull(vm.uiState.value.note)
    }

    @Test
    fun `a device signed out after setup shows why on the email step`() = runTest {
        server.entitled = true
        val phone = SyncDevice(server, time, "Reading")
        phone.signIn()
        phone.account.upload()
        server.intercept = { FakeSyncServer.problem(401, "signed_out") }
        phone.runner.sync()
        server.intercept = { null }
        val vm = viewModel(phone, FakePurchases(), backgroundScope)

        vm.onResumed()
        runCurrent()

        assertEquals(SetupStep.EMAIL, vm.uiState.value.progress.step)
        assertEquals(SyncViewModel.Problem.SIGNED_OUT, vm.uiState.value.note)
        assertEquals(SyncTrouble.SIGNED_OUT, phone.store.lastSyncProblem)
    }

    @Test
    fun `only the device being removed says so`() = runTest {
        server.entitled = true
        val phone = SyncDevice(server, time, "Reading")
        phone.signIn()
        phone.account.upload()
        SyncDevice(server, time).signIn()
        val vm = viewModel(phone, FakePurchases(), backgroundScope)
        vm.onResumed()
        runCurrent()
        val other = vm.uiState.value.devices.orEmpty().single { !it.isThisDevice }
        val answer = CompletableDeferred<Unit>()
        server.intercept = {
            answer.await()
            null
        }

        vm.removeDevice(other)
        runCurrent()
        assertEquals(SyncViewModel.Action.REMOVE, vm.uiState.value.working)
        assertEquals(other.device.id, vm.uiState.value.removing)

        answer.complete(Unit)
        runCurrent()
        assertNull(vm.uiState.value.working)
        assertNull(vm.uiState.value.removing)
        assertEquals(1, vm.uiState.value.devices?.size)
    }

    /** Refunded: the finished page offers the purchase again, and paying picks sync back up. */
    @Test
    fun `a revoked purchase is offered again on the finished page`() = runTest {
        server.entitled = true
        val purchases = FakePurchases(held = "play-token")
        val phone = SyncDevice(server, time, "Reading")
        phone.signIn()
        phone.account.upload()
        server.entitled = false
        val vm = viewModel(phone, purchases, backgroundScope)
        vm.onResumed()
        runCurrent()
        vm.syncNow()
        runCurrent()
        assertTrue(vm.uiState.value.offersPurchase)
        assertEquals("₹199", vm.uiState.value.price)

        vm.restore()
        runCurrent()

        assertFalse(vm.uiState.value.offersPurchase)
        assertEquals(listOf("play-token"), purchases.acknowledged)
        assertNull(phone.store.lastSyncProblem)
    }
}
