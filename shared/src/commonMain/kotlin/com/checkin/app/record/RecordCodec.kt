package com.checkin.app.record

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The value rules every row of the record keeps, checked in code on both sides of the wire: before
 * a device writes a change set to its outbox, and when it reads one pulled from the server. They are
 * the same rules the validation triggers hold in the database ([RecordSchema]), plus what SQL cannot
 * see: a zone that names no real IANA zone, and a session without its meta.
 */
object RecordValidation {

    /** The first rule [changeSet] breaks, worded for a log, or null when it keeps every one. */
    fun problem(changeSet: ChangeSet): String? = changeSet.habits.firstNotNullOfOrNull(::habitProblem)
        ?: changeSet.sessions.firstNotNullOfOrNull(::sessionProblem)
        ?: changeSet.sessionMeta.firstNotNullOfOrNull(::metaProblem)
        ?: pairingProblem(changeSet)
        ?: changeSet.nudges.firstNotNullOfOrNull(::nudgeProblem)
        ?: changeSet.nudgeEvents.firstNotNullOfOrNull(::eventProblem)

    fun habitProblem(row: HabitRow): String? = when {
        !Uuid7.isValid(row.id) -> "habits.id ${row.id}"
        row.name != null && (row.name.isEmpty() || hasControl(row.name)) -> "habits.name of ${row.id}"
        RecordFormats.parseReminderTime(row.reminderTime) == null -> "habits.reminder_time ${row.reminderTime}"
        RecordFormats.parseSnoozeDuration(row.snoozeDuration) == null -> "habits.snooze_duration ${row.snoozeDuration}"
        else -> null
    }

    fun sessionProblem(row: SessionRow): String? = when {
        !Uuid7.isValid(row.id) -> "sessions.id ${row.id}"
        !Uuid7.isValid(row.habitId) -> "sessions.habit_id of ${row.id}"
        row.endedAt != null && row.endedAt < row.startedAt -> "sessions.ended_at before started_at in ${row.id}"
        !RecordFormats.isZone(row.timeZone) -> "sessions.time_zone ${row.timeZone}"
        else -> null
    }

    fun metaProblem(row: SessionMetaRow): String? = when {
        !Uuid7.isValid(row.sessionId) -> "session_meta.session_id ${row.sessionId}"
        row.startDeviceId != null && !Uuid7.isValid(row.startDeviceId) -> "session_meta.start_device_id"
        row.endDeviceId != null && !Uuid7.isValid(row.endDeviceId) -> "session_meta.end_device_id"
        row.endSource != null && row.endReason != EndReason.CHECKED_OUT -> "session_meta.end_source without a check-out"
        else -> null
    }

    fun nudgeProblem(row: NudgeRow): String? = when {
        !Uuid7.isValid(row.habitId) -> "nudges.habit_id ${row.habitId}"
        RecordFormats.parseDay(row.day) == null -> "nudges.day ${row.day}"
        row.step < 0 -> "nudges.step ${row.step}"
        else -> null
    }

    fun eventProblem(row: NudgeEventRow): String? = when {
        !Uuid7.isValid(row.id) -> "nudge_events.id ${row.id}"
        !Uuid7.isValid(row.habitId) -> "nudge_events.habit_id of ${row.id}"
        RecordFormats.parseDay(row.day) == null -> "nudge_events.day ${row.day}"
        row.step < 0 -> "nudge_events.step ${row.step}"
        !Uuid7.isValid(row.deviceId) -> "nudge_events.device_id of ${row.id}"
        row.kind != NudgeEventKind.SHOWN && (row.titleKey != null || row.bodyKey != null) ->
            "nudge_events wording on a ${row.kind.key} event"
        else -> null
    }

    /** A session's end and its meta's end agree, and every session travels with its meta. */
    private fun pairingProblem(changeSet: ChangeSet): String? {
        val meta = changeSet.sessionMeta.associateBy { it.sessionId }
        val sessionIds = changeSet.sessions.map { it.id }.toSet()
        changeSet.sessions.forEach { s ->
            val m = meta[s.id] ?: return "session ${s.id} without its meta"
            if ((s.endedAt == null) != (m.endReason == null)) return "session ${s.id}'s end and its meta disagree"
        }
        return changeSet.sessionMeta.firstOrNull {
            it.sessionId !in sessionIds
        }?.let { "meta ${it.sessionId} without its session" }
    }

    private fun hasControl(text: String) = text.any { it < ' ' || it == '\u007f' }
}

/**
 * A change set as text: what an outbox entry and a log entry carry, and a snapshot holds whole.
 *
 * - **Encoding refuses a change set that breaks a rule** ([RecordValidation]), so a bad one fails
 *   the local transaction that tried to write it instead of reaching the log.
 * - **Decoding is strict.** Every table and column must be one this schema knows, every column must
 *   be present (a null is sent as `null`), every integer must be a JSON number and every formatted
 *   value its exact spelling. A change set that fails is [Decoded.Undecodable]; the device stops
 *   short of it and never skips it.
 * - **Schema versions.** An entry written at a newer [RecordSchema.VERSION] than this build's is
 *   [Decoded.Newer]: the device stops before it and asks for an update.
 */
object RecordCodec {

    private val json = Json {
        encodeDefaults = false
        explicitNulls = true
    }

    /** [changeSet] as JSON; throws [IllegalArgumentException] when a row breaks a rule. */
    @Throws(IllegalArgumentException::class)
    fun encode(changeSet: ChangeSet): String {
        RecordValidation.problem(changeSet)?.let { throw IllegalArgumentException("refused change set: $it") }
        return json.encodeToString(ChangeSet.serializer(), changeSet)
    }

    fun decode(text: String, recordSchemaVersion: Int): Decoded {
        if (recordSchemaVersion > RecordSchema.VERSION) return Decoded.Newer(recordSchemaVersion)
        if (recordSchemaVersion < RecordSchema.VERSION) {
            return Decoded.Undecodable("record schema version $recordSchemaVersion has no mapping")
        }
        return try {
            val element = json.parseToJsonElement(text)
            shapeProblem(element)?.let { return Decoded.Undecodable(it) }
            val changeSet = json.decodeFromJsonElement(ChangeSet.serializer(), element)
            RecordValidation.problem(changeSet)?.let { Decoded.Undecodable(it) } ?: Decoded.Valid(changeSet)
        } catch (e: SerializationException) {
            Decoded.Undecodable(e.message ?: "unreadable")
        } catch (e: IllegalArgumentException) {
            Decoded.Undecodable(e.message ?: "unreadable")
        }
    }

    sealed interface Decoded {
        data class Valid(val changeSet: ChangeSet) : Decoded

        /** Written by a newer build: stop before it and ask for an update. */
        data class Newer(val recordSchemaVersion: Int) : Decoded

        /** Breaks the schema's shape or a value rule: stop before it, never skip it. */
        data class Undecodable(val reason: String) : Decoded
    }

    private enum class Kind { TEXT, NULLABLE_TEXT, INTEGER, NULLABLE_INTEGER }

    private val COLUMNS: Map<String, Map<String, Kind>> = mapOf(
        "habits" to mapOf(
            "id" to Kind.TEXT,
            "name" to Kind.NULLABLE_TEXT,
            "status" to Kind.TEXT,
            "reminder_time" to Kind.TEXT,
            "snooze_duration" to Kind.TEXT,
            "created_at" to Kind.INTEGER,
            "updated_at" to Kind.INTEGER,
        ),
        "sessions" to mapOf(
            "id" to Kind.TEXT,
            "habit_id" to Kind.TEXT,
            "started_at" to Kind.INTEGER,
            "ended_at" to Kind.NULLABLE_INTEGER,
            "time_zone" to Kind.TEXT,
        ),
        "session_meta" to mapOf(
            "session_id" to Kind.TEXT,
            "start_source" to Kind.NULLABLE_TEXT,
            "start_device_id" to Kind.NULLABLE_TEXT,
            "end_reason" to Kind.NULLABLE_TEXT,
            "end_source" to Kind.NULLABLE_TEXT,
            "end_device_id" to Kind.NULLABLE_TEXT,
        ),
        "nudges" to mapOf(
            "habit_id" to Kind.TEXT,
            "day" to Kind.TEXT,
            "step" to Kind.INTEGER,
            "due_at" to Kind.INTEGER,
        ),
        "nudge_events" to mapOf(
            "id" to Kind.TEXT, "habit_id" to Kind.TEXT, "day" to Kind.TEXT, "step" to Kind.INTEGER,
            "kind" to Kind.TEXT, "device_id" to Kind.TEXT, "title_key" to Kind.NULLABLE_TEXT,
            "body_key" to Kind.NULLABLE_TEXT, "occurred_at" to Kind.INTEGER,
        ),
    )

    private val INTEGER = Regex("^(0|-?[1-9]\\d*)$")

    /** The first way [element] departs from the change set's shape, or null. */
    private fun shapeProblem(element: JsonElement): String? {
        val tables = element as? JsonObject ?: return "a change set is an object"
        tables.forEach { (table, rows) ->
            val columns = COLUMNS[table] ?: return "unknown table $table"
            val list = rows as? JsonArray ?: return "$table is not an array"
            list.forEachIndexed { i, row ->
                val obj = row as? JsonObject ?: return "$table[$i] is not an object"
                if (obj.keys != columns.keys) return "$table[$i] has columns ${obj.keys}, wants ${columns.keys}"
                columns.forEach { (column, kind) ->
                    valueProblem(obj.getValue(column), kind)?.let { return "$table[$i].$column $it" }
                }
            }
        }
        return null
    }

    private fun valueProblem(value: JsonElement, kind: Kind): String? {
        val nullable = kind == Kind.NULLABLE_TEXT || kind == Kind.NULLABLE_INTEGER
        if (value is JsonNull) return if (nullable) null else "is null"
        val primitive = value as? JsonPrimitive ?: return "is not a value"
        return when (kind) {
            Kind.TEXT, Kind.NULLABLE_TEXT -> if (primitive.isString) null else "is not text"
            Kind.INTEGER, Kind.NULLABLE_INTEGER ->
                if (!primitive.isString && INTEGER.matches(primitive.content)) null else "is not an integer"
        }
    }
}
