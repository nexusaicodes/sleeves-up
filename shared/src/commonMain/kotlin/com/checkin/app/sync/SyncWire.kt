package com.checkin.app.sync

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer

/**
 * The sync server's requests and replies, as JSON bodies. Both apps send these through their own
 * HTTP client; `docs/sync-api.md` is the contract the server keeps. The record itself never appears
 * here in the clear: a batch is [SyncCodec]'s bytes sealed with the account's record key, sent as
 * base64, which the server stores without reading.
 */
object SyncWire {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Serializable
    data class CodeRequest(val email: String)

    @Serializable
    data class SignInRequest(val email: String, val code: String, val deviceId: String)

    /**
     * [accountId] is a lowercase UUID, stable for the account, and is what a store purchase is tied
     * to (Play's `obfuscatedAccountId`, App Store's `appAccountToken`, which must be a UUID).
     */
    @Serializable
    data class SignInReply(
        val token: String,
        val accountId: String,
        val entitled: Boolean,
        val accountHasRecord: Boolean,
    )

    /** [store] is `play` or `app_store`; [proof] is the purchase token or the signed transaction. */
    @Serializable
    data class PurchaseRequest(val store: String, val productId: String, val proof: String)

    @Serializable
    data class EntitlementReply(val entitled: Boolean)

    @Serializable
    data class Batch(val seq: Long, val sealed: String)

    /** Batches after the asked cursor, oldest first; [more] when the server stopped short of the end. */
    @Serializable
    data class BatchesReply(val batches: List<Batch>, val more: Boolean = false)

    @Serializable
    data class PushRequest(val sealed: String)

    @Serializable
    data class PushReply(val seq: Long)

    /** A lease as the server holds it ([SessionLease]). */
    @Serializable
    data class Lease(val sessionUuid: String, val holder: String, val expiresAt: Long) {
        fun toLease() = SessionLease(sessionUuid, holder, expiresAt)

        companion object {
            fun of(lease: SessionLease) = Lease(lease.sessionUuid, lease.holder, lease.expiresAt)
        }
    }

    /**
     * Asks for [lease]. The server grants it when no lease is live, when the live one is the
     * asker's own, or when it names [replacing], a session the asker's record shows closed.
     */
    @Serializable
    data class LeaseRequest(val lease: Lease, val replacing: String? = null)

    /** [held] is the live lease that refused the request; null when [granted]. */
    @Serializable
    data class LeaseReply(val granted: Boolean, val held: Lease? = null)

    /** The body of every refusal: one of the `docs/sync-api.md` error codes. */
    /** `PUT /v1/push-token`: where the server pings this device to sync now; `platform` is "apns". */
    @Serializable
    data class PushTokenRequest(val platform: String, val token: String)

    @Serializable
    data class ErrorReply(val error: String)

    /** [value] as a request body. */
    inline fun <reified T> encode(value: T): String = encodeWith(serializer<T>(), value)

    /** A reply body as [T], or null when it is not that shape, which the caller treats as a server fault. */
    inline fun <reified T> decode(body: String): T? = decodeWith(serializer<T>(), body)

    /** [encode] for a caller that cannot inline, such as Swift: [serializer] is the type's `serializer()`. */
    fun <T> encodeWith(serializer: KSerializer<T>, value: T): String = json.encodeToString(serializer, value)

    /** [decode] for a caller that cannot inline, such as Swift: [serializer] is the type's `serializer()`. */
    fun <T> decodeWith(serializer: KSerializer<T>, body: String): T? = try {
        json.decodeFromString(serializer, body)
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}
