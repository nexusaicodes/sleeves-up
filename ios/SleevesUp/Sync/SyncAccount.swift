import Foundation
import Shared

/// The account's side of sync, as Android's `SyncAccount`: setup's steps, joining, the devices and the
/// account's deletion. Where setup stands is worked out from facts (`SyncSetupRules`), never stored.
@MainActor
final class SyncAccount {

    struct JoinPlan {
        let download: SyncRunner.Download
        let preview: LocalRecord.Preview
        let skipsPreview: Bool
    }

    /// The account as last read since the app opened.
    private(set) var account: AccountRep?

    private let api: SyncAPI
    private let store: DeviceStore
    private let local: LocalRecord
    private let runner: SyncRunner
    private let settings: SettingsStore
    private let model: String
    private let onApplied: (LocalRecord.Applied) -> Void
    private var readThisLaunch = false

    init(
        api: SyncAPI, store: DeviceStore, local: LocalRecord, runner: SyncRunner, settings: SettingsStore, model: String,
        onApplied: @escaping (LocalRecord.Applied) -> Void
    ) {
        self.api = api
        self.store = store
        self.local = local
        self.runner = runner
        self.settings = settings
        self.model = model
        self.onApplied = onApplied
    }

    func stage() throws -> SetupStage {
        SyncSetupRules.shared.stage(facts: SetupFacts(
            isSetUp: try local.isOn(), hasToken: store.token != nil, pendingEmail: store.pendingSignInEmail,
            account: account
        ))
    }

    /// Reads the links and the account, lifting a pause the read answers.
    func refresh() async -> APIResult<AccountRep?> {
        let result = await api.refreshLinks()
        if case let .ok(read) = result {
            account = read
            if let read { runner.resume(entitled: read.entitled) }
        }
        return result
    }

    /// The account's read at each launch while sync is on: it refreshes the kept links and the deletion
    /// date, and lifts a pause. One that got no answer is asked again the next time.
    func readAtLaunch() async {
        guard !readThisLaunch, store.token != nil, recorded("SyncAccount.isOn", { try local.isOn() }) == true else { return }
        switch await refresh() {
        case .ok: readThisLaunch = true
        case let .refused(problem) where problem.code == .signedOut:
            recorded("SyncAccount.forgetAccount") { try runner.forgetAccount(signedOut: true) }
        case .refused, .unreachable: break
        }
    }

    // MARK: Signing in

    func requestCode(email: String) async -> APIResult<Void> {
        if store.links.get(rel: SyncRelations.shared.SIGN_IN_CODES) == nil {
            switch await refresh() {
            case .ok: break
            case let .refused(problem): return .refused(problem)
            case let .unreachable(why): return .unreachable(why)
            }
        }
        let result = await api.requestCode(email: email)
        if case .ok = result, !Task.isCancelled {
            store.pendingSignInEmail = email
            // A setup starting dismisses the note of why sync last stopped.
            store.lastSyncProblem = nil
        }
        return result
    }

    func changeEmail() { store.pendingSignInEmail = nil }

    func signIn(code: String) async -> APIResult<TokenRep> {
        guard let email = store.pendingSignInEmail else {
            return .refused(SyncProblem(code: .badRequest, status: 0, held: nil, retryAfterSeconds: nil))
        }
        let result = await api.token(email: email, code: code, model: model)
        if case let .ok(token) = result {
            store.token = token.token
            store.accountId = token.account?.id
            store.pendingSignInEmail = nil
            account = token.account
        }
        return result
    }

    func registerPurchase(proof: String) async -> APIResult<AccountRep> {
        let result = await api.purchase(productId: SyncProduct.id, proof: proof)
        if case let .ok(read) = result { account = read }
        return result
    }

    // MARK: Setting up

    /// Downloads the account's record and works out what joining it adds, applying nothing.
    func prepareJoin() async throws -> Result<JoinPlan, SyncRunner.FetchFailure> {
        try await runner.fetch().flatMap { download in
            do {
                return .success(JoinPlan(
                    download: download,
                    preview: try local.preview(download.entries),
                    skipsPreview: SyncSetupRules.shared.skipsPreview(
                        localSessionCount: Int32(try local.sessionCount()),
                        snapshotIsOwn: download.snapshotDeviceId == store.deviceId,
                        logAfterSnapshotEmpty: download.logAfterSnapshotEmpty
                    )
                ))
            } catch {
                Diagnostics.record("SyncAccount.prepareJoin", error)
                return .failure(SyncRunner.FetchFailure(outcome: .failed))
            }
        }
    }

    /// Joins the account in one transaction, then runs sync's first round. An unused habit matched to
    /// one of the account's takes its id, and this device's settings for it move along.
    func join(_ plan: JoinPlan) async throws -> SyncRunner.Outcome {
        guard let anchor = plan.download.anchor else { return .stopped(.clientError) }
        let matches = AccountJoin.shared.matches(
            local: try local.habitsForJoin(), account: Array(LocalRecord.latestHabits(plan.download.entries).values)
        )
        let applied = try local.join(
            plan.download.entries, matches: matches, appliedSeq: plan.download.appliedSeq, anchor: anchor
        )
        for (oldId, habit) in matches { settings.habitMoved(from: oldId, to: habit.id) }
        onApplied(applied)
        return await runner.sync()
    }

    func upload() async throws -> SyncRunner.SetupResult {
        let result = try await runner.setupUpload()
        if case .done = result { await runner.sync() }
        return result
    }

    /// Abandons a setup under way, signed out. One that has finished stays.
    func cancel() async throws {
        guard try !local.isOn() else { return }
        if store.token != nil { _ = await api.revokeToken() }
        account = nil
        try runner.forgetAccount(signedOut: false)
    }

    // MARK: Devices and deletion

    func devices() async -> APIResult<[DeviceRep]> { await api.devices() }

    func removeDevice(_ device: DeviceRep) async -> APIResult<Void> {
        guard let link = device.remove else { return .ok(()) }
        let result = await api.removeDevice(link)
        // Already removed: the list refreshes all the same.
        return result.problem?.code == .notFound ? .ok(()) : result
    }

    func requestDeletion() async -> APIResult<Int64?> { await api.requestDeletion() }

    func cancelDeletion() async -> APIResult<Void> {
        let result = await api.cancelDeletion()
        guard result.problem?.code == .notFound else { return result }
        _ = await api.account()
        return .ok(())
    }
}
