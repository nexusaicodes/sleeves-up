package com.checkin.app.ui.sync

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.checkin.app.CheckInApplication
import com.checkin.app.platform.guarded
import com.checkin.app.sync.ApiResult
import com.checkin.app.sync.CodeWait
import com.checkin.app.sync.DeviceRep
import com.checkin.app.sync.DeviceStore
import com.checkin.app.sync.GuestPurchaseStatus
import com.checkin.app.sync.JoinPreview
import com.checkin.app.sync.NoAnswer
import com.checkin.app.sync.PurchaseSettler
import com.checkin.app.sync.RoundOutcome
import com.checkin.app.sync.ServerMessage
import com.checkin.app.sync.SetupStage
import com.checkin.app.sync.SyncAccount
import com.checkin.app.sync.SyncProblem
import com.checkin.app.sync.SyncPurchases
import com.checkin.app.sync.SyncRunner
import com.checkin.app.sync.SyncSetupRules
import com.checkin.app.sync.SyncTrouble
import com.checkin.app.sync.UploadResult
import com.checkin.app.util.MILLIS_PER_SECOND
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The Sync screen's steps, as drawn: [SetupStage] with the account read and the automatic steps folded in. */
enum class SetupStep { EMAIL, CODE, PURCHASE, WORKING, MERGE_PREVIEW, DONE }

/** The step, and the address: the one the code went to on the code step, the one signed in with after it. */
data class SetupProgress(val step: SetupStep = SetupStep.EMAIL, val email: String? = null)

/**
 * The Sync screen: setup step by step ([SyncAccount]), each step worked out from facts on every
 * resume, then sync's state once it is on (docs/app-data.md §9, Setup).
 *
 * While a call runs, [UiState.working] names the action, whose button says so in its own words: the
 * app draws no spinner. A call that fails leaves a [Problem] and the step where it was, so the
 * step's own button is the retry. **Cancel** before setup completes signs out and keeps the record;
 * once set up there is no way back out. The steps that need no answer (reading the account, the
 * first upload, a join with nothing of this device's own to merge) run by themselves on the
 * [SetupStep.WORKING] page.
 *
 * The same flow serves first run's sign-in ([JoinAccountScreen]) while [UiState.joining] is set: a
 * habit is owed a name and a setup is unfinished, which can only mean a join begun from naming.
 */
@Suppress("TooManyFunctions", "LongParameterList") // One seam per parameter.
class SyncViewModel(
    private val account: SyncAccount,
    private val store: DeviceStore,
    private val runner: SyncRunner,
    private val purchases: SyncPurchases,
    private val settler: PurchaseSettler,
    private val isOn: Flow<Boolean>,
    private val habitOwedName: suspend () -> Boolean,
    private val nowMs: () -> Long,
) : ViewModel() {

    enum class Problem {
        OFFLINE,
        TIMEOUT,
        SERVER,
        RATE_LIMITED,
        BAD_CODE,
        CODE_EXPIRED,
        NOT_PAID,
        PURCHASE_FAILED,
        PURCHASE_CLAIMED,
        UPDATE_NEEDED,
        UNREADABLE,
        TOO_LARGE,

        /** The server no longer knows this device's sign-in. */
        SIGNED_OUT,

        /** The account was deleted, as the device last saw it due. */
        ACCOUNT_DELETED,

        /** Something on this device failed: its database or keystore. */
        DEVICE,
    }

    enum class Action { SEND_CODE, RESEND_CODE, SIGN_IN, BUY, RESTORE, MERGE, SYNC, CANCEL, DELETE, KEEP, REMOVE }

    /** One device of the account, for the list on the finished page. */
    data class DeviceRow(
        val name: String?,
        val platform: String?,
        val lastSeenAt: Long?,
        val isThisDevice: Boolean,
        val device: DeviceRep,
    )

    data class Status(val lastSyncedAt: Long?, val problem: Problem?, val owesPush: Boolean)

    data class UiState(
        val progress: SetupProgress = SetupProgress(),
        val loaded: Boolean = false,
        /** Whether sync is set up on this install; null until read. */
        val isOn: Boolean? = null,
        val working: Action? = null,
        val problem: Problem? = null,
        val message: ServerMessage? = null,
        val price: String? = null,
        val preview: JoinPreview? = null,
        val pending: Boolean = false,
        /** The store holds a purchase no account has taken yet, so none is offered. */
        val held: Boolean = false,
        /** The purchase [held] was made, or came through, while this screen was open: greeted once ([PaidMoment]). */
        val justPaid: Boolean = false,
        /** Paid here, then signed in to an account that had already paid ([GuestPurchaseStatus.DUPLICATE]). */
        val paidTwice: Boolean = false,
        val joining: Boolean? = null,
        /** Steps that ended in a problem on first run's download page. */
        val downloadFailures: Int = 0,
        val codeWait: Int = 0,
        val refusedEmail: String? = null,
        val status: Status? = null,
        val devices: List<DeviceRow>? = null,
        val removing: String? = null,
        val syncing: Boolean = false,
        val deletionDueAt: Long? = null,
        val note: Problem? = null,
        /** The server dropped the sign-in since setup last started; it outlives the problem that said so. */
        val signedOut: Boolean = false,
        val hasToken: Boolean = false,
    ) {
        val busy: Boolean get() = working != null

        /**
         * The email step opens past the introduction: a purchase already made leaves nothing to sell, and a
         * sign-in the server dropped is asked for again on the email page.
         */
        val skipsIntro: Boolean get() = held || signedOut || note != null

        /**
         * Paid for, with no account known to take the purchase: the email page sets one up. A dropped
         * sign-in had an account already, so its page asks for the email alone.
         */
        val paidAwaitingAccount: Boolean get() = held && !signedOut && note != Problem.SIGNED_OUT

        /** Setup back at its start, keeping what is observed rather than set by a step. */
        fun startedOver() = UiState(loaded = true, isOn = isOn, joining = false, syncing = syncing)

        /** The seconds a code for [email] must still wait, 0 when it may be asked for. */
        fun codeWaitFor(email: String): Int = if (CodeWait.holds(email, refusedEmail)) codeWait else 0

        /** On a first-run join: the account's record is on its way, and there is no way back. */
        val downloading: Boolean get() = joining == true && progress.step in DOWNLOAD_STEPS

        /** The account's purchase was refunded or revoked, so the finished page offers it again. */
        val offersPurchase: Boolean get() = progress.step == SetupStep.DONE && status?.problem == Problem.NOT_PAID

        /** The device is signed in, so the account can be deleted; not while a step runs by itself. */
        val offersDeletion: Boolean
            get() = when (progress.step) {
                SetupStep.EMAIL, SetupStep.CODE -> false
                SetupStep.WORKING -> problem != null
                SetupStep.PURCHASE, SetupStep.MERGE_PREVIEW, SetupStep.DONE -> true
            }
    }

    private val steps = Mutex()
    private var current: Job? = null
    private var countdown: Job? = null
    private var plan: SyncAccount.JoinPlan? = null

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    init {
        // `AppRoot` draws nothing until this is known, so it waits on no screen and no network call.
        viewModelScope.launch {
            val owes = owesJoin(account.stage())
            _uiState.update { if (it.joining == null) it.copy(joining = owes) else it }
        }
        viewModelScope.launch { isOn.collect { on -> _uiState.update { it.copy(isOn = on) } } }
        viewModelScope.launch {
            settler.settled.collect {
                steps.withLock {
                    runStep(null) {
                        if (_uiState.value.progress.step == SetupStep.EMAIL) readStore()
                        if (_uiState.value.run { progress.step == SetupStep.PURCHASE || offersPurchase }) {
                            account.refresh()
                            paid()
                        }
                    }
                }
            }
        }
        viewModelScope.launch { runner.running.collect { syncing -> _uiState.update { it.copy(syncing = syncing) } } }
        val endedBefore = runner.roundsEnded.value
        viewModelScope.launch {
            runner.roundsEnded.collect { ended ->
                if (ended != endedBefore && _uiState.value.progress.step == SetupStep.DONE) load { refreshStatus() }
            }
        }
    }

    fun onResumed() = launchStep(null) { advance() }

    /** Works out the step from the facts, running the steps that need no answer. */
    private suspend fun advance() {
        val stage = account.stage()
        val joining = _uiState.value.joining ?: owesJoin(stage)
        val paidTwice = owesRefund()
        _uiState.update {
            it.copy(
                loaded = true,
                joining = joining,
                hasToken = store.token != null,
                note = noteOf(store.lastSyncProblem),
                deletionDueAt = store.deletionDueAt,
                paidTwice = paidTwice,
            )
        }
        when (stage) {
            SetupStage.EMAIL -> email()
            SetupStage.CODE -> show(SetupStep.CODE)
            SetupStage.READING_ACCOUNT -> readAccount()
            SetupStage.PURCHASE -> purchase()
            SetupStage.UPLOAD -> upload()
            SetupStage.JOIN -> join()
            SetupStage.DONE -> {
                show(SetupStep.DONE)
                if (_uiState.value.joining == true) _uiState.update { it.copy(joining = false) }
                load { refreshStatus() }
            }
        }
    }

    /** A second payment to give back: paid, and acknowledged for no account, so Play still refunds it. */
    private suspend fun owesRefund(): Boolean =
        store.guestPurchaseStatus == GuestPurchaseStatus.DUPLICATE && purchases.unacknowledged() != null

    private suspend fun owesJoin(stage: SetupStage): Boolean = SyncSetupRules.showsFirstRunJoin(
        habitOwedName = habitOwedName(),
        hasToken = store.token != null,
        pendingEmail = store.pendingSignInEmail,
        isSetUp = stage == SetupStage.DONE,
    )

    /** The email step, which first run's join opens on with nothing to sell. */
    private suspend fun email() {
        val paid = store.guestPurchaseStatus == GuestPurchaseStatus.PAID
        _uiState.update { it.copy(held = it.held || paid) }
        show(SetupStep.EMAIL)
        if (_uiState.value.joining != true) load { readStore() }
    }

    /** The price, and whether the store already holds a purchase or one still being paid for. */
    private suspend fun readStore() {
        val heldBefore = _uiState.value.held
        val price = purchases.price()
        val owned = purchases.owned() != null
        val pending = !owned && purchases.pending()
        // A store that gave its price has answered, so a purchase it does not list was refunded.
        val refunded = heldBefore && !owned && price != null
        if (refunded) store.guestPurchaseStatus = null
        _uiState.update {
            it.copy(
                price = price,
                held = (it.held && !refunded) || owned,
                justPaid = (it.justPaid && !refunded) || (it.pending && owned),
                pending = pending,
            )
        }
    }

    private suspend fun readAccount() {
        show(SetupStep.WORKING)
        when (val read = account.refresh()) {
            is ApiResult.Ok -> if (read.value != null) advance()
            else -> fail(read)
        }
    }

    private suspend fun purchase() {
        val token = purchases.owned()
        _uiState.update { it.copy(held = token != null, working = if (token != null) Action.RESTORE else it.working) }
        show(SetupStep.PURCHASE) { loadPrice() }
        // Paid before signing in, or paid earlier and never registered: no need to buy again.
        if (token != null) register(token)
    }

    private suspend fun upload() {
        show(SetupStep.WORKING)
        when (val result = account.upload()) {
            UploadResult.Done -> advance()
            // Another device set the account up meanwhile: read it again and join.
            UploadResult.AccountHasRecord -> when (val read = account.refresh()) {
                is ApiResult.Ok -> advance()
                else -> fail(read)
            }
            is UploadResult.Failed -> showOutcome(result.outcome)
        }
    }

    private suspend fun join() {
        val ready = plan ?: when (val prepared = account.prepareJoin()) {
            is SyncAccount.Prepared.Ready -> prepared.plan.also { plan = it }
            is SyncAccount.Prepared.Failed -> {
                show(SetupStep.WORKING)
                return showOutcome(prepared.outcome)
            }
        }
        if (ready.skipsPreview || _uiState.value.joining == true) {
            show(SetupStep.WORKING)
            commitJoin(ready)
        } else {
            _uiState.update { it.copy(progress = SetupProgress(SetupStep.MERGE_PREVIEW), preview = ready.preview) }
        }
    }

    private suspend fun commitJoin(ready: SyncAccount.JoinPlan) {
        val outcome = account.join(ready)
        plan = null
        if (outcome is RoundOutcome.Stopped && outcome.trouble != null) showOutcome(outcome)
        advance()
        if (outcome == RoundOutcome.Failed) sayDeviceProblem()
    }

    private suspend fun show(step: SetupStep, onArrive: suspend () -> Unit = {}) {
        val email = store.pendingSignInEmail ?: store.signedInEmail
        _uiState.update { it.copy(progress = SetupProgress(step, email), preview = null) }
        onArrive()
    }

    private fun loadPrice() = load { _uiState.update { it.copy(price = purchases.price()) } }

    // The steps ----------------------------------------------------------------------------------

    fun submitEmail(email: String) = launchStep(Action.SEND_CODE) {
        if (requestCode(email.trim())) advance()
    }

    fun resendCode() = launchStep(Action.RESEND_CODE) {
        val email = store.pendingSignInEmail ?: return@launchStep
        requestCode(email)
    }

    /** Asks for a code unless [email] must wait, and holds the next one. Whether a code was sent. */
    private suspend fun requestCode(email: String): Boolean {
        if (_uiState.value.codeWaitFor(email) > 0) return false
        val result = account.requestCode(email)
        if (result is ApiResult.Ok) {
            startCodeWait(CodeWait.DEFAULT_SECONDS, refusedEmail = null)
            return true
        }
        val refusal = (result as? ApiResult.Refused)?.problem
        if (refusal?.code == SyncProblem.Code.RATE_LIMITED) {
            startCodeWait(CodeWait.afterRefusal(refusal.retryAfterSeconds), refusedEmail = email)
        }
        fail(result)
        return false
    }

    fun changeEmail() = launchStep(null) {
        account.changeEmail()
        advance()
    }

    /** A problem is about the code as it was, so it goes as the code is edited. */
    fun codeEdited() = _uiState.update { if (it.busy) it else it.copy(problem = null, message = null) }

    /**
     * Waits for the arrival's read, which a code pasted as the app comes back from the mail meets. Behind
     * another action it is dropped: waiting there, it would outlive a Back that stops that action.
     */
    fun submitCode(code: String) {
        if (_uiState.value.busy) return
        launchInTurn(Action.SIGN_IN) { signIn(code.trim()) }
    }

    private suspend fun signIn(code: String) {
        when (val result = account.signIn(code)) {
            is ApiResult.Ok -> {
                // Said here alone: on any later read, a paid account may owe that to this very purchase.
                if (store.guestPurchaseStatus != null && result.value.account?.entitled == true) {
                    store.guestPurchaseStatus = GuestPurchaseStatus.DUPLICATE
                }
                advance()
            }
            else -> fail(result)
        }
    }

    fun buy(activity: Activity) = buyThrough { accountId -> purchases.buy(activity, accountId) }

    /**
     * Buys through [sheet], the store's own. Signed in, the purchase is registered at once; signed out,
     * it waits for the sign-in that follows, and nothing is sold to a store account that already holds it.
     */
    internal fun buyThrough(sheet: suspend (accountId: String?) -> SyncPurchases.Bought) = launchStep(Action.BUY) {
        val signedIn = store.token != null
        if (!signedIn && purchases.owned() != null) return@launchStep hold()
        // The links kept while the account was paid for hold none to register a purchase by, so they are
        // read again before any money is taken.
        if (_uiState.value.offersPurchase) {
            val read = account.refresh()
            if (read !is ApiResult.Ok) return@launchStep fail(read)
            if (read.value?.entitled == true) return@launchStep paid()
        }
        when (val bought = sheet(store.accountId)) {
            is SyncPurchases.Bought.Purchased -> if (signedIn) {
                register(bought.purchaseToken)
            } else {
                store.guestPurchaseStatus = GuestPurchaseStatus.PAID
                hold(justPaid = true)
            }
            SyncPurchases.Bought.AlreadyOwned -> alreadyOwned(signedIn)
            SyncPurchases.Bought.Pending -> {
                if (!signedIn) store.guestPurchaseStatus = GuestPurchaseStatus.PENDING
                _uiState.update { it.copy(pending = true) }
            }
            SyncPurchases.Bought.Cancelled -> Unit
            SyncPurchases.Bought.Failed -> say(Problem.PURCHASE_FAILED)
        }
    }

    private suspend fun alreadyOwned(signedIn: Boolean) {
        val token = purchases.owned()
        when {
            token == null && purchases.pending() -> _uiState.update { it.copy(pending = true) }
            token == null -> say(Problem.PURCHASE_FAILED)
            signedIn -> register(token)
            else -> hold()
        }
    }

    private fun hold(justPaid: Boolean = false) =
        _uiState.update { it.copy(held = true, justPaid = justPaid, pending = false) }

    /** The moment after paying has played, or was tapped away. */
    fun endPaidMoment() = _uiState.update { it.copy(justPaid = false) }

    /** Leaves the introduction for the email step, whose field shows no problem of the store's. */
    fun beginSignIn() = say(null)

    /** The note that this account had already paid has been read. */
    fun dismissPaidTwice() {
        store.guestPurchaseStatus = null
        _uiState.update { it.copy(paidTwice = false) }
    }

    /** "Restore purchase": the account read afresh, else a purchase this store account holds. */
    fun restore() = launchStep(Action.RESTORE) {
        when (val read = account.refresh()) {
            is ApiResult.Ok -> if (read.value?.entitled == true) {
                paid()
            } else {
                purchases.owned()?.let { register(it) } ?: say(Problem.NOT_PAID)
            }
            else -> fail(read)
        }
    }

    private suspend fun register(purchaseToken: String) {
        // From here the server may hold it, whatever is heard back, so it is never called a second payment.
        store.guestPurchaseStatus = null
        when (val result = account.registerPurchase(SyncPurchases.PRODUCT_ID, purchaseToken)) {
            is ApiResult.Ok -> {
                // Going on would come straight back here, to register it again without end.
                if (!result.value.entitled) return say(Problem.NOT_PAID)
                purchases.acknowledge(purchaseToken)
                _uiState.update { it.copy(held = false) }
                runner.resume(entitled = true)
                paid()
            }
            else -> {
                fail(result)
                // The store calls it unpaid, so it may be bought again.
                if (_uiState.value.problem == Problem.PURCHASE_FAILED) _uiState.update { it.copy(held = false) }
            }
        }
    }

    /** The purchase is in: setup goes on, or a device already set up syncs what waited. */
    private suspend fun paid() {
        if (_uiState.value.offersPurchase) runner.sync()
        advance()
    }

    fun confirmMerge() = launchStep(Action.MERGE) {
        val ready = plan ?: return@launchStep advance()
        commitJoin(ready)
    }

    fun syncNow() = launchStep(Action.SYNC) {
        val outcome = runner.sync()
        if (outcome is RoundOutcome.SignedOut) advance()
        refreshStatus()
        if (outcome == RoundOutcome.Failed) sayDeviceProblem()
    }

    /** First run's sign-in: the setup flow begins, held until the account's record arrives. */
    fun startJoin() = launchStep(null) {
        _uiState.update { it.copy(joining = true, downloadFailures = 0) }
        advance()
    }

    /** Back to naming, signed out. Refused once the download has begun. */
    fun leaveJoin() {
        if (_uiState.value.downloading) return
        interrupt {
            account.cancel()
            countdown?.cancel()
            _uiState.update { it.startedOver() }
        }
    }

    fun retryDownload() = launchStep(null) { advance() }

    /** "Cancel" before setup has finished: signed out, the record kept, the flow from its start. */
    fun cancelSetup() {
        if (_uiState.value.progress.step == SetupStep.DONE) return
        interrupt {
            account.cancel()
            plan = null
            countdown?.cancel()
            _uiState.update { it.startedOver() }
            advance()
        }
    }

    /**
     * "Delete sync account", called once device unlock passed, or at once with no screen lock to ask
     * for. It waits for a step under way rather than being dropped, since the user has confirmed it.
     */
    fun deleteAccount() = launchInTurn(Action.DELETE) {
        // The step it waited for can have ended in the account being forgotten.
        if (store.token == null) return@launchInTurn
        when (val result = account.requestDeletion()) {
            is ApiResult.Ok -> _uiState.update { it.copy(deletionDueAt = result.value) }
            else -> fail(result)
        }
    }

    fun keepAccount() = launchStep(Action.KEEP) {
        when (val result = account.cancelDeletion()) {
            is ApiResult.Ok -> _uiState.update { it.copy(deletionDueAt = null) }
            else -> fail(result)
        }
    }

    fun removeDevice(row: DeviceRow) = launchStep(Action.REMOVE) {
        _uiState.update { it.copy(removing = row.device.id) }
        when (val result = account.removeDevice(row.device)) {
            is ApiResult.Ok -> refreshStatus()
            else -> fail(result)
        }
    }

    // State ------------------------------------------------------------------------------------------

    private suspend fun refreshStatus() {
        val me = store.deviceId
        val devices = (account.devices() as? ApiResult.Ok)?.value?.map {
            DeviceRow(it.model.ifBlank { null }, it.platform, it.lastActiveAt, it.current || it.id == me, it)
        }?.sortedWith(compareByDescending<DeviceRow> { it.isThisDevice }.thenByDescending { it.lastSeenAt ?: 0 })
        val owes = runner.owesPush()
        _uiState.update {
            it.copy(
                status = Status(store.lastSyncedAt, troubleProblem(store.lastSyncProblem), owes),
                devices = devices ?: it.devices,
                deletionDueAt = store.deletionDueAt,
                note = noteOf(store.lastSyncProblem),
                hasToken = store.token != null,
            )
        }
        if (_uiState.value.run { offersPurchase && price == null }) loadPrice()
        if (store.token == null && _uiState.value.progress.step == SetupStep.DONE) advance()
    }

    private suspend fun showOutcome(outcome: RoundOutcome) {
        when (outcome) {
            RoundOutcome.SignedOut -> {
                say(noteOf(store.lastSyncProblem) ?: Problem.SIGNED_OUT)
                advance()
            }
            is RoundOutcome.Stopped -> say(troubleProblem(outcome.trouble))
            RoundOutcome.Failed -> sayDeviceProblem()
            RoundOutcome.Off, RoundOutcome.Synced -> Unit
        }
    }

    /** Every problem is said here, so a message never outlives the problem it words. */
    private fun say(problem: Problem?, message: ServerMessage? = null) = _uiState.update {
        it.copy(problem = problem, message = message, signedOut = it.signedOut || problem == Problem.SIGNED_OUT)
    }

    private suspend fun fail(result: ApiResult<*>) {
        val problem = when (result) {
            is ApiResult.Unreachable -> problemOf(result.why)
            is ApiResult.Refused -> when (result.problem.code) {
                SyncProblem.Code.BAD_CODE -> Problem.BAD_CODE
                SyncProblem.Code.CODE_EXPIRED -> Problem.CODE_EXPIRED
                SyncProblem.Code.NOT_ENTITLED -> Problem.NOT_PAID
                SyncProblem.Code.PURCHASE_INVALID -> Problem.PURCHASE_FAILED
                SyncProblem.Code.PURCHASE_CLAIMED -> Problem.PURCHASE_CLAIMED
                SyncProblem.Code.UPDATE_NEEDED -> Problem.UPDATE_NEEDED
                SyncProblem.Code.RATE_LIMITED -> Problem.RATE_LIMITED
                SyncProblem.Code.SIGNED_OUT -> {
                    runner.forgetAccount(signedOut = true)
                    say(Problem.SIGNED_OUT)
                    return advance()
                }
                else -> return say(Problem.SERVER, result.problem.message)
            }
            is ApiResult.Ok -> return
        }
        say(problem)
    }

    private fun startCodeWait(seconds: Int, refusedEmail: String?) {
        countdown?.cancel()
        val until = nowMs() + seconds * MILLIS_PER_SECOND
        countdown = viewModelScope.launch {
            var left = seconds
            while (left > 0) {
                _uiState.update { it.copy(codeWait = left, refusedEmail = refusedEmail) }
                delay(MILLIS_PER_SECOND)
                left = CodeWait.next(left, until, nowMs())
            }
            _uiState.update { it.copy(codeWait = 0, refusedEmail = null) }
        }
    }

    private fun load(block: suspend () -> Unit) {
        viewModelScope.launch {
            guarded("SyncViewModel.load", onFailure = { sayDeviceProblem() }) { block() }
        }
    }

    private fun launchStep(action: Action?, block: suspend () -> Unit) {
        if (!steps.tryLock()) return
        current = viewModelScope.launch {
            try {
                runStep(action, block)
            } finally {
                steps.unlock()
            }
        }
    }

    /** [launchStep], waiting for the step under way instead of being dropped. */
    private fun launchInTurn(action: Action, block: suspend () -> Unit) {
        viewModelScope.launch {
            steps.withLock {
                current = coroutineContext[Job]
                runStep(action, block)
            }
        }
    }

    private fun interrupt(block: suspend () -> Unit) {
        val running = current
        viewModelScope.launch {
            running?.cancelAndJoin()
            steps.withLock { runStep(Action.CANCEL, block) }
        }
    }

    private suspend fun runStep(action: Action?, block: suspend () -> Unit) {
        _uiState.update { it.copy(working = action, problem = null, message = null) }
        try {
            guarded("SyncViewModel.runStep", onFailure = { sayDeviceProblem() }) { block() }
        } finally {
            _uiState.update { it.copy(working = null, removing = null) }
        }
        _uiState.update {
            if (it.downloading && it.problem != null) it.copy(downloadFailures = it.downloadFailures + 1) else it
        }
    }

    private fun sayDeviceProblem() = say(Problem.DEVICE)

    companion object {
        private val DOWNLOAD_STEPS = setOf(SetupStep.WORKING, SetupStep.MERGE_PREVIEW, SetupStep.DONE)

        fun problemOf(why: NoAnswer): Problem = when (why) {
            NoAnswer.OFFLINE -> Problem.OFFLINE
            NoAnswer.TIMEOUT -> Problem.TIMEOUT
            NoAnswer.SERVER -> Problem.SERVER
        }

        /** The note a set-up device keeps of why sync stopped. */
        fun noteOf(trouble: SyncTrouble?): Problem? = when (trouble) {
            SyncTrouble.SIGNED_OUT -> Problem.SIGNED_OUT
            SyncTrouble.ACCOUNT_DELETED -> Problem.ACCOUNT_DELETED
            else -> null
        }

        fun troubleProblem(trouble: SyncTrouble?): Problem? = when (trouble) {
            null -> null
            SyncTrouble.NO_NETWORK -> Problem.OFFLINE
            SyncTrouble.SERVER_FAILURE, SyncTrouble.CLIENT_ERROR -> Problem.SERVER
            SyncTrouble.RATE_LIMITED -> Problem.RATE_LIMITED
            SyncTrouble.SNAPSHOT_TOO_LARGE -> Problem.TOO_LARGE
            SyncTrouble.UNDECODABLE_ENTRY -> Problem.UNREADABLE
            SyncTrouble.UPDATE_NEEDED -> Problem.UPDATE_NEEDED
            SyncTrouble.NOT_ENTITLED -> Problem.NOT_PAID
            SyncTrouble.SIGNED_OUT -> Problem.SIGNED_OUT
            SyncTrouble.ACCOUNT_DELETED -> Problem.ACCOUNT_DELETED
        }

        val Factory = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as CheckInApplication).container
                SyncViewModel(
                    container.syncAccount,
                    container.deviceStore,
                    container.syncRunner,
                    container.syncPurchases,
                    container.purchaseSettler,
                    container.syncIsOn,
                    habitOwedName = { container.habitRepository.activeHabits().any { it.name == null } },
                    nowMs = container.timeSource::nowMillis,
                )
            }
        }
    }
}
