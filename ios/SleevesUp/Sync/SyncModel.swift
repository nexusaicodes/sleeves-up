import Foundation
import Observation
import Shared

/// The Sync screen's state, as Android's `SyncViewModel`: the shared setup flow (`SyncSetup`) step
/// by step, then sync's controls once it is on. Each step's server call runs here; the step moves
/// only when the call succeeds, and the progress is saved after every move, so leaving the screen
/// and coming back resumes at the same step. One instance lives as long as the app, so a purchase
/// approved later (Ask to Buy) is taken up whether or not the screen is open.
///
/// The same flow serves first run's sign-in (`JoinAccountView`) while `joining` is set. The device
/// there holds nothing of its own, so the merge preview is not drawn: reaching it, or `.done`,
/// starts the download, which is retried until the account's record has arrived.
@MainActor
@Observable
final class SyncModel {
    /// A step's call failed; the screen says which way.
    enum Problem: Equatable {
        case unreachable, badCode, codeExpired, notPaid, purchaseFailed, updateNeeded
    }

    private(set) var progress = SetupProgress(step: .email, email: nil, accountHasRecord: false)
    private(set) var loaded = false
    private(set) var busy = false
    private(set) var problem: Problem?
    /// The store's price, on the purchase step.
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

    /// On a first-run join: the account's record is being fetched, and there is no way back.
    var downloading: Bool { joining && (progress.step == .mergePreview || progress.step == .done) }

    @ObservationIgnored private let api: SyncAPI
    @ObservationIgnored private let store: SyncStore
    @ObservationIgnored private let runner: SyncRunner
    @ObservationIgnored private let purchases: SyncPurchases

    init(api: SyncAPI, store: SyncStore, runner: SyncRunner, purchases: SyncPurchases) {
        self.api = api
        self.store = store
        self.runner = runner
        self.purchases = purchases
        joining = (try? store.joiningFromFirstRun()) ?? false
        purchases.listen { [weak self] proof in await self?.purchased(elsewhere: proof) }
    }

    /// Reads where setup stands, then loads what the step shows (the price, the merge preview)
    /// without holding the screen busy: the store or the server may take seconds to answer, and the
    /// screen and its back button stay live meanwhile. A join that stopped on its download picks it
    /// up again, busy, as it has no way back.
    func onAppear() async {
        problem = nil
        do {
            progress = try store.progress()
        } catch {
            problem = .unreachable
            return
        }
        loaded = true
        await enter(progress.step)
        if downloading { await step { try await self.download() } }
    }

    func submitEmail(_ email: String) async {
        await step {
            let trimmed = email.trimmingCharacters(in: .whitespacesAndNewlines)
            switch await self.api.sendCode(email: trimmed) {
            case .ok: try await self.move(SetupEventCodeSent(email: trimmed))
            case let other: self.fail(other)
            }
        }
    }

    func changeEmail() async {
        await step { try await self.move(SetupEventChangeEmail.shared) }
    }

    func submitCode(_ code: String) async {
        await step {
            guard let email = self.progress.email else { return }
            let deviceId = try self.store.deviceId()
            let trimmed = code.trimmingCharacters(in: .whitespacesAndNewlines)
            switch await self.api.signIn(email: email, code: trimmed, deviceId: deviceId) {
            case let .ok(reply):
                self.store.setToken(reply.token)
                try self.store.setAccountId(reply.accountId)
                try await self.move(SetupEventSignedIn(entitled: reply.entitled, accountHasRecord: reply.accountHasRecord))
            case let other: self.fail(other)
            }
        }
    }

    func buy() async {
        await step {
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
        await step {
            guard let token = self.store.token else { return }
            switch await self.api.entitlement(token: token) {
            case .ok(true): try await self.entitle()
            case .ok(false):
                if let proof = await self.purchases.owned() { try await self.verify(proof) } else { self.problem = .notPaid }
            case let other: self.fail(other)
            }
        }
    }

    /// Joins the account: the seed habit is settled first (`SyncRunner.join`), and only then is sync on.
    func confirmMerge() async {
        await step {
            let joined = await self.runner.join()
            guard joined == .synced else { return try self.show(joined) }
            try await self.move(SetupEventMergeConfirmed.shared)
        }
    }

    func syncNow() async {
        await step { try self.show(await self.runner.sync()) }
    }

    /// First run's sign-in: the setup flow begins, and the app stays on it until the record arrives.
    func startJoin() async {
        await step {
            try self.store.setJoiningFromFirstRun(true)
            self.joining = true
            self.downloadFailures = 0
        }
    }

    /// Back to naming, signed out. Refused once the download has begun.
    func leaveJoin() async {
        await step {
            guard !self.downloading else { return }
            await self.runner.turnOff()
            try self.signOutHere()
        }
    }

    /// "Try again" on the download page.
    func retryDownload() async {
        await step { try await self.download() }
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
        if outcome == .off { problem = .unreachable } else { try show(outcome) }
    }

    private func show(_ outcome: SyncRunner.Outcome) throws {
        switch outcome {
        case .unreachable: problem = .unreachable
        case .updateNeeded: problem = .updateNeeded
        // The runner has already forgotten the account; the screen starts over.
        case .signedOut: try signOutHere()
        case .synced, .off: break
        }
    }

    /// Leaves the flow, or turns sync off: releases this device's lease and signs out
    /// (`SyncRunner.turnOff`), forgetting the account here. The record stays.
    func turnOff() async {
        await step {
            await self.runner.turnOff()
            try self.signOutHere()
        }
    }

    private func signOutHere() throws {
        try store.signOut()
        progress = SetupProgress(step: .email, email: nil, accountHasRecord: false)
        price = nil
        preview = nil
        pending = false
        joining = false
    }

    /// A purchase completed outside `buy` (approved later, or made on another device): taken up when
    /// the flow is waiting on it, and its transaction finished once the server has it.
    private func purchased(elsewhere proof: String) async {
        guard (try? store.progress())?.step == .purchase else { return }
        await step { try await self.verify(proof) }
    }

    /// Leaves the purchase step, asking first whether the account holds a record: another device may
    /// have set it up while this one paid, and this one then merges into it.
    private func entitle() async throws {
        guard let accountHasRecord = await runner.accountHasRecord() else {
            problem = .unreachable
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
        case let other: fail(other)
        }
    }

    /// Moves the flow on; arriving at `.done` runs sync's first round. On a first-run join, arriving
    /// at the merge preview or `.done` starts the download instead.
    private func move(_ event: SetupEvent) async throws {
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
        default:
            preview = nil
        }
    }

    private func fail<T>(_ result: APIResult<T>) {
        guard case let .refused(error) = result else {
            problem = .unreachable
            return
        }
        switch error {
        case APIErrors.badCode: problem = .badCode
        case APIErrors.codeExpired: problem = .codeExpired
        case APIErrors.notEntitled: problem = .notPaid
        case APIErrors.purchaseInvalid: problem = .purchaseFailed
        default: problem = .unreachable
        }
    }

    /// Runs one step's work with the screen busy, clearing the last problem first. One at a time. A
    /// database or Keychain failure is shown as sync being out of reach, and retried by the user.
    private func step(_ work: @escaping () async throws -> Void) async {
        guard !busy else { return }
        busy = true
        problem = nil
        do {
            try await work()
        } catch {
            problem = .unreachable
        }
        busy = false
    }
}
