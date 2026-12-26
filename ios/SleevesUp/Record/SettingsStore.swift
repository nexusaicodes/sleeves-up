import Foundation
import Observation

/// The `settings` store, backed up with the record: the habit last chosen, a hint from which what is
/// shown is derived (`HabitRules.effectiveSelection`), and the habits whose reminders are off on this
/// device (iOS rule 1). Off is a choice of this device, as Android's channel is, so it never syncs,
/// and a habit with its reminders off still holds its minute.
///
/// Both keys name habits, so both follow a habit whose id changes (`habitMoved`). An id naming no
/// habit is ignored. Observable through `revision`, so a change replans the reminders.
@MainActor
@Observable
final class SettingsStore {

    nonisolated static let selectedHabitKey = "selected_habit_id"
    nonisolated static let remindersOffKey = "reminders_off_habit_ids"

    /// Bumped when a habit's reminders are turned on or off.
    private(set) var revision = 0

    @ObservationIgnored private let defaults: UserDefaults

    init(defaults: UserDefaults = SettingsStore.groupDefaults()) {
        self.defaults = defaults
    }

    /// The app group's suite, in the same container as the record.
    nonisolated static func groupDefaults() -> UserDefaults {
        UserDefaults(suiteName: RecordLocation.appGroup) ?? .standard
    }

    var selectedHabitId: String? {
        get { defaults.string(forKey: Self.selectedHabitKey) }
        set { defaults.set(newValue, forKey: Self.selectedHabitKey) }
    }

    /// On unless turned off: the user who has not formed the habit is the one who never goes looking.
    func remindersOn(_ habitId: String) -> Bool { !off.contains(habitId) }

    func setRemindersOn(_ on: Bool, for habitId: String) {
        guard on != remindersOn(habitId) else { return }
        store(on ? off.subtracting([habitId]) : off.union([habitId]))
        revision += 1
    }

    /// The habit `oldId` has the id `newId` from here on, as joining an account gives an unused habit
    /// its account habit's.
    func habitMoved(from oldId: String, to newId: String) {
        if selectedHabitId == oldId { selectedHabitId = newId }
        if off.contains(oldId) {
            store(off.subtracting([oldId]).union([newId]))
            revision += 1
        }
    }

    private var off: Set<String> { Set(defaults.stringArray(forKey: Self.remindersOffKey) ?? []) }

    private func store(_ ids: Set<String>) { defaults.set(ids.sorted(), forKey: Self.remindersOffKey) }
}
