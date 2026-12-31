import Foundation
import Shared
import UIKit

/// Paid sync, wired over the record: one for the process, shared by the app, a server ping and a
/// background check-in, so one round runs at a time.
@MainActor
final class AppSync {
    let device: DeviceStore
    let runner: SyncRunner
    /// The runner's rounds, as the screens observe them.
    let rounds: SyncRounds
    /// Whether sync is set up here, as Settings observes it.
    let setup: SyncSetup
    let account: SyncAccount
    let sessions: SyncSessions
    let settler: PurchaseSettler
    let model: SyncModel

    /// Redraws what a round changed: the background refresh until the app's screens take over.
    var onApplied: () -> Void {
        get { effects.redraw }
        set { effects.redraw = newValue }
    }

    @MainActor
    private final class Effects: @preconcurrency SyncEffects {
        var redraw: () -> Void = { recorded("BackgroundRefresh.refresh") { try BackgroundRefresh.refresh() } }
        private let settings: SettingsStore
        private let ended: (RoundOutcome) -> Void

        init(settings: SettingsStore, ended: @escaping (RoundOutcome) -> Void) {
            self.settings = settings
            self.ended = ended
        }

        func onApplied(changes: AppliedChanges) async throws { if changes.any { redraw() } }
        func onHabitMoved(oldId: String, newId: String) async throws { settings.habitMoved(from: oldId, to: newId) }
        func onRound(outcome: RoundOutcome) { ended(outcome) }
        func onFailure(place: String, failure: KotlinThrowable) { Diagnostics.record(place, kotlin: failure) }
    }

    private let effects: Effects

    /// The sync server, from `SYNC_BASE_URL` at build time; nil in a build that names none over https.
    static var baseURL: URL? {
        guard let value = Bundle.main.object(forInfoDictionaryKey: "SyncBaseURL") as? String,
              !value.isEmpty, let url = URL(string: value), url.scheme == "https"
        else { return nil }
        return url
    }

    init(
        transport: RequestSender, rootURL: String, stores: RecordStores, purchases: SyncPurchases,
        refusals: SyncRefusals,
        deviceModel: String, now: @escaping () -> Date = Date.init, zone: @escaping () -> TimeZone = { .current },
        serverWaitMs: Int64 = LeasedSessionSync.companion.SERVER_WAIT_MS,
        tick: @escaping () async -> Void = { try? await Task.sleep(for: .seconds(1)) },
        onRound: @escaping (RoundOutcome) -> Void = { _ in }
    ) {
        let effects = Effects(settings: stores.settings, ended: onRound)
        let newId = { stores.writer.newId() }
        let api = SyncApi(
            transport: SenderTransport(sender: transport), rootUrl: rootURL, store: stores.device, platform: .ios,
            record: effects.onFailure
        )
        let scope = SwiftBridgeKt.mainSyncScope()
        let local = LocalRecord(writer: stores.writer, now: now)
        let runner = SyncRunner(
            api: api, store: stores.device, local: local, compressor: GzipCompressor(), effects: effects,
            scope: scope, newId: newId, nowMs: { KotlinLong(value: Clock.nowMs(now())) }
        )
        let rounds = SyncRounds(of: runner)
        let account = SyncAccount(
            api: api, store: stores.device, local: local, runner: runner, effects: effects, scope: scope,
            model: deviceModel
        )
        let settler = PurchaseSettler(account: account, store: stores.device, purchases: purchases)
        self.effects = effects
        self.device = stores.device
        self.runner = runner
        self.rounds = rounds
        setup = SyncSetup(database: stores.database, deviceId: stores.device.deviceId)
        self.account = account
        self.settler = settler
        sessions = SyncSessions(leased: LeasedSessionSync(
            api: api, store: stores.device, local: local, runner: runner, refusals: refusals, effects: effects,
            scope: scope, newId: newId, nowMs: { KotlinLong(value: Clock.nowMs(now())) }, zoneId: { zone().identifier },
            serverWaitMs: serverWaitMs
        ))
        model = SyncModel(
            account: account, store: stores.device, runner: runner, rounds: rounds, purchases: purchases,
            settler: settler,
            isOn: local.isOn, habitOwedName: { try stores.database.read(Habits.active).contains { $0.name == nil } },
            now: now, tick: tick
        )
        stores.writer.onQueued = { [weak runner] in runner?.requestRound() }
    }

    private static var shared: AppSync?

    /// The process's one sync; nil when the build names no server or the record cannot be opened.
    static func sharedOnDisk() -> AppSync? {
        if let shared { return shared }
        guard let baseURL, let stores = recorded("AppSync.open", { try RecordStores.sharedOnDisk() })
        else { return nil }
        let build = Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? ""
        let sync = AppSync(
            transport: HTTPSyncTransport(build: build, language: { AppLocale.languageCode }),
            rootURL: baseURL.absoluteString, stores: stores, purchases: StorePurchases(), refusals: RefusalNotices(),
            deviceModel: UIDevice.current.model, onRound: PushPings.roundEnded
        )
        shared = sync
        return sync
    }

    /// The app came to the front, when another device's check-in or check-out matters here.
    func cameToFront() {
        settler.settleSoon()
        Task {
            await recorded("SyncAccount.readAtLaunch") { try await account.readAtLaunch() }
            runner.requestRound()
        }
    }
}
