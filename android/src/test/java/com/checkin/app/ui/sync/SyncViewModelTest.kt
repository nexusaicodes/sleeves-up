package com.checkin.app.ui.sync

import android.app.Activity
import com.checkin.app.sync.CodeWait
import com.checkin.app.sync.GuestPurchaseStatus
import com.checkin.app.sync.NoAnswer
import com.checkin.app.sync.PurchaseSettler
import com.checkin.app.sync.ServerMessage
import com.checkin.app.sync.SyncAccount
import com.checkin.app.sync.SyncPurchases
import com.checkin.app.sync.SyncReply
import com.checkin.app.sync.SyncRequest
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
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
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

        var priced: String? = "₹199"
        var paying = false

        override suspend fun price(): String? = priced

        override suspend fun buy(activity: Activity, accountId: String?) = SyncPurchases.Bought.Cancelled

        /** Held open to keep the purchase step's own check running. */
        var checking: CompletableDeferred<Unit>? = null

        override suspend fun owned(): String? {
            checking?.await()
            return held
        }

        override suspend fun pending(): Boolean = paying

        override suspend fun unacknowledged(): String? = held?.takeIf { it !in acknowledged }

        override val completed = MutableSharedFlow<String>()

        /** The store's sheet, paid. */
        fun sell(token: String): SyncPurchases.Bought {
            held = token
            return SyncPurchases.Bought.Purchased(token)
        }

        override suspend fun acknowledge(purchaseToken: String) {
            acknowledged += purchaseToken
        }
    }

    private fun viewModel(
        device: SyncDevice,
        purchases: SyncPurchases,
        scope: CoroutineScope,
        settler: PurchaseSettler = PurchaseSettler(device.account, device.store, purchases, scope),
        account: SyncAccount = device.account,
        habitOwedName: Boolean = false,
    ) = SyncViewModel(
        account,
        device.store,
        device.runner,
        purchases,
        settler,
        device.local.isOnFlow(),
        habitOwedName = { habitOwedName },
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
        val purchases = FakePurchases()
        val phone = SyncDevice(server, time, "Reading")
        val vm = viewModel(phone, purchases, backgroundScope)
        phone.signIn()
        vm.onResumed()
        runCurrent()
        assertEquals(SetupStep.PURCHASE, vm.uiState.value.progress.step)
        assertEquals("the step names its account", "a@example.com", vm.uiState.value.progress.email)
        assertEquals("₹199", vm.uiState.value.price)

        purchases.held = "play-token"
        vm.restore()
        runCurrent()

        assertEquals(listOf("play-token"), purchases.acknowledged)
        assertEquals(SetupStep.DONE, vm.uiState.value.progress.step)
    }

    /** Settings' crown: signing in alone or cancelling leaves it, setup lifts it, and a sign-out brings it back. */
    @Test
    fun `whether sync is on follows setup and a sign-out`() = runTest {
        val phone = SyncDevice(server, time, "Reading")
        val purchases = FakePurchases()
        val vm = viewModel(phone, purchases, backgroundScope)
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
        purchases.held = "play-token"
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

    @Test
    fun `buying again after a refund registers the new purchase and takes no money while offline`() = runTest {
        server.entitled = true
        val purchases = FakePurchases()
        val phone = SyncDevice(server, time, "Reading")
        phone.signIn()
        phone.account.upload()
        server.entitled = false
        val vm = viewModel(phone, purchases, backgroundScope)
        vm.onResumed()
        runCurrent()
        vm.syncNow()
        runCurrent()

        server.goDown()
        vm.buyThrough { throw AssertionError("the sheet opened") }
        runCurrent()
        assertEquals(SyncViewModel.Problem.OFFLINE, vm.uiState.value.problem)

        server.comeBack()
        vm.buyThrough { purchases.sell("again") }
        runCurrent()
        assertEquals(listOf("again"), purchases.acknowledged)
        assertFalse(vm.uiState.value.offersPurchase)
    }

    // Paying first ---------------------------------------------------------------------------------

    private fun TestScope.signIn(vm: SyncViewModel) {
        vm.submitEmail("a@example.com")
        runCurrent()
        vm.submitCode(FakeSyncServer.CODE)
        runCurrent()
    }

    private fun purchasesSent() = server.requests.count { it.method == "POST" && it.url.endsWith("/purchases") }

    @Test
    fun `paying before signing in turns sync on once an account takes the purchase`() = runTest {
        val purchases = FakePurchases()
        val phone = SyncDevice(server, time, "Reading")
        val vm = viewModel(phone, purchases, backgroundScope)
        vm.onResumed()
        runCurrent()
        assertEquals("₹199", vm.uiState.value.price)

        var tie: String? = "unasked"
        vm.buyThrough { accountId ->
            tie = accountId
            purchases.sell("play-token")
        }
        runCurrent()
        assertNull("no account to tie it to", tie)
        assertTrue(vm.uiState.value.held)
        assertEquals(SetupStep.EMAIL, vm.uiState.value.progress.step)
        assertEquals(0, purchasesSent())

        signIn(vm)
        assertEquals(SetupStep.DONE, vm.uiState.value.progress.step)
        assertEquals(1, purchasesSent())
        assertEquals(listOf("play-token"), purchases.acknowledged)
        assertFalse(vm.uiState.value.paidTwice)
        assertNull(phone.store.guestPurchaseStatus)
    }

    @Test
    fun `a purchase made before the app closed is held at the next opening and sold only once`() = runTest {
        val purchases = FakePurchases(held = "play-token")
        val vm = viewModel(SyncDevice(server, time, "Reading"), purchases, backgroundScope)
        vm.onResumed()
        runCurrent()
        assertTrue(vm.uiState.value.held)

        vm.buyThrough { throw AssertionError("the sheet opened") }
        runCurrent()
        assertNull(vm.uiState.value.problem)
    }

    /** Play refunds a purchase no account took within three days. */
    @Test
    fun `a purchase refunded while signed out is offered again and one the store cannot check is not`() = runTest {
        val purchases = FakePurchases()
        val phone = SyncDevice(server, time, "Reading")
        phone.store.guestPurchaseStatus = GuestPurchaseStatus.PAID
        val vm = viewModel(phone, purchases, backgroundScope)
        purchases.priced = null
        vm.onResumed()
        runCurrent()
        assertTrue("the store did not answer", vm.uiState.value.held)

        purchases.priced = "₹199"
        vm.onResumed()
        runCurrent()
        assertFalse(vm.uiState.value.held)
        assertNull(phone.store.guestPurchaseStatus)
    }

    @Test
    fun `a cancelled payment says nothing and a failed one says so until sign-in begins`() = runTest {
        val vm = viewModel(SyncDevice(server, time, "Reading"), FakePurchases(), backgroundScope)
        vm.onResumed()
        runCurrent()
        vm.buyThrough { SyncPurchases.Bought.Cancelled }
        runCurrent()
        assertNull(vm.uiState.value.problem)
        vm.buyThrough { SyncPurchases.Bought.Failed }
        runCurrent()
        assertEquals(SyncViewModel.Problem.PURCHASE_FAILED, vm.uiState.value.problem)
        assertFalse(vm.uiState.value.held)

        vm.beginSignIn()
        assertNull(vm.uiState.value.problem)
    }

    @Test
    fun `a pending payment is said and moves the page on once it completes`() = runTest {
        val purchases = FakePurchases()
        val phone = SyncDevice(server, time, "Reading")
        val settler = PurchaseSettler(phone.account, phone.store, purchases, backgroundScope)
        val vm = viewModel(phone, purchases, backgroundScope, settler)
        settler.settleSoon()
        purchases.paying = true
        vm.onResumed()
        runCurrent()
        assertTrue(vm.uiState.value.pending)

        purchases.paying = false
        purchases.held = "slow"
        purchases.completed.emit("slow")
        runCurrent()
        assertTrue(vm.uiState.value.held)
        assertFalse(vm.uiState.value.pending)
        assertEquals("signed out, nothing is sent", 0, purchasesSent())
    }

    @Test
    fun `signing in to a paid account after paying says so and leaves the new purchase unacknowledged`() = runTest {
        server.entitled = true
        val purchases = FakePurchases()
        val phone = SyncDevice(server, time, "Reading")
        val vm = viewModel(phone, purchases, backgroundScope)
        vm.onResumed()
        runCurrent()
        vm.buyThrough { purchases.sell("second") }
        runCurrent()
        signIn(vm)
        assertEquals(SetupStep.DONE, vm.uiState.value.progress.step)
        assertTrue(vm.uiState.value.paidTwice)
        PurchaseSettler(phone.account, phone.store, purchases, backgroundScope).settleUnacknowledged()
        assertEquals(emptyList<String>(), purchases.acknowledged)

        vm.onResumed()
        runCurrent()
        assertTrue("kept until read", vm.uiState.value.paidTwice)
        vm.dismissPaidTwice()
        vm.onResumed()
        runCurrent()
        assertFalse(vm.uiState.value.paidTwice)
    }

    /** The reply to the registration is lost, so the account may already owe its entitlement to this purchase. */
    @Test
    fun `a purchase once sent to an account is never called a second payment`() = runTest {
        val purchases = FakePurchases()
        val phone = SyncDevice(server, time, "Reading")
        val vm = viewModel(phone, purchases, backgroundScope)
        vm.onResumed()
        runCurrent()
        vm.buyThrough { purchases.sell("play-token") }
        runCurrent()
        server.intercept = { request ->
            if (request.url.endsWith("/purchases")) {
                server.answer(request)
                SyncReply.Unanswered(NoAnswer.TIMEOUT)
            } else {
                null
            }
        }
        signIn(vm)
        assertEquals(SetupStep.PURCHASE, vm.uiState.value.progress.step)
        assertEquals(SyncViewModel.Problem.TIMEOUT, vm.uiState.value.problem)
        assertTrue("Restore alone, never Buy", vm.uiState.value.held)

        server.comeBack()
        vm.cancelSetup()
        runCurrent()
        signIn(vm)
        assertEquals(SetupStep.DONE, vm.uiState.value.progress.step)
        assertFalse(vm.uiState.value.paidTwice)
    }

    @Test
    fun `an already owned answer holds the purchase or says it did not go through`() = runTest {
        val purchases = FakePurchases()
        val vm = viewModel(SyncDevice(server, time, "Reading"), purchases, backgroundScope)
        vm.onResumed()
        runCurrent()
        vm.buyThrough { SyncPurchases.Bought.AlreadyOwned }
        runCurrent()
        assertEquals(SyncViewModel.Problem.PURCHASE_FAILED, vm.uiState.value.problem)
        vm.buyThrough {
            purchases.held = "bought-elsewhere"
            SyncPurchases.Bought.AlreadyOwned
        }
        runCurrent()
        assertTrue(vm.uiState.value.held)
    }

    @Test
    fun `a slow payment is called a second one only once it is paid`() = runTest {
        server.entitled = true
        val purchases = FakePurchases()
        val phone = SyncDevice(server, time, "Reading")
        val vm = viewModel(phone, purchases, backgroundScope)
        vm.onResumed()
        runCurrent()
        vm.buyThrough { SyncPurchases.Bought.Pending }
        runCurrent()
        signIn(vm)
        assertEquals(SetupStep.DONE, vm.uiState.value.progress.step)
        assertFalse("nothing is paid yet", vm.uiState.value.paidTwice)

        purchases.held = "slow"
        vm.onResumed()
        runCurrent()
        assertTrue(vm.uiState.value.paidTwice)

        purchases.acknowledged += "slow"
        vm.onResumed()
        runCurrent()
        assertFalse("an account holds it", vm.uiState.value.paidTwice)
    }

    @Test
    fun `a slow payment an unpaid account takes is no second one`() = runTest {
        val purchases = FakePurchases()
        val phone = SyncDevice(server, time, "Reading")
        val vm = viewModel(phone, purchases, backgroundScope)
        vm.onResumed()
        runCurrent()
        vm.buyThrough { SyncPurchases.Bought.Pending }
        runCurrent()
        purchases.held = "slow"
        signIn(vm)
        assertEquals(SetupStep.DONE, vm.uiState.value.progress.step)
        assertEquals(listOf("slow"), purchases.acknowledged)
        assertNull(phone.store.guestPurchaseStatus)
    }

    @Test
    fun `a registration that leaves the account unpaid is said once and not acknowledged`() = runTest {
        val purchases = FakePurchases(held = "play-token")
        val phone = SyncDevice(server, time, "Reading")
        val vm = viewModel(phone, purchases, backgroundScope)
        vm.onResumed()
        runCurrent()
        server.intercept = { request ->
            if (request.url.endsWith("/purchases")) {
                server.answer(SyncRequest("GET", FakeSyncServer.ROOT + "account", token = request.token))
            } else {
                null
            }
        }
        signIn(vm)
        assertEquals(SetupStep.PURCHASE, vm.uiState.value.progress.step)
        assertEquals(SyncViewModel.Problem.NOT_PAID, vm.uiState.value.problem)
        assertEquals(1, purchasesSent())
        assertTrue(purchases.acknowledged.isEmpty())
    }

    // First run's join -----------------------------------------------------------------------------

    /** The account's record out of reach, its sign-in and account not. */
    private fun recordOutOfReach() {
        server.intercept = {
            if ("/log" in it.url || "/snapshot" in it.url) SyncReply.Unanswered(NoAnswer.OFFLINE) else null
        }
    }

    /** Tries until four attempts have failed, checking the count after each. */
    private fun TestScope.failFourTimes(vm: SyncViewModel) {
        (1..4).forEach { attempt ->
            if (attempt > 1) vm.retryDownload()
            runCurrent()
            assertTrue(vm.uiState.value.downloading)
            assertEquals(SyncViewModel.Problem.OFFLINE, vm.uiState.value.problem)
            assertEquals(attempt, vm.uiState.value.downloadFailures)
        }
    }

    private suspend fun accountWithARecord() {
        server.entitled = true
        val other = SyncDevice(server, time, "Reading")
        other.signIn()
        other.account.upload()
        assertTrue(server.hasRecord)
    }

    @Test
    fun `each failed download counts and one that lands ends the join`() = runTest {
        accountWithARecord()
        val vm = viewModel(SyncDevice(server, time), FakePurchases(), backgroundScope, habitOwedName = true)
        vm.startJoin()
        runCurrent()
        recordOutOfReach()
        signIn(vm)
        failFourTimes(vm)

        server.comeBack()
        vm.retryDownload()
        runCurrent()
        assertEquals(false, vm.uiState.value.joining)
    }

    @Test
    fun `each failed first upload counts`() = runTest {
        server.entitled = true
        val vm = viewModel(SyncDevice(server, time), FakePurchases(), backgroundScope, habitOwedName = true)
        vm.startJoin()
        runCurrent()
        recordOutOfReach()
        signIn(vm)
        failFourTimes(vm)
    }

    @Test
    fun `each failed read of the account counts once the app is opened again`() = runTest {
        accountWithARecord()
        val phone = SyncDevice(server, time)
        phone.signIn()
        val reopened =
            SyncAccount(phone.api, phone.store, phone.local, phone.runner, phone.effects, backgroundScope, "Test phone")
        val vm = viewModel(phone, FakePurchases(), backgroundScope, account = reopened, habitOwedName = true)
        server.goDown()
        vm.onResumed()
        failFourTimes(vm)
    }

    @Test
    fun `a failed step outside first run's join counts no attempt`() = runTest {
        server.entitled = true
        val vm = viewModel(SyncDevice(server, time, "Reading"), FakePurchases(), backgroundScope)
        vm.onResumed()
        runCurrent()
        recordOutOfReach()
        signIn(vm)
        assertEquals(SyncViewModel.Problem.OFFLINE, vm.uiState.value.problem)
        assertEquals(0, vm.uiState.value.downloadFailures)
    }

    @Test
    fun `an account another device set up meanwhile that cannot be read says so`() = runTest {
        server.entitled = true
        val vm = viewModel(SyncDevice(server, time, "Reading"), FakePurchases(), backgroundScope)
        vm.onResumed()
        runCurrent()
        var taken = false
        server.intercept = {
            when {
                taken -> SyncReply.Unanswered(NoAnswer.TIMEOUT)
                it.url.endsWith("/snapshots") -> {
                    taken = true
                    FakeSyncServer.problem(409, "account_has_record")
                }
                else -> null
            }
        }
        signIn(vm)
        assertEquals(SyncViewModel.Problem.TIMEOUT, vm.uiState.value.problem)
        assertEquals(1, server.requests.count { it.url.endsWith("/snapshots") })
    }
}
