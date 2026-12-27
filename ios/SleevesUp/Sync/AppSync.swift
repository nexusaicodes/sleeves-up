import Foundation
import Shared
import UIKit

/// Paid sync, wired over the record: one for the process, shared by the app, a server ping and a
/// background check-in, so one round runs at a time.
@MainActor
final class AppSync {
    let api: SyncAPI
    let device: DeviceStore
    let runner: SyncRunner
    let account: SyncAccount
    let sessions: SyncSessions
    let settler: PurchaseSettler
    let model: SyncModel

    /// Redraws what a round changed: the background refresh until the app's screens take over.
    var onApplied: () -> Void {
        get { applied.run }
        set { applied.run = newValue }
    }

    @MainActor
    private final class Hook {
        var run: () -> Void = { recorded("BackgroundRefresh.refresh") { try BackgroundRefresh.refresh() } }
    }

    private let applied: Hook

    /// The sync server, from `SYNC_BASE_URL` at build time; nil in a build that names none over https.
    static var baseURL: URL? {
        guard let value = Bundle.main.object(forInfoDictionaryKey: "SyncBaseURL") as? String,
              !value.isEmpty, let url = URL(string: value), url.scheme == "https"
        else { return nil }
        return url
    }

    init(
        transport: SyncTransport, rootURL: String, stores: RecordStores, purchases: SyncPurchases, refusals: SyncRefusals,
        deviceModel: String, now: @escaping () -> Date = Date.init, zone: @escaping () -> TimeZone = { .current },
        serverWait: Duration = .seconds(5), tick: @escaping () async -> Void = { try? await Task.sleep(for: .seconds(1)) },
        onRound: @escaping (SyncRunner.Outcome) -> Void = { _ in }
    ) {
        let hook = Hook()
        let onApplied: (LocalRecord.Applied) -> Void = { if $0.any { hook.run() } }
        let newId = { stores.writer.newId() }
        let api = SyncAPI(transport: transport, rootURL: rootURL, store: stores.device)
        let local = LocalRecord(writer: stores.writer, now: now)
        let runner = SyncRunner(
            api: api, store: stores.device, local: local, newId: newId, now: now, onApplied: onApplied, onRound: onRound
        )
        let account = SyncAccount(
            api: api, store: stores.device, local: local, runner: runner, settings: stores.settings, model: deviceModel,
            onApplied: onApplied
        )
        let settler = PurchaseSettler(api: api, store: stores.device, purchases: purchases)
        self.applied = hook
        self.api = api
        self.device = stores.device
        self.runner = runner
        self.account = account
        self.settler = settler
        sessions = SyncSessions(
            api: api, store: stores.device, local: local, runner: runner, refusals: refusals, newId: newId, now: now,
            zone: zone, serverWait: serverWait
        )
        model = SyncModel(
            account: account, store: stores.device, runner: runner, purchases: purchases, settler: settler,
            habitOwedName: { try stores.database.read(Habits.active).contains { $0.name == nil } }, tick: tick
        )
        stores.writer.onQueued = { [weak runner] in runner?.requestRound() }
    }

    private static var shared: AppSync?

    /// The process's one sync; nil when the build names no server or the record cannot be opened.
    static func sharedOnDisk() -> AppSync? {
        if let shared { return shared }
        guard let baseURL, let stores = recorded("AppSync.open", { try RecordStores.sharedOnDisk() }) else { return nil }
        let build = Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? ""
        let sync = AppSync(
            transport: HTTPSyncTransport(build: build, language: { AppLocale.current.identifier(.bcp47) }),
            rootURL: baseURL.absoluteString, stores: stores, purchases: StorePurchases(), refusals: SyncRefusals(),
            deviceModel: UIDevice.current.model, onRound: PushPings.roundEnded
        )
        shared = sync
        return sync
    }

    /// The app came to the front, when another device's check-in or check-out matters here.
    func cameToFront() {
        settler.settleSoon()
        Task {
            await account.readAtLaunch()
            runner.requestRound()
        }
    }
}
