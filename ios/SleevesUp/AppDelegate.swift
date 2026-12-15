import UIKit
import UserNotifications

/// Receives notification responses from launch on, which a SwiftUI scene cannot: the delegate must
/// be set before launch finishes, or a tap that launched the app is lost.
final class AppDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {

    @MainActor let taps = NotificationTaps()

    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        UNUserNotificationCenter.current().delegate = self
        // The Control Center control's tap is the home-screen widget's.
        DoorTaps.receive = { [taps] in taps.receive(.widget) }
        NotificationKinds.register()
        BackgroundRefresh.register()
        return true
    }

    /// Where the server pings this device to sync (`PushPings`).
    func application(_ application: UIApplication, didRegisterForRemoteNotificationsWithDeviceToken deviceToken: Data) {
        Task { @MainActor in await PushPings.received(deviceToken: deviceToken) }
    }

    /// No token, no pings: the device syncs when opened, as without them.
    func application(_ application: UIApplication, didFailToRegisterForRemoteNotificationsWithError error: Error) {}

    /// The server's ping, a background push with no content: one sync round before returning, since
    /// iOS may suspend the app the moment this does.
    func application(
        _ application: UIApplication, didReceiveRemoteNotification userInfo: [AnyHashable: Any]
    ) async -> UIBackgroundFetchResult {
        await PushPings.ping()
    }

    /// Returns only once the response is acted on: iOS may suspend a background launch the moment
    /// this returns, so a Snooze or Skip today is written and replanned first.
    nonisolated func userNotificationCenter(
        _ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse
    ) async {
        // The response is not Sendable, so its strings are read here, before crossing to the main actor.
        let content = response.notification.request.content
        let routed = NotificationResponseRoute.route(
            category: content.categoryIdentifier,
            action: response.actionIdentifier,
            habitUuid: content.userInfo[NotificationKinds.habitUuidKey] as? String,
            dateKey: content.userInfo[NotificationKinds.dateKeyKey] as? String
        )
        guard let routed else { return }
        await act(on: routed)
    }

    @MainActor
    private func act(on routed: NotificationResponseRoute) {
        switch routed {
        case .checkOut:
            taps.receive(.checkOut)
        case let .habit(uuid, dateKey, .open):
            taps.receive(.checkIn(habitUuid: uuid))
            if let dateKey { HabitReminderResponses.record(.snooze, habitUuid: uuid, ringDateKey: dateKey) }
        case let .habit(uuid, dateKey?, .snooze):
            HabitReminderResponses.record(.snooze, habitUuid: uuid, ringDateKey: dateKey)
        case let .habit(uuid, dateKey?, .skip):
            HabitReminderResponses.record(.skip, habitUuid: uuid, ringDateKey: dateKey)
        case .habit(_, nil, _):
            // `route` gives a Snooze or Skip today only with a day; nothing to record without one.
            break
        }
    }

    nonisolated func userNotificationCenter(
        _ center: UNUserNotificationCenter, openSettingsFor notification: UNNotification?
    ) {
        Task { @MainActor in taps.receive(.reminderSettings) }
    }

    /// A reminder that arrives while the app is open is still shown, as Android posts it regardless.
    nonisolated func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        completionHandler([.banner, .list, .sound])
    }
}
