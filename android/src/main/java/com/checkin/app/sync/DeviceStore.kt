package com.checkin.app.sync

import com.checkin.app.platform.KeyValues
import com.checkin.app.platform.flowOf
import com.checkin.app.record.Uuid7
import kotlinx.coroutines.flow.Flow

/**
 * The `device` store: what never leaves this install (docs/app-data.md §8). Its file is
 * excluded from every backup and transfer, so a restored install mints a new [deviceId] and holds
 * no token, and the record's open check then drops the sync position the old install wrote.
 *
 * Only [token] is secret: it is sealed under a Keystore key ([SecretBox]), deleted with the app, so
 * leftover sealed bytes can never be opened.
 */
@Suppress("TooManyFunctions")
class DeviceStore(
    private val values: KeyValues,
    private val box: SecretBox,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) : SyncStore {
    /** Seals the token at rest; the app's is Keystore-backed, a test's is plain. */
    interface SecretBox {
        fun seal(plain: ByteArray): String

        fun open(sealed: String): ByteArray?
    }

    private val lock = Any()

    /** This install's identity: minted at first read, kept through sign-out, never across a reinstall. */
    override val deviceId: String
        get() = synchronized(lock) {
            values.string(DEVICE_ID) ?: Uuid7.at(nowMillis()).also { values.put(DEVICE_ID, it) }
        }

    override var token: String?
        get() = values.string(AUTH_TOKEN)?.let(box::open)?.decodeToString()
        set(value) = values.put(AUTH_TOKEN, value?.let { box.seal(it.encodeToByteArray()) })

    fun hasTokenFlow(): Flow<Boolean> = values.flowOf(AUTH_TOKEN) { string(it) != null }

    override var accountId: String?
        get() = values.string(ACCOUNT_ID)
        set(value) = values.put(ACCOUNT_ID, value)

    override var pendingSignInEmail: String?
        get() = values.string(PENDING_SIGN_IN_EMAIL)
        set(value) = values.put(PENDING_SIGN_IN_EMAIL, value)

    override var signedInEmail: String?
        get() = values.string(SIGNED_IN_EMAIL)
        set(value) = values.put(SIGNED_IN_EMAIL, value)

    override var leaseSessionId: String?
        get() = values.string(LEASE_SESSION_ID)
        set(value) = values.put(LEASE_SESSION_ID, value)

    override var links: SyncLinks
        get() = SyncLinks.decode(values.string(SYNC_LINKS))
        set(value) = values.put(SYNC_LINKS, value.encode())

    override var deletionDueAt: Long?
        get() = values.long(DELETION_DUE_AT)
        set(value) = values.putLong(DELETION_DUE_AT, value)

    override var lastSyncedAt: Long?
        get() = values.long(LAST_SYNCED_AT)
        set(value) = values.putLong(LAST_SYNCED_AT, value)

    override var lastSyncProblem: SyncTrouble?
        get() = SyncTrouble.of(values.string(LAST_SYNC_PROBLEM))
        set(value) = values.put(LAST_SYNC_PROBLEM, value?.key)

    /**
     * How a purchase made here while signed out stands; null when none is followed, which is no proof that
     * the store holds none.
     */
    var guestPurchaseStatus: GuestPurchaseStatus?
        get() = GuestPurchaseStatus.entries.firstOrNull { it.key == values.string(GUEST_PURCHASE_STATUS) }
        set(value) = values.put(GUEST_PURCHASE_STATUS, value?.key)

    /** Every change of the sync bookkeeping, for the Sync screen. */
    fun changes(): Flow<String> = values.changes()

    /**
     * Leaving the account (docs/app-data.md §9, Leaving): the token, the account, its address, the lease
     * note, the links and the pending deletion go; [note] (`signed_out` or `account_deleted`) stays
     * as the last problem, the one that outlives the account. The device id stays, and so does
     * [guestPurchaseStatus], which is the store account's.
     */
    override fun forgetAccount(note: SyncTrouble?) {
        listOf(
            AUTH_TOKEN,
            ACCOUNT_ID,
            PENDING_SIGN_IN_EMAIL,
            SIGNED_IN_EMAIL,
            LEASE_SESSION_ID,
            SYNC_LINKS,
            DELETION_DUE_AT,
            LAST_SYNCED_AT,
        )
            .forEach { values.put(it, null) }
        lastSyncProblem = note
    }

    companion object {
        const val FILE = "device"
        const val DEVICE_ID = "device_id"
        const val ACCOUNT_ID = "account_id"
        const val AUTH_TOKEN = "auth_token"
        const val PENDING_SIGN_IN_EMAIL = "pending_sign_in_email"
        const val SIGNED_IN_EMAIL = "signed_in_email"
        const val LEASE_SESSION_ID = "lease_session_id"
        const val SYNC_LINKS = "sync_links"
        const val DELETION_DUE_AT = "deletion_due_at"
        const val LAST_SYNCED_AT = "last_synced_at"
        const val LAST_SYNC_PROBLEM = "last_sync_problem"
        const val GUEST_PURCHASE_STATUS = "guest_purchase_status"
    }
}

/** How a purchase made while signed out stands, until an account is asked to take it. */
enum class GuestPurchaseStatus(val key: String) {
    /** Bought by a slow method, and not known to be paid yet. */
    PENDING("pending"),

    /** Paid, and sent to no account yet. */
    PAID("paid"),

    /** The account signed in to had already paid, so this one is owed back once it is paid. */
    DUPLICATE("duplicate"),
}
