import Foundation
import Observation
import Shared

/// The Sync screen's state, as Android's `SyncViewModel`: the shared setup flow (`SyncSetup`) step
/// by step, then where sync stands once it is on. Each step's server call runs here; the step moves
/// only when the call succeeds, and the progress is saved after every move, so leaving the screen
/// and coming back resumes at the same step. One instance lives as long as the app, so a purchase
/// approved later (Ask to Buy) is taken up whether or not the screen is open, and a call still running
/// when the screen is left finishes all the same.
///
/// While a call runs, `working` names the action, whose button says so in its own words: the app
/// draws no spinner. Nothing else waits on it. A call that fails leaves a `Problem` and the step where
/// it was, so the step's own button is the retry; nothing is retried by itself. Once setup has finished
/// there is no way back out: sync stays on. Before then Cancel abandons the sign-in
/// (`SyncRunner.abandonSetup`) and the flow starts over, interrupting any call still running.
///
/// The same flow serves first run's sign-in (`JoinAccountView`) while `joining` is set. The device
/// there holds nothing of its own, so the merge preview is not drawn: reaching it, or `.done`,
/// starts the download, which is retried until the account's record has arrived.
@MainActor
@Observable
final class SyncModel {
    /// A call failed, or the last round did; the screen says which way and offers the way on.
    enum Problem: Equatable {
        /// No network, or the server's name did not resolve.
        case offline
        /// The server took too long.
        case timeout
        /// The server failed, or refused in a way the app has no answer to.
        case server
        /// Too many codes asked for; a new one waits out `resendWaitSeconds`.
        case rateLimited
        case badCode, codeExpired, notPaid, purchaseFailed, updateNeeded
        /// The server no longer knows this device's sign-in; the flow has started over.
        case signedOut
        /// Something on this device failed: its database or Keychain.
        case device
    }

    /// The action a running call belongs to, which its button names while it runs.
    enum Action: Equatable {
        case sendCode, resendCode, signIn, buy, restore, merge, sync, cancel
    }

    /// One device of the account, for the list on the finished page.
    struct DeviceRow: Equatable, Identifiable {
        let id: String
        let name: String?
        let platform: String?
        let lastSeenAt: Int64
        let isThisDevice: Bool
    }

    /// Where sync stands here, for the finished page (`SyncRunner.Status`).
    struct Status: Equatable {
        let lastSyncedAt: Int64?
        let problem: Problem?
        let owesPush: Bool
    }

    /// How long a new code waits after one was sent, or after too many were asked for.
    static let resendWaitSeconds = 60

    private(set) var progress = SetupProgress(step: .email, email: nil, accountHasRecord: false)
    private(set) var loaded = false
    private(set) var working: Action?
    private(set) var problem: Problem?
    /// The store's price, on the introduction and the purchase step.
    private(set) var price: String?
    /// On the merge preview: what the account's record adds here.
    private(set) var preview: SyncRunner.Preview?
    /// The merge preview is on its way; Merge waits for it, and for nothing once it has answered.
    private(set) var loadingPreview = false
    /// A purchase waiting on approval or a slow payment method.
    private(set) var pending = false
    /// Whether first run is joining an account, kept in `sync.sqlite` across launches.
    private(set) var joining = false
    /// Failed attempts at a first-run join's download, since the app opened.
    private(set) var downloadFailures = 0
    /// Seconds until a code may be asked for again; 0 when it may.
    private(set) var codeWait = 0
    /// On `.done`: where sync stands.
    private(set) var status: Status?
    /// On `.done`: the account's devices, this one first; nil when the server could not say.
    private(set) var devices: [DeviceRow]?

    var busy: Bool { working != nil }

    /// A round is under way, whoever started it.
    var syncing: Bool { runner.running }

    /// Rounds ended since the app opened, whoever started them (`SyncRunner.roundsEnded`).
    var roundsEnded: Int { runner.roundsEnded }

    /// On a first-run join: the account's record is being fetched, and there is no way back.
    var downloading: Bool { joining && (progress.step == .mergePreview || progress.step == .done) }

    @ObservationIgnored private let api: SyncAPI
    @ObservationIgnored private let store: SyncStore
    @ObservationIgnored private let runner: SyncRunner
    @ObservationIgnored private let purchases: SyncPurchases
    /// Waits one second of the code's countdown; tests pass their own.
    @ObservationIgnored private let tick: () async -> Void
    /// The step running now, for Cancel and the join's Back to interrupt.
    @ObservationIgnored private var current: Task<Void, Error>?
    @ObservationIgnored private var countdown: Task<Void, Never>?

    init(
        api: SyncAPI, store: SyncStore, runner: SyncRunner, purchases: SyncPurchases,
        tick: @escaping () async -> Void = { try? await Task.sleep(for: .seconds(1)) }
    ) {
        self.api = api
        self.store = store
        self.runner = runner
        self.purchases = purchases
        self.tick = tick
        joining = (try? store.joiningFromFirstRun()) ?? false
        purchases.listen { [weak self] proof in await self?.purchased(elsewhere: proof) }
    }

    /// Reads where setup stands, then loads what the step shows (the price, the merge preview, the
    /// finished page's status) without holding the screen busy: the store or the server may take
    /// seconds to answer, and the screen and its back button stay live meanwhile. A join that stopped
    /// on its download picks it up again, busy, as it has no way back.
    func onAppear() async {
        if problem != .signedOut { problem = nil }
        do {
            progress = try store.progress()
        } catch {
            problem = .device
            return
        }
        loaded = true
        await enter(progress.step)
        if downloading { await step(nil) { try await self.download() } }
    }

    func submitEmail(_ email: String) async {
        await step(.sendCode) {
            guard self.codeWait == 0 else { return }
            let trimmed = email.trimmingCharacters(in: .whitespacesAndNewlines)
            switch await self.api.sendCode(email: trimmed) {
            case .ok:
                try await self.move(SetupEventCodeSent(email: trimmed))
                self.startCodeWait()
            case let other: try self.fail(other)
            }
        }
    }

    /// "Send a new code" on the code step: the same email, the step unchanged.
    func resendCode() async {
        await step(.resendCode) {
            guard let email = self.progress.email, self.codeWait == 0 else { return }
            switch await self.api.sendCode(email: email) {
            case .ok: self.startCodeWait()
            case let other: try self.fail(other)
            }
        }
    }

    func changeEmail() async {
        await step(nil) { try await self.move(SetupEventChangeEmail.shared) }
    }

    func submitCode(_ code: String) async {
        await step(.signIn) {
            guard let email = self.progress.email else { return }
            let deviceId = try self.store.deviceId()
            let trimmed = code.trimmingCharacters(in: .whitespacesAndNewlines)
            switch await self.api.signIn(email: email, code: trimmed, deviceId: deviceId) {
            case let .ok(reply):
                try Task.checkCancellation()
                self.store.setToken(reply.token)
                try self.store.setAccountId(reply.accountId)
                try await self.move(SetupEventSignedIn(entitled: reply.entitled, accountHasRecord: reply.accountHasRecord))
            case let other: try self.fail(other)
            }
        }
    }

    func buy() async {
        await step(.buy) {
            guard let accountId = try self.store.accountId() else { return }
            switch await self.purchases.buy(accountId: accountId) {
            case let .purchased(proof): try await self.verify(proof)
            case .pending: self.pending = true
            case .cancelled: break
            case .failed: self.problem = .purchaseFailed
            }
        }
    }

    /// "Restore purchase": the account's own entitlement, else a purchase this Apple Account holds.
    func restore() async {
        await step(.restore) {
            guard let token = self.store.token else { return }
            switch await self.api.entitlement(token: token) {
            case .ok(true): try await self.entitle()
            case .ok(false):
                if let proof = await self.purchases.owned() { try await self.verify(proof) } else { self.problem = .notPaid }
            case let other: try self.fail(other)
            }
        }
    }

    /// Joins the account: the seed habit is settled first (`SyncRunner.join`), and only then is sync on.
    func confirmMerge() async {
        await step(.merge) {
            let joined = await self.runner.join()
            guard joined == .synced else { return try self.show(joined) }
            try await self.move(SetupEventMergeConfirmed.shared)
        }
    }

    func syncNow() async {
        await step(.sync) {
            try self.show(await self.runner.sync())
            await self.refreshStatus()
        }
    }

    /// First run's sign-in: the setup flow begins, and the app stays on it until the record arrives.
    func startJoin() async {
        await step(nil) {
            try self.store.setJoiningFromFirstRun(true)
            self.joining = true
            self.downloadFailures = 0
        }
    }

    /// Back to naming, signed out, interrupting any call. Refused once the download has begun.
    func leaveJoin() async {
        guard !downloading else { return }
        await interrupt { try await self.abandon() }
    }

    /// "Cancel" before setup has finished: the sign-in is abandoned, and the flow starts over.
    func cancelSetup() async {
        guard progress.step != .done else { return }
        await interrupt { try await self.abandon() }
    }

    /// Signs out only a setup that is still unfinished: one interrupted after it reached `.done` keeps
    /// sync on, and the page shows it.
    private func abandon() async throws {
        if await runner.abandonSetup() {
            try signOutHere()
        } else {
            progress = try store.progress()
            await enter(progress.step)
        }
    }

    /// A round started anywhere has ended while the finished page is open. One that found the
    /// sign-in gone (the runner has already forgotten the account) starts the flow over, saying why.
    func roundEnded() async {
        guard progress.step == .done, !joining else { return }
        if runner.status() == nil {
            do { try signedOut() } catch { problem = .device }
        } else {
            await refreshStatus()
        }
    }

    /// "Try again" on the download page.
    func retryDownload() async {
        await step(nil) { try await self.download() }
    }

    /// Brings the account's record here: the seed habit takes its account's identity
    /// (`SyncRunner.join`), then a full round pulls the rest. Only a round that synced ends the join.
    private func download() async throws {
        switch progress.step {
        case .mergePreview:
            let joined = await runner.join()
            // Arriving at `.done` runs the round, through `move`.
            guard joined == .synced else { return try downloadFailed(joined) }
            try await move(SetupEventMergeConfirmed.shared)
        case .done:
            let outcome = await runner.sync()
            guard outcome == .synced else { return try downloadFailed(outcome) }
            try store.setJoiningFromFirstRun(false)
            joining = false
            downloadFailures = 0
        default:
            break
        }
    }

    private func downloadFailed(_ outcome: SyncRunner.Outcome) throws {
        downloadFailures += 1
        // A round with sync off has nothing to say; it still failed to bring the record.
        if outcome == .off { problem = .offline } else { try show(outcome) }
    }

    private func show(_ outcome: SyncRunner.Outcome) throws {
        guard !Task.isCancelled else { return }
        switch outcome {
        case let .unreachable(why): problem = Self.problem(why)
        case .updateNeeded: problem = .updateNeeded
        // The runner has already forgotten the account; the screen starts over.
        case .signedOut: try signedOut()
        case .synced, .off: break
        }
    }

    private func signOutHere() throws {
        try store.signOut()
        countdown?.cancel()
        codeWait = 0
        progress = SetupProgress(step: .email, email: nil, accountHasRecord: false)
        preview = nil
        pending = false
        joining = false
        status = nil
        devices = nil
    }

    /// The server forgot this sign-in: the flow starts over, saying why.
    private func signedOut() throws {
        try signOutHere()
        problem = .signedOut
    }

    /// A purchase completed outside `buy` (approved later, or made on another device): taken up when
    /// the flow is waiting on it, and its transaction finished once the server has it.
    private func purchased(elsewhere proof: String) async {
        guard (try? store.progress())?.step == .purchase else { return }
        await step(nil) { try await self.verify(proof) }
    }

    /// Leaves the purchase step, asking first whether the account holds a record: another device may
    /// have set it up while this one paid, and this one then merges into it.
    private func entitle() async throws {
        guard let accountHasRecord = await runner.accountHasRecord() else {
            problem = .offline
            return
        }
        try await move(SetupEventEntitled(accountHasRecord: accountHasRecord))
    }

    private func verify(_ proof: String) async throws {
        guard let token = store.token else { return }
        switch await api.verifyPurchase(token: token, productId: SyncProduct.id, proof: proof) {
        case .ok(true):
            await purchases.finish(proof)
            try await entitle()
        case .ok(false): problem = .purchaseFailed
        case let other: try fail(other)
        }
    }

    /// Moves the flow on; arriving at `.done` runs sync's first round. On a first-run join, arriving
    /// at the merge preview or `.done` starts the download instead. A step interrupted meanwhile moves
    /// nothing.
    private func move(_ event: SetupEvent) async throws {
        try Task.checkCancellation()
        let previous = progress.step
        let next = SyncSetup.shared.next(progress: progress, event: event)
        try store.saveProgress(next)
        progress = next
        pending = false
        await enter(next.step)
        if downloading {
            if previous != next.step { try await download() }
        } else if previous != .done && next.step == .done {
            try show(await runner.sync())
            await refreshStatus()
        }
    }

    /// Loads what a step shows on arrival. A preview that answers after setup has moved on is dropped.
    private func enter(_ step: SetupStep) async {
        switch step {
        case .email, .purchase:
            // The email step's introduction states the price too.
            preview = nil
            price = await purchases.price()
        case .mergePreview:
            // A first-run join draws no preview: the device has nothing of its own to merge.
            loadingPreview = !joining
            let fetched = joining ? nil : await runner.preview()
            loadingPreview = false
            if progress.step == step { preview = fetched }
        case .done:
            preview = nil
            if !joining { await refreshStatus() }
        default:
            preview = nil
        }
    }

    /// Reads where sync stands and the account's devices, for the finished page.
    private func refreshStatus() async {
        guard let found = runner.status() else { return }
        status = Status(
            lastSyncedAt: found.lastSyncedAt, problem: found.problem.flatMap(Self.problem(of:)), owesPush: found.owesPush
        )
        let deviceId = try? store.deviceId()
        devices = await runner.devices()?
            .map {
                DeviceRow(
                    id: $0.deviceId, name: $0.name, platform: $0.platform, lastSeenAt: $0.lastSeenAt,
                    isThisDevice: $0.deviceId == deviceId
                )
            }
            .sorted { ($0.isThisDevice ? 1 : 0, $0.lastSeenAt) > ($1.isThisDevice ? 1 : 0, $1.lastSeenAt) }
    }

    private func fail<T>(_ result: APIResult<T>) throws {
        guard !Task.isCancelled else { return }
        switch result {
        case .ok: return
        case let .unreachable(why): problem = Self.problem(why)
        case let .refused(error):
            switch error {
            case APIErrors.badCode: problem = .badCode
            case APIErrors.codeExpired: problem = .codeExpired
            case APIErrors.notEntitled: problem = .notPaid
            case APIErrors.purchaseInvalid: problem = .purchaseFailed
            case APIErrors.rateLimited:
                problem = .rateLimited
                startCodeWait()
            case APIErrors.signedOut: try signedOut()
            default: problem = .server
            }
        }
    }

    /// Holds Send code and Send a new code for `resendWaitSeconds`, counting down.
    private func startCodeWait() {
        countdown?.cancel()
        codeWait = Self.resendWaitSeconds
        countdown = Task { [weak self] in
            for left in stride(from: Self.resendWaitSeconds, to: 0, by: -1) {
                guard let self, !Task.isCancelled else { return }
                self.codeWait = left
                await self.tick()
            }
            guard !Task.isCancelled else { return }
            self?.codeWait = 0
        }
    }

    /// Runs one step's work with `action` working, clearing the last problem first. One at a time: a
    /// tap while a step runs is dropped. A database or Keychain failure is said as this device's.
    private func step(_ action: Action?, _ work: @escaping () async throws -> Void) async {
        guard !busy, current == nil else { return }
        working = action
        if problem != .signedOut || action != nil { problem = nil }
        let task = Task { try await work() }
        current = task
        do {
            try await task.value
        } catch is CancellationError {
        } catch {
            if !task.isCancelled { problem = .device }
        }
        // An interrupted step's place has been taken; it leaves the state to what took it.
        if current == task {
            current = nil
            working = nil
        }
    }

    /// Stops the step running, if any, then runs `work` in its place. Never dropped.
    private func interrupt(_ work: @escaping () async throws -> Void) async {
        let running = current
        current = nil
        working = .cancel
        problem = nil
        running?.cancel()
        _ = await running?.result
        do {
            try await work()
        } catch {
            problem = .device
        }
        working = nil
    }

    static func problem(_ why: NoAnswer) -> Problem {
        switch why {
        case .offline: .offline
        case .timeout: .timeout
        case .server: .server
        }
    }

    private static func problem(of outcome: SyncRunner.Outcome) -> Problem? {
        switch outcome {
        case let .unreachable(why): problem(why)
        case .updateNeeded: .updateNeeded
        default: nil
        }
    }
}
