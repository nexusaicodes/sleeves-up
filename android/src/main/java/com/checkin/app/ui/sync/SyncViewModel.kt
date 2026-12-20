package com.checkin.app.ui.sync

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.checkin.app.CheckInApplication
import com.checkin.app.sync.ApiErrors
import com.checkin.app.sync.ApiResult
import com.checkin.app.sync.NoAnswer
import com.checkin.app.sync.PurchaseSettler
import com.checkin.app.sync.SetupEvent
import com.checkin.app.sync.SetupProgress
import com.checkin.app.sync.SetupStep
import com.checkin.app.sync.SyncApi
import com.checkin.app.sync.SyncPurchases
import com.checkin.app.sync.SyncRunner
import com.checkin.app.sync.SyncSetup
import com.checkin.app.sync.SyncStore
import com.checkin.app.util.MILLIS_PER_SECOND
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The Sync screen: the setup flow ([SyncSetup]) step by step, then sync's state once it is on.
 * Each step's server call runs here; the step only moves when the call succeeds, and the progress
 * is saved after every move, so leaving the screen and coming back resumes at the same step. A call
 * still running when the screen is left finishes all the same.
 *
 * While a call runs, [UiState.working] names the action, whose button says so in its own words: the
 * app draws no spinner. Nothing else waits on it. A call that fails leaves a [Problem] and the step
 * where it was, so the step's own button is the retry; nothing is retried by itself. Once setup has
 * finished there is no way back out: sync stays on. Before then **Cancel** abandons the sign-in
 * ([SyncRunner.abandonSetup]) and the flow starts over, interrupting any call still running.
 *
 * The same flow serves first run's sign-in ([JoinAccountScreen]) while [UiState.joining] is set. The
 * device there holds nothing of its own, so the merge preview is not drawn: reaching it, or
 * [SetupStep.DONE], starts the download, which is retried until the account's record has arrived.
 */
class SyncViewModel(
    private val api: SyncApi,
    private val store: SyncStore,
    private val runner: SyncRunner,
    private val purchases: SyncPurchases,
    private val settler: PurchaseSettler,
) : ViewModel() {

    /** A call failed, or the last round did; the screen says which way and offers the way on. */
    enum class Problem {
        /** No network, or the server's name did not resolve. */
        OFFLINE,

        /** The server took too long. */
        TIMEOUT,

        /** The server failed, or refused in a way the app has no answer to. */
        SERVER,

        /** Too many codes asked for; a new one waits out [RESEND_WAIT_SECONDS]. */
        RATE_LIMITED,
        BAD_CODE,
        CODE_EXPIRED,
        NOT_PAID,
        PURCHASE_FAILED,
        UPDATE_NEEDED,

        /** The server no longer knows this device's sign-in; the flow has started over. */
        SIGNED_OUT,

        /** Something on this device failed: its database or keystore. */
        DEVICE,
    }

    /** The action a running call belongs to, which its button names while it runs. */
    enum class Action { SEND_CODE, RESEND_CODE, SIGN_IN, BUY, RESTORE, MERGE, SYNC, CANCEL }

    /** One device of the account, for the list on the finished page. */
    data class DeviceRow(val name: String?, val platform: String?, val lastSeenAt: Long, val isThisDevice: Boolean)

    /** Where sync stands here, for the finished page ([SyncRunner.Status]). */
    data class Status(val lastSyncedAt: Long?, val problem: Problem?, val owesPush: Boolean)

    data class UiState(
        val progress: SetupProgress = SetupProgress(),
        val loaded: Boolean = false,
        val working: Action? = null,
        val problem: Problem? = null,
        /** The store's price, on the introduction and the purchase step. */
        val price: String? = null,
        /** On [SetupStep.MERGE_PREVIEW]: what the account's record adds here. */
        val preview: SyncRunner.Preview? = null,
        /** A purchase waiting on a slow payment method. */
        val pending: Boolean = false,
        /** Whether first run is joining an account; null until `sync.db` has answered. */
        val joining: Boolean? = null,
        /** Failed attempts at a first-run join's download, since the app opened. */
        val downloadFailures: Int = 0,
        /** Seconds until a code may be asked for again; 0 when it may. */
        val codeWait: Int = 0,
        /** On [SetupStep.DONE]: where sync stands. */
        val status: Status? = null,
        /** On [SetupStep.DONE]: the account's devices, this one first; null when the server could not say. */
        val devices: List<DeviceRow>? = null,
        /** A round is under way, whoever started it. */
        val syncing: Boolean = false,
    ) {
        val busy: Boolean get() = working != null

        /** On a first-run join: the account's record is being fetched, and there is no way back. */
        val downloading: Boolean get() = joining == true && progress.step in DOWNLOAD_STEPS
    }

    /** Held by the one step running at a time. */
    private val steps = Mutex()

    /** The step running now, for Cancel and the join's Back to interrupt. */
    private var current: Job? = null

    private var countdown: Job? = null

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val joining = runCatching { store.joiningFromFirstRun() }.getOrDefault(false)
            // A join started meanwhile has already said so.
            _uiState.update { it.copy(joining = it.joining ?: joining) }
        }
        // A slow payment settled in the background while the flow waits on the purchase step. It
        // waits out a step already running rather than being dropped as a second tap is.
        viewModelScope.launch {
            settler.settled.collect {
                steps.withLock { runStep(null) { if (_uiState.value.progress.step == SetupStep.PURCHASE) entitle() } }
            }
        }
        // A round started anywhere shows here; each one that ends refreshes the finished page.
        viewModelScope.launch { runner.running.collect { syncing -> _uiState.update { it.copy(syncing = syncing) } } }
        val endedBefore = runner.roundsEnded.value
        viewModelScope.launch {
            runner.roundsEnded.collect { ended ->
                if (ended != endedBefore &&
                    _uiState.value.progress.step == SetupStep.DONE &&
                    _uiState.value.joining != true
                ) {
                    load { afterRound() }
                }
            }
        }
    }

    fun onResumed() = launchStep(null) { resume() }

    private suspend fun resume() {
        val progress = store.progress()
        _uiState.update { it.copy(progress = progress, loaded = true) }
        enter(progress.step)
        // A join that stopped on its download picks it up again on return.
        if (_uiState.value.downloading) download()
    }

    fun submitEmail(email: String) = launchStep(Action.SEND_CODE) {
        if (_uiState.value.codeWait > 0) return@launchStep
        val trimmed = email.trim()
        when (val result = api.sendCode(trimmed)) {
            is ApiResult.Ok -> {
                move(SetupEvent.CodeSent(trimmed))
                startCodeWait()
            }
            else -> fail(result)
        }
    }

    /** "Send a new code" on the code step: the same email, the step unchanged. */
    fun resendCode() = launchStep(Action.RESEND_CODE) {
        val email = _uiState.value.progress.email ?: return@launchStep
        if (_uiState.value.codeWait > 0) return@launchStep
        when (val result = api.sendCode(email)) {
            is ApiResult.Ok -> startCodeWait()
            else -> fail(result)
        }
    }

    fun changeEmail() = launchStep(null) { move(SetupEvent.ChangeEmail) }

    fun submitCode(code: String) = launchStep(Action.SIGN_IN) {
        val email = _uiState.value.progress.email ?: return@launchStep
        when (val result = api.signIn(email, code.trim(), store.deviceId())) {
            is ApiResult.Ok -> {
                store.setToken(result.value.token)
                store.setAccountId(result.value.accountId)
                move(SetupEvent.SignedIn(result.value.entitled, result.value.accountHasRecord))
            }
            else -> fail(result)
        }
    }

    fun buy(activity: Activity) = launchStep(Action.BUY) {
        val accountId = store.accountId() ?: return@launchStep
        when (val bought = purchases.buy(activity, accountId)) {
            is SyncPurchases.Bought.Purchased -> verify(bought.purchaseToken)
            SyncPurchases.Bought.Pending -> _uiState.update { it.copy(pending = true) }
            SyncPurchases.Bought.Cancelled -> Unit
            SyncPurchases.Bought.Failed -> _uiState.update { it.copy(problem = Problem.PURCHASE_FAILED) }
        }
    }

    /** "Restore purchase": the account's own entitlement, else a purchase this store account holds. */
    fun restore() = launchStep(Action.RESTORE) {
        val token = store.token() ?: return@launchStep
        when (val result = api.entitlement(token)) {
            is ApiResult.Ok -> if (result.value) {
                entitle()
            } else {
                purchases.owned()?.let { verify(it) } ?: _uiState.update { it.copy(problem = Problem.NOT_PAID) }
            }
            else -> fail(result)
        }
    }

    /** Joins the account: the seed habit is settled first ([SyncRunner.join]), and only then is sync on. */
    fun confirmMerge() = launchStep(Action.MERGE) {
        when (val joined = runner.join()) {
            SyncRunner.Outcome.Synced -> move(SetupEvent.MergeConfirmed)
            else -> show(joined)
        }
    }

    fun syncNow() = launchStep(Action.SYNC) {
        show(runner.sync())
        refreshStatus()
    }

    /** First run's sign-in: the setup flow begins, and the app stays on it until the record arrives. */
    fun startJoin() = launchStep(null) {
        store.setJoiningFromFirstRun(true)
        _uiState.update { it.copy(joining = true, downloadFailures = 0) }
        resume()
    }

    /** Back to naming, signed out, interrupting any call. Refused once the download has begun. */
    fun leaveJoin() {
        if (_uiState.value.downloading) return
        interrupt { abandon() }
    }

    /** "Cancel" before setup has finished: the sign-in is abandoned, and the flow starts over. */
    fun cancelSetup() {
        if (_uiState.value.progress.step == SetupStep.DONE) return
        interrupt { abandon() }
    }

    /**
     * Signs out only a setup that is still unfinished: one interrupted after it reached `DONE` keeps
     * sync on, and the page shows it.
     */
    private suspend fun abandon() {
        if (runner.abandonSetup()) signOutHere() else resume()
    }

    /**
     * A round has ended while the finished page is open. One that found the sign-in gone (the runner
     * has already forgotten the account) starts the flow over, saying why.
     */
    private suspend fun afterRound() {
        if (runner.status() == null) signedOut() else refreshStatus()
    }

    /** "Try again" on the download page. */
    fun retryDownload() = launchStep(null) { download() }

    /**
     * Brings the account's record here: the seed habit takes its account's identity
     * ([SyncRunner.join]), then a full round pulls the rest. Only a round that synced ends the join.
     */
    private suspend fun download() {
        when (_uiState.value.progress.step) {
            SetupStep.MERGE_PREVIEW -> when (val joined = runner.join()) {
                // Arriving at DONE runs the round, through [move].
                SyncRunner.Outcome.Synced -> move(SetupEvent.MergeConfirmed)
                else -> downloadFailed(joined)
            }
            SetupStep.DONE -> when (val outcome = runner.sync()) {
                SyncRunner.Outcome.Synced -> {
                    store.setJoiningFromFirstRun(false)
                    _uiState.update { it.copy(joining = false, downloadFailures = 0) }
                }
                else -> downloadFailed(outcome)
            }
            else -> Unit
        }
    }

    private suspend fun downloadFailed(outcome: SyncRunner.Outcome) {
        _uiState.update { it.copy(downloadFailures = it.downloadFailures + 1) }
        when (outcome) {
            // A round with sync off has nothing to say; it still failed to bring the record.
            SyncRunner.Outcome.Off -> _uiState.update { it.copy(problem = Problem.OFFLINE) }
            else -> show(outcome)
        }
    }

    private suspend fun show(outcome: SyncRunner.Outcome) {
        when (outcome) {
            is SyncRunner.Outcome.Unreachable -> _uiState.update { it.copy(problem = problemOf(outcome.why)) }
            SyncRunner.Outcome.UpdateNeeded -> _uiState.update { it.copy(problem = Problem.UPDATE_NEEDED) }
            // The runner has already forgotten the account; the screen starts over.
            SyncRunner.Outcome.SignedOut -> signedOut()
            SyncRunner.Outcome.Synced, SyncRunner.Outcome.Off -> Unit
        }
    }

    private suspend fun signOutHere() {
        store.signOut()
        countdown?.cancel()
        _uiState.update { UiState(loaded = true, joining = false, syncing = it.syncing) }
    }

    /** The server forgot this sign-in: the flow starts over, saying why. */
    private suspend fun signedOut() {
        signOutHere()
        _uiState.update { it.copy(problem = Problem.SIGNED_OUT) }
    }

    private suspend fun isEntitled(): Boolean {
        val token = store.token() ?: return false
        return (api.entitlement(token) as? ApiResult.Ok)?.value == true
    }

    /**
     * Leaves the purchase step, asking first whether the account holds a record: another device may
     * have set it up while this one paid, and this one then merges into it.
     */
    private suspend fun entitle() {
        val accountHasRecord = runner.accountHasRecord() ?: run {
            _uiState.update { it.copy(problem = Problem.OFFLINE) }
            return
        }
        move(SetupEvent.Entitled(accountHasRecord))
    }

    private suspend fun verify(purchaseToken: String) {
        val token = store.token() ?: return
        when (val result = api.verifyPurchase(token, SyncPurchases.PRODUCT_ID, purchaseToken)) {
            is ApiResult.Ok -> if (result.value) {
                purchases.acknowledge(purchaseToken)
                entitle()
            } else {
                _uiState.update { it.copy(problem = Problem.PURCHASE_FAILED) }
            }
            else -> fail(result)
        }
    }

    /**
     * Moves the flow on; arriving at [SetupStep.DONE] runs sync's first round. On a first-run join,
     * arriving at the merge preview or DONE starts the download instead.
     */
    private suspend fun move(event: SetupEvent) {
        val previous = _uiState.value.progress.step
        val next = SyncSetup.next(_uiState.value.progress, event)
        store.saveProgress(next)
        _uiState.update { it.copy(progress = next, pending = false) }
        enter(next.step)
        when {
            _uiState.value.downloading -> if (previous != next.step) download()
            previous != SetupStep.DONE && next.step == SetupStep.DONE -> {
                show(runner.sync())
                refreshStatus()
            }
        }
    }

    /** Loads what a step shows on arrival. */
    private suspend fun enter(step: SetupStep) {
        when (step) {
            // The introduction states the price too.
            SetupStep.EMAIL, SetupStep.PURCHASE -> {
                _uiState.update { it.copy(preview = null) }
                load { _uiState.update { it.copy(price = purchases.price()) } }
                // A purchase paid earlier and settled since, here or in the background: no need to buy again.
                if (step == SetupStep.PURCHASE && (settler.settleUnacknowledged() || isEntitled())) entitle()
            }
            // A first-run join draws no preview: the device has nothing of its own to merge.
            SetupStep.MERGE_PREVIEW -> if (_uiState.value.joining != true) {
                _uiState.update { it.copy(preview = runner.preview()) }
            }
            SetupStep.DONE -> {
                _uiState.update { it.copy(preview = null) }
                if (_uiState.value.joining != true) load { refreshStatus() }
            }
            else -> _uiState.update { it.copy(preview = null) }
        }
    }

    /** Reads where sync stands and the account's devices, for the finished page. */
    private suspend fun refreshStatus() {
        val status = runner.status() ?: return
        val deviceId = store.deviceId()
        val devices = runner.devices()?.map {
            DeviceRow(it.name, it.platform, it.lastSeenAt, isThisDevice = it.deviceId == deviceId)
        }?.sortedWith(compareByDescending<DeviceRow> { it.isThisDevice }.thenByDescending { it.lastSeenAt })
        _uiState.update {
            it.copy(
                status = Status(status.lastSyncedAt, status.problem?.let(::problemOf), status.owesPush),
                devices = devices,
            )
        }
    }

    private suspend fun fail(result: ApiResult<*>) {
        val problem = when (result) {
            is ApiResult.Unreachable -> problemOf(result.why)
            is ApiResult.Refused -> when (result.error) {
                ApiErrors.BAD_CODE -> Problem.BAD_CODE
                ApiErrors.CODE_EXPIRED -> Problem.CODE_EXPIRED
                ApiErrors.NOT_ENTITLED -> Problem.NOT_PAID
                ApiErrors.PURCHASE_INVALID -> Problem.PURCHASE_FAILED
                ApiErrors.RATE_LIMITED -> Problem.RATE_LIMITED.also { startCodeWait() }
                ApiErrors.SIGNED_OUT -> return signedOut()
                else -> Problem.SERVER
            }
            is ApiResult.Ok -> return
        }
        _uiState.update { it.copy(problem = problem) }
    }

    /** Holds "Send code" and "Send a new code" for [RESEND_WAIT_SECONDS], counting down. */
    private fun startCodeWait() {
        countdown?.cancel()
        countdown = viewModelScope.launch {
            for (left in RESEND_WAIT_SECONDS downTo 1) {
                _uiState.update { it.copy(codeWait = left) }
                delay(ONE_SECOND_MS)
            }
            _uiState.update { it.copy(codeWait = 0) }
        }
    }

    /**
     * Loads what a page shows without holding [steps]: the store or the server may take seconds, and
     * the page's buttons stay live meanwhile. A Keystore or database failure is said as this device's.
     */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private fun load(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { it.copy(problem = Problem.DEVICE) }
            }
        }
    }

    /** Runs a step the user asked for, unless one is already running: then the tap is dropped. */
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

    /** Stops the step running, if any, then runs [block] in its place. Never dropped. */
    private fun interrupt(block: suspend () -> Unit) {
        val running = current
        viewModelScope.launch {
            running?.cancelAndJoin()
            steps.withLock { runStep(Action.CANCEL, block) }
        }
    }

    /** Runs one step's work, holding [steps], with [action] working and the last problem cleared. */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun runStep(action: Action?, block: suspend () -> Unit) {
        _uiState.update { it.copy(working = action, problem = null) }
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A Keystore or database failure: said as this device's, and retried by the user.
            _uiState.update { it.copy(problem = Problem.DEVICE) }
        } finally {
            _uiState.update { it.copy(working = null) }
        }
    }

    companion object {
        private val DOWNLOAD_STEPS = setOf(SetupStep.MERGE_PREVIEW, SetupStep.DONE)

        /** How long a new code waits after one was sent, or after too many were asked for. */
        const val RESEND_WAIT_SECONDS = 60
        private const val ONE_SECOND_MS = MILLIS_PER_SECOND

        fun problemOf(why: NoAnswer): Problem = when (why) {
            NoAnswer.OFFLINE -> Problem.OFFLINE
            NoAnswer.TIMEOUT -> Problem.TIMEOUT
            NoAnswer.SERVER -> Problem.SERVER
        }

        private fun problemOf(outcome: SyncRunner.Outcome): Problem? = when (outcome) {
            is SyncRunner.Outcome.Unreachable -> problemOf(outcome.why)
            SyncRunner.Outcome.UpdateNeeded -> Problem.UPDATE_NEEDED
            else -> null
        }

        val Factory = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as CheckInApplication).container
                SyncViewModel(
                    container.syncApi,
                    container.syncStore,
                    container.syncRunner,
                    container.syncPurchases,
                    container.purchaseSettler,
                )
            }
        }
    }
}
