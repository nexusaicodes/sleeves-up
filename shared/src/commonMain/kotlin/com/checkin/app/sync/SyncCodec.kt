package com.checkin.app.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * A [SyncRecord] as text, exactly what a push sends and a pull reads back. JSON, wrapped with the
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
     * The most bytes one batch's [encode] may take once escaped as the push body's JSON string
     * ([escapedSize]), which keeps the body under the 256 KiB the server accepts (`docs/sync-api.md`).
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
        val emptySize = escapedSize(encode(SyncRecord()))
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

    /** A row's escaped bytes, with the comma that separates it from the next. */
    private fun sizeOf(text: String): Int = escapedSize(text) + 1

    /**
     * [text]'s UTF-8 bytes as written inside a JSON string: a quote or backslash takes two, and a
     * control character is counted at the six of its longest escape, `\u00XX`.
     */
    fun escapedSize(text: String): Int = text.encodeToByteArray().size + text.sumOf { char ->
        when {
            char == '"' || char == '\\' -> 1
            char < ' ' -> CONTROL_ESCAPE_EXTRA
            else -> 0
        }
    }

    /** `\u00XX` is six bytes where the raw control character was one. */
    private const val CONTROL_ESCAPE_EXTRA = 5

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
