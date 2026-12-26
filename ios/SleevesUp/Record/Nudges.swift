import GRDB
import Shared

/// The reads and writes of `nudges` and `nudge_events`: the reminders this account's devices rang and
/// what each ring met, the ladder's input and the wording rotation's history. Both only grow until the
/// retention prune, and a row already held is kept as it is.
enum Nudges {

    static func of(_ db: Database, habitId: String, day: String) throws -> [NudgeRow] {
        try Row.fetchAll(db, sql: "SELECT * FROM nudges WHERE habit_id = ? AND day = ?", arguments: [habitId, day])
            .map(nudge)
    }

    /// Every device's events of `habitId`'s rings on `day`, oldest first.
    static func events(_ db: Database, habitId: String, day: String) throws -> [NudgeEventRow] {
        try Row.fetchAll(
            db, sql: "SELECT * FROM nudge_events WHERE habit_id = ? AND day = ? ORDER BY occurred_at, id",
            arguments: [habitId, day]
        ).map(event)
    }

    /// `habitId`'s shown rings since `sinceMs`, every device's.
    static func shown(_ db: Database, habitId: String, sinceMs: Int64) throws -> [NudgeEventRow] {
        try Row.fetchAll(
            db, sql: "SELECT * FROM nudge_events WHERE habit_id = ? AND kind = ? AND occurred_at >= ?",
            arguments: [habitId, NudgeEventKind.shown.key, sinceMs]
        ).map(event)
    }

    static func due(_ db: Database, sinceMs: Int64) throws -> [NudgeRow] {
        try Row.fetchAll(db, sql: "SELECT * FROM nudges WHERE due_at >= ?", arguments: [sinceMs]).map(nudge)
    }

    static func allEvents(_ db: Database, sinceMs: Int64) throws -> [NudgeEventRow] {
        try Row.fetchAll(db, sql: "SELECT * FROM nudge_events WHERE occurred_at >= ?", arguments: [sinceMs]).map(event)
    }

    /// False when the ring was already held, from this device or another.
    @discardableResult
    static func insert(_ db: Database, _ row: NudgeRow) throws -> Bool {
        try db.execute(
            sql: "INSERT OR IGNORE INTO nudges (habit_id, day, step, due_at) VALUES (?, ?, ?, ?)",
            arguments: [row.habitId, row.day, row.step, row.dueAt]
        )
        return db.changesCount > 0
    }

    static func insert(_ db: Database, _ row: NudgeEventRow) throws {
        try db.execute(
            sql: """
                INSERT OR IGNORE INTO nudge_events
                    (id, habit_id, day, step, kind, device_id, title_key, body_key, occurred_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
            arguments: [
                row.id, row.habitId, row.day, row.step, row.kind.key, row.deviceId, row.titleKey, row.bodyKey,
                row.occurredAt,
            ]
        )
    }

    /// Deletes events, then the rings left without one, older than `beforeMs`. Writes no outbox entry:
    /// every device prunes the same window itself.
    static func prune(_ db: Database, beforeMs: Int64) throws {
        try db.execute(sql: "DELETE FROM nudge_events WHERE occurred_at < ?", arguments: [beforeMs])
        try db.execute(
            sql: """
                DELETE FROM nudges WHERE due_at < ? AND NOT EXISTS (
                    SELECT 1 FROM nudge_events e
                    WHERE e.habit_id = nudges.habit_id AND e.day = nudges.day AND e.step = nudges.step)
                """,
            arguments: [beforeMs]
        )
    }

    private static func nudge(_ row: Row) -> NudgeRow {
        NudgeRow(habitId: row["habit_id"], day: row["day"], step: row["step"], dueAt: row["due_at"])
    }

    private static func event(_ row: Row) -> NudgeEventRow {
        let kind: String = row["kind"]
        return NudgeEventRow(
            id: row["id"], habitId: row["habit_id"], day: row["day"], step: row["step"],
            // The record's own trigger refuses any other kind.
            kind: NudgeEventKind.entries.first { $0.key == kind } ?? .shown,
            deviceId: row["device_id"], titleKey: row["title_key"], bodyKey: row["body_key"],
            occurredAt: row["occurred_at"]
        )
    }
}
