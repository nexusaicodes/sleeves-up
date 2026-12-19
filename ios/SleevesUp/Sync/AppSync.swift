import Foundation
import GRDB
import UIKit

/// Paid sync's pieces, built once at launch against the server the build names (`SyncBaseURL`, from
/// the `SYNC_BASE_URL` build setting, which every app build requires). Sync itself stays off, and
/// makes no network call, until setup finishes.
@MainActor
final class AppSync {
    let api: SyncAPI
    let store: SyncStore
    let runner: SyncRunner
    let sessions: SyncSessions
    let model: SyncModel

    /// The server this build names; nil only if the build setting did not reach the Info.plist.
    static var baseURL: URL? {
        guard let value = Bundle.main.object(forInfoDictionaryKey: "SyncBaseURL") as? String,
              !value.isEmpty, let url = URL(string: value), url.scheme == "https"
        else { return nil }
        return url
    }

    /// `rounds` is `SyncRounds.process` for every `AppSync` over the device's own `sync.sqlite`.
    init(
        api: SyncAPI, store: SyncStore, purchases: SyncPurchases, database: DatabaseQueue,
        sessions: SessionStore, settings: ReminderSettings, rounds: SyncRounds, refusals: SyncRefusals,
        onApplied: @escaping () -> Void
    ) {
        let local = LocalRecord(
            database: database, sessions: sessions, settings: settings, zones: SessionZones(),
            zone: { .current }, now: Date.init
        )
        let runner = SyncRunner(
            api: api, store: store, local: local, rounds: rounds, onApplied: { _ in onApplied() },
            onRound: PushPings.roundEnded
        )
        self.api = api
        self.store = store
        self.runner = runner
        self.sessions = SyncSessions(api: api, store: store, runner: runner, sessions: sessions, refusals: refusals)
        self.model = SyncModel(api: api, store: store, runner: runner, purchases: purchases)
    }

    /// Sync for this build, or nil when `sync.sqlite` cannot be opened or the server's URL is unreadable
    /// (which costs sync and nothing else). `onApplied` re-reads the record after a merge wrote to it.
    static func open(
        database: DatabaseQueue, sessions: SessionStore, settings: ReminderSettings,
        onApplied: @escaping () -> Void
    ) -> AppSync? {
        guard let baseURL, let store = try? SyncStore.onDisk() else { return nil }
        return AppSync(
            api: HTTPSyncAPI(baseURL: baseURL, deviceName: UIDevice.current.model), store: store, purchases: StorePurchases(), database: database,
            sessions: sessions, settings: settings, rounds: .process, refusals: SyncRefusals(), onApplied: onApplied
        )
    }
}
