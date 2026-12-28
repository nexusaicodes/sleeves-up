import Shared

/// The habit screens' copy, the Android app's strings in the app's language.
enum HabitText {

    static func name(_ habit: StoredHabit) -> String { habit.name ?? String(app: "Unnamed habit") }

    static func problem(_ problem: NameProblem) -> String {
        switch problem {
        case .blank: return String(app: "Give it a name")
        case .tooLong:
            let limit = Int(HabitRules.shared.MAX_NAME_LENGTH)
            return String(app: "Keep it to \(limit) characters")
        case .duplicate: return String(app: "You already have a habit with this name")
        default: return String(app: "That name can't be saved")
        }
    }

    static func archived(_ habit: StoredHabit) -> String {
        guard let name = habit.name else { return String(app: "Archived habit") }
        return String(app: "Archived \(name)")
    }

    static func archiveRefused(_ result: ArchiveResult, _ habit: StoredHabit) -> String? {
        switch result {
        case .running: return String(app: "Check out of \(name(habit)) before archiving it")
        default: return nil
        }
    }

    static func restored(_ habit: StoredHabit) -> String {
        guard let name = habit.name else { return String(app: "Restored habit") }
        return String(app: "Restored \(name)")
    }

    static func restoreRefused(_ habit: StoredHabit) -> String {
        String(app: "Another habit is already called \(name(habit))")
    }

    /// A habit restored onto a reminder minute another active habit took meanwhile: it comes back on
    /// the nearest free time, `minute`.
    static func restoredTimeMoved(_ habit: StoredHabit, minute: Int) -> String {
        let time = ReminderText.clock(minute)
        if let name = habit.name {
            return String(app: "Restored \(name), reminder now around \(time)")
        }
        return String(app: "Restored habit, reminder now around \(time)")
    }

    static func switchLocked(_ running: StoredHabit?) -> String {
        guard let running else { return String(app: "Check out to switch or manage habits") }
        return String(app: "Check out of \(name(running)) to switch or manage habits")
    }

    static var saveFailed: String { String(app: "Failed to save, please try again.") }
}
