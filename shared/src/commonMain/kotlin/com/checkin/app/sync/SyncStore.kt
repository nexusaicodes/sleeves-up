package com.checkin.app.sync

/**
 * The `device` store as sync reads and writes it (docs/app-data.md §8): what never leaves this
 * install. Each app keeps it where its platform does, the token sealed or in the Keychain.
 */
interface SyncStore {
    /** This install's identity, kept through sign-out. */
    val deviceId: String

    var token: String?
    var accountId: String?

    /** The address a sign-in code was last sent to, so the code step survives the app being closed. */
    var pendingSignInEmail: String?

    /** The address this device signed in with, for the Sync screen: the server never says it. */
    var signedInEmail: String?

    /** The session this device was last granted the lease for. */
    var leaseSessionId: String?
    var links: SyncLinks
    var deletionDueAt: Long?
    var lastSyncedAt: Long?
    var lastSyncProblem: SyncTrouble?

    /**
     * Leaving the account (docs/app-data.md §9, Leaving): everything that names it goes; [note]
     * stays as the last problem, the one that outlives the account. The device id stays.
     */
    fun forgetAccount(note: SyncTrouble?)
}
