package com.checkin.app.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

/**
 * [SyncApi] over HTTPS, with the platform's own `HttpURLConnection` so no HTTP library ships. The
 * paths and status codes are `docs/sync-api.md`'s. The token goes in an `Authorization: Bearer`
 * header. Any I/O failure, timeout or 5xx is [ApiResult.Unreachable]; a 4xx is
 * [ApiResult.Refused] with the body's error code; a 2xx whose body does not parse is a server
 * fault, so [ApiResult.Unreachable] too.
 */
class HttpSyncApi(private val baseUrl: String) : SyncApi {

    override suspend fun sendCode(email: String) =
        call("POST", "/v1/code", body = SyncWire.encode(SyncWire.CodeRequest(email))) { }

    override suspend fun signIn(email: String, code: String, deviceId: String) = call(
        "POST",
        "/v1/sign-in",
        body = SyncWire.encode(SyncWire.SignInRequest(email, code, deviceId)),
    ) { SyncWire.decode<SyncWire.SignInReply>(it) }

    override suspend fun verifyPurchase(token: String, productId: String, purchaseToken: String) = call(
        "POST",
        "/v1/purchase",
        token = token,
        body = SyncWire.encode(SyncWire.PurchaseRequest(STORE, productId, purchaseToken)),
    ) { SyncWire.decode<SyncWire.EntitlementReply>(it)?.entitled }

    override suspend fun entitlement(token: String) =
        call("GET", "/v1/entitlement", token = token) { SyncWire.decode<SyncWire.EntitlementReply>(it)?.entitled }

    override suspend fun pull(token: String, after: Long) =
        call("GET", "/v1/batches?after=$after", token = token) { SyncWire.decode<SyncWire.BatchesReply>(it) }

    override suspend fun push(token: String, sealed: ByteArray) = call(
        "POST",
        "/v1/batches",
        token = token,
        body = SyncWire.encode(SyncWire.PushRequest(Base64.getEncoder().encodeToString(sealed))),
    ) { SyncWire.decode<SyncWire.PushReply>(it)?.seq }

    override suspend fun acquireLease(token: String, lease: SessionLease, replacing: String?) = call(
        "POST",
        "/v1/lease",
        token = token,
        body = SyncWire.encode(SyncWire.LeaseRequest(SyncWire.Lease.of(lease), replacing)),
    ) { SyncWire.decode<SyncWire.LeaseReply>(it) }

    override suspend fun releaseLease(token: String, sessionUuid: String) =
        call("DELETE", "/v1/lease/$sessionUuid", token = token) { }

    override suspend fun signOut(token: String) = call("POST", "/v1/sign-out", token = token) { }

    /**
     * One request. The blocking exchange runs on [Dispatchers.IO]; a caller that stops waiting (a
     * `withTimeoutOrNull`) cancels it, and the cancel disconnects the connection, which ends a
     * blocked connect or read at once rather than after its own timeout.
     */
    private suspend fun <T> call(
        method: String,
        path: String,
        token: String? = null,
        body: String? = null,
        read: (String) -> T?,
    ): ApiResult<T> = coroutineScope {
        val connection = try {
            URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection
        } catch (_: IOException) {
            return@coroutineScope ApiResult.Unreachable
        }
        val exchange = async(Dispatchers.IO) { exchange(connection, method, token, body, read) }
        try {
            exchange.await()
        } catch (e: CancellationException) {
            connection.disconnect()
            throw e
        }
    }

    private fun <T> exchange(
        connection: HttpURLConnection,
        method: String,
        token: String?,
        body: String?,
        read: (String) -> T?,
    ): ApiResult<T> = try {
        connection.requestMethod = method
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.setRequestProperty("Accept", "application/json")
        token?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toByteArray()) }
        }
        val status = connection.responseCode
        val stream = if (status < HTTP_BAD_REQUEST) connection.inputStream else connection.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        when {
            status in HTTP_OK_RANGE -> read(text)?.let { ApiResult.Ok(it) } ?: ApiResult.Unreachable
            status in HTTP_CLIENT_ERROR_RANGE ->
                ApiResult.Refused(SyncWire.decode<SyncWire.ErrorReply>(text)?.error ?: "http_$status")
            else -> ApiResult.Unreachable
        }
    } catch (_: IOException) {
        ApiResult.Unreachable
    } finally {
        connection.disconnect()
    }

    private companion object {
        const val STORE = "play"

        /** No longer than the 5-second wait a check-in or a reminder pass gives the server. */
        const val CONNECT_TIMEOUT_MS = 5_000
        const val READ_TIMEOUT_MS = 10_000
        const val HTTP_BAD_REQUEST = 400
        val HTTP_OK_RANGE = 200..299
        val HTTP_CLIENT_ERROR_RANGE = 400..499
    }
}
