package com.checkin.app.ui.sync

import com.checkin.app.sync.PurchaseSettler
import com.checkin.app.sync.SyncPurchases
import com.checkin.app.sync.SyncTrouble
import com.checkin.app.testing.FakeSyncPurchases
import com.checkin.app.testing.FakeSyncServer
import com.checkin.app.testing.FakeTimeSource
import com.checkin.app.testing.MainDispatcherRule
import com.checkin.app.testing.SyncDevice
import com.checkin.app.testing.SyncDevice.Companion.DAY
import com.checkin.app.testing.SyncDevice.Companion.NOON
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** A sign-in the server dropped: asked for again on the email page, past the introduction that sells. */
@OptIn(ExperimentalCoroutinesApi::class)
class SyncSignedOutTest {
    @get:Rule val main = MainDispatcherRule()

    private val time = FakeTimeSource(NOON, DAY)
    private val server = FakeSyncServer(NOON)

    private fun TestScope.viewModel(device: SyncDevice, purchases: SyncPurchases) = SyncViewModel(
        device.account,
        device.store,
        device.runner,
        purchases,
        PurchaseSettler(device.account, device.store, purchases, backgroundScope),
        device.local.isOnFlow(),
        habitOwedName = { false },
        nowMs = time::nowMillis,
    )

    @Test
    fun `a sign-in dropped before setup finished stays on the email page while a code is asked for`() = runTest {
        val phone = SyncDevice(server, time, "Reading")
        phone.signIn()
        server.intercept = { FakeSyncServer.problem(401, "signed_out") }
        val purchases = FakeSyncPurchases(held = "token")
        val vm = viewModel(phone, purchases)
        vm.onResumed()
        runCurrent()
        assertEquals(SetupStep.EMAIL, vm.uiState.value.progress.step)
        assertEquals(SyncViewModel.Problem.SIGNED_OUT, vm.uiState.value.problem)
        assertTrue(vm.uiState.value.held)
        assertFalse(vm.uiState.value.paidAwaitingAccount)
        purchases.held = null
        vm.onResumed()
        runCurrent()
        assertFalse(vm.uiState.value.held)
        assertTrue(vm.uiState.value.skipsIntro)

        server.intercept = { FakeSyncServer.problem(429, "rate_limited") }
        vm.submitEmail("a@example.com")
        runCurrent()
        assertEquals(SyncViewModel.Problem.RATE_LIMITED, vm.uiState.value.problem)
        assertTrue(vm.uiState.value.skipsIntro)

        vm.cancelSetup()
        runCurrent()
        assertFalse(vm.uiState.value.skipsIntro)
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
        val vm = viewModel(phone, FakeSyncPurchases(held = "token"))

        vm.onResumed()
        runCurrent()

        assertEquals(SetupStep.EMAIL, vm.uiState.value.progress.step)
        assertEquals(SyncViewModel.Problem.SIGNED_OUT, vm.uiState.value.note)
        assertEquals(SyncTrouble.SIGNED_OUT, phone.store.lastSyncProblem)
        assertTrue(vm.uiState.value.held)
        assertFalse(vm.uiState.value.paidAwaitingAccount)
    }

    @Test
    fun `a deleted account's purchase still held asks for an account to be set up`() = runTest {
        server.entitled = true
        val phone = SyncDevice(server, time, "Reading")
        phone.signIn()
        phone.account.upload()
        phone.store.deletionDueAt = time.now - 1
        server.intercept = { FakeSyncServer.problem(401, "signed_out") }
        phone.runner.sync()
        server.intercept = { null }
        val vm = viewModel(phone, FakeSyncPurchases(held = "token"))

        vm.onResumed()
        runCurrent()

        assertEquals(SyncViewModel.Problem.ACCOUNT_DELETED, vm.uiState.value.note)
        assertTrue(vm.uiState.value.paidAwaitingAccount)
        assertFalse(vm.uiState.value.justPaid)
    }
}
