package com.checkin.app.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * A refusal (RFC 9457 problem document) as the client reads it: the stable [code] it switches on, the
 * lease the server [held] on the lease's refusals. Codes are frozen once shipped (api.md §3); a code
 * this build does not know reads as [Code.UNKNOWN], is treated as a client error, and alone keeps the
 * server's [message].
 */
data class SyncProblem(
    val code: Code,
    val status: Int,
    val held: LeaseHeld? = null,
    val retryAfterSeconds: Long? = null,
    val message: ServerMessage? = null,
) {

    enum class Code(val key: String) {
        BAD_REQUEST("bad_request"),
        BAD_CODE("bad_code"),
        CODE_EXPIRED("code_expired"),
        SIGNED_OUT("signed_out"),
        UPDATE_NEEDED("update_needed"),
        NOT_ENTITLED("not_entitled"),
        PURCHASE_INVALID("purchase_invalid"),
        PURCHASE_CLAIMED("purchase_claimed"),
        NOT_FOUND("not_found"),
        LOG_DIVERGED("log_diverged"),
        SNAPSHOT_STALE("snapshot_stale"),
        UPLOAD_INCOMPLETE("upload_incomplete"),
        ACCOUNT_HAS_RECORD("account_has_record"),
        LEASE_HELD("lease_held"),
        LOG_TRIMMED("log_trimmed"),
        LEASE_CHANGED("lease_changed"),
        TOO_LARGE("too_large"),
        RATE_LIMITED("rate_limited"),
        UNKNOWN("unknown"),
        ;

        companion object {
            fun of(key: String?): Code = entries.firstOrNull { it.key == key } ?: UNKNOWN
        }
    }

    /** The lease a `lease_held` or `lease_changed` names: whose it is and which session. */
    data class LeaseHeld(val sessionId: String, val deviceId: String, val expiresAtMs: Long?)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * The refusal a `4xx` reply carries. A body that is no problem document still yields a code:
         * a 429 reads as `rate_limited` (api.md §3), and anything else as [Code.UNKNOWN].
         */
        fun of(status: Int, body: String?, retryAfterSeconds: Long?, contentLanguage: String?): SyncProblem {
            val obj = body?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
            val key = (obj?.get("code") as? JsonPrimitive)?.contentOrNull
                ?: (obj?.get("type") as? JsonPrimitive)?.contentOrNull?.removePrefix(SyncRelations.PROBLEM_BASE)
            val code = Code.of(key).let {
                if (it == Code.UNKNOWN &&
                    status == TOO_MANY_REQUESTS
                ) {
                    Code.RATE_LIMITED
                } else {
                    it
                }
            }
            val held = (obj?.get("held") as? JsonObject)?.let(::heldOf)
            val detail = (obj?.get("detail") as? JsonPrimitive)?.contentOrNull
            val message = ServerMessage.of(detail, contentLanguage).takeIf { code == Code.UNKNOWN }
            return SyncProblem(code, status, held, retryAfterSeconds, message)
        }

        private fun heldOf(obj: JsonObject): LeaseHeld? {
            val session = (obj["session_id"] as? JsonPrimitive)?.contentOrNull ?: return null
            val device = (obj["device_id"] as? JsonPrimitive)?.contentOrNull ?: return null
            val expires = (obj["expires_at"] as? JsonPrimitive)?.contentOrNull?.let(SyncInstants::parse)
            return LeaseHeld(session, device, expires)
        }

        private const val TOO_MANY_REQUESTS = 429
    }
}
