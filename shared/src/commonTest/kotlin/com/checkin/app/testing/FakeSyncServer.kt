package com.checkin.app.testing

import com.checkin.app.sync.NoAnswer
import com.checkin.app.sync.ServerMessage
import com.checkin.app.sync.SyncInstants
import com.checkin.app.sync.SyncRelations
import com.checkin.app.sync.SyncReply
import com.checkin.app.sync.SyncRequest
import com.checkin.app.sync.SyncTransport
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * One account on the platform, in memory, answering `docs/api.md` in the platform repository as far
 * as the client's tests reach: the root with its CURIE, sign-in, the account and its links, the log
 * with its restore check and pages, snapshots in parts, the lease, purchases, devices, push tokens and
 * deletion.
 * Every device of a test talks to the same instance through its own [SyncTransport].
 *
 * [intercept] answers a request first when it returns a reply, for refusals a test plants. Paths are
 * the server's own business: the client finds every one through links.
 *
 * Android's unit tests compile this file too (`android/build.gradle.kts`), so it uses nothing of `kotlin.test`.
 */
// A routing table and its status codes, read as the api.md tables they answer.
@Suppress("TooManyFunctions", "MagicNumber", "CyclomaticComplexMethod", "ReturnCount")
class FakeSyncServer(var nowMillis: Long = 0L, private val pageSize: Int = 2) {
    class Entry(val seq: Long, val entryId: String, val deviceId: String, val schema: Int, val changeSet: String)

    class Snapshot(
        val id: String,
        val throughSeq: Long,
        val schema: Int,
        val partCount: Int,
        val size: Long,
        val deviceId: String,
        val parts: Map<Int, ByteArray>,
    )

    class Lease(val sessionId: String, val deviceId: String, val expiresAt: String)

    val log = mutableListOf<Entry>()
    var snapshot: Snapshot? = null
    var lease: Lease? = null
    var entitled = false
    var deletionDueAt: Long? = null

    /** Asks for a snapshot in every push reply once the log holds this many entries past the last. */
    var snapshotEvery = Int.MAX_VALUE

    /** Entries at or below this seq are gone from the log: a pull from before them is `log_trimmed`. */
    var trimmedThrough = 0L

    var intercept: suspend (SyncRequest) -> SyncReply? = { null }

    val requests = mutableListOf<SyncRequest>()

    /** Every push token a device registered, in order. */
    val pushTokens = mutableListOf<String>()

    /** Every snapshot's `through_seq` and id, kept after a newer one replaces it, for the restore check. */
    private val snapshotIds = mutableMapOf<String, Long>()

    private val tokens = mutableMapOf<String, String>()
    private val devices = linkedMapOf<String, Pair<String, String>>()
    private val parts = mutableMapOf<String, MutableMap<Int, ByteArray>>()
    private var tokenCount = 0

    val hasRecord: Boolean get() = snapshot != null || log.isNotEmpty()
    val latestSeq: Long get() = log.lastOrNull()?.seq ?: snapshot?.throughSeq ?: 0

    /** The server stops answering, until [comeBack]. */
    fun goDown(why: NoAnswer = NoAnswer.OFFLINE) {
        intercept = { SyncReply.Unanswered(why) }
    }

    fun comeBack() {
        intercept = { null }
    }

    /** Signs every device out. */
    fun revokeTokens() = tokens.clear()

    /** A transport for one device: the same server, seen through that device's token. */
    fun transport(): SyncTransport = SyncTransport { request ->
        requests += request
        intercept(request) ?: answer(request)
    }

    /** The server's own answer; an [intercept] calls it to have a request land and its reply lost. */
    fun answer(request: SyncRequest): SyncReply {
        val path = "/" + request.url.removePrefix(ROOT).substringBefore('?').trimEnd('/')
        val query = queryOf(request.url.substringAfter('?', missingDelimiterValue = ""))
        val device = request.token?.let(tokens::get)
        val body = request.body?.decodeToString()
        if (path == "/") return ok(root(device != null))
        if (path == "/sign-in-codes" && request.method == "POST") return reply(202, "")
        if (path == "/tokens" && request.method == "POST") return token(json(body))
        device ?: return problem(401, "signed_out")
        return when {
            path == "/account" -> ok(account())
            path == "/tokens/current" && request.method == "DELETE" -> {
                tokens.remove(request.token)
                reply(204, "")
            }
            path.startsWith("/devices") -> devices(path, device, request)
            path == "/purchases" && request.method == "POST" -> {
                entitled = true
                ok(account())
            }
            path == "/account/deletion-request" && request.method == "PUT" -> {
                deletionDueAt = nowMillis + 7 * 24 * 3_600_000L
                ok(buildJsonObject { put("due_at", SyncInstants.format(deletionDueAt!!)) }.toString())
            }
            path == "/account/deletion-request" && request.method == "DELETE" -> {
                deletionDueAt ?: return problem(404, "not_found")
                deletionDueAt = null
                reply(204, "")
            }
            !entitled -> problem(403, "not_entitled")
            path == "/log" && request.method == "POST" -> push(device, query, json(body))
            path == "/log" -> pull(query)
            path.startsWith("/snapshot-parts/") && request.method == "PUT" -> {
                val (id, n) = path.removePrefix("/snapshot-parts/").split('/')
                parts.getOrPut(id) { mutableMapOf() }[n.toInt()] = request.body ?: ByteArray(0)
                reply(204, "")
            }
            path.startsWith("/snapshot-parts/") -> {
                val (id, n) = path.removePrefix("/snapshot-parts/").split('/')
                val bytes = snapshot?.takeIf { it.id == id }?.parts?.get(n.toInt()) ?: return problem(404, "not_found")
                SyncReply.Answered(200, emptyMap(), bytes)
            }
            path == "/snapshots" && request.method == "POST" -> storeSnapshot(device, query, json(body))
            path.startsWith("/snapshots/") -> snapshot?.takeIf { it.id == path.removePrefix("/snapshots/") }
                ?.let { ok(snapshotDoc(it)) } ?: problem(404, "not_found")
            path == "/lease" && request.method == "PUT" -> takeLease(device, json(body), request.ifMatch)
            path == "/lease" && request.method == "DELETE" -> releaseLease(request.ifMatch)
            else -> problem(404, "not_found")
        }
    }

    private fun devices(path: String, device: String, request: SyncRequest): SyncReply = when {
        path == "/devices" -> ok(devicesDoc(device))
        path == "/devices/current" -> ok(
            doc {
                put("id", device)
                links { link(SyncRelations.PUSH_REGISTRATION, "/devices/current/push") }
            },
        )
        path == "/devices/current/push" && request.method == "PUT" -> {
            pushTokens += json(request.body?.decodeToString()).text("token").orEmpty()
            reply(204, "")
        }
        request.method == "DELETE" -> {
            devices.remove(path.removePrefix("/devices/"))
            tokens.values.removeAll { it == path.removePrefix("/devices/") }
            reply(204, "")
        }
        else -> problem(404, "not_found")
    }

    // Documents --------------------------------------------------------------------------------------

    private fun root(signedIn: Boolean) = doc {
        links {
            put(
                "curies",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("name", "sync")
                            put("href", SyncRelations.BASE + "{rel}")
                            put("templated", true)
                        },
                    )
                },
            )
            link("sync:sign-in-codes", "/sign-in-codes")
            link("sync:tokens", "/tokens")
            if (signedIn) link("sync:account", "/account")
        }
    }

    private fun accountJson(): JsonObject = buildJsonObject {
        put("id", ACCOUNT_ID)
        put("entitlement", if (entitled) "lifetime" else "none")
        put("has_record", hasRecord)
        put("latest_seq", latestSeq)
        links {
            link("self", "account")
            link(SyncRelations.DEVICES, "devices")
            link(SyncRelations.CURRENT_DEVICE, "devices/current")
            link(SyncRelations.CURRENT_TOKEN, "tokens/current")
            if (!entitled) link(SyncRelations.PURCHASES, "purchases")
            link(SyncRelations.DELETION_REQUEST, "account/deletion-request")
            if (entitled) {
                link(SyncRelations.LOG, "log{?after,anchor_seq,anchor_id,limit}", templated = true)
                link(SyncRelations.SNAPSHOTS, "snapshots{?anchor_seq,anchor_id}", templated = true)
                link(SyncRelations.SNAPSHOT_PART, "snapshot-parts/{snapshot_id}/{part_no}", templated = true)
                link(SyncRelations.LEASE, "lease")
                snapshot?.let { link(SyncRelations.LATEST_SNAPSHOT, "snapshots/${it.id}") }
            }
        }
        deletionDueAt?.let { due ->
            putJsonObject("_embedded") {
                putJsonObject(SyncRelations.DELETION_REQUEST) { put("due_at", SyncInstants.format(due)) }
            }
        }
    }

    private fun account() = accountJson().toString()

    private fun token(body: JsonObject): SyncReply {
        if (body.text("code") != CODE) return problem(400, "bad_code")
        val device = body["device"] as JsonObject
        val id = device.text("id")!!
        devices[id] = device.text("platform").orEmpty() to device.text("model").orEmpty()
        val token = "token-${++tokenCount}"
        tokens[token] = id
        return reply(
            201,
            doc {
                put("token", token)
                links { link(SyncRelations.ACCOUNT, "/account") }
                putJsonObject("_embedded") { put(SyncRelations.ACCOUNT, accountJson()) }
            },
        )
    }

    private fun devicesDoc(me: String) = doc {
        putJsonObject("_embedded") {
            put(
                SyncRelations.DEVICES,
                buildJsonArray {
                    devices.forEach { (id, d) ->
                        add(
                            buildJsonObject {
                                put("id", id)
                                put("platform", d.first)
                                put("model", d.second)
                                put("current", id == me)
                                put("last_active_at", SyncInstants.format(nowMillis))
                                if (id != me) links { link(SyncRelations.REMOVE, "/devices/$id") }
                            },
                        )
                    }
                },
            )
        }
    }

    private fun snapshotDoc(s: Snapshot) = doc {
        put("snapshot_id", s.id)
        put("through_seq", s.throughSeq)
        put("record_schema_version", s.schema)
        put("part_count", s.partCount)
        put("size_bytes", s.size)
        put("device_id", s.deviceId)
        links { link(SyncRelations.SNAPSHOT_PART, "/snapshot-parts/${s.id}/{part_no}", templated = true) }
    }

    // The log ----------------------------------------------------------------------------------------

    /** The restore check: an anchor must name an entry or snapshot the server holds at that seq. */
    private fun anchorHolds(query: Map<String, String>): Boolean? {
        val seq = query["anchor_seq"]?.toLongOrNull() ?: return null
        val id = query["anchor_id"] ?: return false
        return log.any { it.seq == seq && it.entryId == id } || snapshotIds[id] == seq
    }

    private fun push(device: String, query: Map<String, String>, body: JsonObject): SyncReply {
        when (anchorHolds(query)) {
            null -> if (hasRecord) return problem(409, "account_has_record")
            false -> return problem(409, "log_diverged")
            true -> Unit
        }
        val sent = (body["entries"] as JsonArray).map { it as JsonObject }
        val seqs = sent.map { e ->
            val id = e.text("entry_id")!!
            val held = log.firstOrNull { it.entryId == id }
            id to (
                held?.seq ?: (latestSeq + 1).also { seq ->
                    log += Entry(seq, id, device, e.long("record_schema_version")!!.toInt(), e.text("change_set")!!)
                }
                )
        }
        val due = latestSeq - (snapshot?.throughSeq ?: 0) >= snapshotEvery
        return ok(
            doc {
                put(
                    "entries",
                    buildJsonArray {
                        seqs.forEach { (id, seq) ->
                            add(
                                buildJsonObject {
                                    put("entry_id", id)
                                    put("seq", seq)
                                },
                            )
                        }
                    },
                )
                put("latest_seq", latestSeq)
                if (due) {
                    links {
                        link(SyncRelations.SNAPSHOT_DUE, "/snapshots{?anchor_seq,anchor_id}", templated = true)
                    }
                }
            },
        )
    }

    private fun pull(query: Map<String, String>): SyncReply {
        if (anchorHolds(query) == false) return problem(409, "log_diverged")
        val after = query["after"]?.toLongOrNull() ?: 0
        if (after < trimmedThrough) return problem(410, "log_trimmed")
        val page = log.filter { it.seq > after }.take(pageSize)
        val more = page.isNotEmpty() && log.last().seq > page.last().seq
        return ok(
            doc {
                put("latest_seq", latestSeq)
                if (more) {
                    links {
                        link("next", "/log?after=${page.last().seq}{&anchor_seq,anchor_id}", templated = true)
                    }
                }
                putJsonObject("_embedded") {
                    put(
                        SyncRelations.ENTRIES,
                        buildJsonArray {
                            page.forEach { e ->
                                add(
                                    buildJsonObject {
                                        put("seq", e.seq)
                                        put("entry_id", e.entryId)
                                        put("device_id", e.deviceId)
                                        put("record_schema_version", e.schema)
                                        put("change_set", e.changeSet)
                                    },
                                )
                            }
                        },
                    )
                }
            },
        )
    }

    private fun storeSnapshot(device: String, query: Map<String, String>, body: JsonObject): SyncReply {
        when (anchorHolds(query)) {
            null -> if (hasRecord) return problem(409, "account_has_record")
            false -> return problem(409, "log_diverged")
            true -> Unit
        }
        val id = body.text("snapshot_id")!!
        val count = body.long("part_count")!!.toInt()
        val sent = parts[id].orEmpty()
        if ((1..count).any { it !in sent }) return problem(409, "upload_incomplete")
        snapshotIds[id] = body.long("through_seq")!!
        snapshot = Snapshot(
            id,
            body.long("through_seq")!!,
            body.long("record_schema_version")!!.toInt(),
            count,
            body.long("size_bytes")!!,
            device,
            sent.toMap(),
        )
        return reply(201, "")
    }

    // The lease ------------------------------------------------------------------------------------

    private fun takeLease(device: String, body: JsonObject, ifMatch: String?): SyncReply {
        val held = lease
        if (held != null && held.deviceId != device && ifMatch != "\"${held.sessionId}\"") {
            return SyncReply.Answered(
                409,
                emptyMap(),
                buildJsonObject {
                    put("code", "lease_held")
                    putJsonObject("held") {
                        put("session_id", held.sessionId)
                        put("device_id", held.deviceId)
                        put("expires_at", held.expiresAt)
                    }
                }.toString().encodeToByteArray(),
            )
        }
        val granted = Lease(body.text("session_id")!!, device, body.text("expires_at")!!)
        lease = granted
        return SyncReply.Answered(
            200,
            mapOf("etag" to "\"${granted.sessionId}\""),
            buildJsonObject {
                put("session_id", granted.sessionId)
                put("device_id", granted.deviceId)
                put("expires_at", granted.expiresAt)
            }.toString().encodeToByteArray(),
        )
    }

    private fun releaseLease(ifMatch: String?): SyncReply {
        val held = lease ?: return reply(204, "")
        if (ifMatch != "\"${held.sessionId}\"") return problem(412, "lease_changed")
        lease = null
        return reply(204, "")
    }

    // Plumbing -------------------------------------------------------------------------------------------

    private fun doc(build: JsonObjectBuilder.() -> Unit) = buildJsonObject(build).toString()

    private fun JsonObjectBuilder.links(build: JsonObjectBuilder.() -> Unit) = putJsonObject("_links", build)

    private fun JsonObjectBuilder.link(rel: String, href: String, templated: Boolean = false) = putJsonObject(rel) {
        put("href", href)
        if (templated) put("templated", true)
    }

    private fun json(text: String?): JsonObject = Json.parseToJsonElement(text ?: "{}") as JsonObject

    private fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.long(name: String) = (this[name] as? JsonPrimitive)?.longOrNull

    private fun queryOf(raw: String): Map<String, String> = raw.split('&').filter { '=' in it }
        .associate { pair -> decoded(pair.substringBefore('=')) to decoded(pair.substringAfter('=')) }

    /** [text] with its `%XX` read back. */
    private fun decoded(text: String): String {
        val bytes = mutableListOf<Byte>()
        var i = 0
        while (i < text.length) {
            if (text[i] == '%') {
                bytes += text.substring(i + 1, i + 3).toInt(16).toByte()
                i += 3
            } else {
                bytes += text[i++].code.toByte()
            }
        }
        return bytes.toByteArray().decodeToString()
    }

    private fun ok(body: String) = reply(200, body)

    private fun reply(status: Int, body: String) = SyncReply.Answered(status, emptyMap(), body.encodeToByteArray())

    companion object {
        const val ROOT = "https://sync.test/"
        const val CODE = "123456"
        const val ACCOUNT_ID = "acct-1"

        /** A refusal, with a [message] in its own language or a [retryAfter] when a test plants one. */
        fun problem(status: Int, code: String, message: ServerMessage? = null, retryAfter: Int? = null) =
            SyncReply.Answered(
                status,
                buildMap {
                    message?.let { put("content-language", it.language) }
                    retryAfter?.let { put("retry-after", it.toString()) }
                },
                buildJsonObject {
                    put("type", SyncRelations.PROBLEM_BASE + code)
                    put("code", code)
                    message?.let { put("detail", it.text) }
                }.toString().encodeToByteArray(),
            )
    }
}
