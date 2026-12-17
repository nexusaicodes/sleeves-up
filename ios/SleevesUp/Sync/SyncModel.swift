import Foundation
import Observation
import Shared

/// The Sync screen's state, as Android's `SyncViewModel`: the shared setup flow (`SyncSetup`) step
/// by step, then sync's controls once it is on. Each step's server call runs here; the step moves
/// only when the call succeeds, and the progress is saved after every move, so leaving the screen
/// and coming back resumes at the same step. One instance lives as long as the app, so a purchase
/// approved later (Ask to Buy) is taken up whether or not the screen is open.
@MainActor
@Observable
final class SyncModel {
    /// A step's call failed; the screen says which way.
    enum Problem: Equatable {
        case unreachable, badCode, codeExpired, badKey, wrongKey, notPaid, purchaseFailed, updateNeeded
    }

    private(set) var progress = SetupProgress(step: .email, email: nil, accountHasRecord: false)
    private(set) var loaded = false
    private(set) var busy = false
    private(set) var problem: Problem?
    /// The store's price, on the purchase step.
    private(set) var price: String?
    /// The new recovery key, on the create-key step, until the user confirms it is saved.
    private(set) var recoveryKey: String?
    /// On the merge preview: what the account's record adds here.
    private(set) var preview: SyncRunner.Preview?
    /// A purchase waiting on approval or a slow payment method.
    private(set) var pending = false

    @ObservationIgnored private let api: SyncAPI
    @ObservationIgnored private let store: SyncStore
    @ObservationIgnored private let runner: SyncRunner
    @ObservationIgnored private let purchases: SyncPurchases

    init(api: SyncAPI, store: SyncStore, runner: SyncRunner, purchases: SyncPurchases) {
        self.api = api
        self.store = store
        self.runner = runner
        self.purchases = purchases
        purchases.listen { [weak self] proof in await self?.purchased(elsewhere: proof) }
    }

    func onAppear() async {
        await step {
            self.progress = try self.store.progress()
            self.loaded = true
            await self.enter(self.progress.step)
        }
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
            case .ok(true): try await self.move(SetupEventEntitled.shared)
            case .ok(false):
                if let proof = await self.purchases.owned() { try await self.verify(proof) } else { self.problem = .notPaid }
            case let other: self.fail(other)
            }
        }
    }

    func confirmKeySaved() async {
        await step {
            guard let key = self.store.pendingRecordKey else { return }
            // Another device may have set up the account since sign-in, with a key of its own; two
            // keys would split the record. Its key is then the one to type.
            switch await self.runner.accountHasRecord() {
            case false?: break
            case true?:
                self.store.clearPendingRecordKey()
                try await self.move(SetupEventRecordFound.shared)
                return
            case nil:
                self.problem = .unreachable
                return
            }
            self.store.setRecordKey(key)
            self.store.clearPendingRecordKey()
            try await self.move(SetupEventKeySaved.shared)
            await self.runner.sync()
        }
    }

    func submitKey(_ typed: String) async {
        await step {
            guard let key = RecordCipher.key(ofRecovery: typed) else {
                self.problem = .badKey
                return
            }
            switch await self.runner.keyOpensRecord(key) {
            case true?:
                self.store.setRecordKey(key)
                try await self.move(SetupEventKeySaved.shared)
            case false?: self.problem = .wrongKey
            case nil: self.problem = .unreachable
            }
        }
    }

    /// Joins the account: the seed habit is settled first (`SyncRunner.join`), and only then is sync on.
    func confirmMerge() async {
        await step {
            let joined = await self.runner.join()
            guard joined == .synced else { return try self.show(joined) }
            try await self.move(SetupEventMergeConfirmed.shared)
            try self.show(await self.runner.sync())
        }
    }

    func syncNow() async {
        await step { try self.show(await self.runner.sync()) }
    }

    private func show(_ outcome: SyncRunner.Outcome) throws {
        switch outcome {
        case .unreachable: problem = .unreachable
        case .updateNeeded: problem = .updateNeeded
        case .wrongKey: problem = .wrongKey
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
        recoveryKey = nil
        preview = nil
        pending = false
    }

    /// A purchase completed outside `buy` (approved later, or made on another device): taken up when
    /// the flow is waiting on it, and its transaction finished once the server has it.
    private func purchased(elsewhere proof: String) async {
        guard (try? store.progress())?.step == .purchase else { return }
        await step { try await self.verify(proof) }
    }

    private func verify(_ proof: String) async throws {
        guard let token = store.token else { return }
        switch await api.verifyPurchase(token: token, productId: SyncProduct.id, proof: proof) {
        case .ok(true):
            await purchases.finish(proof)
            try await move(SetupEventEntitled.shared)
        case .ok(false): problem = .purchaseFailed
        case let other: fail(other)
        }
    }

    private func move(_ event: SetupEvent) async throws {
        let next = SyncSetup.shared.next(progress: progress, event: event)
        try store.saveProgress(next)
        progress = next
        pending = false
        await enter(next.step)
    }

    /// Loads what a step shows on arrival.
    private func enter(_ step: SetupStep) async {
        switch step {
        case .email, .purchase:
            // The email step's introduction states the price too.
            recoveryKey = nil
            preview = nil
            price = await purchases.price()
        case .createKey:
            // Kept in the Keychain until confirmed, so coming back to this step shows the same key.
            let key = store.pendingRecordKey ?? RecordCipher.newKey()
            store.setPendingRecordKey(key)
            recoveryKey = RecordCipher.recoveryKey(of: key)
        case .mergePreview:
            preview = await runner.preview()
        default:
            recoveryKey = nil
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
