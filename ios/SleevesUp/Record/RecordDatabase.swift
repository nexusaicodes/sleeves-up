import Foundation
import GRDB
import Shared

/// The record: one SQLite database holding the tables of schema 3 (`docs/app-data.md` §4),
/// created and guarded by the shared `RecordTables` and `RecordSchema`, whose text Android runs too, so
/// the two apps' records cannot drift.
///
/// The tables are created where they are missing, with no migration: no released build holds an earlier
/// record. The first schema change after a release registers one, with these tables as its `v1`.
enum RecordDatabase {

    /// The record in the app group's container (`RecordLocation`), created on first open.
    static func openOnDisk(deviceId: String, nowMs: Int64) throws -> DatabaseQueue {
        let path = try RecordLocation.folder().appendingPathComponent(RecordLocation.fileName).path
        var configuration = Configuration()
        configuration.busyMode = .timeout(RecordLocation.busyTimeout)
        let queue = try DatabaseQueue(path: path, configuration: configuration)
        try prepare(queue, deviceId: deviceId, nowMs: nowMs)
        return queue
    }

    /// Creates the tables `queue` lacks and runs what every open runs, as on Android: the triggers, the
    /// open check (another install's sync position goes, and with no position the outbox), and the
    /// unnamed seed habit on a record with none.
    static func prepare(_ queue: DatabaseQueue, deviceId: String, nowMs: Int64) throws {
        try queue.write { db in
            let sql = GRDBMigrationSQL(db)
            for statement in RecordTables.shared.CREATE + RecordSchema.shared.STATEMENTS {
                sql.exec(sql: statement, args: [])
            }
            RecordTables.shared.openCheck(sql: sql, deviceId: deviceId)
            RecordTables.shared.seedIfEmpty(sql: sql, nowMillis: nowMs)
            try sql.rethrow()
        }
    }
}
