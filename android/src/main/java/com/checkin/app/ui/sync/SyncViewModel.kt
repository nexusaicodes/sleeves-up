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
import com.checkin.app.sync.PurchaseSettler
import com.checkin.app.sync.RecordCipher
import com.checkin.app.sync.RecoveryKey
import com.checkin.app.sync.SetupEvent
import com.checkin.app.sync.SetupProgress
import com.checkin.app.sync.SetupStep
import com.checkin.app.sync.SyncApi
import com.checkin.app.sync.SyncPurchases
import com.checkin.app.sync.SyncRunner
import com.checkin.app.sync.SyncSetup
import com.checkin.app.sync.SyncStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The Sync screen: the setup flow ([SyncSetup]) step by step, then sync's state once it is on.
 * Each step's server call runs here; the step only moves when the call succeeds, and the progress
 * is saved after every move, so leaving the screen and coming back resumes at the same step.
 */
class SyncViewModel(
    private val api: SyncApi,
    private val store: SyncStore,
    private val runner: SyncRunner,
    private val purchases: SyncPurchases,
    private val settler: PurchaseSettler,
) : ViewModel() {

    /** A step's call failed; the screen says which way. */
    enum class Problem {
        UNREACHABLE,
        BAD_CODE,
        CODE_EXPIRED,
        BAD_KEY,
        WRONG_KEY,
        NOT_PAID,
        PURCHASE_FAILED,
        UPDATE_NEEDED,
    }

    data class UiState(
        val progress: SetupProgress = SetupProgress(),
        val loaded: Boolean = false,
        val busy: Boolean = false,
        val problem: Problem? = null,
        /** The store's price, on the purchase step. */
        val price: String? = null,
        /** The new recovery key, on [SetupStep.CREATE_KEY], until the user confirms it is saved. */
        val recoveryKey: String? = null,
        /** On [SetupStep.MERGE_PREVIEW]: what the account's record adds here. */
        val preview: SyncRunner.Preview? = null,
        /** A purchase waiting on a slow payment method. */
        val pending: Boolean = false,
    )

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    init {
        // A slow payment settled in the background while the flow waits on the purchase step.
        viewModelScope.launch {
            settler.settled.collect {
                launchStep { if (_uiState.value.progress.step == SetupStep.PURCHASE) move(SetupEvent.Entitled) }
            }
        }
    }

    fun onResumed() = launchStep {
        val progress = store.progress()
        _uiState.update { it.copy(progress = progress, loaded = true) }
        enter(progress.step)
    }

    fun submitEmail(email: String) = launchStep {
        val trimmed = email.trim()
        when (val result = api.sendCode(trimmed)) {
            is ApiResult.Ok -> move(SetupEvent.CodeSent(trimmed))
            else -> fail(result)
        }
    }

    fun changeEmail() = launchStep { move(SetupEvent.ChangeEmail) }

    fun submitCode(code: String) = launchStep {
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

    fun buy(activity: Activity) = launchStep {
        val accountId = store.accountId() ?: return@launchStep
        when (val bought = purchases.buy(activity, accountId)) {
            is SyncPurchases.Bought.Purchased -> verify(bought.purchaseToken)
            SyncPurchases.Bought.Pending -> _uiState.update { it.copy(pending = true) }
            SyncPurchases.Bought.Cancelled -> Unit
            SyncPurchases.Bought.Failed -> _uiState.update { it.copy(problem = Problem.PURCHASE_FAILED) }
        }
    }

    /** "Restore purchase": the account's own entitlement, else a purchase this store account holds. */
    fun restore() = launchStep {
        val token = store.token() ?: return@launchStep
        when (val result = api.entitlement(token)) {
            is ApiResult.Ok -> if (result.value) {
                move(SetupEvent.Entitled)
            } else {
                purchases.owned()?.let { verify(it) } ?: _uiState.update { it.copy(problem = Problem.NOT_PAID) }
            }
            else -> fail(result)
        }
    }

    fun confirmKeySaved() = launchStep {
        val key = store.pendingRecordKey() ?: return@launchStep
        // Another device may have set up the account since sign-in, with a key of its own; two keys
        // would split the record. Its key is then the one to type.
        when (runner.accountHasRecord()) {
            false -> Unit
            true -> {
                store.clearPendingRecordKey()
                move(SetupEvent.RecordFound)
                return@launchStep
            }
            null -> {
                _uiState.update { it.copy(problem = Problem.UNREACHABLE) }
                return@launchStep
            }
        }
        store.setRecordKey(key)
        store.clearPendingRecordKey()
        move(SetupEvent.KeySaved)
        runner.sync()
    }

    fun submitKey(typed: String) = launchStep {
        val key = RecoveryKey.keyOf(typed) ?: run {
            _uiState.update { it.copy(problem = Problem.BAD_KEY) }
            return@launchStep
        }
        when (runner.keyOpensRecord(key)) {
            true -> {
                store.setRecordKey(key)
                move(SetupEvent.KeySaved)
            }
            false -> _uiState.update { it.copy(problem = Problem.WRONG_KEY) }
            null -> _uiState.update { it.copy(problem = Problem.UNREACHABLE) }
        }
    }

    /** Joins the account: the seed habit is settled first ([SyncRunner.join]), and only then is sync on. */
    fun confirmMerge() = launchStep {
        when (val joined = runner.join()) {
            SyncRunner.Outcome.Synced -> {
                move(SetupEvent.MergeConfirmed)
                show(runner.sync())
            }
            else -> show(joined)
        }
    }

    fun syncNow() = launchStep { show(runner.sync()) }

    private suspend fun show(outcome: SyncRunner.Outcome) {
        when (outcome) {
            SyncRunner.Outcome.Unreachable -> _uiState.update { it.copy(problem = Problem.UNREACHABLE) }
            SyncRunner.Outcome.UpdateNeeded -> _uiState.update { it.copy(problem = Problem.UPDATE_NEEDED) }
            SyncRunner.Outcome.WrongKey -> _uiState.update { it.copy(problem = Problem.WRONG_KEY) }
            // The runner has already forgotten the account; the screen starts over.
            SyncRunner.Outcome.SignedOut -> signOutHere()
            SyncRunner.Outcome.Synced, SyncRunner.Outcome.Off -> Unit
        }
    }

    /**
     * Leaves the flow, or turns sync off: releases this device's lease and signs out
     * ([SyncRunner.turnOff]), forgetting the account here. The record stays.
     */
    fun turnOff() = launchStep {
        try {
            runner.turnOff()
        } finally {
            // The runner signs out even when its last round fails; the screen starts over either way.
            signOutHere()
        }
    }

    private suspend fun signOutHere() {
        store.signOut()
        _uiState.update { UiState(loaded = true) }
    }

    private suspend fun isEntitled(): Boolean {
        val token = store.token() ?: return false
        return (api.entitlement(token) as? ApiResult.Ok)?.value == true
    }

    private suspend fun verify(purchaseToken: String) {
        val token = store.token() ?: return
        when (val result = api.verifyPurchase(token, SyncPurchases.PRODUCT_ID, purchaseToken)) {
            is ApiResult.Ok -> if (result.value) {
                purchases.acknowledge(purchaseToken)
                move(SetupEvent.Entitled)
            } else {
                _uiState.update { it.copy(problem = Problem.PURCHASE_FAILED) }
            }
            else -> fail(result)
        }
    }

    private suspend fun move(event: SetupEvent) {
        val next = SyncSetup.next(_uiState.value.progress, event)
        store.saveProgress(next)
        _uiState.update { it.copy(progress = next, pending = false) }
        enter(next.step)
    }

    /** Loads what a step shows on arrival. */
    private suspend fun enter(step: SetupStep) {
        when (step) {
            SetupStep.PURCHASE -> {
                _uiState.update { it.copy(price = purchases.price()) }
                // A purchase paid earlier and settled since, here or in the background: no need to buy again.
                if (settler.settleUnacknowledged() || isEntitled()) move(SetupEvent.Entitled)
            }
            SetupStep.CREATE_KEY -> {
                // Kept sealed until confirmed, so coming back to this step shows the same key.
                val key = store.pendingRecordKey() ?: RecordCipher.newKey().also { store.setPendingRecordKey(it) }
                _uiState.update { it.copy(recoveryKey = RecoveryKey.of(key)) }
            }
            SetupStep.MERGE_PREVIEW -> _uiState.update { it.copy(preview = runner.preview()) }
            else -> _uiState.update { it.copy(recoveryKey = null, preview = null) }
        }
    }

    private fun fail(result: ApiResult<*>) {
        val problem = when ((result as? ApiResult.Refused)?.error) {
            ApiErrors.BAD_CODE -> Problem.BAD_CODE
            ApiErrors.CODE_EXPIRED -> Problem.CODE_EXPIRED
            ApiErrors.NOT_ENTITLED -> Problem.NOT_PAID
            ApiErrors.PURCHASE_INVALID -> Problem.PURCHASE_FAILED
            else -> Problem.UNREACHABLE
        }
        _uiState.update { it.copy(problem = problem) }
    }

    /** Runs one step's work with the screen busy, clearing the last problem first. One at a time. */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private fun launchStep(block: suspend () -> Unit) {
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, problem = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A Keystore or database failure: shown as sync being out of reach, and retried by the user.
                _uiState.update { it.copy(problem = Problem.UNREACHABLE) }
            } finally {
                _uiState.update { it.copy(busy = false) }
            }
        }
    }

    companion object {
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
