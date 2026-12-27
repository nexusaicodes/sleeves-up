package com.checkin.app.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.zip.GZIPInputStream

/**
 * [SyncTransport] over HTTPS, with the platform's own `HttpURLConnection` so no HTTP library ships.
 * Every request carries the headers api.md's wire format asks for: `User-Agent` naming this build
 * ([buildCode]), `Accept-Language` the app's display language ([language]), `Accept` and
 * `Accept-Encoding: gzip`, and the bearer token and `If-Match` when [SyncRequest] has them.
 *
 * Redirects are not followed here: a `308` comes back to [SyncApi], which repeats the request and
 * replaces the kept link. A gzip body is unpacked here; a snapshot part is sent as `octet-stream`
 * without `Content-Encoding`, so it arrives as the bytes stored.
 *
 * A failure to connect is [NoAnswer.OFFLINE], a read that timed out [NoAnswer.TIMEOUT]; any status
 * at all is an answer, which [SyncApi] reads.
 */
class HttpSyncTransport(private val buildCode: Long, private val language: () -> String) : SyncTransport {

    /**
     * One request. The blocking exchange runs on [Dispatchers.IO]; a caller that stops waiting (a
     * `withTimeoutOrNull`) cancels it, and the cancel disconnects the connection, which ends a
     * blocked connect or read at once rather than after its own timeout.
     */
    override suspend fun exchange(request: SyncRequest): SyncReply = coroutineScope {
        val connection = try {
            URL(request.url).openConnection() as HttpURLConnection
        } catch (_: IOException) {
            return@coroutineScope SyncReply.Unanswered(NoAnswer.OFFLINE)
        }
        val exchange = async(Dispatchers.IO) { exchange(connection, request) }
        try {
            exchange.await()
        } catch (e: CancellationException) {
            connection.disconnect()
            throw e
        }
    }

    private fun exchange(connection: HttpURLConnection, request: SyncRequest): SyncReply = try {
        connection.requestMethod = request.method
        connection.instanceFollowRedirects = false
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.setRequestProperty("User-Agent", "SleevesUp-Android/$buildCode")
        connection.setRequestProperty("Accept-Language", language())
        connection.setRequestProperty("Accept", "application/hal+json, application/problem+json, */*")
        connection.setRequestProperty("Accept-Encoding", "gzip")
        request.token?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
        request.ifMatch?.let { connection.setRequestProperty("If-Match", it) }
        request.body?.let { body ->
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", request.contentType ?: "application/json")
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
        }
        val status = connection.responseCode
        val headers = connection.headerFields.orEmpty()
            .filterKeys { it != null }
            .map { (name, values) -> name.lowercase() to values.lastOrNull().orEmpty() }
            .toMap()
        val stream = if (status < HTTP_BAD_REQUEST) connection.inputStream else connection.errorStream
        val raw = stream?.use { it.readBounded() } ?: ByteArray(0)
        val body = if (headers["content-encoding"].equals("gzip", ignoreCase = true) && raw.isNotEmpty()) {
            GZIPInputStream(raw.inputStream()).use { it.readBounded() }
        } else {
            raw
        }
        SyncReply.Answered(status, headers, body)
    } catch (_: SocketTimeoutException) {
        SyncReply.Unanswered(NoAnswer.TIMEOUT)
    } catch (_: IOException) {
        SyncReply.Unanswered(NoAnswer.OFFLINE)
    } finally {
        connection.disconnect()
    }

    /** Reads at most [MAX_BODY_BYTES]: a body past it is no answer this build can use. */
    private fun InputStream.readBounded(): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER_BYTES)
        while (true) {
            val n = read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > MAX_BODY_BYTES) throw IOException("a body past ${MAX_BODY_BYTES / MIB} MiB")
        }
        return out.toByteArray()
    }

    private companion object {
        /** No longer than the 5-second wait a check-in or a reminder pass gives the server. */
        const val CONNECT_TIMEOUT_MS = 5_000
        const val READ_TIMEOUT_MS = 20_000
        const val HTTP_BAD_REQUEST = 400
        const val BUFFER_BYTES = 16 * 1024
        const val MIB = 1024 * 1024

        /** A snapshot's content unpacks to at most 64 MiB; nothing else comes near. */
        const val MAX_BODY_BYTES = 64 * MIB
    }
}
