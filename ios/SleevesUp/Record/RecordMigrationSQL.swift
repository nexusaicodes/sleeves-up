import Foundation
import GRDB
import Shared

/// The shared record migration's SQL seam (`MigrationSql` in `:shared`) over one GRDB connection, so
/// iOS runs the very statements Android runs and `RecordMigrationTest` proves on the JVM: the tables
/// of `RecordTables`, the triggers of `RecordSchema`, and `RecordMigration`'s copy from the v3 record.
///
/// Values cross as Kotlin expects them: integers boxed as `KotlinLong`, text as `String`, and SQL
/// `NULL` as `NSNull`, which Kotlin/Native reads as `null` inside a list.
///
/// Not compiled on this branch: written beside the Android port, to be built and run on a Mac.
final class GRDBMigrationSQL: NSObject, MigrationSql {
    private let db: Database

    init(_ db: Database) {
        self.db = db
    }

    func exec(sql: String, args: [Any]) {
        // A statement the migration sends is the migration's own: a failure aborts it, and GRDB rolls
        // the whole migration back, as Room does.
        try! db.execute(sql: sql, arguments: StatementArguments(args.map(Self.value)))
    }

    func query(sql: String) -> [[Any]] {
        let rows = try! Row.fetchAll(db, sql: sql)
        return rows.map { row in
            (0..<row.count).map { index -> Any in
                switch row[index] as DatabaseValue? {
                case let value? where value.isNull: return NSNull()
                case let value?:
                    switch value.storage {
                    case .int64(let int): return KotlinLong(value: int)
                    case .double(let double): return KotlinDouble(value: double)
                    case .string(let string): return string
                    case .blob(let data): return data
                    case .null: return NSNull()
                    }
                case nil: return NSNull()
                }
            }
        }
    }

    private static func value(_ arg: Any) -> DatabaseValueConvertible? {
        switch arg {
        case is NSNull: return nil
        case let string as String: return string
        case let number as KotlinLong: return number.int64Value
        case let number as KotlinInt: return Int64(number.int32Value)
        case let number as NSNumber: return number.int64Value
        default: return String(describing: arg)
        }
    }
}

/// What the migration reads outside the database on iOS: the reminder minute and snooze length from
/// `ReminderSettings`, the open session's zone from `SessionZones`, and where the selection goes.
struct IOSMigrationLegacy {
    let reminders: ReminderSettings
    let zones: SessionZones
    let defaults: UserDefaults

    /// The `settings` key the selected habit's new id is kept under, as Android's `SettingsStore`.
    static let selectedHabitKey = "selected_habit_id"
}

final class IOSMigrationLegacyBridge: NSObject, RecordMigrationLegacy {
    private let legacy: IOSMigrationLegacy

    init(_ legacy: IOSMigrationLegacy) {
        self.legacy = legacy
    }

    func reminderMinute(oldHabitUuid: String) -> KotlinInt? {
        KotlinInt(value: Int32(legacy.reminders.minute(oldHabitUuid)))
    }

    func snoozeMinutes(oldHabitUuid: String) -> KotlinInt? {
        KotlinInt(value: Int32(legacy.reminders.snoozeMinutes(oldHabitUuid)))
    }

    func openSessionZone(oldSessionId: Int64) -> String? {
        legacy.zones.zone(of: oldSessionId)?.identifier
    }

    var deviceZone: String { TimeZone.current.identifier }

    func saveSelection(habitId: String?) {
        legacy.defaults.set(habitId, forKey: IOSMigrationLegacy.selectedHabitKey)
    }
}

extension RecordDatabase {
    /// `v4`: the v3 record into the record of schema 3, by the shared migration. Registered after
    /// `v3` once the stores read the new tables (see the PR's iOS inventory).
    static func registerRecordMigration(_ migrator: inout DatabaseMigrator, legacy: IOSMigrationLegacy) {
        migrator.registerMigration("v4") { db in
            let sql = GRDBMigrationSQL(db)
            RecordMigration(legacy: IOSMigrationLegacyBridge(legacy), nowMillis: { KotlinLong(value: Clock.nowMs(Date())) })
                .migrate(sql: sql)
        }
    }

    /// Every open of the record of schema 3, as Android's: foreign keys on, the triggers, another
    /// install's sync position dropped with the outbox, and the seed habit on a record with none.
    static func openRecord(_ db: Database, deviceId: String, nowMs: Int64) throws {
        try db.execute(sql: "PRAGMA foreign_keys = ON")
        let sql = GRDBMigrationSQL(db)
        for statement in RecordSchema.shared.STATEMENTS { sql.exec(sql: statement, args: []) }
        RecordTables.shared.openCheck(sql: sql, deviceId: deviceId)
        RecordTables.shared.seedIfEmpty(sql: sql, nowMillis: nowMs)
    }
}
