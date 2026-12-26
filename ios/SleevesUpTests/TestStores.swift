import Foundation
import GRDB
import Shared
import XCTest
@testable import SleevesUp

/// The Keychain in memory.
final class MemorySecrets: SyncSecrets {
    private var values: [String: Data] = [:]
    func get(_ name: String) -> Data? { values[name] }
    func set(_ value: Data, for name: String) { values[name] = value }
    func remove(_ name: String) { values[name] = nil }
}

/// A clock a test moves, in UTC unless told otherwise.
@MainActor
final class TestClock {
    var nowMs: Int64
    var zone = TimeZone(identifier: "UTC")!

    init(_ nowMs: Int64) { self.nowMs = nowMs }

    var now: () -> Date { { [unowned self] in Clock.date(ms: self.nowMs) } }
    var zoneNow: () -> TimeZone { { [unowned self] in self.zone } }
}

extension RecordStores {

    /// A fresh record in memory, its one unnamed habit seeded at 0, with stores of its own.
    static func inMemory(
        now: @escaping () -> Date, file: InstallFile = .inMemory(), secrets: SyncSecrets = MemorySecrets()
    ) throws -> RecordStores {
        let name = "test-\(UUID().uuidString)"
        let settings = SettingsStore(defaults: UserDefaults(suiteName: name)!)
        let device = DeviceStore(file: file, secrets: secrets, nowMs: Clock.nowMs(now()))
        let database = try DatabaseQueue()
        try RecordDatabase.prepare(database, deviceId: device.deviceId, legacy: .none, nowMs: 0)
        return RecordStores(
            device: device, settings: settings, writer: RecordWriter(database: database, deviceId: device.deviceId, now: now)
        )
    }
}

extension LegacyRecord {
    /// An install that never had an earlier build.
    static var none: LegacyRecord {
        let empty = UserDefaults(suiteName: "test-legacy-\(UUID().uuidString)")!
        return LegacyRecord(old: empty, settings: empty)
    }
}

extension HabitStore {

    func id(_ name: String?) throws -> String {
        try XCTUnwrap((active + archived).first { $0.name == name }?.id, name ?? "the unnamed habit")
    }

    func rename(_ id: String, to name: String) throws -> Edit {
        guard let habit = (active + archived).first(where: { $0.id == id }) else {
            return try edit(id, name: name, minute: 600, snoozeMinutes: 10)
        }
        return try edit(id, name: name, minute: habit.reminderMinute, snoozeMinutes: habit.snoozeMinutes)
    }

    func setReminder(_ id: String, in stores: RecordStores, minute: Int? = nil, snoozeMinutes: Int? = nil) throws {
        let habit = try XCTUnwrap(active.first { $0.id == id })
        // Written past the name rule, so an unnamed habit can be given a time.
        let put = habit.with(
            reminderMinute: minute ?? habit.reminderMinute, snoozeMinutes: snoozeMinutes ?? habit.snoozeMinutes,
            updatedAt: habit.shared.updatedAt + 1
        )
        try stores.database.write { db in try put.put(db) }
        try reload()
    }
}

func assertSaved(_ edit: HabitStore.Edit, _ message: String = "", file: StaticString = #filePath, line: UInt = #line) {
    guard case .saved = edit else { return XCTFail("\(edit) \(message)", file: file, line: line) }
}
