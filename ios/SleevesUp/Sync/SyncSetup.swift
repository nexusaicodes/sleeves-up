import Foundation
import GRDB
import Observation

/// Whether sync is set up on this install, as SwiftUI observes it: read from the record at once, then
/// after every write that changes it, whoever made it.
@MainActor
@Observable
final class SyncSetup {
    private(set) var isOn = false

    @ObservationIgnored private var watching: AnyDatabaseCancellable?

    init(database: DatabaseQueue, deviceId: String) {
        watching = ValueObservation
            .tracking { db in
                try Bool.fetchOne(
                    db, sql: "SELECT EXISTS(SELECT 1 FROM sync_position WHERE device_id = ?)", arguments: [deviceId]
                ) ?? false
            }
            .removeDuplicates()
            .start(
                in: database, scheduling: .immediate,
                onError: { Diagnostics.record("SyncSetup.watch", $0) },
                onChange: { [weak self] in self?.isOn = $0 }
            )
    }
}
