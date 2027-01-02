package com.checkin.app.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile

/**
 * Setup and leaving (docs/app-data.md §9, Setup, Joining, Leaving): each step one call, its next step
 * worked out from facts ([SyncSetupRules.stage]), never stored. The Sync screen and first run's join
 * drive it.
 *
 * - **Sign-in** stores the token, the account id and the address as `signed_in_email`; the code step's
 *   address is kept as `pending_sign_in_email` until then, so it survives the app being closed.
 * - **Joining** downloads the account's record first ([SyncRunner.fetch]), offers the preview, then
 *   one transaction ([SyncRecord.join]); what each app keeps by a matched habit's id follows it
 *   ([SyncEffects.onHabitMoved]).
 * - **Uploading** sends this record as the account's first snapshot ([SyncRunner.setupUpload]).
 * - **Cancel** revokes the token where the server answers and forgets the account here, keeping the
 *   record. Once set up, there is no cancel: sync cannot be turned off.
 * - **Walking away.** [interrupt] ends the calls under way that a user can leave, each throwing a
 *   cancellation to its caller, but never a join that has begun nor the revoke in [cancel]. It is for
 *   iOS: a coroutine ends its own calls by being cancelled.
 *
 * The account's other calls are here too: the devices, the deletion, a purchase settled outside setup
 * and the push token. Every call runs on [scope]'s dispatcher, whoever makes it.
 */
@Suppress("TooManyFunctions")
class SyncAccount(
    private val api: SyncApi,
    private val store: SyncStore,
    private val local: SyncRecord,
    private val runner: SyncRunner,
    private val effects: SyncEffects,
    private val scope: CoroutineScope,
    /** What the account's device list calls this device. */
    private val model: String,
) {
    private val calls = AbandonableCalls()

    /** The account as last read this process, for [stage]. */
    @Volatile
    var account: AccountRep? = null
        private set

    @Volatile private var readThisLaunch = false

    /** Ends every call under way that a user can walk away from. */
    fun interrupt() = calls.cancelAll()

    private suspend fun <T> abandonable(call: suspend () -> T): T = here { calls.run(call) }

    private suspend fun <T> here(call: suspend () -> T): T =
        withContext(scope.coroutineContext.minusKey(Job)) { call() }

    @Throws(Exception::class)
    suspend fun stage(): SetupStage = SyncSetupRules.stage(
        SetupFacts(
            isSetUp = local.isOn(),
            hasToken = store.token != null,
            pendingEmail = store.pendingSignInEmail,
            account = account,
        ),
    )

    /** Reads the root and the account afresh; an account showing the purchase lifts a pause. */
    @Throws(Exception::class)
    suspend fun refresh(): ApiResult<AccountRep?> = abandonable { readAccount() }

    private suspend fun readAccount(): ApiResult<AccountRep?> = api.refreshLinks().also { result ->
        if (result is ApiResult.Ok) {
            account = result.value
            result.value?.let { runner.resume(it.entitled) }
        }
    }

    /**
     * The account's read at each launch while sync is on: it refreshes the kept links and the deletion
     * date, and lifts a pause. One that got no answer is asked again the next time, and so is one that
     * failed here, which is recorded.
     */
    // No screen waits on this read, so whatever a store throws is recorded and left.
    @Suppress("TooGenericExceptionCaught")
    @Throws(Exception::class)
    suspend fun readAtLaunch() = here {
        try {
            if (!readThisLaunch && store.token != null && local.isOn()) readNow()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            effects.onFailure("SyncAccount.readAtLaunch", failure)
        }
    }

    private suspend fun readNow() {
        when (val read = readAccount()) {
            is ApiResult.Ok -> readThisLaunch = true
            is ApiResult.Refused ->
                if (read.problem.code == SyncProblem.Code.SIGNED_OUT) runner.forgetAccount(signedOut = true)
            is ApiResult.Unreachable -> Unit
        }
    }

    // Signing in -----------------------------------------------------------------------------------

    @Throws(Exception::class)
    suspend fun requestCode(email: String): ApiResult<Unit> = abandonable {
        val root = if (store.links[SyncRelations.SIGN_IN_CODES] == null) readAccount() else null
        if (root == null || root is ApiResult.Ok) sendCode(email) else root.cast()
    }

    private suspend fun sendCode(email: String): ApiResult<Unit> = api.requestCode(email).also {
        if (it is ApiResult.Ok) {
            store.pendingSignInEmail = email
            // A setup starting dismisses the note of why sync last stopped.
            store.lastSyncProblem = null
        }
    }

    fun changeEmail() {
        store.pendingSignInEmail = null
    }

    @Throws(Exception::class)
    suspend fun signIn(code: String): ApiResult<TokenRep> = abandonable {
        val email = store.pendingSignInEmail
        if (email == null) ApiResult.Refused(SyncProblem(SyncProblem.Code.BAD_REQUEST, 0)) else exchange(email, code)
    }

    private suspend fun exchange(email: String, code: String): ApiResult<TokenRep> =
        api.token(email, code, model).also { result ->
            if (result is ApiResult.Ok) {
                store.token = result.value.token
                store.accountId = result.value.account?.id
                store.pendingSignInEmail = null
                store.signedInEmail = email
                account = result.value.account
            }
        }

    // The purchase ---------------------------------------------------------------------------------

    /** Registers a purchase made on the purchase step; the account comes back entitled. */
    @Throws(Exception::class)
    suspend fun registerPurchase(productId: String, proof: String): ApiResult<AccountRep> = abandonable {
        api.purchase(productId, proof).also { if (it is ApiResult.Ok) account = it.value }
    }

    /**
     * Registers a purchase the setup flow is not waiting for: one approved later, or paid just before
     * the app was closed. True once the server holds it for this account, which a flow that waits on
     * the purchase then reads for itself. Rounds a refund paused go on.
     */
    @Throws(Exception::class)
    suspend fun settlePurchase(productId: String, proof: String): Boolean = abandonable {
        if (store.token == null) return@abandonable false
        // The links kept while the account was paid offer no purchase; a refund since then brings it back.
        if (store.links[SyncRelations.PURCHASES] == null) readAccount()
        val entitled = (api.purchase(productId, proof) as? ApiResult.Ok)?.value?.entitled == true
        if (entitled) {
            runner.resume(entitled = true)
            runner.requestRound()
        }
        entitled
    }

    // Setting up -----------------------------------------------------------------------------------

    /** The account's record, downloaded, with what merging it would add here. */
    class JoinPlan(val download: AccountDownload, val preview: JoinPreview, val skipsPreview: Boolean)

    sealed class Prepared {
        class Ready(val plan: JoinPlan) : Prepared()

        data class Failed(val outcome: RoundOutcome) : Prepared()
    }

    /** Downloads the account's record and works out what joining it adds, applying nothing. */
    @Throws(Exception::class)
    suspend fun prepareJoin(): Prepared = abandonable {
        when (val fetched = runner.fetch()) {
            is FetchResult.Failed -> Prepared.Failed(fetched.outcome)
            is FetchResult.Ok -> planned(fetched.download)
        }
    }

    // A database that cannot be read says so on the page the download failed on, as the download would.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun planned(download: AccountDownload): Prepared = try {
        val skips = SyncSetupRules.skipsPreview(
            localSessionCount = local.sessionCount(),
            snapshotIsOwn = download.snapshotDeviceId == store.deviceId,
            logAfterSnapshotEmpty = download.logAfterSnapshotEmpty,
        )
        Prepared.Ready(JoinPlan(download, local.preview(download.entries), skips))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        effects.onFailure("SyncAccount.prepareJoin", failure)
        Prepared.Failed(RoundOutcome.Failed)
    }

    /**
     * Setup's transaction on an account that holds a record, then the first round. After the commit
     * the app is told of each unused habit that took an account habit's id. A transaction that fails
     * throws, leaving [plan] as good as it was.
     */
    @Throws(Exception::class)
    suspend fun join(plan: JoinPlan): RoundOutcome = here {
        val download = plan.download
        val anchor = download.anchor
        if (anchor == null) {
            RoundOutcome.Stopped(SyncTrouble.CLIENT_ERROR)
        } else {
            val accountHabits = download.entries.sortedBy { it.seq }.flatMap { it.changeSet.habits }
                .associateBy { it.id }.values.toList()
            val matches = AccountJoin.matches(local.habitsForJoin(), accountHabits)
            val applied = local.join(download.entries, matches, download.appliedSeq, anchor)
            matches.forEach { (oldId, accountHabit) -> effects.onHabitMoved(oldId, accountHabit.id) }
            effects.onApplied(applied)
            runner.sync()
        }
    }

    /** Setup on an account with no record: this record uploaded as its first snapshot, then a round. */
    @Throws(Exception::class)
    suspend fun upload(): UploadResult = here {
        calls.run { runner.setupUpload() }.also { if (it == UploadResult.Done) runner.sync() }
    }

    /** Cancel before setup completes: the token revoked where the server answers, the account forgotten. */
    @Throws(Exception::class)
    suspend fun cancel() = here {
        if (!local.isOn()) {
            if (store.token != null) api.revokeToken()
            account = null
            runner.forgetAccount(signedOut = false)
        }
    }

    // Devices and deletion -------------------------------------------------------------------------

    @Throws(Exception::class)
    suspend fun devices(): ApiResult<List<DeviceRep>> = abandonable { api.devices() }

    /** Removes [device]. One already removed is no failure: the list refreshes all the same. */
    @Throws(Exception::class)
    suspend fun removeDevice(device: DeviceRep): ApiResult<Unit> = abandonable {
        val removed = device.remove?.let { api.removeDevice(it) }
        if (removed == null || removed.refusal?.code == SyncProblem.Code.NOT_FOUND) ApiResult.Ok(Unit) else removed
    }

    /** `PUT sync:deletion-request`, sent only once device unlock passed; answers its `due_at`. */
    @Throws(Exception::class)
    suspend fun requestDeletion(): ApiResult<Long?> = abandonable { api.requestDeletion() }

    /** Cancels the deletion. One no longer there is no failure: the account is read again. */
    @Throws(Exception::class)
    suspend fun cancelDeletion(): ApiResult<Unit> = abandonable {
        val cancelled = api.cancelDeletion()
        if (cancelled.refusal?.code == SyncProblem.Code.NOT_FOUND) {
            api.account()
            ApiResult.Ok(Unit)
        } else {
            cancelled
        }
    }

    /** Gives the server the token it pings this device by, an iPhone's alone. One it refuses waits for the next launch. */
    @Throws(Exception::class)
    suspend fun registerPush(token: String): ApiResult<Unit> = here { api.registerPush(token) }
}
