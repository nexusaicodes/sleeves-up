package com.checkin.app.record

/**
 * The record database's triggers, defined once as text and run by both apps: Android in its
 * migration and its open callback, iOS through GRDB in its migrator and at open. Room's exported
 * schema does not hold triggers, so this text is what keeps the two platforms' identical.
 *
 * Two kinds:
 *
 * - **Invariant triggers** hold the record's rules under the code that already keeps them: one open
 *   session, sessions and habits never deleted, a session's start fixed, nudges and events never
 *   updated, one sync position.
 * - **Validation triggers** abort a row whose value breaks its column's type or format. SQLite
 *   enforces no column type, so this is the one guard that also covers writes that never pass
 *   through sync: the free app's record, both migrations, and iOS's own converters.
 *
 * Every statement is `CREATE TRIGGER IF NOT EXISTS`, so running [STATEMENTS] at every open is
 * harmless. A migration that changes a trigger drops it first ([DROP_STATEMENTS]).
 */
object RecordSchema {

    /** The record schema version: Room's database version, and every outbox entry's and snapshot's. */
    const val VERSION = 3

    private const val HEX = "[0-9a-f]"

    /** A lowercase UUIDv7 as a GLOB: eight, four, `7` and three, `[89ab]` and three, then twelve hex digits. */
    val ID_GLOB: String =
        HEX.repeat(8) + "-" + HEX.repeat(4) + "-7" + HEX.repeat(3) + "-[89ab]" + HEX.repeat(3) + "-" + HEX.repeat(12)

    private fun id(column: String) = "$column GLOB '$ID_GLOB'"

    private fun nullableId(column: String) = "($column IS NULL OR ${id(column)})"

    private fun integer(column: String) = "typeof($column) = 'integer'"

    private fun day(column: String) = "date($column) IS $column"

    private fun oneOf(column: String, values: List<String>) = "$column IN (${values.joinToString(", ") { "'$it'" }})"

    private fun nullableOneOf(column: String, values: List<String>) = "($column IS NULL OR ${oneOf(column, values)})"

    private inline fun <reified E> keys(): List<String> where E : Enum<E>, E : RecordEnum =
        enumValues<E>().map { it.key }

    private fun guard(name: String, event: String, table: String, rules: List<String>) =
        "CREATE TRIGGER IF NOT EXISTS $name BEFORE $event ON $table WHEN NOT (" +
            rules.joinToString(" AND ") + ") BEGIN SELECT RAISE(ABORT, '$table: a value breaks its format'); END"

    private val habitRules = listOf(
        id("NEW.id"),
        "(NEW.name IS NULL OR (typeof(NEW.name) = 'text' AND NEW.name <> ''))",
        oneOf("NEW.status", keys<HabitStatus>()),
        "time(NEW.reminder_time) IS NEW.reminder_time || ':00' AND NEW.reminder_time < '24'",
        oneOf("NEW.snooze_duration", RecordFormats.SNOOZE_DURATIONS),
        integer("NEW.created_at"),
        integer("NEW.updated_at"),
    )

    private val sessionRules = listOf(
        id("NEW.id"),
        id("NEW.habit_id"),
        integer("NEW.started_at"),
        "(NEW.ended_at IS NULL OR (${integer("NEW.ended_at")} AND NEW.ended_at >= NEW.started_at))",
        "typeof(NEW.time_zone) = 'text' AND NEW.time_zone <> ''",
    )

    private val sessionMetaRules = listOf(
        id("NEW.session_id"),
        nullableOneOf("NEW.start_source", keys<StartSource>()),
        nullableId("NEW.start_device_id"),
        nullableOneOf("NEW.end_reason", keys<EndReason>()),
        nullableOneOf("NEW.end_source", keys<EndSource>()),
        nullableId("NEW.end_device_id"),
    )

    private val nudgeRules = listOf(
        id("NEW.habit_id"),
        day("NEW.day"),
        "${integer("NEW.step")} AND NEW.step >= 0",
        integer("NEW.due_at"),
    )

    private val nudgeEventRules = listOf(
        id("NEW.id"),
        id("NEW.habit_id"),
        day("NEW.day"),
        "${integer("NEW.step")} AND NEW.step >= 0",
        oneOf("NEW.kind", keys<NudgeEventKind>()),
        id("NEW.device_id"),
        "(NEW.kind = 'shown' OR (NEW.title_key IS NULL AND NEW.body_key IS NULL))",
        integer("NEW.occurred_at"),
    )

    private val outboxRules = listOf(
        id("NEW.id"),
        "typeof(NEW.change_set) = 'text' AND NEW.change_set <> ''",
        "${integer("NEW.record_schema_version")} AND NEW.record_schema_version > 0",
    )

    private val syncPositionRules = listOf(
        id("NEW.device_id"),
        "${integer("NEW.applied_seq")} AND NEW.applied_seq >= 0",
        "${integer("NEW.anchor_seq")} AND NEW.anchor_seq >= 0",
        id("NEW.anchor_id"),
    )

    /** The invariant triggers, as docs/app-data.md §5 spells them. */
    val INVARIANTS: List<String> = listOf(
        "CREATE TRIGGER IF NOT EXISTS sessions_one_open BEFORE INSERT ON sessions " +
            "WHEN NEW.ended_at IS NULL AND EXISTS (SELECT 1 FROM sessions WHERE ended_at IS NULL) " +
            "BEGIN SELECT RAISE(ABORT, 'a session is already open'); END",
        "CREATE TRIGGER IF NOT EXISTS sessions_no_delete BEFORE DELETE ON sessions " +
            "BEGIN SELECT RAISE(ABORT, 'sessions are never deleted'); END",
        "CREATE TRIGGER IF NOT EXISTS sessions_start_fixed " +
            "BEFORE UPDATE OF started_at, habit_id, time_zone ON sessions " +
            "WHEN OLD.started_at IS NOT NEW.started_at OR OLD.habit_id IS NOT NEW.habit_id " +
            "OR OLD.time_zone IS NOT NEW.time_zone " +
            "BEGIN SELECT RAISE(ABORT, 'a session''s start never changes'); END",
        "CREATE TRIGGER IF NOT EXISTS habits_no_delete BEFORE DELETE ON habits " +
            "BEGIN SELECT RAISE(ABORT, 'habits are never deleted'); END",
        "CREATE TRIGGER IF NOT EXISTS nudges_no_update BEFORE UPDATE ON nudges " +
            "BEGIN SELECT RAISE(ABORT, 'nudges are never updated'); END",
        "CREATE TRIGGER IF NOT EXISTS nudge_events_no_update BEFORE UPDATE ON nudge_events " +
            "BEGIN SELECT RAISE(ABORT, 'events are never updated'); END",
        "CREATE TRIGGER IF NOT EXISTS sync_position_one_row BEFORE INSERT ON sync_position " +
            "WHEN EXISTS (SELECT 1 FROM sync_position) " +
            "BEGIN SELECT RAISE(ABORT, 'one sync position'); END",
    )

    /**
     * The validation triggers. `nudges`, `nudge_events` and `outbox` have an insert trigger alone:
     * the first two refuse every update by their invariant triggers, and an outbox entry is only
     * inserted and deleted.
     */
    val VALIDATION: List<String> = listOf(
        guard("habits_valid_insert", "INSERT", "habits", habitRules),
        guard("habits_valid_update", "UPDATE", "habits", habitRules),
        guard("sessions_valid_insert", "INSERT", "sessions", sessionRules),
        guard("sessions_valid_update", "UPDATE", "sessions", sessionRules),
        guard("session_meta_valid_insert", "INSERT", "session_meta", sessionMetaRules),
        guard("session_meta_valid_update", "UPDATE", "session_meta", sessionMetaRules),
        guard("nudges_valid_insert", "INSERT", "nudges", nudgeRules),
        guard("nudge_events_valid_insert", "INSERT", "nudge_events", nudgeEventRules),
        guard("outbox_valid_insert", "INSERT", "outbox", outboxRules),
        guard("sync_position_valid_insert", "INSERT", "sync_position", syncPositionRules),
        guard("sync_position_valid_update", "UPDATE", "sync_position", syncPositionRules),
    )

    /** Every trigger, invariants first. Run in the migration and at every open. */
    val STATEMENTS: List<String> get() = INVARIANTS + VALIDATION

    /** The names of every trigger [STATEMENTS] creates. */
    val TRIGGER_NAMES: List<String>
        get() = STATEMENTS.map { it.removePrefix("CREATE TRIGGER IF NOT EXISTS ").substringBefore(' ') }

    /** Drops every trigger, for a migration that redefines them. */
    val DROP_STATEMENTS: List<String> get() = TRIGGER_NAMES.map { "DROP TRIGGER IF EXISTS $it" }

    /** Run at every open, before anything reads the record: deferred foreign keys need enforcement on. */
    const val FOREIGN_KEYS_ON = "PRAGMA foreign_keys = ON"
}
