import GRDB
import Shared
import XCTest
@testable import SleevesUp

/// The record of an earlier build carried into schema 3 through GRDB: every habit and session arrives,
/// each habit with the reminder minute and snooze length iOS kept outside the record, the selection and
/// the switched-off reminders follow their habit's new id, and a session still open keeps the zone it
/// was checked in under.
@MainActor
final class RecordMigrationTests: XCTestCase {

    // 2026-06-15 09:00 UTC.
    private let start: Int64 = 1_781_514_000_000
    private let hour: Int64 = 3_600_000

    private func defaults(_ name: String) -> UserDefaults {
        let defaults = UserDefaults(suiteName: "RecordMigrationTests-\(name)")!
        defaults.removePersistentDomain(forName: "RecordMigrationTests-\(name)")
        return defaults
    }

    func testARecordFromBeforeSchema3ArrivesWhole() throws {
        let old = defaults("old")
        let settings = defaults("settings")
        let database = try DatabaseQueue()
        let legacy = LegacyRecord(old: old, settings: settings)
        try RecordDatabase.migrator(legacy: legacy, nowMs: 0).migrate(database, upTo: "v3")
        try database.write { db in
            try db.execute(
                sql: """
                    INSERT INTO habits (id, uuid, name, archived, created_at)
                    VALUES (1, 'gym', 'Gym', 0, 1), (2, 'reading', 'Reading', 0, 5)
                    """
            )
            try db.execute(
                sql: """
                    INSERT INTO sessions (id, uuid, habit_id, started_at, stopped_at, duration, date_key, closed_by)
                    VALUES (1, 'a', 1, ?, ?, ?, '2026-06-15', 'in_app')
                    """,
                arguments: [start, start + hour, hour]
            )
            try db.execute(
                sql: "INSERT INTO sessions (id, uuid, habit_id, started_at, date_key) VALUES (2, 'b', 2, ?, '2026-06-15')",
                arguments: [start + 2 * hour]
            )
            try db.execute(sql: "INSERT INTO app_state (id, selected_habit_id) VALUES (0, 2)")
        }
        old.set(7 * 60, forKey: "reminder_minute_gym")
        old.set(20, forKey: "snooze_minutes_gym")
        old.set(false, forKey: "reminder_on_reading")
        old.set(Int64(2), forKey: "open_session_id")
        old.set("Asia/Kolkata", forKey: "open_session_zone")

        try RecordDatabase.prepare(database, deviceId: "device", legacy: legacy, nowMs: start + 3 * hour)

        let (habits, sessions) = try database.read { db in (try Habits.all(db), try Sessions.all(db)) }
        XCTAssertEqual(habits.map(\.name), ["Gym", "Reading"])
        XCTAssertEqual(habits[0].reminderMinute, 7 * 60)
        XCTAssertEqual(habits[0].snoozeMinutes, 20)
        XCTAssertEqual(sessions.map(\.habitId), habits.map(\.id))
        XCTAssertEqual(sessions[0].stoppedAt, start + hour)
        XCTAssertEqual(sessions[0].closedBy, .inApp)
        XCTAssertNil(sessions[1].stoppedAt)
        XCTAssertEqual(sessions[1].timeZone, "Asia/Kolkata")

        let store = SettingsStore(defaults: settings)
        XCTAssertEqual(store.selectedHabitId, habits[1].id)
        XCTAssertTrue(store.remindersOn(habits[0].id))
        XCTAssertFalse(store.remindersOn(habits[1].id))
        XCTAssertNil(old.object(forKey: "reminder_minute_gym"), "the keys the record took over are gone")
    }

    /// A restored backup carries another install's place in the account's log: it is dropped at open.
    func testAnotherInstallsSyncPositionGoesAtOpen() throws {
        let database = try DatabaseQueue()
        let id = Uuid7.shared.at(ms: 1)
        try RecordDatabase.prepare(database, deviceId: id, legacy: .none, nowMs: 0)
        try database.write { db in
            try db.execute(
                sql: "INSERT INTO sync_position (device_id, applied_seq, anchor_seq, anchor_id) VALUES (?, 0, 0, ?)",
                arguments: [id, id]
            )
        }
        try RecordDatabase.prepare(database, deviceId: id, legacy: .none, nowMs: 0)
        XCTAssertEqual(try database.read { try Int.fetchOne($0, sql: "SELECT COUNT(*) FROM sync_position") }, 1)

        try RecordDatabase.prepare(database, deviceId: Uuid7.shared.at(ms: 2), legacy: .none, nowMs: 0)
        XCTAssertEqual(try database.read { try Int.fetchOne($0, sql: "SELECT COUNT(*) FROM sync_position") }, 0)
    }
}
