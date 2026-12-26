package com.checkin.app.sync

/**
 * The contract's names, each once (api.md §2, §5): the extension relations a client codes against,
 * the profile it expects, and the problem type base. A client matches a relation by its expanded
 * URI, never by the `sync:` prefix a document happens to use for it.
 */
object SyncRelations {
    const val BASE = "https://nexusai.world/sleeves-up/sync/rels/"
    const val PROFILE = "https://nexusai.world/sleeves-up/sync/profiles/1"
    const val PROBLEM_BASE = "https://nexusai.world/sleeves-up/sync/problems/"

    const val SELF = "self"
    const val NEXT = "next"

    const val SIGN_IN_CODES = BASE + "sign-in-codes"
    const val TOKENS = BASE + "tokens"
    const val ACCOUNT = BASE + "account"
    const val CURRENT_TOKEN = BASE + "current-token"
    const val DEVICES = BASE + "devices"
    const val CURRENT_DEVICE = BASE + "current-device"
    const val REMOVE = BASE + "remove"
    const val PUSH_REGISTRATION = BASE + "push-registration"
    const val LOG = BASE + "log"
    const val ENTRIES = BASE + "entries"
    const val LATEST_SNAPSHOT = BASE + "latest-snapshot"
    const val SNAPSHOTS = BASE + "snapshots"
    const val SNAPSHOT_DUE = BASE + "snapshot-due"
    const val SNAPSHOT_PART = BASE + "snapshot-part"
    const val LEASE = BASE + "lease"
    const val PURCHASES = BASE + "purchases"
    const val DELETION_REQUEST = BASE + "deletion-request"

    /** The links a device keeps between launches ([SyncLinks]): never the latest snapshot, which goes stale. */
    val KEPT: Set<String> = setOf(
        SIGN_IN_CODES, TOKENS, ACCOUNT, CURRENT_TOKEN, DEVICES, CURRENT_DEVICE, LOG, SNAPSHOTS, SNAPSHOT_PART,
        LEASE, PURCHASES, DELETION_REQUEST,
    )
}
