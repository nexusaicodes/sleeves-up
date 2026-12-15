import Foundation
import GRDB
import Security
import Shared

/// Everything sync keeps on this device, as Android's `SyncStore` over `sync.db`: the device id, the
/// server's last copy of the record, the pull cursor and the setup flow's progress, in
/// `sync.sqlite`, and the three secrets (the sign-in token, the record key and the record key awaiting
/// confirmation) in `SyncSecrets`.
///
/// `sync.sqlite` has Android's tables and columns, and sits in the app's own container, not the app
/// group: the widget never reads it. It is excluded from backup, since its device id names one
/// install, and so is the Keychain item (this device only). The Keychain outlives a deletion of the
/// app; a fresh `sync.sqlite` therefore clears it, so a reinstall starts signed out.
@MainActor
final class SyncStore {
    private let database: DatabaseQueue
    private let secrets: SyncSecrets

    private enum Meta {
        static let deviceId = "device_id"
        static let cursor = "cursor"
        static let setupStep = "setup_step"
        static let setupEmail = "setup_email"
        static let setupAccountHasRecord = "setup_account_has_record"
        static let accountId = "account_id"
        static let leasedSession = "leased_session"
    }

    private enum Secret {
        static let token = "token"
        static let recordKey = "record_key"
        /// The record key shown on the create-key step until the user confirms it saved: leaving
        /// the screen or the app ending must show the same key again, never a new one.
        static let pendingRecordKey = "pending_record_key"
    }

    init(database: DatabaseQueue, secrets: SyncSecrets) throws {
        self.database = database
        self.secrets = secrets
        if try meta(Meta.deviceId) == nil {
            secrets.remove(Secret.token)
            secrets.remove(Secret.recordKey)
            secrets.remove(Secret.pendingRecordKey)
            try putMeta(Meta.deviceId, UUID().uuidString.lowercased())
        }
    }

    static func onDisk() throws -> SyncStore {
        if let shared { return shared }
        var url = try FileManager.default.url(
            for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true
        )
        url.appendPathComponent("sync.sqlite")
        let database = try DatabaseQueue(path: url.path)
        try migrator.migrate(database)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try url.setResourceValues(values)
        let store = try SyncStore(database: database, secrets: KeychainSecrets())
        shared = store
        return store
    }

    /// The one store on `sync.sqlite` in this process, shared by the app's sync and a ping's.
    private static var shared: SyncStore?

    static func inMemory(secrets: SyncSecrets) throws -> SyncStore {
        let database = try DatabaseQueue()
        try migrator.migrate(database)
        return try SyncStore(database: database, secrets: secrets)
    }

    /// Android's `SyncDatabase` version 1, table for table (`RecordSchemaParityTests`).
    nonisolated static var migrator: DatabaseMigrator {
        var migrator = DatabaseMigrator()
        migrator.registerMigration("v1") { db in
            try db.execute(sql: """
                CREATE TABLE synced_sessions (
                    uuid TEXT NOT NULL PRIMARY KEY, habit_uuid TEXT NOT NULL, started_at INTEGER NOT NULL,
                    date_key TEXT NOT NULL, zone TEXT NOT NULL, started_on TEXT NOT NULL,
                    stopped_at INTEGER, closed_by TEXT, closed_on TEXT);
                CREATE TABLE synced_habits (
                    uuid TEXT NOT NULL PRIMARY KEY, name TEXT, archived INTEGER NOT NULL,
                    created_at INTEGER NOT NULL, reminder_minute INTEGER NOT NULL,
                    snooze_minutes INTEGER NOT NULL, edited_at INTEGER NOT NULL, edited_by TEXT NOT NULL);
                CREATE TABLE sync_meta (key TEXT NOT NULL PRIMARY KEY, value TEXT NOT NULL);
                """)
        }
        return migrator
    }

    /// This install's id, minted with `sync.sqlite`. Random: it names nothing but this install.
    func deviceId() throws -> String {
        guard let id = try meta(Meta.deviceId) else { throw DatabaseError(message: "sync.sqlite has no device id") }
        return id
    }

    var token: String? { secrets.get(Secret.token).map { String(decoding: $0, as: UTF8.self) } }

    func setToken(_ token: String) { secrets.set(Data(token.utf8), for: Secret.token) }

    var recordKey: Data? { secrets.get(Secret.recordKey) }

    func setRecordKey(_ key: Data) { secrets.set(key, for: Secret.recordKey) }

    /// The new record key the setup flow shows until the user confirms it saved.
    var pendingRecordKey: Data? { secrets.get(Secret.pendingRecordKey) }

    func setPendingRecordKey(_ key: Data) { secrets.set(key, for: Secret.pendingRecordKey) }

    func clearPendingRecordKey() { secrets.remove(Secret.pendingRecordKey) }

    /// Whether sync is on: setup finished, signed in, with the record key.
    func isOn() throws -> Bool {
        try progress().step == .done && token != nil && recordKey != nil
    }

    /// The account a store purchase is tied to (`SyncWire.SignInReply.accountId`, a UUID).
    func accountId() throws -> String? { try meta(Meta.accountId) }

    func setAccountId(_ id: String) throws { try putMeta(Meta.accountId, id) }

    /// The session this device last took the server's lease for; a round claims it for any other it opened.
    func leasedSession() throws -> String? { try meta(Meta.leasedSession) }

    func setLeasedSession(_ uuid: String) throws { try putMeta(Meta.leasedSession, uuid) }

    func cursor() throws -> Int64 { try meta(Meta.cursor).flatMap { Int64($0) } ?? 0 }

    /// The record as the server last held it for this device.
    func synced() throws -> SyncRecord {
        try database.read { db in
            let sessions = try Row.fetchAll(db, sql: "SELECT * FROM synced_sessions").map { row in
                SyncSession(
                    uuid: row["uuid"], habitUuid: row["habit_uuid"], startedAt: row["started_at"],
                    dateKey: row["date_key"], zone: row["zone"], startedOn: row["started_on"],
                    stoppedAt: (row["stopped_at"] as Int64?).map { KotlinLong(value: $0) },
                    closedBy: row["closed_by"], closedOn: row["closed_on"]
                )
            }
            let habits = try Row.fetchAll(db, sql: "SELECT * FROM synced_habits").map { row in
                SyncHabit(
                    uuid: row["uuid"], name: row["name"], archived: row["archived"], createdAt: row["created_at"],
                    reminderMinute: row["reminder_minute"], snoozeMinutes: row["snooze_minutes"],
                    editedAt: row["edited_at"], editedBy: row["edited_by"]
                )
            }
            return SyncRecord(sessions: sessions, habits: habits)
        }
    }

    /// Records `record` as held by the server, and the cursor it was pulled to, in one write.
    func saveSynced(_ record: SyncRecord, cursor: Int64) throws {
        try database.write { db in
            for session in record.sessions {
                try db.execute(
                    sql: """
                        INSERT OR REPLACE INTO synced_sessions
                        (uuid, habit_uuid, started_at, date_key, zone, started_on, stopped_at, closed_by, closed_on)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                    arguments: [
                        session.uuid, session.habitUuid, session.startedAt, session.dateKey, session.zone(),
                        session.startedOn, session.stoppedAt?.int64Value, session.closedBy, session.closedOn,
                    ]
                )
            }
            for habit in record.habits {
                try db.execute(
                    sql: """
                        INSERT OR REPLACE INTO synced_habits
                        (uuid, name, archived, created_at, reminder_minute, snooze_minutes, edited_at, edited_by)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                    arguments: [
                        habit.uuid, habit.name, habit.archived, habit.createdAt, habit.reminderMinute,
                        habit.snoozeMinutes, habit.editedAt, habit.editedBy,
                    ]
                )
            }
            try db.execute(
                sql: "INSERT OR REPLACE INTO sync_meta (key, value) VALUES (?, ?)",
                arguments: [Meta.cursor, String(cursor)]
            )
        }
    }

    func progress() throws -> SetupProgress {
        SetupProgress(
            step: SetupStep.companion.fromStored(value: try meta(Meta.setupStep)),
            email: try meta(Meta.setupEmail),
            accountHasRecord: try meta(Meta.setupAccountHasRecord) == "true"
        )
    }

    func saveProgress(_ progress: SetupProgress) throws {
        try putMeta(Meta.setupStep, progress.step.storedValue)
        if let email = progress.email { try putMeta(Meta.setupEmail, email) } else { try deleteMeta(Meta.setupEmail) }
        try putMeta(Meta.setupAccountHasRecord, progress.accountHasRecord ? "true" : "false")
    }

    /// Forgets the account and everything synced; keeps the device id.
    func signOut() throws {
        secrets.remove(Secret.token)
        secrets.remove(Secret.recordKey)
        secrets.remove(Secret.pendingRecordKey)
        try database.write { db in
            try db.execute(sql: "DELETE FROM synced_sessions")
            try db.execute(sql: "DELETE FROM synced_habits")
            try db.execute(sql: "DELETE FROM sync_meta WHERE key != ?", arguments: [Meta.deviceId])
        }
    }

    private func meta(_ key: String) throws -> String? {
        try database.read { db in
            try String.fetchOne(db, sql: "SELECT value FROM sync_meta WHERE key = ?", arguments: [key])
        }
    }

    private func putMeta(_ key: String, _ value: String) throws {
        try database.write { db in
            try db.execute(sql: "INSERT OR REPLACE INTO sync_meta (key, value) VALUES (?, ?)", arguments: [key, value])
        }
    }

    private func deleteMeta(_ key: String) throws {
        try database.write { db in try db.execute(sql: "DELETE FROM sync_meta WHERE key = ?", arguments: [key]) }
    }
}

/// Where the sign-in token and the record key are kept. `KeychainSecrets` on a device; tests keep
/// them in memory.
protocol SyncSecrets: AnyObject {
    func get(_ name: String) -> Data?
    func set(_ value: Data, for name: String)
    func remove(_ name: String)
}

/// The secrets as Keychain items, readable after the first unlock (so a background refresh can sync)
/// and on this device only: they never travel in a backup or to another device.
final class KeychainSecrets: SyncSecrets {
    private let service = "com.nexusai.sleevesup.sync"

    private func query(_ name: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service, kSecAttrAccount as String: name]
    }

    func get(_ name: String) -> Data? {
        var query = query(name)
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess else { return nil }
        return result as? Data
    }

    func set(_ value: Data, for name: String) {
        remove(name)
        var item = query(name)
        item[kSecValueData as String] = value
        item[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        SecItemAdd(item as CFDictionary, nil)
    }

    func remove(_ name: String) {
        SecItemDelete(query(name) as CFDictionary)
    }
}
