package com.checkin.app.testing

import com.checkin.app.sync.ApiErrors
import com.checkin.app.sync.ApiResult
import com.checkin.app.sync.SessionLease
import com.checkin.app.sync.SyncApi
import com.checkin.app.sync.SyncWire
import java.util.Base64

/**
 * One account's sync server, shared by every device in a test: it keeps sealed batches it cannot
 * read, the account's lease and its entitlement, as `docs/sync-api.md` describes. [reachable] false
 * answers every call as an unreachable server would; [revoked] refuses every call as `signed_out`.
 */
class FakeSyncServer(var entitled: Boolean = true, var accountHasRecord: Boolean = false) : SyncApi {
    var reachable = true
    var revoked = false

    /** A push is stored but its answer never arrives, as with a reply lost to a timeout. */
    var pushAnswersLost = false
    var leaseRequests = 0
    val batches = mutableListOf<ByteArray>()
    var lease: SessionLease? = null
    var now = 0L
    var pageSize = Int.MAX_VALUE
    val released = mutableListOf<String>()

    override suspend fun sendCode(email: String) = answer { Unit }

    override suspend fun signIn(email: String, code: String, deviceId: String) = when {
        !reachable -> ApiResult.Unreachable
        code != CODE -> ApiResult.Refused(ApiErrors.BAD_CODE)
        else -> ApiResult.Ok(SyncWire.SignInReply(TOKEN, "account", entitled, accountHasRecord || batches.isNotEmpty()))
    }

    override suspend fun verifyPurchase(token: String, productId: String, purchaseToken: String) = answer {
        entitled = true
        true
    }

    override suspend fun entitlement(token: String) = answer { entitled }

    override suspend fun pull(token: String, after: Long) = answer {
        val after0 = after.toInt()
        val page = batches.drop(after0).take(pageSize)
        SyncWire.BatchesReply(
            batches = page.mapIndexed { i, bytes ->
                SyncWire.Batch((after0 + i + 1).toLong(), Base64.getEncoder().encodeToString(bytes))
            },
            more = after0 + page.size < batches.size,
        )
    }

    override suspend fun push(token: String, sealed: ByteArray): ApiResult<Long> {
        if (pushAnswersLost && reachable) {
            batches += sealed
            return ApiResult.Unreachable
        }
        return answer {
            batches += sealed
            batches.size.toLong()
        }
    }

    override suspend fun acquireLease(token: String, lease: SessionLease, replacing: String?) = answer {
        leaseRequests++
        val held = this.lease
        if (grants(held, lease, replacing)) {
            this.lease = lease
            SyncWire.LeaseReply(granted = true)
        } else {
            SyncWire.LeaseReply(granted = false, held = SyncWire.Lease.of(checkNotNull(held)))
        }
    }

    private fun grants(held: SessionLease?, asked: SessionLease, replacing: String?): Boolean =
        held == null || !held.isLive(now) || held.holder == asked.holder || held.sessionUuid == replacing

    override suspend fun releaseLease(token: String, sessionUuid: String) = answer {
        released += sessionUuid
        if (lease?.sessionUuid == sessionUuid) lease = null
    }

    override suspend fun signOut(token: String) = answer { }

    private inline fun <T> answer(value: () -> T): ApiResult<T> = when {
        !reachable -> ApiResult.Unreachable
        revoked -> ApiResult.Refused(ApiErrors.SIGNED_OUT)
        else -> ApiResult.Ok(value())
    }

    companion object {
        const val CODE = "123456"
        const val TOKEN = "token"
    }
}
