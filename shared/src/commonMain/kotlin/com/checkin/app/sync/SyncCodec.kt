package com.checkin.app.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * A [SyncRecord] as text, the plaintext that is encrypted before upload. JSON, wrapped with the
 * [FORMAT] that wrote it.
 *
 * - A field this build does not know is ignored, so a newer app may add one without breaking an
 *   older reader.
 * - A newer [FORMAT] is a change an older reader cannot follow, and decodes to [Decoded.NewerFormat]
 *   rather than a guess, so the device can ask for an update instead of merging a misread record.
 */
object SyncCodec {

    /** The format this build writes and the newest it reads. Raised only for a change old readers would misread. */
    const val FORMAT = 1

    @Serializable
    private data class Envelope(val format: Int, val record: SyncRecord)

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The most UTF-8 bytes one batch's [encode] may hold. Sealed (`RecordCipher`, 28 bytes more) and
     * base64'd (a third more) inside the push's JSON, it stays under the 256 KiB request body the
     * server accepts (`docs/sync-api.md`).
     */
    const val MAX_BATCH_BYTES = 160 * 1024

    fun encode(record: SyncRecord): String = json.encodeToString(Envelope.serializer(), Envelope(FORMAT, record))

    /**
     * [record] split into batches whose [encode] stays within [MAX_BATCH_BYTES]: a device's first
     * push is its whole history. Habits come first, so a device reading the batches in order meets
     * each session's habit before the session. A merge is order-free, so any split reads the same.
     */
    fun batches(record: SyncRecord): List<SyncRecord> {
        val batches = mutableListOf<SyncRecord>()
        val habits = mutableListOf<SyncHabit>()
        val sessions = mutableListOf<SyncSession>()
        val emptySize = sizeOf(encode(SyncRecord()))
        var size = emptySize

        fun closeBatch() {
            if (habits.isEmpty() && sessions.isEmpty()) return
            batches += SyncRecord(sessions.toList(), habits.toList())
            habits.clear()
            sessions.clear()
            size = emptySize
        }

        fun makeRoom(rowSize: Int) {
            if (size + rowSize > MAX_BATCH_BYTES) closeBatch()
            size += rowSize
        }
        record.habits.forEach {
            makeRoom(sizeOf(json.encodeToString(SyncHabit.serializer(), it)))
            habits += it
        }
        record.sessions.forEach {
            makeRoom(sizeOf(json.encodeToString(SyncSession.serializer(), it)))
            sessions += it
        }
        closeBatch()
        return batches
    }

    /** A row's bytes, with the comma that separates it from the next. */
    private fun sizeOf(text: String): Int = text.encodeToByteArray().size + 1

    fun decode(text: String): Decoded = try {
        val format = json.parseToJsonElement(text).jsonObject["format"]?.jsonPrimitive?.intOrNull
        when {
            format == null -> Decoded.Unreadable
            format > FORMAT -> Decoded.NewerFormat
            else -> Decoded.Record(json.decodeFromString(Envelope.serializer(), text).record)
        }
    } catch (_: SerializationException) {
        Decoded.Unreadable
    } catch (_: IllegalArgumentException) {
        Decoded.Unreadable
    }

    sealed interface Decoded {
        data class Record(val record: SyncRecord) : Decoded

        /** Written by a newer app; this one must update before it can read it. */
        data object NewerFormat : Decoded

        /** Not a record at all: corrupt, truncated, or not this app's. */
        data object Unreadable : Decoded
    }
}
