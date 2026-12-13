import Foundation
import Observation
import Shared

/// Each habit's reminder minute, snooze length and, on iOS only, whether its reminders are on (iOS
/// rule 1), keyed by the habit's uuid as Android's `reminder_prefs` are, so a rebuilt record never
/// hands one habit's setting to another. The minute is clamped to the day on read and write
/// (`NudgeSchedule.clampMinute`), which only a corrupt stored value meets, and a snooze length that
/// is not one of `NudgeConfig.SNOOZE_MINUTES` reads as the default. No two active habits share a minute (`NudgeSchedule.clashFor`); a habit with its
/// reminders off still holds its minute, so turning them back on never lands on another's.
/// Observable through `revision`, so a change replans the reminders like any other input.
@Observable
final class ReminderSettings {

    /// Bumped on every write.
    private(set) var revision = 0

    @ObservationIgnored private let defaults: UserDefaults

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
    }

    func minute(_ habitUuid: String) -> Int {
        let stored = defaults.object(forKey: minuteKey(habitUuid)) as? Int
        return Int(NudgeSchedule.shared.clampMinute(minute: Int32(stored ?? Int(NudgeSchedule.shared.DEFAULT_MINUTE))))
    }

    func setMinute(_ minute: Int, for habitUuid: String) {
        defaults.set(Int(NudgeSchedule.shared.clampMinute(minute: Int32(minute))), forKey: minuteKey(habitUuid))
        revision += 1
    }

    /// The habit's snooze length in minutes: how long after a Snooze, a tap or the day's first ring
    /// it rings again; a ring left alone doubles the wait, up to an hour. Ten until one is chosen.
    func snoozeMinutes(_ habitUuid: String) -> Int {
        let stored = defaults.object(forKey: snoozeKey(habitUuid)) as? Int ?? 0
        return Int(NudgeConfig.shared.snoozeMinutes(stored: Int32(clamping: stored)))
    }

    func setSnoozeMinutes(_ minutes: Int, for habitUuid: String) {
        defaults.set(Int(NudgeConfig.shared.snoozeMinutes(stored: Int32(clamping: minutes))), forKey: snoozeKey(habitUuid))
        revision += 1
    }

    /// On unless turned off: the user who has not formed the habit is the one who never goes looking.
    func isOn(_ habitUuid: String) -> Bool {
        defaults.object(forKey: onKey(habitUuid)) as? Bool ?? true
    }

    func setOn(_ on: Bool, for habitUuid: String) {
        defaults.set(on, forKey: onKey(habitUuid))
        revision += 1
    }

    /// The uuid of the first habit in `habitUuids` (the active habits, reminders off included) other
    /// than `excluding` already holding `minute`, or nil when the minute is free.
    func clash(minute: Int, among habitUuids: [String], excluding: String?) -> String? {
        NudgeSchedule.shared.clashFor(minute: Int32(minute), slots: slots(habitUuids), forUuid: excluding)?.habitUuid
    }

    /// The nearest minute to `preferred` that no habit in `habitUuids` other than `excluding` holds.
    func freeMinute(
        near preferred: Int = Int(NudgeSchedule.shared.DEFAULT_MINUTE), among habitUuids: [String], excluding: String? = nil
    ) -> Int {
        Int(NudgeSchedule.shared.freeMinute(preferred: Int32(preferred), slots: slots(habitUuids), forUuid: excluding))
    }

    /// Moves every habit sharing a minute with an older one to the nearest free minute
    /// (`NudgeSchedule.clashMoves`); the oldest keeps its minute and a habit holding one alone never
    /// moves. True when anything moved. On the main actor, so it is serialised with the editors' saves.
    @MainActor
    @discardableResult
    func resolveClashes(activeInCreationOrder habitUuids: [String]) -> Bool {
        let moves = NudgeSchedule.shared.clashMoves(slots: slots(habitUuids))
        guard !moves.isEmpty else { return false }
        for move in moves {
            defaults.set(Int(move.minute), forKey: minuteKey(move.habitUuid))
        }
        revision += 1
        return true
    }

    private func slots(_ habitUuids: [String]) -> [ReminderSlot] {
        habitUuids.map { ReminderSlot(habitUuid: $0, minute: Int32(minute($0))) }
    }

    private func minuteKey(_ uuid: String) -> String { "reminder_minute_\(uuid)" }
    private func onKey(_ uuid: String) -> String { "reminder_on_\(uuid)" }
    private func snoozeKey(_ uuid: String) -> String { "snooze_minutes_\(uuid)" }
}
