package com.checkin.app.sync

import com.checkin.app.record.RecordDays
import com.checkin.app.record.SessionRow
import com.checkin.app.sync.SyncProblem.Code

/**
 * Where an unfinished setup stands, worked out from facts each time it is asked, never stored
 * (docs/app-data.md §9, Setup). A stored step could disagree with the facts after a crash; these cannot.
 */
enum class SetupStage {
    /** No token and no address: ask for the email. */
    EMAIL,

    /** No token, a code sent to [SetupFacts.pendingEmail]: ask for the code. */
    CODE,

    /** A token, and the account not yet read this time: read it before choosing. */
    READING_ACCOUNT,

    /** A token; the account holds no purchase. */
    PURCHASE,

    /** Entitled; the account holds a record: download, preview, then setup's transaction. */
    JOIN,

    /** Entitled; the account holds none: upload this record as the first snapshot. */
    UPLOAD,

    /** This install's sync position exists: sync is on. */
    DONE,
}

/** The facts [SyncSetupRules.stage] reads. */
data class SetupFacts(
    val isSetUp: Boolean,
    val hasToken: Boolean,
    val pendingEmail: String?,
    /** The account as last read this session; null until read. */
    val account: AccountRep?,
)

object SyncSetupRules {

    fun stage(facts: SetupFacts): SetupStage = when {
        facts.isSetUp -> SetupStage.DONE
        !facts.hasToken -> if (facts.pendingEmail != null) SetupStage.CODE else SetupStage.EMAIL
        facts.account == null -> SetupStage.READING_ACCOUNT
        !facts.account.entitled -> SetupStage.PURCHASE
        facts.account.hasRecord -> SetupStage.JOIN
        else -> SetupStage.UPLOAD
    }

    /**
     * First run's join screen shows in place of naming while a habit is owed a name and a setup is
     * unfinished: these two facts can only mean a join begun from the naming page.
     */
    fun showsFirstRunJoin(habitOwedName: Boolean, hasToken: Boolean, pendingEmail: String?, isSetUp: Boolean): Boolean =
        habitOwedName && !isSetUp && (hasToken || pendingEmail != null)

    /**
     * Whether the merge preview is skipped: this record holds no sessions (first run's join), or the
     * account's record is this device's own snapshot with nothing after it.
     */
    fun skipsPreview(localSessionCount: Int, snapshotIsOwn: Boolean, logAfterSnapshotEmpty: Boolean): Boolean =
        localSessionCount == 0 || (snapshotIsOwn && logAfterSnapshotEmpty)
}

/** The stable codes `device.last_sync_problem` holds; the Sync screen words them. */
enum class SyncTrouble(val key: String) {
    NO_NETWORK("no_network"),
    SERVER_FAILURE("server_failure"),
    RATE_LIMITED("rate_limited"),
    CLIENT_ERROR("client_error"),
    SNAPSHOT_TOO_LARGE("snapshot_too_large"),
    UNDECODABLE_ENTRY("undecodable_entry"),
    UPDATE_NEEDED("update_needed"),
    NOT_ENTITLED("not_entitled"),
    SIGNED_OUT("signed_out"),
    ACCOUNT_DELETED("account_deleted"),
    ;

    companion object {
        fun of(key: String?): SyncTrouble? = entries.firstOrNull { it.key == key }
    }
}

/** What a round does about a refusal or a stop (docs/app-data.md §9, A round). */
enum class RoundAction {
    /** Stop; the next trigger retries. The outbox is kept. */
    STOP,

    /** Forget the account. */
    FORGET,

    /** Pause rounds until an account read shows the purchase again. */
    PAUSE_NOT_ENTITLED,

    /** Pause rounds until a newer build runs. */
    PAUSE_UPDATE,

    /** Stop, and hold the next round for `Retry-After`. */
    HOLD,

    /** Split the page and send again. */
    SPLIT,

    /** Drop the snapshot upload, and upload none again on this build. */
    SNAPSHOT_TOO_LARGE,

    /** Drop the snapshot upload: another device stored a newer one. */
    DROP_SNAPSHOT,

    /** Send the snapshot's parts and store again, once in the round. */
    RESEND_PARTS,

    /** A client bug: stop and record it, without retrying within the round. */
    CLIENT_ERROR,

    /** Catch up from the snapshot. */
    CATCH_UP,

    /** The server was restored: rejoin. */
    REJOIN,

    /** Re-read the account and follow its links afresh. */
    REREAD_ACCOUNT,
}

object RoundRules {

    enum class Step { PUSH, PULL, SNAPSHOT_UPLOAD, OTHER }

    fun actionFor(code: Code, step: Step): RoundAction = when (code) {
        Code.SIGNED_OUT -> RoundAction.FORGET
        Code.NOT_ENTITLED -> RoundAction.PAUSE_NOT_ENTITLED
        Code.UPDATE_NEEDED -> RoundAction.PAUSE_UPDATE
        Code.RATE_LIMITED -> RoundAction.HOLD
        Code.TOO_LARGE -> if (step == Step.SNAPSHOT_UPLOAD) RoundAction.SNAPSHOT_TOO_LARGE else RoundAction.SPLIT
        Code.UPLOAD_INCOMPLETE -> RoundAction.RESEND_PARTS
        Code.SNAPSHOT_STALE -> RoundAction.DROP_SNAPSHOT
        Code.LOG_TRIMMED -> RoundAction.CATCH_UP
        Code.LOG_DIVERGED -> RoundAction.REJOIN
        Code.NOT_FOUND -> RoundAction.REREAD_ACCOUNT
        else -> RoundAction.CLIENT_ERROR
    }

    /** What `last_sync_problem` records for [action], or null when the action records nothing of its own. */
    fun troubleFor(action: RoundAction): SyncTrouble? = when (action) {
        RoundAction.PAUSE_NOT_ENTITLED -> SyncTrouble.NOT_ENTITLED
        RoundAction.PAUSE_UPDATE -> SyncTrouble.UPDATE_NEEDED
        RoundAction.HOLD -> SyncTrouble.RATE_LIMITED
        RoundAction.SNAPSHOT_TOO_LARGE -> SyncTrouble.SNAPSHOT_TOO_LARGE
        RoundAction.CLIENT_ERROR -> SyncTrouble.CLIENT_ERROR
        else -> null
    }

    /** `Retry-After`'s hold, a minute when it gives none. */
    fun holdMs(retryAfterSeconds: Long?): Long = (retryAfterSeconds ?: DEFAULT_HOLD_SECONDS) * MS_PER_SECOND

    private const val DEFAULT_HOLD_SECONDS = 60L
    private const val MS_PER_SECOND = 1000L
}

/** The lease's rules on the device (docs/app-data.md §9, The lease; api.md Leases). */
object LeaseRules {

    /** A lease ends at the session's own midnight, when the day boundary closes it anyway. */
    fun expiresAt(session: SessionRow): Long = RecordDays.midnightOf(session)

    /** The lease's entity tag: the session id it names, quoted. */
    fun etagOf(sessionId: String): String = "\"$sessionId\""

    /** What a check-in does with the server's answer to its lease request. */
    sealed interface CheckInDecision {
        /** Granted, or not answered: check in. */
        data object CheckIn : CheckInDecision

        /** Another device holds a live lease: refuse, naming it. */
        data class Refuse(val held: SyncProblem.LeaseHeld) : CheckInDecision

        /** The held session is closed here: its release was lost; take the lease over with If-Match. */
        data class TakeOver(val held: SyncProblem.LeaseHeld) : CheckInDecision

        /** No lease is live any more: ask again plainly. */
        data object AskAgain : CheckInDecision
    }

    /**
     * The decision on a refusal of a lease request. [heldSessionClosedHere] is whether this device's
     * record shows the held session closed. [afterTakeover] is true when the refusal answered a
     * takeover (`lease_changed`), which decides again rather than taking over twice.
     */
    fun onRefusal(
        problem: SyncProblem,
        heldSessionClosedHere: (String) -> Boolean,
        afterTakeover: Boolean,
    ): CheckInDecision {
        val held = problem.held
        return when (problem.code) {
            Code.LEASE_HELD -> when {
                held == null -> CheckInDecision.AskAgain
                heldSessionClosedHere(held.sessionId) && !afterTakeover -> CheckInDecision.TakeOver(held)
                else -> CheckInDecision.Refuse(held)
            }
            Code.LEASE_CHANGED -> if (held == null) CheckInDecision.AskAgain else CheckInDecision.Refuse(held)
            else -> CheckInDecision.CheckIn
        }
    }
}
