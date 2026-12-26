import Foundation
import Shared

/// What the record's migration to schema 3 reads outside the database, as iOS kept it before: each
/// habit's reminder minute, snooze length and on/off switch, and the open session's zone, all in
/// `UserDefaults.standard`. The selection and the reminders turned off go to `settings` under the
/// habits' new ids, written from inside the migration: should it run again, it mints new ids, and the
/// stale ones name no habit.
final class LegacyRecord: NSObject, RecordMigrationLegacy {

    private static let minutePrefix = "reminder_minute_"
    private static let snoozePrefix = "snooze_minutes_"
    private static let onPrefix = "reminder_on_"
    private static let sessionKey = "open_session_id"
    private static let sessionZoneKey = "open_session_zone"

    private let old: UserDefaults
    private let settings: UserDefaults
    private var remindersOff: [String] = []

    init(old: UserDefaults = .standard, settings: UserDefaults = SettingsStore.groupDefaults()) {
        self.old = old
        self.settings = settings
    }

    var deviceZone: String { TimeZone.current.identifier }

    func reminderMinute(oldHabitUuid: String) -> KotlinInt? { int(Self.minutePrefix + oldHabitUuid) }

    func snoozeMinutes(oldHabitUuid: String) -> KotlinInt? { int(Self.snoozePrefix + oldHabitUuid) }

    func openSessionZone(oldSessionId: Int64) -> String? {
        guard old.object(forKey: Self.sessionKey) as? Int64 == oldSessionId else { return nil }
        return old.string(forKey: Self.sessionZoneKey)
    }

    func habitMoved(oldHabitUuid: String, newId: String) {
        if old.object(forKey: Self.onPrefix + oldHabitUuid) as? Bool == false { remindersOff.append(newId) }
    }

    func saveSelection(habitId: String?) {
        settings.set(habitId, forKey: SettingsStore.selectedHabitKey)
        settings.set(remindersOff.sorted(), forKey: SettingsStore.remindersOffKey)
        remindersOff = []
    }

    /// Removes the keys the migrated record took over. Run once the migration has committed.
    func removeLeftovers() {
        for key in old.dictionaryRepresentation().keys
        where key == Self.sessionKey || key == Self.sessionZoneKey
            || [Self.minutePrefix, Self.snoozePrefix, Self.onPrefix].contains(where: key.hasPrefix) {
            old.removeObject(forKey: key)
        }
    }

    private func int(_ key: String) -> KotlinInt? {
        (old.object(forKey: key) as? Int).map { KotlinInt(value: Int32(clamping: $0)) }
    }
}

/// The databases beside the record that nothing reads any more: the reminder ledger and sync's own.
enum LegacyFiles {

    static let names = ["nudges.sqlite", "sync.sqlite"]

    /// Deletes them from `folder`. True when the reminder ledger was there: its pending and delivered
    /// notifications name habits by ids the record no longer holds.
    static func remove(from folder: URL, fileManager: FileManager = .default) -> Bool {
        let hadLedger = fileManager.fileExists(atPath: folder.appendingPathComponent(names[0]).path)
        for name in names {
            for suffix in [""] + RecordLocation.sidecarSuffixes {
                try? fileManager.removeItem(at: folder.appendingPathComponent(name + suffix))
            }
        }
        return hadLedger
    }
}
