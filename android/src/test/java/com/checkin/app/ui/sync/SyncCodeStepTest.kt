package com.checkin.app.ui.sync

import com.checkin.app.sync.CodeWait
import com.checkin.app.sync.NoAnswer
import com.checkin.app.sync.PurchaseSettler
import com.checkin.app.sync.SyncReply
import com.checkin.app.testing.FakeSyncPurchases
import com.checkin.app.testing.FakeSyncServer
import com.checkin.app.testing.FakeTimeSource
import com.checkin.app.testing.MainDispatcherRule
import com.checkin.app.testing.SyncDevice
import com.checkin.app.testing.SyncDevice.Companion.DAY
import com.checkin.app.testing.SyncDevice.Companion.NOON
import com.checkin.app.util.MILLIS_PER_SECOND
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** The code step of [SyncViewModel]: what an edit clears, and a code that arrives while the page is read. */
@OptIn(ExperimentalCoroutinesApi::class)
class SyncCodeStepTest {
    @get:Rule val main = MainDispatcherRule()

    private val time = FakeTimeSource(NOON, DAY)
    private val server = FakeSyncServer(NOON)

    private fun TestScope.onCodeStep(): SyncViewModel {
        val device = SyncDevice(server, time, "Reading")
        val purchases = FakeSyncPurchases()
        val vm = SyncViewModel(
            device.account,
            device.store,
            device.runner,
            purchases,
            PurchaseSettler(device.account, device.store, purchases, backgroundScope),
            device.local.isOnFlow(),
            habitOwedName = { false },
            nowMs = time::nowMillis,
        )
        vm.onResumed()
        runCurrent()
        vm.submitEmail("a@example.com")
        runCurrent()
        assertEquals(SetupStep.CODE, vm.uiState.value.progress.step)
        return vm
    }

    @Test
    fun `editing the code clears its problem but never while it signs in`() = runTest {
        val vm = onCodeStep()
        vm.submitCode("000000")
        runCurrent()
        assertEquals(SyncViewModel.Problem.BAD_CODE, vm.uiState.value.problem)

        vm.codeEdited()
        assertNull(vm.uiState.value.problem)

        val answer = CompletableDeferred<SyncReply>()
        server.intercept = { answer.await() }
        vm.submitCode("000001")
        runCurrent()
        val signingIn = vm.uiState.value
        vm.codeEdited()
        assertEquals(SyncViewModel.Action.SIGN_IN, signingIn.working)
        assertEquals(signingIn, vm.uiState.value)
        answer.complete(SyncReply.Unanswered(NoAnswer.OFFLINE))
    }

    @Test
    fun `a code pasted while the screen's arrival is being read is still sent once`() = runTest {
        val vm = onCodeStep()
        val before = server.requests.size

        vm.onResumed()
        vm.submitCode("000000")
        runCurrent()

        assertEquals(1, server.requests.size - before)
        assertEquals(SyncViewModel.Problem.BAD_CODE, vm.uiState.value.problem)
    }

    @Test
    fun `a code typed while a new one is asked for is not sent behind it`() = runTest {
        val vm = onCodeStep()
        advanceTimeBy((CodeWait.DEFAULT_SECONDS + 1) * MILLIS_PER_SECOND)
        val answer = CompletableDeferred<SyncReply?>()
        server.intercept = { answer.await() }
        val before = server.requests.size

        vm.resendCode()
        runCurrent()
        assertEquals(SyncViewModel.Action.RESEND_CODE, vm.uiState.value.working)
        vm.submitCode("000000")
        answer.complete(null)
        runCurrent()

        assertEquals(1, server.requests.size - before)
        assertNull(vm.uiState.value.working)
    }
}
