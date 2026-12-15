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
        /// The record key opens none of the account's batches.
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
            let outcome = await round()
            onRound(outcome)
            return outcome
        }
        tail = next
        return await next.value
    }

    /// The setup flow's first round on a device joining an account: the unused seed habit takes an
    /// account habit's identity first (`SyncJoin`), then a round as `sync`.
    @discardableResult
    func join() async -> Outcome {
        let previous = tail
        let next = Task { () -> Outcome in
            _ = await previous?.value
            await adoptSeed()
            let outcome = await round()
            onRound(outcome)
            return outcome
        }
        tail = next
        return await next.value
    }

    /// A pull that fails here fails again in the round after, which reports it.
    private func adoptSeed() async {
        guard let token = store.token, let key = store.recordKey,
              case let .done(record, _) = await pull(token: token, key: key, from: 0),
              let deviceId = try? store.deviceId(),
              let target = try? local.seedTarget(deviceId: deviceId, account: record),
              (try? local.adoptSeed(target)) != nil
        else { return }
        onApplied(LocalRecord.Applied(habitsChanged: true))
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
            let serverKnown = SyncMerge.shared.merge(local: try store.synced(), incoming: pulled.record)
            let mine = try local.read(deviceId: deviceId, known: serverKnown)
            let merged = SyncMerge.shared.merge(local: mine, incoming: serverKnown)
            let applied = try local.apply(SyncMerge.shared.changesFor(local: mine, merged: merged))
            if applied.anything { onApplied(applied) }
            try store.saveSynced(serverKnown, cursor: pulled.cursor)

            let outgoing = SyncRows.shared.changedSince(serverKnown: serverKnown, merged: merged)
            if SyncRows.shared.isEmpty(record: outgoing) { return .synced }
            let sealed = try RecordCipher.seal(Data(SyncCodec.shared.encode(record: outgoing).utf8), key: key)
            switch await api.push(token: token, sealed: sealed) {
            case .ok:
                try store.saveSynced(outgoing, cursor: pulled.cursor)
                return .synced
            case .unreachable: return .unreachable
            case let .refused(error): return Self.refusal(error)
            }
        } catch {
            // A database or Keychain failure of sync's own: tried again next round.
            return .unreachable
        }
    }

    /// Pushes `record` alone, now, for a close that must reach the server before it is written here
    /// (`SessionLeases.CheckOutRoute.throughServer`). True once the server holds it.
    func pushNow(_ record: SyncRecord) async -> Bool {
        guard (try? store.isOn()) == true, let token = store.token, let key = store.recordKey,
              let sealed = try? RecordCipher.seal(Data(SyncCodec.shared.encode(record: record).utf8), key: key)
        else { return false }
        return await api.push(token: token, sealed: sealed).value != nil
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

    /// Whether `key` opens the account's record: true when it opens a batch, or there is none to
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
        return batches > 0 && opened == 0 ? .stopped(.wrongKey) : .done(record, cursor)
    }

    private static func refusal(_ error: String) -> Outcome {
        error == APIErrors.signedOut ? .signedOut : .unreachable
    }
}
