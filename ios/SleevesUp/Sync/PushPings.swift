import UIKit

/// The server's pings, on iPhones only: a background push with no content that asks for a sync round.
/// The registration is asked for once a launch, by the first round that synced, and sent to the server
/// whenever iOS answers with a token. Nothing depends on a ping arriving.
@MainActor
enum PushPings {

    /// Asks iOS for this device's push token; tests pass their own.
    static var register: () -> Void = { UIApplication.shared.registerForRemoteNotifications() }

    /// Asked since the app opened, or since sync last went off.
    private static var asked = false

    static func roundEnded(_ outcome: SyncRunner.Outcome) {
        if outcome == .off || outcome == .signedOut { asked = false }
        guard outcome == .synced, !asked else { return }
        asked = true
        register()
    }

    static func received(deviceToken: Data) async {
        await received(deviceToken: deviceToken, sync: AppSync.sharedOnDisk())
    }

    static func received(deviceToken: Data, sync: AppSync?) async {
        guard let sync, sync.device.token != nil else { return }
        // A failed registration is sent again at the next launch.
        _ = await sync.api.registerPush(token: deviceToken.map { String(format: "%02x", $0) }.joined())
    }

    static func ping() async -> UIBackgroundFetchResult { await ping(AppSync.sharedOnDisk()) }

    static func ping(_ sync: AppSync?) async -> UIBackgroundFetchResult {
        guard let sync else { return .noData }
        switch await sync.runner.sync() {
        case .synced: return .newData
        case .stopped, .failed: return .failed
        case .off, .signedOut: return .noData
        }
    }
}
