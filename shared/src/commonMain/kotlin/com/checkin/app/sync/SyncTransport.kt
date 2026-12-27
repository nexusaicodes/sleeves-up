package com.checkin.app.sync

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** One HTTP request as [SyncApi] builds it; the transport adds the headers every request carries. */
class SyncRequest(
    val method: String,
    val url: String,
    val body: ByteArray? = null,
    val contentType: String? = null,
    val token: String? = null,
    val ifMatch: String? = null,
)

/** What a transport brought back: an answer of any status, or none. */
sealed class SyncReply {
    /** [headers] are keyed in lower case. */
    class Answered(val status: Int, val headers: Map<String, String>, val body: ByteArray) : SyncReply() {
        val text: String get() = body.decodeToString()
    }

    data class Unanswered(val why: NoAnswer) : SyncReply()
}

/** Why a request had no answer the client can use: said differently on the Sync screen. */
enum class NoAnswer {
    /** No network, or the server's name did not resolve. */
    OFFLINE,
    TIMEOUT,

    /** The server failed, or answered with something unreadable. */
    SERVER,
}

/** Sends one request. Each app has its own over the platform's HTTP client; tests answer from a fake server. */
fun interface SyncTransport {
    /** Never throws but for its caller's cancellation, which ends the request. */
    @Throws(Exception::class)
    suspend fun exchange(request: SyncRequest): SyncReply
}

/** Stops something started. */
fun interface SyncCancel {
    fun cancel()
}

/** Sends a request in the background and hands its reply back once: what Swift can offer in place of a coroutine. */
fun interface RequestSender {
    fun send(request: SyncRequest, onReply: (SyncReply) -> Unit): SyncCancel
}

/**
 * [SyncTransport] over a [RequestSender]. A caller that stops waiting (a `withTimeoutOrNull`, or
 * [SyncAccount.interrupt]) cancels the request itself; a reply that comes after is dropped.
 */
class SenderTransport(private val sender: RequestSender) : SyncTransport {
    override suspend fun exchange(request: SyncRequest): SyncReply = suspendCancellableCoroutine { waiting ->
        val sent = sender.send(request) { reply -> if (waiting.isActive) waiting.resume(reply) }
        waiting.invokeOnCancellation { sent.cancel() }
    }
}
