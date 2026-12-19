import Foundation
import GRDB
import Shared
@testable import SleevesUp

/// One account's sync server, shared by every device in a test, as Android's `FakeSyncServer`: it
/// keeps each batch's record as sent, without interpreting it, the account's lease and its entitlement, as
/// `docs/sync-api.md` describes, and its signed-in devices. `reachable` false answers every call as an
/// unreachable server would, for the reason `unreachableAs`; `codeRefusal` refuses `POST /v1/code`.
/// Tests run on the main actor, one call at a time.
final class FakeSyncServer: SyncAPI, @unchecked Sendable {
    static let code = "123456"
    static let token = "token"

    var reachable = true
    var unreachableAs = NoAnswer.offline
    var codeRefusal: String?
    var codesSent = 0
    var signOuts = 0
    /// Signed-in devices by id, each stamped with `nowMs` at sign-in.
    var devices: [String: SyncWire.Device] = [:]
    /// While set, a sign-in waits until `releaseSignIn()` before it answers.
    var holdSignIn = false
    private var heldSignIn: CheckedContinuation<Void, Never>?
    var signInHeld: Bool { heldSignIn != nil }

    func releaseSignIn() {
        heldSignIn?.resume()
        heldSignIn = nil
    }
    /// Refuses every call as `signed_out`, as a revoked token is.
    var revoked = false
    var leaseRequests = 0
    /// A push is stored but its answer never arrives, as with a reply lost to a timeout.
    var pushAnswersLost = false
    var entitled = true
    var batches: [String] = []
    var lease: SessionLease?
    var nowMs: Int64 = 0
    var pageSize = Int.max
    /// Pulls go unanswered while every other call still answers.
    var pullsFail = false
    var released: [String] = []

    private func answer<T>(_ value: () -> T) -> APIResult<T> {
        if !reachable { return .unreachable(unreachableAs) }
        if revoked { return .refused(APIErrors.signedOut) }
        return .ok(value())
    }

    func sendCode(email: String) async -> APIResult<Void> {
        if reachable, let codeRefusal { return .refused(codeRefusal) }
        return answer { codesSent += 1 }
    }

    func signIn(email: String, code: String, deviceId: String) async -> APIResult<SyncWire.SignInReply> {
        if holdSignIn { await withCheckedContinuation { heldSignIn = $0 } }
        guard reachable else { return .unreachable(unreachableAs) }
        guard code == Self.code else { return .refused(APIErrors.badCode) }
        devices[deviceId] = SyncWire.Device(deviceId: deviceId, name: "iPhone", platform: "ios", lastSeenAt: nowMs)
        return .ok(SyncWire.SignInReply(
            token: Self.token, accountId: "6f1c1f3e-0000-4000-8000-000000000001", entitled: entitled,
            accountHasRecord: !batches.isEmpty
        ))
    }

    func verifyPurchase(token: String, productId: String, proof: String) async -> APIResult<Bool> {
        answer {
            entitled = true
            return true
        }
    }

    func entitlement(token: String) async -> APIResult<Bool> { answer { entitled } }

    func pull(token: String, after: Int64) async -> APIResult<SyncWire.BatchesReply> {
        if pullsFail { return .unreachable(unreachableAs) }
        return answer {
            let start = Int(after)
            let page = Array(batches.dropFirst(start).prefix(pageSize))
            return SyncWire.BatchesReply(
                batches: page.enumerated().map { index, record in
                    SyncWire.Batch(seq: Int64(start + index + 1), record: record)
                },
                more: start + page.count < batches.count
            )
        }
    }

    func push(token: String, record: String) async -> APIResult<Int64> {
        if pushAnswersLost, reachable {
            batches.append(record)
            return .unreachable(unreachableAs)
        }
        return answer {
            batches.append(record)
            return Int64(batches.count)
        }
    }

    func acquireLease(token: String, lease asked: SessionLease, replacing: String?) async -> APIResult<SyncWire.LeaseReply> {
        answer {
            leaseRequests += 1
            if let held = lease, held.isLive(nowMs: nowMs), held.holder != asked.holder, held.sessionUuid != replacing {
                return SyncWire.LeaseReply(granted: false, held: SyncWire.LeaseCompanion.shared.of(lease: held))
            }
            lease = asked
            return SyncWire.LeaseReply(granted: true, held: nil)
        }
    }

    func releaseLease(token: String, sessionUuid: String) async -> APIResult<Void> {
        answer {
            released.append(sessionUuid)
            if lease?.sessionUuid == sessionUuid { lease = nil }
        }
    }

    func signOut(token: String) async -> APIResult<Void> { answer { signOuts += 1 } }

    func devices(token: String) async -> APIResult<[SyncWire.Device]> {
        answer { devices.values.sorted { $0.deviceId < $1.deviceId } }
    }

    var pushTokens: [String] = []

    func registerPushToken(token: String, pushToken: String) async -> APIResult<Void> {
        answer { pushTokens.append(pushToken) }
    }
}

/// The token and record key in memory, for tests.
final class MemorySecrets: SyncSecrets {
    private var values: [String: Data] = [:]
    func get(_ name: String) -> Data? { values[name] }
    func set(_ value: Data, for name: String) { values[name] = value }
    func remove(_ name: String) { values[name] = nil }
}

/// One device on the account: its own record, sync store and settings, at its own clock and zone.
@MainActor
final class SyncDevice {
    let database: DatabaseQueue
    let sessions: SessionStore
    let zones: SessionZones
    let settings: ReminderSettings
    let store: SyncStore
    let runner: SyncRunner
    var nowMs: Int64
    var zone: TimeZone
    private(set) var applied: [LocalRecord.Applied] = []

    init(_ name: String, server: SyncAPI, nowMs: Int64, zone: TimeZone = TimeZone(identifier: "UTC")!) throws {
        self.nowMs = nowMs
        self.zone = zone
        let defaults = UserDefaults(suiteName: "SyncDevice-\(name)")!
        defaults.removePersistentDomain(forName: "SyncDevice-\(name)")
        database = try RecordDatabase.openInMemory(nowMs: 0)
        zones = SessionZones(defaults: defaults)
        settings = ReminderSettings(defaults: defaults)
        store = try SyncStore.inMemory(secrets: MemorySecrets())
        var clock: (() -> Date)!
        var place: (() -> TimeZone)!
        sessions = SessionStore(database: database, zones: zones, now: { clock() }, zone: { place() })
        var record: ((LocalRecord.Applied) -> Void)!
        runner = SyncRunner(
            api: server, store: store,
            local: LocalRecord(
                database: database, sessions: sessions, settings: settings, zones: zones,
                zone: { place() }, now: { clock() }
            ),
            nowMs: { Int64((clock().timeIntervalSince1970 * 1000).rounded()) },
            onApplied: { record($0) }
        )
        clock = { [unowned self] in Clock.date(ms: self.nowMs) }
        place = { [unowned self] in self.zone }
        record = { [unowned self] in self.applied.append($0) }
    }

    var deviceId: String { (try? store.deviceId()) ?? "" }

    func turnOn() throws {
        store.setToken(FakeSyncServer.token)
        try store.saveProgress(SetupProgress(step: .done, email: "a@b.c", accountHasRecord: false))
    }

    /// Checks in to the seed habit and returns the open row.
    func checkIn() throws -> SessionRow {
        _ = try sessions.checkIn()
        return try openRow()
    }

    func session(_ uuid: String) -> SessionRow? {
        try? sessions.allSessions().first { $0.uuid == uuid }
    }

    /// The name of the habit `uuid`, or of this install's seed habit.
    func habitName(_ uuid: String? = nil) throws -> String? {
        let uuid = try uuid ?? habitUuid()
        return try database.read { db in try String.fetchOne(db, sql: "SELECT name FROM habits WHERE uuid = ?", arguments: [uuid]) }
    }

    /// Renames the habit `uuid`, or this install's seed habit.
    func renameHabit(_ name: String, uuid: String? = nil) throws {
        let uuid = try uuid ?? habitUuid()
        try database.write { db in
            try db.execute(sql: "UPDATE habits SET name = ? WHERE uuid = ?", arguments: [name, uuid])
        }
    }

    func archiveHabit(_ uuid: String) throws {
        try database.write { db in try db.execute(sql: "UPDATE habits SET archived = 1 WHERE uuid = ?", arguments: [uuid]) }
    }

    /// The active habits' uuids.
    func activeHabitUuids() throws -> [String] {
        try database.read { db in try String.fetchAll(db, sql: "SELECT uuid FROM habits WHERE archived = 0 ORDER BY id") }
    }

    /// Every habit's uuid, in id order.
    func habitUuids() throws -> [String] {
        try database.read { db in try String.fetchAll(db, sql: "SELECT uuid FROM habits ORDER BY id") }
    }

    /// This install's seed habit: each install seeds its own, under its own uuid.
    func habitUuid() throws -> String {
        try database.read { db in
            try String.fetchOne(db, sql: "SELECT uuid FROM habits WHERE id = ?", arguments: [RecordDatabase.seedHabitId]) ?? ""
        }
    }

    private func openRow() throws -> SessionRow {
        guard let open = try sessions.allSessions().first(where: { $0.stoppedAt == nil }) else {
            throw DatabaseError(message: "nothing open")
        }
        return open
    }
}
