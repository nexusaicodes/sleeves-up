import Foundation
import GRDB
import Shared

/// The process's own storage, opened together and in order: the `device` store first, since its id
/// decides whether the record's sync position is this install's, then the record. The app's scene, its
/// background refresh and a ping share one, as GRDB wants one queue per database file.
@MainActor
final class RecordStores {

    let device: DeviceStore
    let settings: SettingsStore
    let writer: RecordWriter
    var database: DatabaseQueue { writer.database }

    init(device: DeviceStore, settings: SettingsStore, writer: RecordWriter) {
        self.device = device
        self.settings = settings
        self.writer = writer
    }

    private static var onDisk: RecordStores?

    /// The one on disk, opened on first ask. The reminders of the record before schema 3 name habits it
    /// no longer holds, so they go with its ledger, and the first replan plans afresh.
    static func sharedOnDisk() throws -> RecordStores {
        if let onDisk { return onDisk }
        let nowMs = Clock.nowMs(Date())
        let device = DeviceStore(file: try .named(DeviceStore.name), secrets: KeychainSecrets(), nowMs: nowMs)
        let database = try RecordDatabase.openOnDisk(deviceId: device.deviceId, legacy: LegacyRecord(), nowMs: nowMs)
        if LegacyFiles.remove(from: try RecordLocation.legacyFolder()) { NotificationKinds.removeAll() }
        let stores = RecordStores(
            device: device, settings: SettingsStore(), writer: RecordWriter(database: database, deviceId: device.deviceId)
        )
        onDisk = stores
        return stores
    }
}
