import Foundation
import Shared
import UserNotifications

/// What a response to one of the app's notifications asks for, decided from the strings it carries.
enum ReminderResponse: Equatable {

    /// What a response to a habit's ring does.
    enum Kind: Equatable {
        /// A tap or Check In: the presence gate for the habit. It counts as a snooze, so no ring
        /// lands over the gate.
        case open
        /// Snooze, or an explicit Clear.
        case snooze
        /// Skip today.
        case skip
    }

    /// The session reminder or its Check Out action.
    case checkOut
    /// A habit's ring, for the day `dateKey` names (nil on a ring planned before the ladder).
    case habit(uuid: String, dateKey: String?, Kind)

    /// The response's meaning, or nil when it asks for nothing. A Snooze, Skip today or Clear on a
    /// ring carrying no day records nothing: it cannot say which day it was for, so recording it
    /// could move or end today's ladder. Its tap or Check In still opens the gate.
    static func route(category: String, action: String, habitUuid: String?, dateKey: String?) -> ReminderResponse? {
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
            case NotificationKinds.snoozeAction, UNNotificationDismissActionIdentifier:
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

/// Records a habit reminder's answer, from a background launch as well as a running app. It does
/// everything a background refresh does, since any app code that runs closes a forgotten session
/// (iOS rule 2): the session refresh, the answer and the replan, the widget's redraw, then the next
/// refresh asked for at the new plan's cut, which a snooze moves. It never throws: an answer that
/// cannot be written (before the first unlock after a restart) leaves the planned ladder ringing.
@MainActor
enum ReminderResponses {
    static func record(_ response: NudgeResponse, habitUuid: String, ringDateKey: String) {
        _ = try? BackgroundRefresh.refresh(responding: (response, habitUuid, ringDateKey))
        BackgroundRefresh.schedule()
    }
}
