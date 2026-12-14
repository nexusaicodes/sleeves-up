import Foundation
import GRDB
import XCTest
@testable import SleevesUp

/// The iOS record against the schema Android's Room exported for its current version: the same
/// tables, columns, types, nullability, defaults, primary keys and indexes, so the SQL both apps
/// write describes one record. `habits.channel_id`, a notification channel iOS has no counterpart
/// for, is the one column Android has alone. Sync's own `sync.sqlite` is held to Android's `sync.db`
/// the same way. Read from the repository through this file's path, so it runs on a simulator only.
final class RecordSchemaParityTests: XCTestCase {

    private static let androidOnlyColumns: Set<String> = ["habits.channel_id"]

    private struct Column: Equatable, CustomStringConvertible {
        let name: String
        let type: String
        let notNull: Bool
        let defaultValue: String?
        let primaryKey: Bool
        var description: String { "\(name) \(type) notNull=\(notNull) default=\(defaultValue ?? "-") pk=\(primaryKey)" }
    }

    private struct Index: Equatable, CustomStringConvertible {
        let name: String
        let unique: Bool
        let columns: [String]
        var description: String { "\(name) unique=\(unique) \(columns)" }
    }

    func testTheRecordMatchesAndroidsExportedSchema() throws {
        try assertMatches(
            try RecordDatabase.openInMemory(nowMs: 0), android: "com.checkin.app.data.local.AppDatabase",
            androidOnly: Self.androidOnlyColumns
        )
    }

    /// `sync.sqlite` holds Android's `sync.db` tables column for column, so both apps keep the
    /// server's copy of the record alike.
    func testTheSyncStoreMatchesAndroidsExportedSchema() throws {
        let database = try DatabaseQueue()
        try SyncStore.migrator.migrate(database)
        try assertMatches(database, android: "com.checkin.app.sync.SyncDatabase", androidOnly: [])
    }

    private func assertMatches(_ database: DatabaseQueue, android name: String, androidOnly: Set<String>) throws {
        let android = try Self.androidSchema(name)
        try database.read { db in
            for (table, expected) in android.columns {
                let actual = try Row.fetchAll(db, sql: "PRAGMA table_info(\(table))").map { row in
                    Column(
                        name: row["name"], type: row["type"], notNull: row["notnull"] == 1,
                        defaultValue: row["dflt_value"], primaryKey: row["pk"] != 0
                    )
                }
                let shared = expected.filter { !androidOnly.contains("\(table).\($0.name)") }
                XCTAssertEqual(actual.sorted { $0.name < $1.name }, shared.sorted { $0.name < $1.name }, table)
            }
            for (table, expected) in android.indexes {
                let actual = try Row.fetchAll(db, sql: "PRAGMA index_list(\(table))")
                    .filter { ($0["origin"] as String) == "c" }
                    .map { row in
                        let name: String = row["name"]
                        let columns = try String.fetchAll(db, sql: "SELECT name FROM pragma_index_info(?)", arguments: [name])
                        return Index(name: name, unique: row["unique"] == 1, columns: columns)
                    }
                XCTAssertEqual(actual.sorted { $0.name < $1.name }, expected.sorted { $0.name < $1.name }, table)
            }
        }
    }

    /// The columns and indexes of each table in Android's exported schema, at its highest version.
    private static func androidSchema(_ name: String) throws -> (columns: [String: [Column]], indexes: [String: [Index]]) {
        let folder = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("../android/schemas/\(name)").standardized
        let versions = try FileManager.default.contentsOfDirectory(atPath: folder.path)
            .compactMap { Int($0.replacingOccurrences(of: ".json", with: "")) }
        let latest = try XCTUnwrap(versions.max())
        let json = try JSONSerialization.jsonObject(with: Data(contentsOf: folder.appendingPathComponent("\(latest).json")))
        let entities = try XCTUnwrap(((json as? [String: Any])?["database"] as? [String: Any])?["entities"] as? [[String: Any]])
        var columns: [String: [Column]] = [:]
        var indexes: [String: [Index]] = [:]
        for entity in entities {
            let table = try XCTUnwrap(entity["tableName"] as? String)
            let primaryKey = (entity["primaryKey"] as? [String: Any])?["columnNames"] as? [String] ?? []
            let fields = try XCTUnwrap(entity["fields"] as? [[String: Any]])
            columns[table] = try fields.map { field in
                let name = try XCTUnwrap(field["columnName"] as? String)
                return Column(
                    name: name,
                    type: try XCTUnwrap(field["affinity"] as? String),
                    notNull: field["notNull"] as? Bool ?? false,
                    defaultValue: field["defaultValue"] as? String,
                    primaryKey: primaryKey.contains(name)
                )
            }
            indexes[table] = try (entity["indices"] as? [[String: Any]] ?? []).map { index in
                Index(
                    name: try XCTUnwrap(index["name"] as? String),
                    unique: index["unique"] as? Bool ?? false,
                    columns: try XCTUnwrap(index["columnNames"] as? [String])
                )
            }
        }
        return (columns, indexes)
    }
}
