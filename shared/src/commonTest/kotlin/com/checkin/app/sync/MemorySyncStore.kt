package com.checkin.app.sync

/** The `device` store in memory. */
class MemorySyncStore(override val deviceId: String) : SyncStore {
    override var token: String? = null
    override var accountId: String? = null
    override var pendingSignInEmail: String? = null
    override var signedInEmail: String? = null
    override var leaseSessionId: String? = null
    override var links = SyncLinks()
    override var deletionDueAt: Long? = null
    override var lastSyncedAt: Long? = null
    override var lastSyncProblem: SyncTrouble? = null

    override fun forgetAccount(note: SyncTrouble?) {
        token = null
        accountId = null
        pendingSignInEmail = null
        signedInEmail = null
        leaseSessionId = null
        links = SyncLinks()
        deletionDueAt = null
        lastSyncedAt = null
        lastSyncProblem = note
    }
}
