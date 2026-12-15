import Foundation
import GRDB

/// Paid sync's pieces, built once at launch, and only in a build that names a server
/// (`SyncBaseURL`, from the `SYNC_BASE_URL` build setting): otherwise there is no `AppSync`, no
/// Sync row, and the app makes no network call. Sync itself stays off until setup finishes.
@MainActor
final class AppSync {
    let api: SyncAPI
    let store: SyncStore
    let runner: SyncRunner
    let sessions: SyncSessions
    let model: SyncModel

    /// The server this build names, or nil.
    static var baseURL: URL? {
        guard let value = Bundle.main.object(forInfoDictionaryKey: "SyncBaseURL") as? String,
              !value.isEmpty, let url = URL(string: value), url.scheme == "https"
        else { return nil }
        return url
    }

    init(
        api: SyncAPI, store: SyncStore, purchases: SyncPurchases, database: DatabaseQueue,
        sessions: SessionStore, settings: ReminderSettings, onApplied: @escaping () -> Void
    ) {
        let local = LocalRecord(
            database: database, sessions: sessions, settings: settings, zones: SessionZones(),
            zone: { .current }, now: Date.init
        )
        let runner = SyncRunner(
            api: api, store: store, local: local, onApplied: { _ in onApplied() }, onRound: PushPings.roundEnded
        )
        self.api = api
        self.store = store
        self.runner = runner
        self.sessions = SyncSessions(api: api, store: store, runner: runner, sessions: sessions)
        self.model = SyncModel(api: api, store: store, runner: runner, purchases: purchases)
    }

    /// Sync for this build, or nil when it names no server or `sync.sqlite` cannot be opened (which
    /// costs sync and nothing else). `onApplied` re-reads the record after a merge wrote to it.
    static func open(
        database: DatabaseQueue, sessions: SessionStore, settings: ReminderSettings,
        onApplied: @escaping () -> Void
    ) -> AppSync? {
        guard let baseURL, let store = try? SyncStore.onDisk() else { return nil }
        return AppSync(
            api: HTTPSyncAPI(baseURL: baseURL), store: store, purchases: StorePurchases(), database: database,
            sessions: sessions, settings: settings, onApplied: onApplied
        )
    }
}
