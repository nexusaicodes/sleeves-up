package com.checkin.app.sync

import java.net.URI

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
sealed interface SyncReply {
    /** [headers] are keyed in lower case. */
    class Answered(val status: Int, val headers: Map<String, String>, val body: ByteArray) : SyncReply {
        val text: String get() = body.decodeToString()
    }

    data class NoAnswer(val why: com.checkin.app.sync.NoAnswer) : SyncReply
}

/** Why a request had no answer the client can use: said differently on the Sync screen. */
enum class NoAnswer { OFFLINE, TIMEOUT, SERVER }

/** Sends one request. [HttpSyncTransport] is the app's; tests answer from a fake server. */
fun interface SyncTransport {
    suspend fun exchange(request: SyncRequest): SyncReply
}

/** What one call came to. */
sealed interface ApiResult<out T> {
    data class Ok<T>(val value: T) : ApiResult<T>

    /** A `4xx` with its problem document. */
    data class Refused(val problem: SyncProblem) : ApiResult<Nothing>

    /** A network failure, a timeout, a `5xx`, or a `2xx` whose body did not read. */
    data class Unreachable(val why: NoAnswer) : ApiResult<Nothing>
}

/** The position a device knows the server holds, and the id of what holds it (api.md, Restore check). */
data class Anchor(val seq: Long, val id: String)

/**
 * The platform's calls (`docs/api.md` in the platform repository), each a request to a link: the
 * root's and the account's links are kept in the `device` store ([DeviceStore.links]); every other
 * link is read from the reply that carried it, resolved against that reply's URI (RFC 3986 §5).
 * Nothing here builds a path.
 *
 * - **Kept links** are refreshed by [refreshLinks] at each launch and after signing in, and replaced
 *   from every account representation that arrives (the account read, the one embedded in a token,
 *   a purchase's reply), so a purchase's links take effect at once.
 * - **A `308`** is followed once, by hand, with the same method and body, and a kept link that
 *   answered it is replaced by the new URI.
 * - **A template** with an operator the contract does not use is a client bug: the request is not
 *   sent, and the call answers `bad_request`.
 */
@Suppress("TooManyFunctions")
class SyncApi(private val transport: SyncTransport, private val rootUrl: String, private val store: DeviceStore) {

    // Links ----------------------------------------------------------------------------------------

    /** Reads the root, then the account when a token is held; keeps their links. */
    suspend fun refreshLinks(): ApiResult<AccountRep?> {
        val root = get(rootUrl, token = store.token())
        if (root !is ApiResult.Ok) return root.cast()
        store.links = store.links.with(root.value.doc, root.value::resolve)
        if (store.token() == null || !store.links.has(SyncRelations.ACCOUNT)) return ApiResult.Ok(null)
        return account()
    }

    /** `GET sync:account`. */
    suspend fun account(): ApiResult<AccountRep> {
        val reply = getKept(SyncRelations.ACCOUNT)
        return reply.map { located -> adoptAccount(located) ?: return ApiResult.Unreachable(NoAnswer.SERVER) }
    }

    private fun adoptAccount(located: Located): AccountRep? {
        val account = AccountRep.of(located.doc) ?: return null
        store.links = store.links.with(located.doc, located::resolve, replaceAccount = true)
        store.deletionDueAt = account.deletionDueAt
        return account
    }

    // Sign-in --------------------------------------------------------------------------------------

    suspend fun requestCode(email: String): ApiResult<Unit> =
        sendKept(SyncRelations.SIGN_IN_CODES, "POST", json(SyncBodies.signInCode(email)), authenticated = false)
            .map { }

    /** Exchanges a code for a token; the caller stores it. The embedded account's links are kept. */
    suspend fun token(email: String, code: String, platform: String, model: String): ApiResult<TokenRep> {
        val body = SyncBodies.token(email, code, store.deviceId, platform, model)
        return sendKept(SyncRelations.TOKENS, "POST", json(body), authenticated = false).map { located ->
            val token = TokenRep.of(located.doc) ?: return ApiResult.Unreachable(NoAnswer.SERVER)
            located.doc.embedded(SyncRelations.ACCOUNT).firstOrNull()?.let { embedded ->
                store.links = store.links.with(embedded, located::resolve, replaceAccount = true)
                located.doc.link(SyncRelations.ACCOUNT)?.let {
                    store.links = SyncLinks(
                        store.links.links + (SyncRelations.ACCOUNT to StoredLink(located.resolve(it.href))),
                    )
                }
            }
            token
        }
    }

    /** `DELETE sync:current-token`: abandons an unfinished setup. */
    suspend fun revokeToken(): ApiResult<Unit> = sendKept(SyncRelations.CURRENT_TOKEN, "DELETE", null).map { }

    // Devices --------------------------------------------------------------------------------------

    suspend fun devices(): ApiResult<List<DeviceRep>> = getKept(SyncRelations.DEVICES).map { located ->
        DeviceRep.listOf(located.doc).map { d -> d.copy(remove = d.remove?.let { located.resolved(it) }) }
    }

    suspend fun removeDevice(link: HalLink): ApiResult<Unit> = send(link.href, "DELETE", null).map { }

    // The log ----------------------------------------------------------------------------------------

    suspend fun push(entries: List<OutgoingEntry>, anchor: Anchor?): ApiResult<PushReplyRep> {
        val url = expandKept(SyncRelations.LOG, anchorValues(anchor)) ?: return badRequest()
        return send(url, "POST", json(SyncBodies.push(entries))).map { located ->
            val reply = PushReplyRep.of(located.doc)
            reply.copy(snapshotDue = reply.snapshotDue?.let { located.resolved(it) })
        }
    }

    /** The first page after [after], or the page [next] names. */
    suspend fun pull(after: Long, anchor: Anchor?, next: HalLink? = null): ApiResult<LogPageRep> {
        val values = anchorValues(anchor)
        val url = if (next != null) {
            expand(next, values) ?: return badRequest()
        } else {
            expandKept(SyncRelations.LOG, values + ("after" to after.toString())) ?: return badRequest()
        }
        return get(url, store.token()).map { located ->
            val page = LogPageRep.of(located.doc)
            page.copy(next = page.next?.let { located.resolved(it) })
        }
    }

    // Snapshots --------------------------------------------------------------------------------------

    /**
     * The latest snapshot, read through a fresh account (the link names one snapshot and goes stale
     * with every upload, so it is never kept). Null when the account holds none.
     */
    @Suppress("ReturnCount") // Each failure of the two reads returns as it comes.
    suspend fun latestSnapshot(): ApiResult<SnapshotRep?> {
        val accountReply = getKept(SyncRelations.ACCOUNT)
        if (accountReply !is ApiResult.Ok) return accountReply.cast()
        adoptAccount(accountReply.value)
        val link = accountReply.value.doc.link(SyncRelations.LATEST_SNAPSHOT) ?: return ApiResult.Ok(null)
        return get(accountReply.value.resolve(link.href), store.token()).map { located ->
            val snapshot = SnapshotRep.of(located.doc) ?: return ApiResult.Unreachable(NoAnswer.SERVER)
            snapshot.copy(part = snapshot.part?.let { located.resolved(it) })
        }
    }

    /** One part of [snapshot], as bytes. */
    suspend fun snapshotPart(snapshot: SnapshotRep, partNo: Int): ApiResult<ByteArray> {
        val link = snapshot.part ?: return badRequest()
        val url = expand(link, mapOf("part_no" to partNo.toString())) ?: return badRequest()
        return when (val reply = transport.exchange(SyncRequest("GET", url, token = store.token()))) {
            is SyncReply.NoAnswer -> ApiResult.Unreachable(reply.why)
            is SyncReply.Answered -> if (reply.status in OK) ApiResult.Ok(reply.body) else refusal(reply)
        }
    }

    suspend fun sendPart(snapshotId: String, partNo: Int, bytes: ByteArray): ApiResult<Unit> {
        val values = mapOf("snapshot_id" to snapshotId, "part_no" to partNo.toString())
        val url = expandKept(SyncRelations.SNAPSHOT_PART, values) ?: return badRequest()
        return send(url, "PUT", Body(bytes, OCTET_STREAM)).map { }
    }

    /** Stores a snapshot whose parts were sent, at [due] when a push reply asked for one. */
    suspend fun storeSnapshot(body: String, anchor: Anchor?, due: HalLink? = null): ApiResult<Unit> {
        val values = anchorValues(anchor)
        val url = (if (due != null) expand(due, values) else expandKept(SyncRelations.SNAPSHOTS, values))
            ?: return badRequest()
        return send(url, "POST", json(body)).map { }
    }

    // The lease ----------------------------------------------------------------------------------------

    suspend fun takeLease(sessionId: String, expiresAtMs: Long, ifMatch: String? = null): ApiResult<LeaseRep> {
        val url = keptUrl(SyncRelations.LEASE) ?: return badRequest()
        val body = json(SyncBodies.lease(sessionId, expiresAtMs))
        val request = SyncRequest("PUT", url, body.bytes, body.contentType, store.token(), ifMatch)
        return when (val reply = exchange(request).reply) {
            is SyncReply.NoAnswer -> ApiResult.Unreachable(reply.why)
            is SyncReply.Answered -> if (reply.status in OK) {
                SyncBodies.leaseOf(reply.text, reply.headers["etag"])?.let { ApiResult.Ok(it) }
                    ?: ApiResult.Unreachable(NoAnswer.SERVER)
            } else {
                refusal(reply)
            }
        }
    }

    suspend fun releaseLease(sessionId: String): ApiResult<Unit> {
        val url = keptUrl(SyncRelations.LEASE) ?: return badRequest()
        val request = SyncRequest("DELETE", url, token = store.token(), ifMatch = LeaseRules.etagOf(sessionId))
        return when (val reply = exchange(request).reply) {
            is SyncReply.NoAnswer -> ApiResult.Unreachable(reply.why)
            is SyncReply.Answered -> if (reply.status in OK) ApiResult.Ok(Unit) else refusal(reply)
        }
    }

    // Purchases and deletion -----------------------------------------------------------------------------

    /** Registers a Play purchase; the reply is the account, now entitled, whose links are kept at once. */
    suspend fun purchase(productId: String, proof: String): ApiResult<AccountRep> =
        sendKept(SyncRelations.PURCHASES, "POST", json(SyncBodies.purchase(STORE, productId, proof))).map {
            adoptAccount(it) ?: return ApiResult.Unreachable(NoAnswer.SERVER)
        }

    /** `PUT sync:deletion-request`; answers the deletion's `due_at`. */
    suspend fun requestDeletion(): ApiResult<Long?> =
        sendKept(SyncRelations.DELETION_REQUEST, "PUT", null).map { located ->
            located.doc.string("due_at")?.let(SyncInstants::parse).also { store.deletionDueAt = it }
        }

    suspend fun cancelDeletion(): ApiResult<Unit> =
        sendKept(SyncRelations.DELETION_REQUEST, "DELETE", null).map { store.deletionDueAt = null }

    // Requests ------------------------------------------------------------------------------------------

    /** A body and its type. */
    private class Body(val bytes: ByteArray, val contentType: String)

    /** A representation and the URI it came from, which its links resolve against. */
    private class Located(val doc: HalDocument, val url: String) {
        fun resolve(href: String): String = resolveAgainst(url, href)

        fun resolved(link: HalLink): HalLink = link.copy(href = resolve(link.href))
    }

    private fun json(text: String) = Body(text.encodeToByteArray(), JSON)

    private fun keptUrl(rel: String): String? = store.links[rel]?.takeIf { !it.templated }?.href

    private fun expandKept(rel: String, values: Map<String, String>): String? {
        val link = store.links[rel] ?: return null
        return expand(HalLink(link.href, link.templated), values)
    }

    private fun expand(link: HalLink, values: Map<String, String>): String? = if (link.templated) {
        try {
            UriTemplate.expand(link.href, values)
        } catch (_: UriTemplate.UnsupportedTemplate) {
            null
        }
    } else {
        link.href
    }

    private fun anchorValues(anchor: Anchor?): Map<String, String> = anchor?.let {
        mapOf("anchor_seq" to it.seq.toString(), "anchor_id" to it.id)
    }.orEmpty()

    private suspend fun getKept(rel: String): ApiResult<Located> =
        keptUrl(rel)?.let { get(it, store.token(), rel) } ?: badRequest()

    private suspend fun sendKept(
        rel: String,
        method: String,
        body: Body?,
        authenticated: Boolean = true,
    ): ApiResult<Located> {
        val url = keptUrl(rel) ?: return badRequest()
        return send(url, method, body, authenticated, rel)
    }

    private suspend fun get(url: String, token: String?, keptRel: String? = null): ApiResult<Located> =
        located(exchange(SyncRequest("GET", url, token = token), keptRel))

    private suspend fun send(
        url: String,
        method: String,
        body: Body?,
        authenticated: Boolean = true,
        keptRel: String? = null,
    ): ApiResult<Located> {
        val token = if (authenticated) store.token() else null
        return located(exchange(SyncRequest(method, url, body?.bytes, body?.contentType, token), keptRel))
    }

    /** A reply and the URI it finally came from, after any redirect. */
    private class Exchanged(val reply: SyncReply, val url: String)

    /**
     * One exchange, following a `308` once; a kept link that answered it is replaced. The final URI
     * is returned beside the reply, so links in it resolve against where it came from.
     */
    private suspend fun exchange(request: SyncRequest, keptRel: String? = null): Exchanged {
        val first = transport.exchange(request)
        val location = (first as? SyncReply.Answered)?.takeIf { it.status == PERMANENT_REDIRECT }
            ?.headers?.get("location") ?: return Exchanged(first, request.url)
        val moved = resolveAgainst(request.url, location)
        if (keptRel != null) {
            store.links = SyncLinks(store.links.links + (keptRel to StoredLink(moved)))
        }
        val again =
            SyncRequest(request.method, moved, request.body, request.contentType, request.token, request.ifMatch)
        return Exchanged(transport.exchange(again), moved)
    }

    private fun located(exchanged: Exchanged): ApiResult<Located> = when (val reply = exchanged.reply) {
        is SyncReply.NoAnswer -> ApiResult.Unreachable(reply.why)
        is SyncReply.Answered -> when {
            reply.status in OK -> {
                val doc = if (reply.body.isEmpty()) {
                    EMPTY
                } else {
                    runCatching { HalDocument.parse(reply.text) }.getOrNull()
                }
                doc?.let { ApiResult.Ok(Located(it, exchanged.url)) } ?: ApiResult.Unreachable(NoAnswer.SERVER)
            }
            else -> refusal(reply)
        }
    }

    private fun refusal(reply: SyncReply.Answered): ApiResult<Nothing> = if (reply.status in CLIENT_ERROR) {
        ApiResult.Refused(SyncProblem.of(reply.status, reply.text, reply.headers["retry-after"]?.toLongOrNull()))
    } else {
        ApiResult.Unreachable(NoAnswer.SERVER)
    }

    private fun badRequest(): ApiResult<Nothing> =
        ApiResult.Refused(SyncProblem(SyncProblem.Code.BAD_REQUEST, status = 0))

    companion object {
        const val STORE = "play"
        const val PLATFORM = "android"
        private const val JSON = "application/json"
        private const val OCTET_STREAM = "application/octet-stream"
        private const val PERMANENT_REDIRECT = 308
        private val OK = 200..299
        private val CLIENT_ERROR = 400..499
        private val EMPTY = HalDocument.parse("{}")
    }
}

/**
 * [href] resolved against [base] (RFC 3986 §5). A template's expressions are not URI characters, so
 * only the part before its first `{` is resolved and the rest is kept as written: `log{?after}`
 * against `https://h/account` is `https://h/log{?after}`.
 */
internal fun resolveAgainst(base: String, href: String): String {
    val brace = href.indexOf('{')
    if (brace < 0) return URI(base).resolve(href).toString()
    val head = href.substring(0, brace)
    val resolved = if (head.isEmpty()) base else URI(base).resolve(head).toString()
    return resolved + href.substring(brace)
}

/** [this] with its value mapped, or the same failure. */
inline fun <T, R> ApiResult<T>.map(transform: (T) -> R): ApiResult<R> = when (this) {
    is ApiResult.Ok -> ApiResult.Ok(transform(value))
    is ApiResult.Refused -> this
    is ApiResult.Unreachable -> this
}

/** A failure, recast; never called on [ApiResult.Ok]. */
@Suppress("UNCHECKED_CAST")
fun <R> ApiResult<*>.cast(): ApiResult<R> = when (this) {
    is ApiResult.Ok -> error("an answer is not a failure")
    is ApiResult.Refused -> this
    is ApiResult.Unreachable -> this
}

private fun SyncLinks.has(rel: String) = this[rel] != null
