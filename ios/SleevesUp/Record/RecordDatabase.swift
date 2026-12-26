import Foundation
import GRDB
import Shared

/// The record: one SQLite database holding the tables of schema 3 (`docs/app-data.md` §4),
/// created and guarded by the shared `RecordTables` and `RecordSchema`, whose text Android runs too, so
/// the two apps' records cannot drift.
///
/// A migration is append-only: a shipped one is never edited, and a schema change is a new one
/// registered after it. `v1` to `v3` are the record before schema 3; `v4` carries it over.
enum RecordDatabase {

    /// The record in the app group's container (`RecordLocation`), moved there from the app's own
    /// Application Support if an earlier build left it there, and created and migrated on first open.
    static func openOnDisk(deviceId: String, legacy: LegacyRecord, nowMs: Int64) throws -> DatabaseQueue {
        let folder = try RecordLocation.folder()
        try RecordLocation.moveIfNeeded(
            fileName: RecordLocation.fileName, from: try RecordLocation.legacyFolder(), to: folder
        )
        return try open(
            path: folder.appendingPathComponent(RecordLocation.fileName).path,
            deviceId: deviceId, legacy: legacy, nowMs: nowMs
        )
    }

    /// The record at `path`, created and migrated on first open.
    static func open(path: String, deviceId: String, legacy: LegacyRecord, nowMs: Int64) throws -> DatabaseQueue {
        var configuration = Configuration()
        configuration.busyMode = .timeout(RecordLocation.busyTimeout)
        let queue = try DatabaseQueue(path: path, configuration: configuration)
        try prepare(queue, deviceId: deviceId, legacy: legacy, nowMs: nowMs)
        return queue
    }

    /// Migrates the record in `queue` and runs what every open runs, as on Android: the triggers, the
    /// open check (another install's sync position goes, and with no position the outbox), and the
    /// unnamed seed habit on a record with none.
    static func prepare(_ queue: DatabaseQueue, deviceId: String, legacy: LegacyRecord, nowMs: Int64) throws {
        try migrator(legacy: legacy, nowMs: nowMs).migrate(queue)
        try queue.write { db in
            let sql = GRDBMigrationSQL(db)
            for statement in RecordSchema.shared.STATEMENTS { sql.exec(sql: statement, args: []) }
            RecordTables.shared.openCheck(sql: sql, deviceId: deviceId)
            RecordTables.shared.seedIfEmpty(sql: sql, nowMillis: nowMs)
            try sql.rethrow()
        }
        legacy.removeLeftovers()
    }

    /// Every migration, in order. Internal so a test can stop at an earlier one, seed it, and finish.
    static func migrator(legacy: LegacyRecord, nowMs: Int64) -> DatabaseMigrator {
        var migrator = DatabaseMigrator()
        migrator.registerMigration("v1") { db in
            try db.execute(sql: """
                CREATE TABLE habits (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    uuid TEXT NOT NULL,
                    name TEXT,
                    archived INTEGER NOT NULL DEFAULT 0,
                    created_at INTEGER NOT NULL
                );
                CREATE UNIQUE INDEX index_habits_uuid ON habits (uuid);
                CREATE TABLE sessions (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    started_at INTEGER NOT NULL,
                    stopped_at INTEGER,
                    duration INTEGER,
                    date_key TEXT NOT NULL,
                    closed_by TEXT DEFAULT NULL,
                    habit_id INTEGER NOT NULL DEFAULT 1
                );
                CREATE INDEX index_sessions_habit_id ON sessions (habit_id);
                """)
        }
        // The selected habit, one row with id 0, as Android's `app_state`.
        migrator.registerMigration("v2") { db in
            try db.execute(sql: """
                CREATE TABLE app_state (
                    id INTEGER NOT NULL,
                    selected_habit_id INTEGER NOT NULL,
                    PRIMARY KEY(id)
                );
                """)
        }
        // Every session's permanent uuid, as Android's `MIGRATION_2_3`: the column arrives with its empty
        // default, each row gets its own UUID, and only then does the unique index go on.
        migrator.registerMigration("v3") { db in
            try db.execute(sql: "ALTER TABLE sessions ADD COLUMN uuid TEXT NOT NULL DEFAULT ''")
            for id in try Int64.fetchAll(db, sql: "SELECT id FROM sessions") {
                try db.execute(
                    sql: "UPDATE sessions SET uuid = ? WHERE id = ?",
                    arguments: [UUID().uuidString.lowercased(), id]
                )
            }
            try db.execute(sql: "CREATE UNIQUE INDEX index_sessions_uuid ON sessions (uuid)")
        }
        // Read only inside `migrate`, which runs its steps before returning to the caller holding it.
        nonisolated(unsafe) let legacy = legacy
        migrator.registerMigration("v4") { db in
            let sql = GRDBMigrationSQL(db)
            RecordMigration(legacy: legacy, nowMillis: { KotlinLong(value: nowMs) }).migrate(sql: sql)
            try sql.rethrow()
        }
        return migrator
    }
}
