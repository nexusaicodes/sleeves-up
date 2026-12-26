import GRDB
import Shared
import XCTest
@testable import SleevesUp

/// What every open of the record does: it creates what is missing, seeds one unnamed habit once, and
/// drops another install's sync position.
@MainActor
final class RecordDatabaseTests: XCTestCase {

    func testReopeningKeepsTheRecordAndSeedsOnce() throws {
        let database = try DatabaseQueue()
        try RecordDatabase.prepare(database, deviceId: "device", nowMs: 0)
        let seeded = try database.read(Habits.all)
        XCTAssertEqual(seeded.map(\.name), [nil])
        try database.write { db in try db.execute(sql: "UPDATE habits SET name = 'Gym'") }

        try RecordDatabase.prepare(database, deviceId: "device", nowMs: 5)
        let reopened = try database.read(Habits.all)
        XCTAssertEqual(reopened.map(\.id), seeded.map(\.id))
        XCTAssertEqual(reopened.map(\.name), ["Gym"])
    }

    /// A restored backup carries another install's place in the account's log: it is dropped at open.
    func testAnotherInstallsSyncPositionGoesAtOpen() throws {
        let database = try DatabaseQueue()
        let id = Uuid7.shared.at(ms: 1)
        try RecordDatabase.prepare(database, deviceId: id, nowMs: 0)
        try database.write { db in
            try db.execute(
                sql: "INSERT INTO sync_position (device_id, applied_seq, anchor_seq, anchor_id) VALUES (?, 0, 0, ?)",
                arguments: [id, id]
            )
        }
        try RecordDatabase.prepare(database, deviceId: id, nowMs: 0)
        XCTAssertEqual(try database.read { try Int.fetchOne($0, sql: "SELECT COUNT(*) FROM sync_position") }, 1)

        try RecordDatabase.prepare(database, deviceId: Uuid7.shared.at(ms: 2), nowMs: 0)
        XCTAssertEqual(try database.read { try Int.fetchOne($0, sql: "SELECT COUNT(*) FROM sync_position") }, 0)
    }
}
