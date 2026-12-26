import UIKit

/// The server's ping to sync now (`docs/sync-api.md`, Pings): a background push with no content,
/// sent to an account's other devices when a batch arrives, so a check-in made elsewhere reaches
/// this device's planned reminders and widget before it is opened. Only with sync on: the device
/// asks for pings after a round that synced, and its token goes to the server once per process.
@MainActor
enum PushPings {

    /// The app's sync, while its scene has built one; a ping without it builds its own, whose rounds
    /// still queue behind the scene's (`SyncRounds.process`).
    static weak var live: AppSync?

    /// Asks iOS for the device token, which arrives at `AppDelegate`; tests ask nothing.
    static var register: () -> Void = { UIApplication.shared.registerForRemoteNotifications() }

    private static var asked = false
    private static var sent: String?

    /// After every round: one that synced asks iOS for this device's push token, once while sync
    /// stays on. Signing out drops the token on the server, so a round that finds sync off or signed
    /// out lets the next sign-in hand it over again.
    static func roundEnded(_ outcome: SyncRunner.Outcome) {
        if outcome == .off || outcome == .signedOut {
            asked = false
            sent = nil
        }
        guard outcome == .synced, !asked else { return }
        asked = true
        register()
    }

    /// Hands the server `deviceToken`, unless this process already has.
    static func received(deviceToken: Data) async {
        let hex = deviceToken.map { String(format: "%02x", $0) }.joined()
        guard hex != sent, let sync = live ?? background(), let token = sync.store.token else { return }
        if case .ok = await sync.api.registerPushToken(token: token, pushToken: hex) { sent = hex }
    }

    /// A ping: one round, through the app's sync or, launched in the background, one of its own whose
    /// merges replan reminders and redraw the widget as a background refresh does.
    static func ping() async -> UIBackgroundFetchResult {
        guard let sync = live ?? background() else { return .noData }
        switch await sync.runner.sync() {
        case .synced: return .newData
        case .unreachable: return .failed
        case .off, .signedOut, .updateNeeded: return .noData
        }
    }

    private static func background() -> AppSync? {
        guard let database = try? RecordDatabase.sharedOnDisk() else { return nil }
        return AppSync.open(
            database: database,
            sessions: SessionStore(database: database, reminders: SessionReminders(), activity: SessionActivity()),
            settings: ReminderSettings()
        ) { _ = try? BackgroundRefresh.refresh() }
    }
}
