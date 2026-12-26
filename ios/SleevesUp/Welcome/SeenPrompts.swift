import Foundation
import Observation

/// The one-time prompts already shown: the welcome tour, the launch-time notification ask and the
/// widget page. None is a fact about the record. They live in the `onboarding` file, excluded from
/// backup, since a restore carries no permission grants: a restored "asked" would leave every
/// notification silent. Flags an earlier build kept in `UserDefaults` move there once.
@MainActor
@Observable
final class SeenPrompts {

    static let welcomeSeenKey = "welcome_seen"
    static let notificationsAskedKey = "notifications_asked"
    static let widgetPageSeenKey = "widget_page_seen"

    static let name = "onboarding"

    private let file: InstallFile

    private(set) var welcomeSeen: Bool
    private(set) var notificationsAsked: Bool
    private(set) var widgetPageSeen: Bool

    init(
        file: InstallFile = (try? .named(SeenPrompts.name)) ?? .inMemory(), legacy: UserDefaults = .standard
    ) {
        for key in [Self.welcomeSeenKey, Self.notificationsAskedKey, Self.widgetPageSeenKey]
        where legacy.object(forKey: key) != nil {
            file.set(legacy.bool(forKey: key), for: key)
            legacy.removeObject(forKey: key)
        }
        self.file = file
        welcomeSeen = file.bool(Self.welcomeSeenKey)
        notificationsAsked = file.bool(Self.notificationsAskedKey)
        widgetPageSeen = file.bool(Self.widgetPageSeenKey)
    }

    /// Ends the tour. Only a finished tour leaves the notification ask owed, as the shared
    /// `FirstRun.asksNotificationsAfter` decides, and a skip marks it asked without asking. The widget
    /// page is not the tour's: it waits for the first check-out.
    func endWelcome(asksNotifications: Bool) {
        welcomeSeen = true
        file.set(true, for: Self.welcomeSeenKey)
        if !asksNotifications { markNotificationsAsked() }
    }

    func markNotificationsAsked() {
        notificationsAsked = true
        file.set(true, for: Self.notificationsAskedKey)
    }

    func markWidgetPageSeen() {
        widgetPageSeen = true
        file.set(true, for: Self.widgetPageSeenKey)
    }
}
