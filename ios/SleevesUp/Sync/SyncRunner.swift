import Foundation
import Shared

/// One round of sync, as Android's `SyncRunner`: pull every batch past the cursor, open and merge
/// them with what the server already held for this device, write the merge here, then push what
/// changed here as one batch.
///
/// Order matters for a crash at any point. The local writes come before `sync.sqlite` records the
/// pulled batches, and both before the push; a round cut short is repeated, and repeating any of it
/// changes nothing (`SyncMerge` is idempotent). Rounds run one after another, never together.
@MainActor
final class SyncRunner {
    enum Outcome: Equatable {
        /// Sync is off: not signed in, or no record key.
        case off
        case synced
        case unreachable
        /// The server no longer accepts this device's token; signing in again turns sync back on.
        case signedOut
        /// Another device wrote a record format this build cannot read.
        case updateNeeded
        /// The record key does not open every one of the account's batches.
        case wrongKey
    }

    /// What the account's record holds that this device does not, before it is merged in.
    struct Preview: Equatable {
        let newSessions: Int
        let newHabits: Int
    }

    private let api: SyncAPI
    private let store: SyncStore
    private let local: LocalRecord
    /// The side effects of what `LocalRecord.apply` wrote: re-reading the screens, reminders, widget.
    private let onApplied: (LocalRecord.Applied) -> Void
    private let onRound: (Outcome) -> Void
    private var tail: Task<Outcome, Never>?

    /// Pages pulled in one round at most; the next round continues from the cursor.
    private static let maxPages = 50

    /// `onApplied` hears of each merge that wrote here; `onRound` of each round's outcome.
    init(
        api: SyncAPI, store: SyncStore, local: LocalRecord,
        onApplied: @escaping (LocalRecord.Applied) -> Void, onRound: @escaping (Outcome) -> Void = { _ in }
    ) {
        self.api = api
        self.store = store
        self.local = local
        self.onApplied = onApplied
        self.onRound = onRound
    }

    @discardableResult
    func sync() async -> Outcome {
        let previous = tail
        let next = Task { () -> Outcome in
            _ = await previous?.value
            let outcome = signedOutOn(await round())
            onRound(outcome)
            return outcome
        }
        tail = next
        return await next.value
    }

    /// The setup flow's last step on a device joining an account, as Android's `SyncRunner.join`:
    /// the unused seed habit takes an account habit's identity (`SyncJoin`). `.synced` once that is
    /// settled, adopted or not needed; the setup flow finishes only then, so no round can push the
    /// seed habit as a habit of its own first. Runs no round of its own.
    func join() async -> Outcome {
        let previous = tail
        let next = Task { () -> Outcome in
            _ = await previous?.value
            return await adoptSeed()
        }
        tail = next
        return await next.value
    }

    private func adoptSeed() async -> Outcome {
        guard let token = store.token, let key = store.recordKey else { return .off }
        switch await pull(token: token, key: key, from: 0) {
        case let .stopped(outcome): return outcome
        case let .done(record, _):
            do {
                guard let target = try local.seedTarget(deviceId: store.deviceId(), account: record)
                else { return .synced }
                try local.adoptSeed(target)
                onApplied(LocalRecord.Applied(habitsChanged: true))
                return .synced
            } catch {
                return .unreachable
            }
        }
    }

    private func round() async -> Outcome {
        do {
            guard try store.isOn(), let token = store.token, let key = store.recordKey else { return .off }
            let deviceId = try store.deviceId()
            let pulled: (record: SyncRecord, cursor: Int64)
            switch await pull(token: token, key: key, from: try store.cursor()) {
            case let .done(record, cursor): pulled = (record, cursor)
            case let .stopped(outcome): return outcome
            }
            let synced = try store.synced()
            let serverKnown = SyncMerge.shared.merge(local: synced, incoming: pulled.record)
            let mine = try local.read(deviceId: deviceId, known: SyncRows.shared.known(synced: synced, pulled: pulled.record))
            let merged = SyncMerge.shared.merge(local: mine, incoming: serverKnown)
            let applied = try local.apply(SyncMerge.shared.changesFor(local: mine, merged: merged))
            if applied.anything { onApplied(applied) }
            try store.saveSynced(serverKnown, cursor: pulled.cursor)

            // In batches no larger than the server takes, each saved as the server's copy once it
            // lands, so a round cut short resumes after the last one.
            let outgoing = SyncRows.shared.changedSince(serverKnown: serverKnown, merged: merged)
            for batch in SyncCodec.shared.batches(record: outgoing) {
                let sealed = try RecordCipher.seal(Data(SyncCodec.shared.encode(record: batch).utf8), key: key)
                switch await api.push(token: token, sealed: sealed) {
                case .ok: try store.saveSynced(batch, cursor: pulled.cursor)
                case .unreachable: return .unreachable
                case let .refused(error): return Self.refusal(error)
                }
            }
            await claimLease(token: token, deviceId: deviceId, merged: merged)
            return .synced
        } catch {
            // A database or Keychain failure of sync's own: tried again next round.
            return .unreachable
        }
    }

    /// Takes the lease for a session this device checked in and holds no lease for: one checked in
    /// while the server was unreachable. Without it another device's check-in would be granted, and
    /// the merge would cut this session short. A refusal leaves it to the merge, as offline.
    private func claimLease(token: String, deviceId: String, merged: SyncRecord) async {
        guard let open = merged.sessions.first(where: { $0.isOpen && $0.startedOn == deviceId }),
              (try? store.leasedSession()) != open.uuid
        else { return }
        let rule = SessionLeases.shared.leaseFor(session: open)
        // Built afresh from plain values, so it may be sent to the API off the main actor.
        let lease = SessionLease(sessionUuid: rule.sessionUuid, holder: rule.holder, expiresAt: rule.expiresAt)
        let reply = await api.acquireLease(token: token, lease: lease, replacing: nil)
        if reply.value?.granted == true { try? store.setLeasedSession(open.uuid) }
    }

    /// A revoked token forgets the account here, whichever round met it (`docs/sync-api.md`): sync
    /// is then off, and a check-out no longer waits on a server that will refuse it.
    private func signedOutOn(_ outcome: Outcome) -> Outcome {
        if outcome == .signedOut { try? store.signOut() }
        return outcome
    }

    /// Whether the server already holds `close`, for a `pushNow` whose answer never came: the push
    /// may have landed all the same. False when it does not, or cannot be asked.
    func serverHolds(_ close: SyncSession) async -> Bool {
        guard (try? store.isOn()) == true, let token = store.token, let key = store.recordKey,
              let cursor = try? store.cursor(),
              case let .done(record, _) = await pull(token: token, key: key, from: cursor)
        else { return false }
        return record.sessions.contains(close)
    }

    /// Turns sync off here, as Android's `SyncRunner.turnOff`: after any round in flight, a last
    /// round pushes any close still owed, the lease this device holds is released, so the account's
    /// other devices may check in, then the device signs out and forgets the account. The record
    /// here stays. Every step is best effort; the sign-out happens regardless.
    func turnOff() async {
        let previous = tail
        let next = Task { () -> Outcome in
            _ = await previous?.value
            let token = store.token
            if let token, (try? store.isOn()) == true {
                _ = await round()
                if let leased = try? store.leasedSession() {
                    _ = await api.releaseLease(token: token, sessionUuid: leased)
                }
            }
            if let token { _ = await api.signOut(token: token) }
            try? store.signOut()
            return .off
        }
        tail = next
        _ = await next.value
    }

    /// Whether the account holds a record yet, asked again before a first device keeps a new key:
    /// another device may have set up meanwhile. Nil when the server could not be asked.
    func accountHasRecord() async -> Bool? {
        guard let token = store.token, let page = await api.pull(token: token, after: 0).value else { return nil }
        return !page.batches.isEmpty
    }

    /// Pushes `record` alone, now, for a close that must reach the server before it is written here
    /// (`SessionLeases.CheckOutRoute.throughServer`). True once the server holds it.
    func pushNow(_ record: SyncRecord) async -> Bool {
        guard (try? store.isOn()) == true, let token = store.token, let key = store.recordKey,
              let sealed = try? RecordCipher.seal(Data(SyncCodec.shared.encode(record: record).utf8), key: key)
        else { return false }
        switch await api.push(token: token, sealed: sealed) {
        case .ok: return true
        case .unreachable: return false
        case let .refused(error):
            // After any round in flight, so none saves its copy into a store just signed out.
            let previous = tail
            let signOut = Task { () -> Outcome in
                _ = await previous?.value
                return signedOutOn(Self.refusal(error))
            }
            tail = signOut
            _ = await signOut.value
            return false
        }
    }

    /// For the setup flow's merge preview: what joining the account would add here. Nil when it cannot tell.
    func preview() async -> Preview? {
        guard let token = store.token, let key = store.recordKey,
              case let .done(record, _) = await pull(token: token, key: key, from: 0),
              let mine = try? local.read(deviceId: store.deviceId(), known: record)
        else { return nil }
        let sessionUuids = Set(mine.sessions.map(\.uuid))
        // The account habit the seed habit becomes is not new here.
        let joined = try? local.seedTarget(deviceId: store.deviceId(), account: record)
        let habitUuids = Set(mine.habits.map(\.uuid) + [joined?.uuid].compactMap { $0 })
        return Preview(
            newSessions: record.sessions.filter { !sessionUuids.contains($0.uuid) }.count,
            newHabits: record.habits.filter { !habitUuids.contains($0.uuid) }.count
        )
    }

    /// Whether `key` opens the account's record: true when it opens every batch, or there is none to
    /// open; nil when the server could not be asked.
    func keyOpensRecord(_ key: Data) async -> Bool? {
        guard let token = store.token else { return nil }
        switch await pull(token: token, key: key, from: 0) {
        case .done: return true
        case let .stopped(outcome): return outcome == .wrongKey ? false : nil
        }
    }

    private enum Pulled {
        case done(SyncRecord, Int64)
        case stopped(Outcome)
    }

    private func pull(token: String, key: Data, from: Int64) async -> Pulled {
        var cursor = from
        var record = SyncRecord(sessions: [], habits: [])
        var batches = 0
        var opened = 0
        var pages = 0
        var more = true
        while more && pages < Self.maxPages {
            let page: SyncWire.BatchesReply
            switch await api.pull(token: token, after: cursor) {
            case let .ok(reply): page = reply
            case .unreachable: return .stopped(.unreachable)
            case let .refused(error): return .stopped(Self.refusal(error))
            }
            pages += 1
            more = page.more
            for batch in page.batches {
                batches += 1
                cursor = max(cursor, batch.seq)
                guard let bytes = Data(base64Encoded: batch.sealed).flatMap({ RecordCipher.open($0, key: key) })
                else { continue }
                opened += 1
                let decoded = SyncCodec.shared.decode(text: String(decoding: bytes, as: UTF8.self))
                if let read = decoded as? SyncCodecDecodedRecord {
                    record = SyncMerge.shared.merge(local: record, incoming: read.record)
                } else if decoded is SyncCodecDecodedNewerFormat {
                    return .stopped(.updateNeeded)
                }
                // An unreadable batch is skipped rather than blocking every later one.
            }
        }
        // A batch the key does not open was sealed under another key: two devices each made one.
        // Skipping it would split the record for good with nothing said, so the round stops.
        return opened < batches ? .stopped(.wrongKey) : .done(record, cursor)
    }

    private static func refusal(_ error: String) -> Outcome {
        error == APIErrors.signedOut ? .signedOut : .unreachable
    }
}
