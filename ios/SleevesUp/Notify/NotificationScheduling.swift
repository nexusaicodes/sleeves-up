import UserNotifications

/// The part of `UNUserNotificationCenter` the app schedules through, so the reminder plans can be
/// tested against a fake.
protocol NotificationScheduling: AnyObject {
    func add(_ request: UNNotificationRequest)
    func removePending(_ identifiers: [String])
    /// Takes notifications already shown out of Notification Center.
    func removeDelivered(_ identifiers: [String])
}

extension UNUserNotificationCenter: NotificationScheduling {
    func add(_ request: UNNotificationRequest) {
        add(request, withCompletionHandler: nil)
    }

    func removePending(_ identifiers: [String]) {
        removePendingNotificationRequests(withIdentifiers: identifiers)
    }

    func removeDelivered(_ identifiers: [String]) {
        removeDeliveredNotifications(withIdentifiers: identifiers)
    }
}

/// The notification categories and actions the app registers once at launch. Every identifier and
/// `userInfo` key here is frozen: a delivered notification carries them across an update, and the
/// response that comes back is routed by them (`NotificationResponseRoute.route`).
enum NotificationKinds {
    /// The session reminder, with its Dismiss and Check Out actions.
    static let sessionReminder = "SESSION_REMINDER"
    /// The session reminder's Dismiss: answered in the background, it takes the reminder away and
    /// asks for nothing more.
    static let dismissAction = "DISMISS"
    /// The session reminder's action, which opens the app on the presence gate for a check-out.
    static let checkOutAction = "CHECK_OUT"
    /// A habit's reminder: one ring of its day's ladder (iOS rule 7), whose tap or Check In opens
    /// the presence gate for a check-in to that habit, and whose Snooze and Skip today are
    /// answered in the background.
    static let habitReminder = "HABIT_REMINDER"
    /// The habit reminder's `userInfo` key holding the habit's id.
    static let habitIdKey = "habitUuid"
    /// The habit reminder's `userInfo` key holding the `yyyy-MM-dd` day its ring belongs to, so an
    /// answer given after midnight is not taken for today's.
    static let dateKeyKey = "dateKey"
    /// The habit reminder's `userInfo` key holding its ring's step of the day.
    static let stepKey = "step"
    /// Opens the presence gate for the habit, as a tap does; it counts as a snooze.
    static let checkInAction = "CHECK_IN"
    /// Rings again one snooze length later; answered without opening the app.
    static let snoozeAction = "SNOOZE"
    /// Silences the habit until tomorrow's first ring, on every device of the account.
    static let skipTodayAction = "SKIP_TODAY"

    /// Clears every pending and delivered notification, for a record whose ids they no longer name.
    static func removeAll(on center: UNUserNotificationCenter = .current()) {
        center.removeAllPendingNotificationRequests()
        center.removeAllDeliveredNotifications()
    }

    static func register(on center: UNUserNotificationCenter = .current()) {
        center.setNotificationCategories(categories())
    }

    /// The categories `register` sets, each with its actions in the order they are shown.
    static func categories() -> Set<UNNotificationCategory> {
        let sessionActions = [
            UNNotificationAction(identifier: dismissAction, title: String(app: "Dismiss"), options: []),
            UNNotificationAction(identifier: checkOutAction, title: String(app: "Check Out"), options: [.foreground]),
        ]
        // Snooze and Skip today write only the ring's answer, so neither asks for an unlock, and
        // neither is destructive: skipping a day is a choice the app does not grade.
        let habitActions = [
            UNNotificationAction(identifier: checkInAction, title: String(app: "Check In"), options: [.foreground]),
            UNNotificationAction(identifier: snoozeAction, title: String(app: "Snooze"), options: []),
            UNNotificationAction(identifier: skipTodayAction, title: String(app: "Skip today"), options: []),
        ]
        return [
            UNNotificationCategory(identifier: sessionReminder, actions: sessionActions, intentIdentifiers: []),
            // No `customDismissAction`: a Clear runs no code, so the ladder reads it as a ring left
            // alone and keeps backing off.
            UNNotificationCategory(identifier: habitReminder, actions: habitActions, intentIdentifiers: []),
        ]
    }
}
