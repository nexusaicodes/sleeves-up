package com.checkin.app.sync

import com.checkin.app.notify.nudge.PostedNudges
import com.checkin.app.platform.SettingsStore

/**
 * Setup and leaving (docs/app-data.md §9, Setup, Joining, Leaving): each step one call, its next step
 * worked out from facts ([SyncSetupRules.stage]), never stored. The Sync screen and first run's join
 * drive it.
 *
 * - **Sign-in** stores the token and the account id; the code step's address is kept as
 *   `pending_sign_in_email` until then, so it survives the app being closed.
 * - **Joining** downloads the account's record first ([SyncRunner.fetch]), offers the preview, then
 *   one transaction ([LocalRecord.join]); matched habits' selection and posted reminders follow it.
 * - **Uploading** sends this record as the account's first snapshot ([SyncRunner.setupUpload]).
 * - **Cancel** revokes the token where the server answers and forgets the account here, keeping the
 *   record. Once set up, there is no cancel: sync cannot be turned off.
 */
@Suppress("TooManyFunctions", "LongParameterList") // One seam per parameter; the sync tests fake each.
class SyncAccount(
    private val api: SyncApi,
    private val store: DeviceStore,
    private val local: LocalRecord,
    private val runner: SyncRunner,
    private val settings: SettingsStore,
    private val posted: PostedNudges,
    private val model: String,
    private val onApplied: suspend (LocalRecord.Applied) -> Unit,
) {
    /** The account as last read this process, for [stage]. */
    @Volatile var account: AccountRep? = null
        private set

    @Volatile private var readThisLaunch = false

    suspend fun stage(): SetupStage = SyncSetupRules.stage(
        SetupFacts(
            isSetUp = local.isOn(),
            hasToken = store.token() != null,
            pendingEmail = store.pendingSignInEmail,
            account = account,
        ),
    )

    val pendingEmail: String? get() = store.pendingSignInEmail

    /** Reads the root and the account afresh; an account showing the purchase lifts a pause. */
    suspend fun refresh(): ApiResult<AccountRep?> = api.refreshLinks().also { result ->
        if (result is ApiResult.Ok) {
            account = result.value
            result.value?.let { runner.resume(it.entitled) }
        }
    }

    /**
     * The account's read at each launch while sync is on: it refreshes the kept links and the deletion
     * date, and lifts a pause. One that got no answer is asked again the next time.
     */
    suspend fun readAtLaunch() {
        if (readThisLaunch || store.token() == null || !local.isOn()) return
        when (val read = refresh()) {
            is ApiResult.Ok -> readThisLaunch = true
            is ApiResult.Refused ->
                if (read.problem.code == SyncProblem.Code.SIGNED_OUT) runner.forgetAccount(signedOut = true)
            is ApiResult.Unreachable -> Unit
        }
    }

    suspend fun requestCode(email: String): ApiResult<Unit> {
        if (store.links[SyncRelations.SIGN_IN_CODES] == null) {
            val root = refresh()
            if (root !is ApiResult.Ok) return root.cast()
        }
        return api.requestCode(email).also {
            if (it is ApiResult.Ok) {
                store.pendingSignInEmail = email
                // A setup starting dismisses the note of why sync last stopped.
                store.lastSyncProblem = null
            }
        }
    }

    fun changeEmail() {
        store.pendingSignInEmail = null
    }

    suspend fun signIn(code: String): ApiResult<TokenRep> {
        val email = store.pendingSignInEmail ?: return ApiResult.Refused(SyncProblem(SyncProblem.Code.BAD_REQUEST, 0))
        return api.token(email, code, SyncApi.PLATFORM, model).also { result ->
            if (result is ApiResult.Ok) {
                store.setToken(result.value.token)
                store.accountId = result.value.account?.id
                store.pendingSignInEmail = null
                account = result.value.account
            }
        }
    }

    /** Registers a purchase made on the purchase step; the account comes back entitled. */
    suspend fun registerPurchase(productId: String, proof: String): ApiResult<AccountRep> =
        api.purchase(productId, proof).also { if (it is ApiResult.Ok) account = it.value }

    /** The account's record, downloaded, with what merging it would add here. */
    class JoinPlan(val download: SyncRunner.Download, val preview: LocalRecord.Preview, val skipsPreview: Boolean)

    sealed interface Prepared {
        class Ready(val plan: JoinPlan) : Prepared

        data class Failed(val outcome: SyncRunner.Outcome) : Prepared
    }

    suspend fun prepareJoin(): Prepared = when (val fetched = runner.fetch()) {
        is SyncRunner.Fetched.Failed -> Prepared.Failed(fetched.outcome)
        is SyncRunner.Fetched.Ok -> {
            val download = fetched.download
            val skips = SyncSetupRules.skipsPreview(
                localSessionCount = local.sessionCount(),
                snapshotIsOwn = download.snapshotDeviceId == store.deviceId,
                logAfterSnapshotEmpty = download.logAfterSnapshotEmpty,
            )
            Prepared.Ready(JoinPlan(download, local.preview(download.entries), skips))
        }
    }

    /**
     * Setup's transaction on an account that holds a record, then the first round. After the commit
     * the selection follows a matched habit to its new id and its posted reminders are cancelled.
     */
    suspend fun join(plan: JoinPlan): SyncRunner.Outcome {
        val download = plan.download
        val anchor = download.anchor ?: return SyncRunner.Outcome.Stopped(SyncTrouble.CLIENT_ERROR)
        val accountHabits = download.entries.sortedBy { it.seq }.flatMap { it.changeSet.habits }
            .associateBy { it.id }.values.toList()
        val matches = AccountJoin.matches(local.habitsForJoin(), accountHabits)
        val applied = local.join(download.entries, matches, download.appliedSeq, anchor)
        matches.forEach { (oldId, accountHabit) ->
            if (settings.selectedHabitId() == oldId) settings.setSelectedHabitId(accountHabit.id)
            posted.retire(oldId)
        }
        onApplied(applied)
        return runner.sync()
    }

    /** Setup on an account with no record: this record uploaded as its first snapshot, then a round. */
    suspend fun upload(): SyncRunner.SetupResult = runner.setupUpload().also {
        if (it == SyncRunner.SetupResult.Done) runner.sync()
    }

    /** Cancel before setup completes: the token revoked where the server answers, the account forgotten. */
    suspend fun cancel() {
        if (local.isOn()) return
        if (store.token() != null) api.revokeToken()
        account = null
        runner.forgetAccount(signedOut = false)
    }

    suspend fun devices(): ApiResult<List<DeviceRep>> = api.devices()

    suspend fun removeDevice(device: DeviceRep): ApiResult<Unit> {
        val link = device.remove ?: return ApiResult.Ok(Unit)
        return when (val result = api.removeDevice(link)) {
            // Already removed: the list refreshes all the same.
            is ApiResult.Refused -> if (result.problem.code ==
                SyncProblem.Code.NOT_FOUND
            ) {
                ApiResult.Ok(Unit)
            } else {
                result
            }
            else -> result
        }
    }

    /** `PUT sync:deletion-request`, sent only once device unlock passed; answers its `due_at`. */
    suspend fun requestDeletion(): ApiResult<Long?> = api.requestDeletion()

    suspend fun cancelDeletion(): ApiResult<Unit> = when (val result = api.cancelDeletion()) {
        is ApiResult.Refused -> if (result.problem.code == SyncProblem.Code.NOT_FOUND) {
            api.account()
            ApiResult.Ok(Unit)
        } else {
            result
        }
        else -> result
    }
}
