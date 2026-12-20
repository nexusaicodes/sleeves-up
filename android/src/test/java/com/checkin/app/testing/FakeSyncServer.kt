package com.checkin.app.testing

import com.checkin.app.sync.ApiErrors
import com.checkin.app.sync.ApiResult
import com.checkin.app.sync.NoAnswer
import com.checkin.app.sync.SessionLease
import com.checkin.app.sync.SyncApi
import com.checkin.app.sync.SyncWire

/**
 * One account's sync server, shared by every device in a test: it keeps each batch's record as
 * sent, without interpreting it, the account's lease, its entitlement and its signed-in devices, as
 * `docs/sync-api.md` describes. [reachable] false answers every call as an unreachable server would,
 * for the reason [unreachableAs]; [revoked] refuses every call as `signed_out`; [codeRefusal] refuses
 * `POST /v1/code` with that error.
 */
class FakeSyncServer(var entitled: Boolean = true, var accountHasRecord: Boolean = false) : SyncApi {
    var reachable = true
    var unreachableAs = NoAnswer.OFFLINE
    var revoked = false
    var codeRefusal: String? = null
    var codesSent = 0
    var signOuts = 0

    /** Signed-in devices by id, each stamped with [now] at sign-in and on every authenticated call. */
    val devices = linkedMapOf<String, SyncWire.Device>()

    /** A push is stored but its answer never arrives, as with a reply lost to a timeout. */
    var pushAnswersLost = false
    var leaseRequests = 0
    val batches = mutableListOf<String>()
    var lease: SessionLease? = null
    var now = 0L
    var pageSize = Int.MAX_VALUE
    val released = mutableListOf<String>()

    override suspend fun sendCode(email: String): ApiResult<Unit> = when {
        !reachable -> ApiResult.Unreachable(unreachableAs)
        codeRefusal != null -> ApiResult.Refused(checkNotNull(codeRefusal))
        else -> {
            codesSent++
            ApiResult.Ok(Unit)
        }
    }

    override suspend fun signIn(email: String, code: String, deviceId: String) = when {
        !reachable -> ApiResult.Unreachable(unreachableAs)
        code != CODE -> ApiResult.Refused(ApiErrors.BAD_CODE)
        else -> {
            devices[deviceId] = SyncWire.Device(deviceId, "Pixel", "android", now)
            ApiResult.Ok(SyncWire.SignInReply(TOKEN, "account", entitled, accountHasRecord || batches.isNotEmpty()))
        }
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
            batches = page.mapIndexed { i, record -> SyncWire.Batch((after0 + i + 1).toLong(), record) },
            more = after0 + page.size < batches.size,
        )
    }

    override suspend fun push(token: String, record: String): ApiResult<Long> {
        if (pushAnswersLost && reachable) {
            batches += record
            return ApiResult.Unreachable(unreachableAs)
        }
        return answer {
            batches += record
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

    override suspend fun devices(token: String) = answer { devices.values.toList() }

    override suspend fun signOut(token: String) = answer { signOuts += 1 }

    private inline fun <T> answer(value: () -> T): ApiResult<T> = when {
        !reachable -> ApiResult.Unreachable(unreachableAs)
        revoked -> ApiResult.Refused(ApiErrors.SIGNED_OUT)
        else -> ApiResult.Ok(value())
    }

    companion object {
        const val CODE = "123456"
        const val TOKEN = "token"
    }
}
