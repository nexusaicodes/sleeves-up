import Foundation
import Observation
import Shared

/// Sync's rounds, as Android's `SyncRunner`: push what waits, pull what is new, keep the open session's
/// lease, and upload a snapshot when the server asks for one. What a refusal does is the shared
/// `RoundRules`. One round at a time; one asked for meanwhile runs right after. The first upload, the
/// download of an account's record, and leaving are here too.
@MainActor
@Observable
final class SyncRunner {

    /// Unchecked: `SyncTrouble` is a Kotlin enum entry, which never changes.
    enum Outcome: Equatable, @unchecked Sendable {
        /// Not set up here.
        case off
        case synced
        /// Stopped, for the trouble the `device` store keeps; nil when the next round goes on by itself.
        case stopped(SyncTrouble?)
        /// The server no longer knows this sign-in; the account is forgotten.
        case signedOut
        /// This device's own database failed.
        case failed
    }

    /// An account's record as downloaded, nothing of it applied yet.
    struct Download {
        let entries: [IncomingEntry]
        let appliedSeq: Int64
        /// Nil for an account that holds nothing.
        let anchor: Anchor?
        let snapshotDeviceId: String?
        let logAfterSnapshotEmpty: Bool
    }

    enum SetupResult {
        case done
        /// Another device set the account up first.
        case accountHasRecord
        case failed(Outcome)
    }

    private struct Stop: Error { let outcome: Outcome }
    private struct HasRecord: Error {}

    /// The writer of a snapshot's rows: no device, so its habits are never skipped.
    static let snapshotDevice = ""

    private static let mib = 1024 * 1024
    private static let partBytes = 2 * mib
    private static let maxSnapshotBytes = 16 * mib
    private static let maxUnpackedBytes = 64 * mib
    private static let uploadAttempts = 2

    /// A round is under way, whoever started it.
    private(set) var running = false
    /// Rounds ended since the app opened, whoever started them.
    private(set) var roundsEnded = 0

    @ObservationIgnored private let api: SyncAPI
    @ObservationIgnored private let store: DeviceStore
    @ObservationIgnored private let local: LocalRecord
    @ObservationIgnored private let newId: () -> String
    @ObservationIgnored private let now: () -> Date
    @ObservationIgnored private let onApplied: (LocalRecord.Applied) -> Void
    /// Hears how each round ended.
    @ObservationIgnored private let onRound: (Outcome) -> Void

    @ObservationIgnored private var current: Task<Outcome, Never>?
    @ObservationIgnored private var again = false
    @ObservationIgnored private var holdUntil: Int64 = 0
    @ObservationIgnored private var snapshotTooLarge = false

    init(
        api: SyncAPI, store: DeviceStore, local: LocalRecord, newId: @escaping () -> String,
        now: @escaping () -> Date = Date.init, onApplied: @escaping (LocalRecord.Applied) -> Void,
        onRound: @escaping (Outcome) -> Void = { _ in }
    ) {
        self.api = api
        self.store = store
        self.local = local
        self.newId = newId
        self.now = now
        self.onApplied = onApplied
        self.onRound = onRound
    }

    /// Runs a round soon, or once more after the one running.
    func requestRound() {
        if current != nil {
            again = true
        } else {
            Task { await sync() }
        }
    }

    /// Runs a round, after the one running if there is one. The round is a task of its own: a caller
    /// that goes away leaves it to finish.
    @discardableResult
    func sync() async -> Outcome {
        while let running = current { _ = await running.value }
        let task = Task {
            var outcome = await round()
            var rejoins = 0
            // A round that met its account again (`rejoin`) stops there, and is run once more.
            while again, outcome == .synced || (outcome == .stopped(nil) && rejoins == 0) {
                if outcome == .stopped(nil) { rejoins += 1 }
                outcome = await round()
            }
            current = nil
            return outcome
        }
        current = task
        return await task.value
    }

    /// Whether changes made here wait on a push.
    func owesPush() throws -> Bool { try !local.outboxEntries().isEmpty }

    /// Clears a pause: an account read shows the purchase, or a newer build may read what stopped it.
    func resume(entitled: Bool) {
        let trouble = store.lastSyncProblem
        if trouble == .updateNeeded || (entitled && trouble == .notEntitled) { store.lastSyncProblem = nil }
    }

    private func round() async -> Outcome {
        again = false
        let outcome: Outcome
        do {
            guard try local.isOn(), store.token != nil else {
                onRound(.off)
                return .off
            }
            if Clock.nowMs(now()) < holdUntil { return .stopped(.rateLimited) }
            if let trouble = store.lastSyncProblem, trouble == .notEntitled || trouble == .updateNeeded {
                return .stopped(trouble)
            }
            running = true
            outcome = try await runRound()
        } catch let stop as Stop {
            outcome = stop.outcome
        } catch {
            Diagnostics.record("SyncRunner.round", error)
            outcome = .failed
        }
        running = false
        roundsEnded += 1
        onRound(outcome)
        return outcome
    }

    private func runRound() async throws -> Outcome {
        if store.links.get(rel: SyncRelations.shared.LOG) == nil { _ = try await step(.other, await api.refreshLinks()) }
        let due = try await push()
        try await pull()
        try await lease()
        if let due, !snapshotTooLarge, try local.outboxEntries().isEmpty, let position = try local.position() {
            _ = try await uploadSnapshot(
                try local.snapshot(), throughSeq: position.appliedSeq, anchor: position.anchor, due: due
            )
        }
        store.lastSyncedAt = KotlinLong(value: Clock.nowMs(now()))
        // A snapshot past the cap is the one note a round that went through keeps.
        store.lastSyncProblem = snapshotTooLarge ? .snapshotTooLarge : nil
        return .synced
    }

    // MARK: Setup

    /// The first device of an account uploads its record as a snapshot, or, past the snapshot's cap, as
    /// log entries; sync is then on.
    func setupUpload() async throws -> SetupResult {
        do {
            let record = try local.snapshot()
            if let id = try await uploadSnapshot(record, throughSeq: 0, anchor: nil, due: nil) {
                try local.start(sent: record, appliedSeq: 0, anchor: Anchor(seq: 0, id: id))
                return .done
            }
            return snapshotTooLarge ? try await setupPush(record) : .failed(.stopped(store.lastSyncProblem))
        } catch is HasRecord {
            return .accountHasRecord
        } catch let stop as Stop {
            return .failed(stop.outcome)
        }
    }

    private func setupPush(_ record: ChangeSet) async throws -> SetupResult {
        let entries = try record.split().map {
            OutgoingEntry(
                entryId: newId(), recordSchemaVersion: RecordSchema.shared.VERSION,
                changeSet: try RecordCodec.shared.encode(changeSet: $0)
            )
        }
        var anchor: Anchor?
        for page in pages(entries) {
            switch await api.push(page, anchor: anchor) {
            case let .ok(reply): anchor = Self.newest(reply) ?? anchor
            case let .refused(problem):
                if problem.code == .accountHasRecord { return .accountHasRecord }
                try await refused(problem, .push)
            case let .unreachable(why): try unreachable(why)
            }
        }
        guard let anchor else { return .failed(.stopped(.clientError)) }
        try local.start(sent: record, appliedSeq: 0, anchor: anchor)
        return .done
    }

    /// Downloads the account's whole record, applying nothing.
    func fetch() async throws -> Result<Download, FetchFailure> {
        do {
            return .success(try await download())
        } catch let stop as Stop {
            return .failure(FetchFailure(outcome: stop.outcome))
        }
    }

    struct FetchFailure: Error { let outcome: Outcome }

    // MARK: Push

    /// Pushes what waits; returns the link to a snapshot the server asks for.
    private func push() async throws -> HalLink? {
        var due: HalLink?
        for page in pages(try local.outboxEntries()) { due = try await pushPage(page) ?? due }
        return due
    }

    private func pages(_ entries: [OutgoingEntry]) -> [[OutgoingEntry]] {
        OutboxSplit.shared.pages(entries: entries, maxBytes: OutboxSplit.shared.MAX_PUSH_BYTES)
    }

    private func pushPage(_ page: [OutgoingEntry]) async throws -> HalLink? {
        guard let position = try local.position() else { throw Stop(outcome: .off) }
        switch await api.push(page, anchor: position.anchor) {
        case let .ok(reply):
            if let newest = Self.newest(reply) { try local.confirm(Array(reply.seqs.keys), anchor: newest) }
            return reply.snapshotDue
        case let .refused(problem):
            guard problem.code == .tooLarge, page.count > 1 else { try await refused(problem, .push) }
            let half = page.count / 2
            let first = try await pushPage(Array(page.prefix(half)))
            return try await pushPage(Array(page.dropFirst(half))) ?? first
        case let .unreachable(why): try unreachable(why)
        }
    }

    private static func newest(_ reply: PushReplyRep) -> Anchor? {
        reply.seqs.max { $0.value.int64Value < $1.value.int64Value }
            .map { Anchor(seq: $0.value.int64Value, id: $0.key) }
    }

    // MARK: Pull

    private func pull() async throws {
        var next: HalLink?
        var caughtUp = false
        while true {
            guard let position = try local.position() else { throw Stop(outcome: .off) }
            switch await api.pull(after: position.appliedSeq, anchor: position.anchor, next: next) {
            case let .ok(page):
                try apply(page)
                guard let following = page.next, !page.entries.isEmpty else { return }
                next = following
            case let .refused(problem):
                guard problem.code == .logTrimmed, !caughtUp else { try await refused(problem, .pull) }
                caughtUp = true
                try await catchUp()
                next = nil
            case let .unreachable(why): try unreachable(why)
            }
        }
    }

    private func apply(_ page: LogPageRep) throws {
        let (readable, stop) = decode(page.entries)
        if let last = readable.last {
            onApplied(try local.applyPage(
                readable, appliedSeq: last.seq, anchor: Anchor(seq: last.seq, id: last.entryId)
            ))
        }
        if let stop { try stopWith(stop) }
    }

    /// Catches up through a snapshot when the log no longer reaches back to this device's place.
    private func catchUp() async throws {
        guard let snapshot = try await step(.pull, await api.latestSnapshot()) else { try unreachable(.server) }
        let entry = try await entry(of: snapshot)
        onApplied(try local.applyPage(
            [entry], appliedSeq: snapshot.throughSeq, anchor: Anchor(seq: snapshot.throughSeq, id: snapshot.snapshotId)
        ))
    }

    // MARK: The lease

    /// Takes the lease of a session opened here without one, and releases one whose session is over.
    private func lease() async throws {
        let open = try local.openSession()
        if let open, open.startDeviceId == nil || open.startDeviceId == store.deviceId, store.leaseSessionId != open.id {
            let expiresAt = LeaseRules.shared.expiresAt(session: open.shared.session)
            switch await api.takeLease(sessionId: open.id, expiresAtMs: expiresAt) {
            case .ok: store.leaseSessionId = open.id
            case let .refused(problem): try await forgetIfSignedOut(problem)
            case .unreachable: break
            }
        }
        guard let held = store.leaseSessionId, held != open?.id else { return }
        switch await api.releaseLease(sessionId: held) {
        case .ok: store.leaseSessionId = nil
        case let .refused(problem):
            if problem.code == .leaseChanged {
                store.leaseSessionId = nil
            } else {
                try await forgetIfSignedOut(problem)
            }
        case .unreachable: break
        }
    }

    private func forgetIfSignedOut(_ problem: SyncProblem) async throws {
        if problem.code == .signedOut { try await refused(problem, .other) }
    }

    // MARK: Snapshots

    /// Uploads `record` as a snapshot in parts; returns its id, or nil when it is dropped or past the cap.
    private func uploadSnapshot(
        _ record: ChangeSet, throughSeq: Int64, anchor: Anchor?, due: HalLink?
    ) async throws -> String? {
        let text = try RecordCodec.shared.encode(changeSet: record)
        guard let content = await Gzip.pack(Data(text.utf8)) else { throw Stop(outcome: .failed) }
        guard content.count <= Self.maxSnapshotBytes else { return pastCap() }
        let id = newId()
        let parts = stride(from: 0, to: content.count, by: Self.partBytes).map {
            content.subdata(in: $0..<min($0 + Self.partBytes, content.count))
        }
        let body = SyncBodies.shared.snapshot(
            snapshotId: id, throughSeq: throughSeq, recordSchemaVersion: RecordSchema.shared.VERSION,
            partCount: Int32(parts.count), sizeBytes: Int64(content.count)
        )
        for attempt in 1...Self.uploadAttempts {
            for (index, part) in parts.enumerated() {
                try await step(.snapshotUpload, await api.sendPart(snapshotId: id, index + 1, part))
            }
            switch await api.storeSnapshot(body, anchor: anchor, due: due) {
            case .ok: return id
            case let .unreachable(why): try unreachable(why)
            case let .refused(problem):
                if problem.code == .accountHasRecord { throw HasRecord() }
                switch RoundRules.shared.actionFor(code: problem.code, step: .snapshotUpload) {
                case .resendParts: if attempt == Self.uploadAttempts { try unreachable(.server) }
                case .dropSnapshot: return nil
                case .snapshotTooLarge: return pastCap()
                default: try await refused(problem, .snapshotUpload)
                }
            }
        }
        return nil
    }

    private func pastCap() -> String? {
        snapshotTooLarge = true
        store.lastSyncProblem = .snapshotTooLarge
        return nil
    }

    private func download() async throws -> Download {
        let snapshot = try await step(.other, await api.latestSnapshot())
        var entries: [IncomingEntry] = []
        var anchor: Anchor?
        var after: Int64 = 0
        if let snapshot {
            entries.append(try await entry(of: snapshot))
            anchor = Anchor(seq: snapshot.throughSeq, id: snapshot.snapshotId)
            after = snapshot.throughSeq
        }
        var next: HalLink?
        var logEntries = 0
        repeat {
            let page = try await step(.pull, await api.pull(after: after, anchor: nil, next: next))
            let (readable, stop) = decode(page.entries)
            if let stop { try stopWith(stop) }
            entries += readable
            logEntries += readable.count
            if let last = readable.last {
                anchor = Anchor(seq: last.seq, id: last.entryId)
                after = last.seq
            }
            next = page.entries.isEmpty ? nil : page.next
        } while next != nil
        return Download(
            entries: entries, appliedSeq: after, anchor: anchor, snapshotDeviceId: snapshot?.deviceId,
            logAfterSnapshotEmpty: logEntries == 0
        )
    }

    /// The server's log is not the one this device was in (a server restore): the account is met again,
    /// this record uploaded if it holds none.
    private func rejoin() async throws {
        let download = try await download()
        if let anchor = download.anchor {
            onApplied(try local.rejoin(download.entries, appliedSeq: download.appliedSeq, anchor: anchor))
        } else {
            let record = try local.snapshot()
            do {
                guard let id = try await uploadSnapshot(record, throughSeq: 0, anchor: nil, due: nil) else {
                    throw Stop(outcome: .stopped(store.lastSyncProblem))
                }
                try local.start(sent: record, appliedSeq: 0, anchor: Anchor(seq: 0, id: id))
            } catch is HasRecord {
                // Another device rejoined first: the next round takes the other path.
                requestRound()
                throw Stop(outcome: .stopped(nil))
            }
        }
        store.leaseSessionId = nil
        requestRound()
    }

    private func entry(of snapshot: SnapshotRep) async throws -> IncomingEntry {
        var content = Data()
        for partNo in 0..<Int(snapshot.partCount) {
            content.append(try await step(.pull, await api.snapshotPart(snapshot, partNo + 1)))
        }
        guard Int64(content.count) == snapshot.sizeBytes else { try unreachable(.server) }
        guard let unpacked = await Gzip.unpack(content, limit: Self.maxUnpackedBytes) else {
            try stopWith(.undecodableEntry)
        }
        let decoded = RecordCodec.shared.decode(
            text: String(decoding: unpacked, as: UTF8.self), recordSchemaVersion: snapshot.recordSchemaVersion
        )
        guard let valid = decoded as? RecordCodecDecodedValid else { try stopWith(Self.trouble(decoded)) }
        return IncomingEntry(
            seq: snapshot.throughSeq, entryId: snapshot.snapshotId, deviceId: Self.snapshotDevice,
            changeSet: valid.changeSet
        )
    }

    // MARK: Refusals

    /// The entries up to the first this build cannot read, and why it stops there.
    private func decode(_ entries: [LogEntryRep]) -> ([IncomingEntry], SyncTrouble?) {
        var readable: [IncomingEntry] = []
        for entry in entries {
            let decoded = RecordCodec.shared.decode(
                text: entry.changeSet, recordSchemaVersion: entry.recordSchemaVersion
            )
            guard let valid = decoded as? RecordCodecDecodedValid else { return (readable, Self.trouble(decoded)) }
            readable.append(IncomingEntry(
                seq: entry.seq, entryId: entry.entryId, deviceId: entry.deviceId, changeSet: valid.changeSet
            ))
        }
        return (readable, nil)
    }

    private static func trouble(_ decoded: RecordCodecDecoded) -> SyncTrouble {
        decoded is RecordCodecDecodedNewer ? .updateNeeded : .undecodableEntry
    }

    @discardableResult
    private func step<T>(_ step: RoundRules.Step, _ result: APIResult<T>) async throws -> T {
        switch result {
        case let .ok(value): return value
        case let .refused(problem): try await refused(problem, step)
        case let .unreachable(why): try unreachable(why)
        }
    }

    private func stopWith(_ trouble: SyncTrouble) throws -> Never {
        store.lastSyncProblem = trouble
        throw Stop(outcome: .stopped(trouble))
    }

    private func unreachable(_ why: NoAnswer) throws -> Never {
        try stopWith(why == .server ? .serverFailure : .noNetwork)
    }

    private func refused(_ problem: SyncProblem, _ step: RoundRules.Step) async throws -> Never {
        let action = RoundRules.shared.actionFor(code: problem.code, step: step)
        switch action {
        case .forget:
            try forgetAccount(signedOut: true)
            throw Stop(outcome: .signedOut)
        case .hold:
            holdUntil = Clock.nowMs(now()) + RoundRules.shared.holdMs(retryAfterSeconds: problem.retryAfterSeconds)
            try stopWith(.rateLimited)
        case .rejoin:
            try await rejoin()
            throw Stop(outcome: .stopped(nil))
        case .rereadAccount:
            _ = await api.account()
            try unreachable(.server)
        default:
            try stopWith(RoundRules.shared.troubleFor(action: action) ?? .clientError)
        }
    }

    /// Forgets the account here, keeping the record. `signedOut`: the server ended it, which the Sync
    /// screen then says of a device that was set up.
    func forgetAccount(signedOut: Bool) throws {
        let wasSetUp = try local.isOn()
        let deleted = store.deletionDueAt.map { $0.int64Value <= Clock.nowMs(now()) } ?? false
        try local.forget()
        store.forgetAccount(note: !signedOut || !wasSetUp ? nil : deleted ? .accountDeleted : .signedOut)
    }

    /// Pushes one change set ahead of the outbox, for a check-out another device must hear of first.
    func pushNow(entryId: String, _ changeSet: ChangeSet) async throws -> APIResult<Int64> {
        guard let position = try local.position() else { return .unreachable(.offline) }
        let entry = OutgoingEntry(
            entryId: entryId, recordSchemaVersion: RecordSchema.shared.VERSION,
            changeSet: try RecordCodec.shared.encode(changeSet: changeSet)
        )
        return await api.push([entry], anchor: position.anchor).map { $0.seqs[entryId]?.int64Value }
    }
}
