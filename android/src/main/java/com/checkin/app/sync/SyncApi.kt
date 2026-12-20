package com.checkin.app.sync

/**
 * The sync server as this app sees it. [HttpSyncApi] is the one implementation; tests stand up a
 * fake. Every call answers with an [ApiResult] and never throws: a device that cannot reach the
 * server keeps working on its own record.
 */
interface SyncApi {
    suspend fun sendCode(email: String): ApiResult<Unit>

    suspend fun signIn(email: String, code: String, deviceId: String): ApiResult<SyncWire.SignInReply>

    /** Hands a store purchase to the server, which verifies it with the store; true when entitled. */
    suspend fun verifyPurchase(token: String, productId: String, purchaseToken: String): ApiResult<Boolean>

    /** Whether the account holds the purchase: "Restore purchase". */
    suspend fun entitlement(token: String): ApiResult<Boolean>

    suspend fun pull(token: String, after: Long): ApiResult<SyncWire.BatchesReply>

    /** Stores one batch, [record] as [SyncCodec.encode] wrote it; answers its sequence number. */
    suspend fun push(token: String, record: String): ApiResult<Long>

    suspend fun acquireLease(token: String, lease: SessionLease, replacing: String?): ApiResult<SyncWire.LeaseReply>

    suspend fun releaseLease(token: String, sessionUuid: String): ApiResult<Unit>

    /** Every device signed in to the account, this one included. */
    suspend fun devices(token: String): ApiResult<List<SyncWire.Device>>

    suspend fun signOut(token: String): ApiResult<Unit>
}

sealed interface ApiResult<out T> {
    data class Ok<T>(val value: T) : ApiResult<T>

    /** No answer, for the reason [why]. Worth trying again later. */
    data class Unreachable(val why: NoAnswer = NoAnswer.OFFLINE) : ApiResult<Nothing>

    /** The server answered no, with one of `docs/sync-api.md`'s error codes. */
    data class Refused(val error: String) : ApiResult<Nothing>
}

/**
 * Why a call got no answer. Every reason means the same to sync's rules (no answer is not a
 * refusal); only the words the user reads differ.
 */
enum class NoAnswer {
    /** The request never reached the server: no network, or its name did not resolve. */
    OFFLINE,

    /** The server did not answer in time. */
    TIMEOUT,

    /** The server failed: a 5xx, or a reply it should never send. */
    SERVER,
}

/** The error codes this app acts on; any other is shown as a general failure. */
object ApiErrors {
    const val BAD_CODE = "bad_code"
    const val CODE_EXPIRED = "code_expired"
    const val SIGNED_OUT = "signed_out"
    const val NOT_ENTITLED = "not_entitled"
    const val PURCHASE_INVALID = "purchase_invalid"

    /** Too many codes asked for, by this email or this network; any 429 reads as this too. */
    const val RATE_LIMITED = "rate_limited"
}
