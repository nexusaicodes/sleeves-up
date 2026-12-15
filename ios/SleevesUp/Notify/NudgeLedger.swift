import Foundation
import GRDB
import Shared

/// The habit reminders' scheduler state, in a database of its own (`nudges.sqlite`), apart from the
/// session record, as Android keeps `nudges.db`: the rings planned, the rings shown, the answers
/// given to them today (Snooze and Skip today, the shared `NudgeResponse`) and where the last plan
/// was cut. Never the record: History, Reports and the CSV read nothing here, and no change here can
/// put a session at migration risk. Losing it restarts today's ladder and forgets a skip.
///
/// Nothing runs when a scheduled ring fires, so a planned ring whose instant has passed without
/// being replanned is taken as shown (`settle`). A check-in replans first, so a ring it made untrue
/// is never recorded.
final class NudgeLedger {

    /// A scheduled ring, under the notification identifier it was added with.
    struct Planned: Equatable {
        let identifier: String
        let habitUuid: String
        let fireAt: Int64
        let titleKey: String
        let bodyKey: String
    }

    /// A ring shown, at the instant it was planned for, with the wording it carried.
    struct Ring: Equatable {
        let at: Int64
        let titleKey: String
        let bodyKey: String
    }

    private let queue: DatabaseQueue

    private init(_ queue: DatabaseQueue) throws {
        self.queue = queue
        try Self.migrator.migrate(queue)
    }

    /// Every version of the ledger's schema, in order. A shipped migration is never edited.
    static var migrator: DatabaseMigrator {
        var migrator = DatabaseMigrator()
        migrator.registerMigration("v1") { db in
            try db.execute(sql: """
                CREATE TABLE planned (
                    identifier TEXT NOT NULL PRIMARY KEY,
                    habit_uuid TEXT NOT NULL,
                    fire_at INTEGER NOT NULL,
                    title_key TEXT NOT NULL,
                    body_key TEXT NOT NULL
                );
                CREATE TABLE shown (
                    habit_uuid TEXT NOT NULL,
                    at INTEGER NOT NULL,
                    title_key TEXT NOT NULL,
                    body_key TEXT NOT NULL
                );
                CREATE INDEX shown_habit_at ON shown (habit_uuid, at);
                """)
        }
        // The ladder's answers, and the plan's cut. Planned rows are kept, so the first replan
        // removes the requests a once-a-day plan left pending.
        migrator.registerMigration("v2") { db in
            try db.execute(sql: """
                CREATE TABLE responses (
                    habit_uuid TEXT NOT NULL,
                    at INTEGER NOT NULL,
                    response TEXT NOT NULL
                );
                CREATE INDEX responses_habit_at ON responses (habit_uuid, at);
                CREATE TABLE plan_meta (
                    id INTEGER PRIMARY KEY CHECK (id = 1),
                    cut_ms INTEGER
                );
                """)
        }
        return migrator
    }

    @MainActor private static var shared: NudgeLedger?

    /// The process's one ledger on disk, opened on first ask and shared as the record's queue is.
    @MainActor static func sharedOnDisk() throws -> NudgeLedger {
        if let shared { return shared }
        let ledger = try openOnDisk()
        shared = ledger
        return ledger
    }

    static func openOnDisk() throws -> NudgeLedger {
        let folder = try FileManager.default.url(
            for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true
        )
        return try NudgeLedger(DatabaseQueue(path: folder.appendingPathComponent("nudges.sqlite").path))
    }

    static func openInMemory() throws -> NudgeLedger {
        try NudgeLedger(DatabaseQueue())
    }

    /// The ledger over `queue`, migrated to the current schema.
    static func open(_ queue: DatabaseQueue) throws -> NudgeLedger {
        try NudgeLedger(queue)
    }

    /// Records every planned ring whose instant has passed as shown, drops shown rows older than
    /// `keepSince` (the reach of the wording rotation) and answers older than `keepResponsesSince`.
    func settle(nowMs: Int64, keepSince: Int64, keepResponsesSince: Int64) throws {
        try queue.write { db in
            try db.execute(
                sql: """
                    INSERT INTO shown (habit_uuid, at, title_key, body_key)
                    SELECT habit_uuid, fire_at, title_key, body_key FROM planned WHERE fire_at <= ?
                    """,
                arguments: [nowMs]
            )
            try db.execute(sql: "DELETE FROM planned WHERE fire_at <= ?", arguments: [nowMs])
            try db.execute(sql: "DELETE FROM shown WHERE at < ?", arguments: [keepSince])
            try db.execute(sql: "DELETE FROM responses WHERE at < ?", arguments: [keepResponsesSince])
        }
    }

    func plannedIdentifiers() throws -> [String] {
        try queue.read { db in try String.fetchAll(db, sql: "SELECT identifier FROM planned") }
    }

    /// Replaces the plan with `plan` and stores where it was cut (`RingPlan.truncatedAtMs`, nil when
    /// nothing was), in one transaction, so the cut always belongs to the plan scheduled.
    func replacePlan(_ plan: [Planned], cutMs: Int64?) throws {
        try queue.write { db in
            try db.execute(sql: "DELETE FROM planned")
            for entry in plan {
                try db.execute(
                    sql: "INSERT INTO planned (identifier, habit_uuid, fire_at, title_key, body_key) VALUES (?, ?, ?, ?, ?)",
                    arguments: [entry.identifier, entry.habitUuid, entry.fireAt, entry.titleKey, entry.bodyKey]
                )
            }
            try db.execute(
                sql: "INSERT INTO plan_meta (id, cut_ms) VALUES (1, ?) ON CONFLICT (id) DO UPDATE SET cut_ms = excluded.cut_ms",
                arguments: [cutMs]
            )
        }
    }

    /// Where the scheduled plan was cut: the earliest ring it should hold but left out, by which
    /// app code must run again. Nil when nothing was cut or no plan has been made.
    func planCutMs() throws -> Int64? {
        try queue.read { db in try Int64.fetchOne(db, sql: "SELECT cut_ms FROM plan_meta WHERE id = 1") }
    }

    /// Each wording key shown for `habitUuid` since `sinceMs`, and when it was last shown.
    func shownWording(habitUuid: String, sinceMs: Int64) throws -> [String: Int64] {
        try queue.read { db in
            var lastShown: [String: Int64] = [:]
            for row in try Row.fetchAll(
                db,
                sql: "SELECT title_key, body_key, at FROM shown WHERE habit_uuid = ? AND at >= ?",
                arguments: [habitUuid, sinceMs]
            ) {
                let at: Int64 = row["at"]
                for key in [row["title_key"] as String, row["body_key"] as String] {
                    lastShown[key] = max(lastShown[key] ?? .min, at)
                }
            }
            return lastShown
        }
    }

    /// `habitUuid`'s rings shown since `sinceMs`, oldest first: the first carries the day's wording,
    /// the last is the ring the ladder spaces the next from.
    func rings(habitUuid: String, sinceMs: Int64) throws -> [Ring] {
        try queue.read { db in
            try Row.fetchAll(
                db,
                sql: "SELECT at, title_key, body_key FROM shown WHERE habit_uuid = ? AND at >= ? ORDER BY at ASC",
                arguments: [habitUuid, sinceMs]
            ).map { Ring(at: $0["at"], titleKey: $0["title_key"], bodyKey: $0["body_key"]) }
        }
    }

    /// Every habit's rings shown since `sinceMs`, for taking them out of Notification Center.
    func shownRings(sinceMs: Int64) throws -> [(habitUuid: String, at: Int64)] {
        try queue.read { db in
            try Row.fetchAll(
                db, sql: "SELECT habit_uuid, at FROM shown WHERE at >= ? ORDER BY at ASC", arguments: [sinceMs]
            ).map { (habitUuid: $0["habit_uuid"], at: $0["at"]) }
        }
    }

    func recordResponse(habitUuid: String, at: Int64, response: NudgeResponse) throws {
        try queue.write { db in
            try db.execute(
                sql: "INSERT INTO responses (habit_uuid, at, response) VALUES (?, ?, ?)",
                arguments: [habitUuid, at, response.key]
            )
        }
    }

    /// When `habitUuid` last answered with `response` since `sinceMs`, or nil.
    func lastResponse(habitUuid: String, response: NudgeResponse, sinceMs: Int64) throws -> Int64? {
        try queue.read { db in
            try Int64.fetchOne(
                db,
                sql: "SELECT MAX(at) FROM responses WHERE habit_uuid = ? AND response = ? AND at >= ?",
                arguments: [habitUuid, response.key, sinceMs]
            )
        }
    }
}
