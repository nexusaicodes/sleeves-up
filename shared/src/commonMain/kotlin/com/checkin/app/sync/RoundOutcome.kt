package com.checkin.app.sync

/** How a round of sync went. */
sealed class RoundOutcome {
    /** Sync is not set up here. */
    data object Off : RoundOutcome()

    data object Synced : RoundOutcome()

    /**
     * Stopped: unreachable, refused or paused. [trouble] is what `last_sync_problem` holds, null when
     * the next round goes on by itself.
     */
    data class Stopped(val trouble: SyncTrouble?) : RoundOutcome()

    /** The server no longer knows this sign-in; the account was forgotten. */
    data object SignedOut : RoundOutcome()

    /** Something on this device failed, its database most likely, and was recorded. */
    data object Failed : RoundOutcome()
}

/** How setup's first upload went. */
sealed class UploadResult {
    /** Sync is on. */
    data object Done : UploadResult()

    /** Another device set the account up meanwhile: join it instead. */
    data object AccountHasRecord : UploadResult()

    data class Failed(val outcome: RoundOutcome) : UploadResult()
}

/** The account's record as downloaded, nothing of it applied: setup's and the rejoin's input. */
class AccountDownload(
    val entries: List<IncomingEntry>,
    val appliedSeq: Long,
    /** Null for an account that holds nothing. */
    val anchor: Anchor?,
    val snapshotDeviceId: String?,
    val logAfterSnapshotEmpty: Boolean,
)

/** The account's record fetched, or why not. */
sealed class FetchResult {
    class Ok(val download: AccountDownload) : FetchResult()

    data class Failed(val outcome: RoundOutcome) : FetchResult()
}
