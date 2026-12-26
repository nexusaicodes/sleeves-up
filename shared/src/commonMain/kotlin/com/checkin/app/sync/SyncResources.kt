package com.checkin.app.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.time.Instant

/** The platform's instants: RFC 3339 strings in UTC with milliseconds (api.md §2). */
object SyncInstants {
    private const val MS_DIGITS = 3

    fun parse(text: String): Long? = runCatching { Instant.parse(text).toEpochMilliseconds() }.getOrNull()

    /** `2025-12-21T09:40:00.123Z`: always three fraction digits, as the server writes them. */
    fun format(ms: Long): String {
        val whole = Instant.fromEpochMilliseconds(ms - ms.mod(MS_PER_SECOND)).toString().removeSuffix("Z")
        return whole.substringBefore('.') + "." + ms.mod(MS_PER_SECOND).toString().padStart(MS_DIGITS, '0') + "Z"
    }

    private const val MS_PER_SECOND = 1000L
}

/** The links a document carried, resolved to absolute URIs by the app, as a device keeps them. */
@Serializable
data class StoredLink(val href: String, val templated: Boolean = false)

/**
 * The root's and the account's links as last read (api.md §8, docs/app-data.md `device.sync_links`), so a
 * round started in the background needs no request to find its targets. Refreshed at each launch and
 * replaced from every account representation the device receives. It never holds
 * `sync:latest-snapshot`, which names one snapshot and goes stale with every upload.
 */
@Serializable
data class SyncLinks(val links: Map<String, StoredLink> = emptyMap()) {

    operator fun get(rel: String): StoredLink? = links[rel]

    /**
     * These links with [document]'s kept relations put in, each href resolved by [resolve]. When
     * [replaceAccount] is true (an account representation), the account's own relations are taken
     * from it alone, so a link it no longer carries (the log after a refund) is dropped.
     */
    fun with(document: HalDocument, resolve: (String) -> String, replaceAccount: Boolean = false): SyncLinks {
        val fresh = document.relations.filter { it in SyncRelations.KEPT }.mapNotNull { rel ->
            document.link(rel)?.let { rel to StoredLink(resolve(it.href), it.templated) }
        }.toMap()
        val kept = if (replaceAccount) links.filterKeys { it in ROOT_RELATIONS } else links
        val accountSelf = if (replaceAccount) {
            document.link(SyncRelations.SELF)?.let {
                mapOf(SyncRelations.ACCOUNT to StoredLink(resolve(it.href)))
            }.orEmpty()
        } else {
            emptyMap()
        }
        return SyncLinks(kept + fresh + accountSelf)
    }

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private val ROOT_RELATIONS = setOf(SyncRelations.SIGN_IN_CODES, SyncRelations.TOKENS, SyncRelations.ACCOUNT)

        fun decode(text: String?): SyncLinks =
            text?.let { runCatching { json.decodeFromString(serializer(), it) }.getOrNull() } ?: SyncLinks()
    }
}

/** What the account representation says, with the document kept for its links. */
data class AccountRep(
    val id: String,
    val entitlement: String,
    val hasRecord: Boolean,
    val latestSeq: Long,
    /** The pending deletion's `due_at`, or null when none is pending. */
    val deletionDueAt: Long?,
    val document: HalDocument,
) {
    val entitled: Boolean get() = entitlement != ENTITLEMENT_NONE

    companion object {
        const val ENTITLEMENT_NONE = "none"

        fun of(doc: HalDocument): AccountRep? {
            val id = doc.string("id") ?: return null
            return AccountRep(
                id = id,
                entitlement = doc.string("entitlement") ?: ENTITLEMENT_NONE,
                hasRecord = doc.boolean("has_record") ?: false,
                latestSeq = doc.long("latest_seq") ?: 0,
                deletionDueAt = doc.embedded(SyncRelations.DELETION_REQUEST).firstOrNull()
                    ?.string("due_at")?.let(SyncInstants::parse),
                document = doc,
            )
        }
    }
}

/** A new token, and the account embedded with it. */
data class TokenRep(val token: String, val account: AccountRep?) {
    companion object {
        fun of(doc: HalDocument): TokenRep? {
            val token = doc.string("token") ?: return null
            return TokenRep(token, doc.embedded(SyncRelations.ACCOUNT).firstOrNull()?.let(AccountRep::of))
        }
    }
}

/** One enrolled device, as the Sync screen lists it. */
data class DeviceRep(
    val id: String,
    val platform: String,
    val model: String,
    val current: Boolean,
    val lastActiveAt: Long?,
    /** The removal link; null on the current device, which cannot remove itself. */
    val remove: HalLink?,
) {
    companion object {
        fun listOf(doc: HalDocument): List<DeviceRep> = doc.embedded(SyncRelations.DEVICES).mapNotNull { d ->
            DeviceRep(
                id = d.string("id") ?: return@mapNotNull null,
                platform = d.string("platform").orEmpty(),
                model = d.string("model").orEmpty(),
                current = d.boolean("current") ?: false,
                lastActiveAt = d.string("last_active_at")?.let(SyncInstants::parse),
                remove = d.link(SyncRelations.REMOVE),
            )
        }
    }
}

/** One log entry as a pull returns it; its change set still the opaque string the server stored. */
data class LogEntryRep(
    val seq: Long,
    val entryId: String,
    val deviceId: String,
    val recordSchemaVersion: Int,
    val changeSet: String,
)

/** A page of the log. */
data class LogPageRep(val latestSeq: Long, val entries: List<LogEntryRep>, val next: HalLink?) {
    companion object {
        fun of(doc: HalDocument): LogPageRep = LogPageRep(
            latestSeq = doc.long("latest_seq") ?: 0,
            entries = doc.embedded(SyncRelations.ENTRIES).mapNotNull { e ->
                LogEntryRep(
                    seq = e.long("seq") ?: return@mapNotNull null,
                    entryId = e.string("entry_id") ?: return@mapNotNull null,
                    deviceId = e.string("device_id") ?: return@mapNotNull null,
                    recordSchemaVersion = e.long("record_schema_version")?.toInt() ?: return@mapNotNull null,
                    changeSet = e.string("change_set") ?: return@mapNotNull null,
                )
            },
            next = doc.link(SyncRelations.NEXT),
        )
    }
}

/** An entry a device sends. */
data class OutgoingEntry(val entryId: String, val recordSchemaVersion: Int, val changeSet: String)

/** What a push answered: each entry's `seq`, and whether a snapshot is due. */
data class PushReplyRep(val seqs: Map<String, Long>, val latestSeq: Long, val snapshotDue: HalLink?) {
    companion object {
        fun of(doc: HalDocument): PushReplyRep {
            val entries = (doc.json["entries"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            val seqs = entries.mapNotNull { e ->
                val id = (e["entry_id"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return@mapNotNull null
                val seq = (e["seq"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
                id to seq
            }.toMap()
            return PushReplyRep(seqs, doc.long("latest_seq") ?: 0, doc.link(SyncRelations.SNAPSHOT_DUE))
        }
    }
}

/** The latest snapshot's description, before its parts are fetched. */
data class SnapshotRep(
    val snapshotId: String,
    val throughSeq: Long,
    val recordSchemaVersion: Int,
    val partCount: Int,
    val sizeBytes: Long,
    val part: HalLink?,
    /** The device that uploaded it, so setup can tell its own snapshot from another's. */
    val deviceId: String? = null,
) {
    companion object {
        fun of(doc: HalDocument): SnapshotRep? = SnapshotRep(
            snapshotId = doc.string("snapshot_id") ?: return null,
            throughSeq = doc.long("through_seq") ?: return null,
            recordSchemaVersion = doc.long("record_schema_version")?.toInt() ?: return null,
            partCount = doc.long("part_count")?.toInt() ?: return null,
            sizeBytes = doc.long("size_bytes") ?: return null,
            part = doc.link(SyncRelations.SNAPSHOT_PART),
            deviceId = doc.string("device_id"),
        )
    }
}

/** The lease the server granted. */
data class LeaseRep(val sessionId: String, val deviceId: String, val expiresAtMs: Long?, val etag: String?)

/** The request bodies a client sends, as JSON text. */
object SyncBodies {
    fun signInCode(email: String): String = buildJsonObject { put("email", email) }.toString()

    fun token(email: String, code: String, deviceId: String, platform: String, model: String): String =
        buildJsonObject {
            put("email", email)
            put("code", code)
            put(
                "device",
                buildJsonObject {
                    put("id", deviceId)
                    put("platform", platform)
                    put("model", model)
                },
            )
        }.toString()

    fun push(entries: List<OutgoingEntry>): String = buildJsonObject {
        put(
            "entries",
            buildJsonArray {
                entries.forEach { e ->
                    add(
                        buildJsonObject {
                            put("entry_id", e.entryId)
                            put("record_schema_version", e.recordSchemaVersion)
                            put("change_set", e.changeSet)
                        },
                    )
                }
            },
        )
    }.toString()

    fun snapshot(
        snapshotId: String,
        throughSeq: Long,
        recordSchemaVersion: Int,
        partCount: Int,
        sizeBytes: Long,
    ): String = buildJsonObject {
        put("snapshot_id", snapshotId)
        put("through_seq", throughSeq)
        put("record_schema_version", recordSchemaVersion)
        put("part_count", partCount)
        put("size_bytes", sizeBytes)
    }.toString()

    fun lease(sessionId: String, expiresAtMs: Long): String = buildJsonObject {
        put("session_id", sessionId)
        put("expires_at", SyncInstants.format(expiresAtMs))
    }.toString()

    fun purchase(store: String, productId: String, proof: String): String = buildJsonObject {
        put("store", store)
        put("product_id", productId)
        put("proof", proof)
    }.toString()

    fun pushRegistration(token: String): String = buildJsonObject {
        put("service", "apns")
        put("token", token)
    }.toString()

    /** The lease's representation as the take reply carries it. */
    fun leaseOf(body: String, etag: String?): LeaseRep? {
        val doc = runCatching { HalDocument.parse(body) }.getOrNull() ?: return null
        return LeaseRep(
            sessionId = doc.string("session_id") ?: return null,
            deviceId = doc.string("device_id") ?: return null,
            expiresAtMs = doc.string("expires_at")?.let(SyncInstants::parse),
            etag = etag,
        )
    }
}
