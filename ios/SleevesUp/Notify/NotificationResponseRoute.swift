import Foundation
import UserNotifications

/// What a response to one of the app's notifications asks for, decided from the strings it carries.
enum NotificationResponseRoute: Equatable {

    /// What a response to a habit's ring does.
    enum Kind: Equatable {
        /// A tap or Check In: the presence gate for the habit. The ladder reads it as a
        /// snooze, so no ring lands over the gate.
        case open
        /// Snooze.
        case snooze
        /// Skip today.
        case skip
    }

    /// The session reminder or its Check Out action.
    case checkOut
    /// A habit's ring, named by the record's key for it.
    case habit(id: String, day: String, step: Int, Kind)

    /// The response's meaning, or nil when it asks for nothing: the session reminder's Dismiss, a
    /// dismissal (no category asks for one, and a Clear is a ring left alone), or a ring that does not
    /// say which it was.
    static func route(
        category: String, action: String, habitId: String?, day: String?, step: Int?
    ) -> NotificationResponseRoute? {
        switch category {
        case NotificationKinds.sessionReminder
            where action == NotificationKinds.checkOutAction || action == UNNotificationDefaultActionIdentifier:
            return .checkOut
        case NotificationKinds.habitReminder:
            guard let habitId, let day, let step else { return nil }
            switch action {
            case UNNotificationDefaultActionIdentifier, NotificationKinds.checkInAction:
                return .habit(id: habitId, day: day, step: step, .open)
            case NotificationKinds.snoozeAction:
                return .habit(id: habitId, day: day, step: step, .snooze)
            case NotificationKinds.skipTodayAction:
                return .habit(id: habitId, day: day, step: step, .skip)
            default:
                return nil
            }
        default:
            return nil
        }
    }
}
