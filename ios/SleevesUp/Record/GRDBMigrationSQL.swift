import Foundation
import GRDB
import Shared

/// The shared record migration's SQL seam (`MigrationSql`) over one GRDB connection, so iOS runs the
/// very statements Android runs: the tables of `RecordTables`, the triggers of `RecordSchema`, and
/// `RecordMigration`'s copy of the record before them.
///
/// Kotlin cannot carry a Swift error across, so the first failure is held, every later statement does
/// nothing, and the caller ends with `rethrow()`, which rolls the whole transaction back.
///
/// Values cross as Kotlin expects them: integers boxed as `KotlinLong`, text as `String`, and SQL
/// `NULL` as `NSNull`, which Kotlin/Native reads as `null` inside a list.
final class GRDBMigrationSQL: NSObject, MigrationSql {

    private let db: Database
    private var failure: Error?

    init(_ db: Database) {
        self.db = db
    }

    func exec(sql: String, args: [Any]) {
        guard failure == nil else { return }
        do {
            try db.execute(sql: sql, arguments: StatementArguments(args.map(Self.value)))
        } catch {
            failure = error
        }
    }

    func query(sql: String) -> [[Any]] {
        guard failure == nil else { return [] }
        do {
            return try Row.fetchAll(db, sql: sql).map { row in row.databaseValues.map(Self.boxed) }
        } catch {
            failure = error
            return []
        }
    }

    /// Throws the first failure met, if any.
    func rethrow() throws {
        if let failure { throw failure }
    }

    private static func boxed(_ value: DatabaseValue) -> Any {
        switch value.storage {
        case .null: return NSNull()
        case let .int64(int): return KotlinLong(value: int)
        case let .double(double): return KotlinDouble(value: double)
        case let .string(string): return string
        case let .blob(data): return data
        }
    }

    private static func value(_ arg: Any) -> (any DatabaseValueConvertible)? {
        switch arg {
        case is NSNull: nil
        case let string as String: string
        case let number as NSNumber: number.int64Value
        default: String(describing: arg)
        }
    }
}
