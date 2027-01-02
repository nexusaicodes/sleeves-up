import Foundation
import GRDB
import Shared

/// The reminder plan: the rings scheduled with iOS and where the plan was cut, in a file of its own,
/// excluded from backup, since pending notifications belong to this install alone. Nothing runs when a
/// scheduled ring fires, so a planned ring whose instant has passed is taken as shown, and settling
/// moves it into the record (`HabitReminders`). Losing the file forgets only rings not yet settled.
final class ReminderPlan {

    /// One scheduled ring: the record's key for it, when it fires and the wording it carries.
    struct Ring: Equatable, FetchableRecord {
        let habitId: String
        let day: String
        let step: Int
        let fireAt: Int64
        let titleKey: String
        let bodyKey: String

        init(habitId: String, day: String, step: Int, fireAt: Int64, titleKey: String, bodyKey: String) {
            self.habitId = habitId
            self.day = day
            self.step = step
            self.fireAt = fireAt
            self.titleKey = titleKey
            self.bodyKey = bodyKey
        }

        init(row: Row) {
            self.init(
                habitId: row["habit_id"], day: row["day"], step: row["step"], fireAt: row["fire_at"],
                titleKey: row["title_key"], bodyKey: row["body_key"]
            )
        }
    }

    static let fileName = "reminder-plan.sqlite"

    private let queue: DatabaseQueue

    private init(_ queue: DatabaseQueue) throws {
        self.queue = queue
        try queue.write { db in
            try db.execute(sql: """
                CREATE TABLE IF NOT EXISTS planned (
                    habit_id TEXT NOT NULL,
                    day TEXT NOT NULL,
                    step INTEGER NOT NULL,
                    fire_at INTEGER NOT NULL,
                    title_key TEXT NOT NULL,
                    body_key TEXT NOT NULL,
                    PRIMARY KEY (habit_id, day, step)
                );
                CREATE TABLE IF NOT EXISTS plan_cut (
                    id INTEGER PRIMARY KEY CHECK (id = 1),
                    cut_at INTEGER
                );
                """)
        }
    }

    @MainActor private static var shared: ReminderPlan?

    /// The process's one plan on disk, opened on first ask and shared as the record is.
    @MainActor static func sharedOnDisk() throws -> ReminderPlan {
        if let shared { return shared }
        var file = try RecordLocation.appSupport().appendingPathComponent(fileName)
        let plan = try ReminderPlan(DatabaseQueue(path: file.path))
        recorded("ReminderPlan.excludeFromBackup") { try file.excludeFromBackup() }
        shared = plan
        return plan
    }

    static func inMemory() throws -> ReminderPlan { try ReminderPlan(DatabaseQueue()) }

    func rings() throws -> [Ring] {
        try queue.read { db in try Ring.fetchAll(db, sql: "SELECT * FROM planned ORDER BY fire_at, habit_id, step") }
    }

    /// Drops `rings`, settled into the record.
    func settled(_ rings: [Ring]) throws {
        try queue.write { db in
            for ring in rings {
                try db.execute(
                    sql: "DELETE FROM planned WHERE habit_id = ? AND day = ? AND step = ?",
                    arguments: [ring.habitId, ring.day, ring.step]
                )
            }
        }
    }

    /// Replaces the plan with `rings` and stores where it was cut (`RingPlan.truncatedAtMs`, nil when
    /// nothing was), in one transaction, so the cut always belongs to the plan scheduled.
    func replace(with rings: [Ring], cutMs: Int64?) throws {
        try queue.write { db in
            try db.execute(sql: "DELETE FROM planned")
            for ring in rings {
                try db.execute(
                    sql: """
                        INSERT INTO planned (habit_id, day, step, fire_at, title_key, body_key)
                        VALUES (?, ?, ?, ?, ?, ?)
                        """,
                    arguments: [ring.habitId, ring.day, ring.step, ring.fireAt, ring.titleKey, ring.bodyKey]
                )
            }
            try db.execute(
                sql: "INSERT INTO plan_cut (id, cut_at) VALUES (1, ?) "
                    + "ON CONFLICT (id) DO UPDATE SET cut_at = excluded.cut_at",
                arguments: [cutMs]
            )
        }
    }

    /// Where the scheduled plan was cut: the earliest ring it should hold but left out, by which app
    /// code must run again. Nil when nothing was cut or no plan has been made.
    func cutMs() throws -> Int64? {
        try queue.read { db in try Int64.fetchOne(db, sql: "SELECT cut_at FROM plan_cut WHERE id = 1") }
    }
}
