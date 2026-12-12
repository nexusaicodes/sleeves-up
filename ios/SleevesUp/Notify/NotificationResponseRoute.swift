import Foundation
import UserNotifications

/// What a response to one of the app's notifications asks for, decided from the strings it carries.
enum NotificationResponseRoute: Equatable {

    /// What a response to a habit's ring does.
    enum Kind: Equatable {
        /// A tap or Check In: the presence gate for the habit. It counts as a snooze, so no ring
        /// lands over the gate.
        case open
        /// Snooze.
        case snooze
        /// Skip today.
        case skip
    }

    /// The session reminder or its Check Out action.
    case checkOut
    /// A habit's ring, for the day `dateKey` names (nil on a ring planned before the ladder).
    case habit(uuid: String, dateKey: String?, Kind)

    /// The response's meaning, or nil when it asks for nothing: the session reminder's Dismiss, or
    /// a dismissal (no category asks for one, and a Clear is a ring left alone). A Snooze or Skip today on a ring carrying no
    /// day records nothing: it cannot say which day it was for, so recording it
    /// could move or end today's ladder. Its tap or Check In still opens the gate.
    static func route(category: String, action: String, habitUuid: String?, dateKey: String?) -> NotificationResponseRoute? {
        switch category {
        case NotificationKinds.sessionReminder
            where action == NotificationKinds.checkOutAction || action == UNNotificationDefaultActionIdentifier:
            return .checkOut
        case NotificationKinds.habitReminder:
            guard let habitUuid else { return nil }
            let kind: Kind
            switch action {
            case UNNotificationDefaultActionIdentifier, NotificationKinds.checkInAction:
                return .habit(uuid: habitUuid, dateKey: dateKey, .open)
            case NotificationKinds.snoozeAction:
                kind = .snooze
            case NotificationKinds.skipTodayAction:
                kind = .skip
            default:
                return nil
            }
            guard let dateKey else { return nil }
            return .habit(uuid: habitUuid, dateKey: dateKey, kind)
        default:
            return nil
        }
    }
}
