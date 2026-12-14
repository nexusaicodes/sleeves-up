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

    fun encode(record: SyncRecord): String = json.encodeToString(Envelope.serializer(), Envelope(FORMAT, record))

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
