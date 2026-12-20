import Foundation
import Shared

/// One round of sync, as Android's `SyncRunner`: pull every batch past the cursor, decode and merge
/// them with what the server already held for this device, write the merge here, then push what
/// changed here as one batch.
///
/// Order matters for a crash at any point. The local writes come before `sync.sqlite` records the
/// pulled batches, and both before the push; a round cut short is repeated, and repeating any of it
/// changes nothing (`SyncMerge` is idempotent). Rounds run one after another, never together, across
/// every runner sharing one `SyncRounds`.
///
/// Whoever starts a round, its outcome is kept in `sync.sqlite`: when this device last synced, or why
/// the last round failed. The Sync screen reads that back as `status()`, with `running` while a round
/// is under way.
@MainActor
@Observable
final class SyncRunner {
    enum Outcome: Equatable {
        /// Sync is off: setup unfinished, or not signed in.
        case off
        case synced
        case unreachable(NoAnswer)
        /// The server no longer accepts this device's token; signing in again turns sync back on.
        case signedOut
        /// Another device wrote a record format this build cannot read.
        case updateNeeded
    }

    /// What the account's record holds that this device does not, before it is merged in.
    struct Preview: Equatable {
        let newSessions: Int
        let newHabits: Int
    }

    /// Where sync stands here: when it last synced, in epoch milliseconds (nil before the first round
    /// did), why the last round failed (nil once one synced), and whether changes made here wait on a push.
    struct Status: Equatable {
        let lastSyncedAt: Int64?
        let problem: Outcome?
        let owesPush: Bool
    }

    /// A round is under way, whoever started it.
    private(set) var running = false

    /// How many rounds have ended since the app opened. A count, so no round's end is missed by a
    /// view that would see `running` go true and back between two renders.
    private(set) var roundsEnded = 0

    @ObservationIgnored private let api: SyncAPI
    @ObservationIgnored private let store: SyncStore
    @ObservationIgnored private let local: LocalRecord
    /// The side effects of what `LocalRecord.apply` wrote: re-reading the screens, reminders, widget.
    @ObservationIgnored private let onApplied: (LocalRecord.Applied) -> Void
    @ObservationIgnored private let onRound: (Outcome) -> Void
    @ObservationIgnored private let rounds: SyncRounds
    @ObservationIgnored private let nowMs: () -> Int64

    /// Pages pulled in one round at most; the next round continues from the cursor.
    private static let maxPages = 50

    /// `onApplied` hears of each merge that wrote here; `onRound` of each round's outcome. Runners
    /// over the same `sync.sqlite` share `rounds`, the app's being `SyncRounds.process`.
    init(
        api: SyncAPI, store: SyncStore, local: LocalRecord, rounds: SyncRounds = SyncRounds(),
        nowMs: @escaping () -> Int64 = { Int64(Date().timeIntervalSince1970 * 1000) },
        onApplied: @escaping (LocalRecord.Applied) -> Void, onRound: @escaping (Outcome) -> Void = { _ in }
    ) {
        self.nowMs = nowMs
        self.api = api
        self.store = store
        self.local = local
        self.rounds = rounds
        self.onApplied = onApplied
        self.onRound = onRound
    }

    @discardableResult
    func sync() async -> Outcome {
        await rounds.run {
            self.running = true
            defer {
                self.running = false
                self.roundsEnded += 1
            }
            let outcome = self.signedOutOn(await self.round())
            self.record(outcome)
            self.onRound(outcome)
            return outcome
        }
    }

    /// Keeps `outcome` for `status()`. A signed-out round has already forgotten the account.
    private func record(_ outcome: Outcome) {
        switch outcome {
        case .synced: try? store.recordSynced(at: nowMs())
        case .unreachable, .updateNeeded: try? store.recordProblem(Self.stored(outcome))
        case .off, .signedOut: break
        }
    }

    /// Nil while sync is off.
    func status() -> Status? {
        guard (try? store.isOn()) == true, let last = try? store.lastRound() else { return nil }
        return Status(
            lastSyncedAt: last.syncedAt, problem: last.problem.flatMap(Self.storedOutcome), owesPush: owesPush()
        )
    }

    /// Whether this device holds changes the server does not: what the next round would push.
    private func owesPush() -> Bool {
        guard let synced = try? store.synced(), let deviceId = try? store.deviceId(),
              let mine = try? local.read(deviceId: deviceId, known: synced)
        else { return false }
        let merged = SyncMerge.shared.merge(local: mine, incoming: synced)
        return !SyncRows.shared.isEmpty(record: SyncRows.shared.changedSince(serverKnown: synced, merged: merged))
    }

    /// The account's devices, this one included; nil when the server could not say.
    func devices() async -> [SyncWire.Device]? {
        guard let token = store.token else { return nil }
        return await api.devices(token: token).value
    }

    /// How `record` keeps a failed outcome in `sync.sqlite`, as Android's; frozen.
    private static func stored(_ outcome: Outcome) -> String {
        switch outcome {
        case let .unreachable(why):
            switch why {
            case .offline: "offline"
            case .timeout: "timeout"
            case .server: "server"
            }
        default: "update_needed"
        }
    }

    private static func storedOutcome(_ value: String) -> Outcome? {
        switch value {
        case "offline": .unreachable(.offline)
        case "timeout": .unreachable(.timeout)
        case "server": .unreachable(.server)
        case "update_needed": .updateNeeded
        default: nil
        }
    }

    /// The setup flow's last step on a device joining an account, as Android's `SyncRunner.join`:
    /// the unused seed habit takes an account habit's identity (`SyncJoin`). `.synced` once that is
    /// settled, adopted or not needed; the setup flow finishes only then, so no round can push the
    /// seed habit as a habit of its own first. Runs no round of its own.
    func join() async -> Outcome {
        await rounds.run { await self.adoptSeed() }
    }

    private func adoptSeed() async -> Outcome {
        guard let token = store.token else { return .off }
        switch await pull(token: token, from: 0) {
        case let .stopped(outcome): return outcome
        case let .done(record, _):
            do {
                guard let target = try local.seedTarget(deviceId: store.deviceId(), account: record)
                else { return .synced }
                try local.adoptSeed(target)
                onApplied(LocalRecord.Applied(habitsChanged: true))
                return .synced
            } catch {
                return .unreachable(.offline)
            }
        }
    }

    private func round() async -> Outcome {
        do {
            guard try store.isOn(), let token = store.token else { return .off }
            let deviceId = try store.deviceId()
            let pulled: (record: SyncRecord, cursor: Int64)
            switch await pull(token: token, from: try store.cursor()) {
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
                switch await api.push(token: token, record: SyncCodec.shared.encode(record: batch)) {
                case .ok: try store.saveSynced(batch, cursor: pulled.cursor)
                case let .unreachable(why): return .unreachable(why)
                case let .refused(error): return Self.refusal(error)
                }
            }
            await claimLease(token: token, deviceId: deviceId, merged: merged)
            return .synced
        } catch {
            // A database or Keychain failure of sync's own: tried again next round.
            return .unreachable(.offline)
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
        guard (try? store.isOn()) == true, let token = store.token,
              let cursor = try? store.cursor(),
              case let .done(record, _) = await pull(token: token, from: cursor)
        else { return false }
        return record.sessions.contains(close)
    }

    /// Leaves a setup that has not finished, as Android's `SyncRunner.abandonSetup`: the sign-in's
    /// token is revoked on the server (best effort) and forgotten here, and the flow starts over.
    /// Nothing was synced, so nothing is owed. Once setup has finished there is no leaving: sync stays
    /// on, and this answers false and does nothing.
    @discardableResult
    func abandonSetup() async -> Bool {
        var abandoned = false
        _ = await rounds.run {
            guard (try? self.store.isOn()) != true else { return .synced }
            if let token = self.store.token { _ = await self.api.signOut(token: token) }
            try? self.store.signOut()
            abandoned = true
            return .off
        }
        return abandoned
    }

    /// Whether the account holds a record yet, asked again as the purchase step ends: another device
    /// may have set up meanwhile, and this one then merges into it. Nil when the server could not be
    /// asked.
    func accountHasRecord() async -> Bool? {
        guard let token = store.token, let page = await api.pull(token: token, after: 0).value else { return nil }
        return !page.batches.isEmpty
    }

    /// Pushes `record` alone, now, for a close that must reach the server before it is written here
    /// (`SessionLeases.CheckOutRoute.throughServer`). True once the server holds it.
    func pushNow(_ record: SyncRecord) async -> Bool {
        guard (try? store.isOn()) == true, let token = store.token else { return false }
        switch await api.push(token: token, record: SyncCodec.shared.encode(record: record)) {
        case .ok: return true
        case .unreachable: return false
        case let .refused(error):
            // After any round in flight, so none saves its copy into a store just signed out.
            _ = await rounds.run { self.signedOutOn(Self.refusal(error)) }
            return false
        }
    }

    /// For the setup flow's merge preview: what joining the account would add here. Nil when it cannot tell.
    func preview() async -> Preview? {
        guard let token = store.token,
              case let .done(record, _) = await pull(token: token, from: 0),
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

    private enum Pulled {
        case done(SyncRecord, Int64)
        case stopped(Outcome)
    }

    private func pull(token: String, from: Int64) async -> Pulled {
        var cursor = from
        var record = SyncRecord(sessions: [], habits: [])
        var pages = 0
        var more = true
        while more && pages < Self.maxPages {
            let page: SyncWire.BatchesReply
            switch await api.pull(token: token, after: cursor) {
            case let .ok(reply): page = reply
            case let .unreachable(why): return .stopped(.unreachable(why))
            case let .refused(error): return .stopped(Self.refusal(error))
            }
            pages += 1
            more = page.more
            for batch in page.batches {
                cursor = max(cursor, batch.seq)
                let decoded = SyncCodec.shared.decode(text: batch.record)
                if let read = decoded as? SyncCodecDecodedRecord {
                    record = SyncMerge.shared.merge(local: record, incoming: read.record)
                } else if decoded is SyncCodecDecodedNewerFormat {
                    return .stopped(.updateNeeded)
                }
                // An unreadable batch is skipped rather than blocking every later one.
            }
        }
        return .done(record, cursor)
    }

    private static func refusal(_ error: String) -> Outcome {
        // A refusal a round has no answer to is the server failing it.
        error == APIErrors.signedOut ? .signedOut : .unreachable(.server)
    }
}

/// The queue sync's rounds wait in, so none runs alongside another. One per `sync.sqlite`: the app's
/// scene and a ping that launched it in the background each build their own `AppSync`, and both
/// share `process`.
@MainActor
final class SyncRounds {
    static let process = SyncRounds()

    private var tail: Task<SyncRunner.Outcome, Never>?

    /// Runs `work` once every round queued before it has finished.
    func run(_ work: @escaping @MainActor () async -> SyncRunner.Outcome) async -> SyncRunner.Outcome {
        let previous = tail
        let next = Task { () -> SyncRunner.Outcome in
            _ = await previous?.value
            return await work()
        }
        tail = next
        return await next.value
    }
}
