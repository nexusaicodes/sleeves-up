import Foundation
import Observation
import Shared

/// What the Sync screen shows of setup, as Android's `SetupStep`; worked out from `SyncAccount.stage`.
enum SetupStep: Equatable {
    case email, code, purchase
    /// The account is being read, uploaded to or downloaded.
    case working
    case mergePreview, done
}

/// The Sync screen's state, as Android's `SyncViewModel`: setup step by step (`SyncAccount.stage`), then
/// where sync stands once it is on. The stage is worked out from facts after every call, so leaving the
/// screen and coming back resumes where setup really is. One instance lives as long as the app, so a
/// call still running when the screen is left finishes all the same.
///
/// While a call runs, `working` names the action, whose button says so in its own words: the app
/// draws no spinner. A call that fails leaves a `Problem` and the step where it was, so the step's own
/// button is the retry. Once setup has finished there is no way back out: sync stays on, or the account
/// is deleted. Before then Cancel abandons the sign-in, interrupting any call still running.
///
/// The same flow serves first run's sign-in (`JoinAccountView`) while `joining` is set. The device
/// there holds nothing of its own, so no merge preview is drawn and the download is retried until the
/// account's record has arrived.
@MainActor
@Observable
final class SyncModel {
    /// A call failed, or the last round did; the screen says which way and offers the way on.
    enum Problem: Equatable, CaseIterable {
        /// No network, or the server's name did not resolve.
        case offline
        case timeout
        /// The server failed, or refused in a way the app has no answer to.
        case server
        /// The server is limiting this email, network or device.
        case rateLimited
        case badCode, codeExpired, notPaid, purchaseFailed, purchaseClaimed, updateNeeded
        /// A change this device cannot read stopped the pull.
        case unreadable
        /// The record is past a snapshot's cap; rounds go on.
        case tooLarge
        /// The server no longer knows this device's sign-in; the flow has started over.
        case signedOut
        case accountDeleted
        /// Something on this device failed: its database or Keychain.
        case device
    }

    /// The action a running call belongs to, which its button names while it runs.
    enum Action: Equatable {
        case sendCode, resendCode, signIn, buy, restore, merge, sync, cancel, delete, keep, remove
    }

    /// One device of the account, for the list on the finished page.
    struct DeviceRow: Identifiable {
        let id: String
        let name: String?
        let platform: String?
        let lastSeenAt: Int64?
        let isThisDevice: Bool
        let device: DeviceRep
    }

    /// Where sync stands here, for the finished page.
    struct Status: Equatable {
        let lastSyncedAt: Int64?
        let problem: Problem?
        let owesPush: Bool
    }

    private(set) var step = SetupStep.email
    /// The email a code was sent to, then the one signed in with.
    private(set) var email: String?
    private(set) var loaded = false
    private(set) var working: Action?
    private(set) var problem: Problem? { didSet { message = nil } }
    /// The server's words for `problem`, when this build does not know its code; set after it, which clears it.
    private(set) var message: ServerMessage?
    /// Why sync last ended on this device, said on the email step.
    private(set) var note: Problem?
    /// The store's price, on the introduction and the purchase step.
    private(set) var price: String?
    /// On the merge preview: what the account's record adds here.
    private(set) var preview: JoinPreview?
    /// A purchase waiting on approval or a slow payment method.
    private(set) var pending = false
    /// Whether first run is joining an account; nil until the facts have been read.
    private var joiningChoice: Bool?
    /// Failed attempts at a first-run join's download, since the app opened.
    private(set) var downloadFailures = 0
    /// Seconds until a code may be asked for again; `codeWait(for:)` says for which email.
    private(set) var codeWait = 0
    /// The email whose refusal `codeWait` waits out; nil after a sent code.
    private(set) var refusedEmail: String?
    /// On `.done`: where sync stands.
    private(set) var status: Status?
    /// On `.done`: the account's devices, this one first; nil when the server could not say.
    private(set) var devices: [DeviceRow]?
    /// The id of the device being removed, whose row alone says so.
    private(set) var removing: String?
    /// When the account will be deleted, once that was asked for.
    private(set) var deletionDueAt: Int64?

    var joining: Bool { joiningChoice ?? false }

    var busy: Bool { working != nil }

    /// The seconds a code for `email` must still wait, 0 when it may be asked for.
    func codeWait(for email: String) -> Int {
        CodeWait.shared.holds(email: email, refusedEmail: refusedEmail) ? codeWait : 0
    }

    /// A round is under way, whoever started it.
    var syncing: Bool { rounds.running }

    /// Rounds ended since the app opened, whoever started them (`SyncRounds`).
    var roundsEnded: Int64 { rounds.ended }

    /// On a first-run join: the account's record is being fetched, and there is no way back.
    var downloading: Bool { joining && [.working, .mergePreview, .done].contains(step) }

    /// The account's purchase was refunded or revoked, so the finished page offers it again.
    var offersPurchase: Bool { step == .done && status?.problem == .notPaid }

    @ObservationIgnored private let account: SyncAccount
    @ObservationIgnored private let store: DeviceStore
    @ObservationIgnored private let runner: SyncRunner
    private let rounds: SyncRounds
    @ObservationIgnored private let purchases: SyncPurchases
    @ObservationIgnored private let settler: PurchaseSettler
    /// Whether sync is set up on this install.
    @ObservationIgnored private let isOn: () throws -> Bool
    @ObservationIgnored private let habitOwedName: () throws -> Bool
    /// Waits one second of the code's countdown; tests pass their own.
    @ObservationIgnored private let tick: () async -> Void
    @ObservationIgnored private let now: () -> Date
    @ObservationIgnored private var plan: SyncAccount.JoinPlan?
    /// The step running now, for Cancel and the join's Back to interrupt.
    @ObservationIgnored private var current: Task<Void, Error>?
    @ObservationIgnored private var countdown: Task<Void, Never>?

    init(
        account: SyncAccount, store: DeviceStore, runner: SyncRunner, rounds: SyncRounds,
        purchases: SyncPurchases, settler: PurchaseSettler, isOn: @escaping () throws -> Bool,
        habitOwedName: @escaping () throws -> Bool, now: @escaping () -> Date,
        tick: @escaping () async -> Void = { try? await Task.sleep(for: .seconds(1)) }
    ) {
        self.account = account
        self.store = store
        self.runner = runner
        self.rounds = rounds
        self.purchases = purchases
        self.settler = settler
        self.isOn = isOn
        self.habitOwedName = habitOwedName
        self.now = now
        self.tick = tick
        recorded("SyncModel.readJoining") { try readJoining() }
        settler.onSettled = { [weak self] in Task { await self?.purchaseSettled() } }
    }

    // MARK: Where setup stands

    func onAppear() async { await run(nil) { try await self.advance() } }

    /// Whether first run is still joining an account, read from facts once and then kept.
    private func readJoining() throws {
        guard joiningChoice == nil else { return }
        joiningChoice = SyncSetupRules.shared.showsFirstRunJoin(
            habitOwedName: try habitOwedName(), hasToken: store.token != nil, pendingEmail: store.pendingSignInEmail,
            isSetUp: try isOn()
        )
    }

    /// Reads where setup stands and does what that stage asks for: a stage with nothing to ask the user
    /// runs at once.
    private func advance() async throws {
        try Task.checkCancellation()
        let stage = try await account.stage()
        try readJoining()
        loaded = true
        note = Self.note(store.lastSyncProblem)
        deletionDueAt = store.deletionDueAt?.int64Value
        switch stage {
        case .email:
            show(.email)
            loadPrice()
        case .code: show(.code)
        case .readingAccount: try await readAccount()
        case .purchase: try await purchase()
        case .upload: try await upload()
        case .join: try await join()
        default:
            show(.done)
            joiningChoice = false
            Task { await refreshStatus() }
        }
    }

    private func show(_ next: SetupStep) {
        step = next
        email = store.pendingSignInEmail ?? store.signedInEmail
        preview = nil
        if next != .purchase { pending = false }
    }

    private func loadPrice() {
        Task { price = await purchases.price() }
    }

    private func readAccount() async throws {
        show(.working)
        let read = try await account.ask { try await $0.refresh() }
        if read.isOk {
            if read.answer != nil { try await advance() }
        } else {
            try await failStarting(read)
        }
    }

    private func purchase() async throws {
        show(.purchase)
        loadPrice()
        // A purchase paid earlier and settled since: no need to buy again.
        if await settler.settleUnfinished() { try await settled() }
    }

    private func upload() async throws {
        show(.working)
        switch try await account.ask({ try await $0.upload() }) {
        // Another device set the account up meanwhile: read it again and join.
        case is UploadResult.AccountHasRecord:
            let read = try await account.ask { try await $0.refresh() }
            if read.isOk { try await advance() } else { try await failStarting(read) }
        case let failed as UploadResult.Failed: try await show(failed.outcome)
        default: try await advance()
        }
    }

    private func join() async throws {
        let ready: SyncAccount.JoinPlan
        if let plan {
            ready = plan
        } else {
            if joining { show(.working) }
            let prepared = try await account.ask { try await $0.prepareJoin() }
            try Task.checkCancellation()
            guard let found = prepared as? SyncAccount.PreparedReady else {
                show(.working)
                downloadFailures += 1
                return try await show((prepared as? SyncAccount.PreparedFailed)?.outcome ?? RoundOutcome.Failed.shared)
            }
            plan = found.plan
            ready = found.plan
        }
        if ready.skipsPreview || joining {
            show(.working)
            try await commitJoin(ready)
        } else {
            show(.mergePreview)
            preview = ready.preview
        }
    }

    private func commitJoin(_ ready: SyncAccount.JoinPlan) async throws {
        let outcome = try await account.join(plan: ready)
        plan = nil
        try await advance()
        if let trouble = (outcome as? RoundOutcome.Stopped)?.trouble { problem = Self.problem(trouble) }
        if outcome is RoundOutcome.Failed { problem = .device }
    }

    // MARK: The steps

    func submitEmail(_ email: String) async {
        await run(.sendCode) {
            let address = email.trimmingCharacters(in: .whitespacesAndNewlines)
            if try await self.requestCode(address) { try await self.advance() }
        }
    }

    /// "Send a new code" on the code step: the same email, the step unchanged.
    func resendCode() async {
        await run(.resendCode) {
            guard let email = self.store.pendingSignInEmail else { return }
            _ = try await self.requestCode(email)
        }
    }

    /// Asks for a code unless `email` must wait, and holds the next one. Whether a code was sent.
    private func requestCode(_ email: String) async throws -> Bool {
        guard codeWait(for: email) == 0 else { return false }
        let sent = try await account.ask { try await $0.requestCode(email: email) }
        if sent.isOk {
            startCodeWait(Int(CodeWait.shared.DEFAULT_SECONDS), refusedEmail: nil)
            return true
        }
        if let refusal = sent.refusal, refusal.code == .rateLimited {
            let seconds = CodeWait.shared.afterRefusal(retryAfterSeconds: refusal.retryAfterSeconds)
            startCodeWait(Int(seconds), refusedEmail: email)
        }
        try await fail(sent)
        return false
    }

    func changeEmail() async {
        await run(nil) {
            self.account.changeEmail()
            try await self.advance()
        }
    }

    func submitCode(_ code: String) async {
        await run(.signIn) {
            let digits = code.trimmingCharacters(in: .whitespacesAndNewlines)
            let signedIn = try await self.account.ask { try await $0.signIn(code: digits) }
            guard signedIn.isOk else { return try await self.fail(signedIn) }
            try await self.advance()
        }
    }

    func buy() async {
        await run(.buy) {
            guard let accountId = self.store.accountId else { return }
            switch await self.purchases.buy(accountId: accountId) {
            case let .purchased(proof): try await self.register(proof)
            case .pending: self.pending = true
            case .cancelled: break
            case .failed: self.problem = .purchaseFailed
            }
        }
    }

    /// "Restore purchase": the account's own entitlement, else a purchase this Apple Account holds.
    func restore() async {
        await run(.restore) {
            let read = try await self.account.ask { try await $0.refresh() }
            guard read.isOk else { return try await self.fail(read) }
            if read.answer?.entitled == true {
                try await self.settled()
            } else if let proof = await self.purchases.owned() {
                try await self.register(proof)
            } else {
                self.problem = .notPaid
            }
        }
    }

    private func register(_ proof: String) async throws {
        let registered = try await account.ask {
            try await $0.registerPurchase(productId: SyncProduct.id, proof: proof)
        }
        guard registered.isOk else { return try await fail(registered) }
        await purchases.finish(proof)
        runner.resume(entitled: true)
        try await settled()
    }

    /// The account holds its purchase: setup goes on, or a paused sync picks up again.
    private func settled() async throws {
        if account.account?.entitled != true { _ = try await account.ask { try await $0.refresh() } }
        if try isOn() { await runner.round() }
        try await advance()
    }

    /// A purchase registered outside this flow: taken up when the flow waits on one.
    private func purchaseSettled() async {
        while let current { _ = await current.result }
        guard step == .purchase || offersPurchase else { return }
        await run(nil) {
            _ = try await self.account.ask { try await $0.refresh() }
            try await self.settled()
        }
    }

    func confirmMerge() async {
        await run(.merge) {
            guard let plan = self.plan else { return try await self.advance() }
            try await self.commitJoin(plan)
        }
    }

    func syncNow() async {
        await run(.sync) {
            let outcome = await self.runner.round()
            if outcome is RoundOutcome.SignedOut { try await self.advance() }
            if outcome is RoundOutcome.Failed { self.problem = .device }
            await self.refreshStatus()
        }
    }

    /// First run's sign-in: the setup flow begins, and the app stays on it until the record arrives.
    func startJoin() async {
        await run(nil) {
            self.joiningChoice = true
            self.downloadFailures = 0
            try await self.advance()
        }
    }

    /// Back to naming, signed out, interrupting any call. Refused once the download has begun.
    func leaveJoin() async {
        guard !downloading else { return }
        await interrupt { try await self.abandon() }
    }

    /// "Try again" on the download page.
    func retryDownload() async { await run(nil) { try await self.advance() } }

    /// "Cancel" before setup has finished: the sign-in is abandoned, and the flow starts over.
    func cancelSetup() async {
        guard step != .done else { return }
        await interrupt { try await self.abandon() }
    }

    private func abandon() async throws {
        try await account.cancel()
        plan = nil
        countdown?.cancel()
        codeWait = 0
        refusedEmail = nil
        pending = false
        downloadFailures = 0
        joiningChoice = false
        try await advance()
    }

    // MARK: Devices and deletion

    func deleteAccount() async {
        await run(.delete) {
            let asked = try await self.account.ask { try await $0.requestDeletion() }
            guard asked.isOk else { return try await self.fail(asked) }
            self.deletionDueAt = asked.answer?.int64Value
        }
    }

    func keepAccount() async {
        await run(.keep) {
            let kept = try await self.account.ask { try await $0.cancelDeletion() }
            guard kept.isOk else { return try await self.fail(kept) }
            self.deletionDueAt = nil
        }
    }

    func removeDevice(_ row: DeviceRow) async {
        await run(.remove) {
            self.removing = row.id
            defer { self.removing = nil }
            let removed = try await self.account.ask { try await $0.removeDevice(device: row.device) }
            guard removed.isOk else { return try await self.fail(removed) }
            await self.refreshStatus()
        }
    }

    // MARK: State

    /// A round started anywhere has ended while the finished page is open.
    func roundEnded() async {
        if step == .done { await refreshStatus() }
    }

    /// Reads where sync stands and the account's devices, for the finished page. A round that found the
    /// sign-in gone has already forgotten the account, and the flow starts over, saying why.
    private func refreshStatus() async {
        do {
            if store.token != nil { try await readStatus() }
            if let found = try await account.devices().answer as? [DeviceRep] {
                let me = store.deviceId
                devices = found.map {
                    DeviceRow(
                        id: $0.id, name: $0.model.isEmpty ? nil : $0.model, platform: $0.platform,
                        lastSeenAt: $0.lastActiveAt?.int64Value, isThisDevice: $0.current || $0.id == me, device: $0
                    )
                }
                .sorted {
                    ($0.isThisDevice ? 1 : 0, $0.lastSeenAt ?? 0) > ($1.isThisDevice ? 1 : 0, $1.lastSeenAt ?? 0)
                }
            }
            if store.token != nil {
                try await readStatus()
            } else if step == .done {
                status = nil
                devices = nil
                try await advance()
            }
        } catch {
            Diagnostics.record("SyncModel.refreshStatus", error)
            problem = .device
        }
    }

    private func readStatus() async throws {
        status = Status(
            lastSyncedAt: store.lastSyncedAt?.int64Value, problem: Self.problem(store.lastSyncProblem),
            owesPush: try await runner.owesPush().boolValue
        )
        deletionDueAt = store.deletionDueAt?.int64Value
        if offersPurchase, price == nil { loadPrice() }
    }

    private func show(_ outcome: RoundOutcome) async throws {
        try Task.checkCancellation()
        switch outcome {
        case is RoundOutcome.SignedOut:
            try await advance()
            problem = note ?? .signedOut
        case let stopped as RoundOutcome.Stopped: problem = Self.problem(stopped.trouble)
        case is RoundOutcome.Failed: problem = .device
        default: break
        }
    }

    /// `fail`, on a stage that runs by itself: the download page counts the attempt.
    private func failStarting<T: AnyObject>(_ result: ApiResult<T>) async throws {
        if joining { downloadFailures += 1 }
        try await fail(result)
    }

    private func fail<T: AnyObject>(_ result: ApiResult<T>) async throws {
        try Task.checkCancellation()
        if let why = result.noAnswer { problem = Self.problem(why) }
        guard let refusal = result.refusal else { return }
        switch refusal.code {
        case .badCode: problem = .badCode
        case .codeExpired: problem = .codeExpired
        case .notEntitled: problem = .notPaid
        case .purchaseInvalid: problem = .purchaseFailed
        case .purchaseClaimed: problem = .purchaseClaimed
        case .updateNeeded: problem = .updateNeeded
        case .rateLimited: problem = .rateLimited
        case .signedOut:
            try await runner.forgetAccount(signedOut: true)
            try await advance()
            problem = .signedOut
        default:
            problem = .server
            message = refusal.message
        }
    }

    /// Holds Send code and Send a new code for `seconds`, counting down.
    private func startCodeWait(_ seconds: Int, refusedEmail: String?) {
        countdown?.cancel()
        codeWait = seconds
        self.refusedEmail = refusedEmail
        let until = Clock.nowMs(now()) + Int64(seconds) * 1000
        countdown = Task { [weak self] in
            while let self, self.codeWait > 0 {
                await self.tick()
                guard !Task.isCancelled else { return }
                self.codeWait = Int(CodeWait.shared.next(
                    left: Int32(self.codeWait), untilMs: until, nowMs: Clock.nowMs(self.now())
                ))
            }
            self?.refusedEmail = nil
        }
    }

    /// Runs one step's work with `action` working, clearing the last problem first. One at a time: a
    /// tap while a step runs is dropped. A database or Keychain failure is said as this device's.
    private func run(_ action: Action?, _ work: @escaping () async throws -> Void) async {
        guard !busy, current == nil else { return }
        working = action
        problem = nil
        let task = Task { try await work() }
        current = task
        do {
            try await task.value
        } catch is CancellationError {
        } catch {
            if !task.isCancelled {
                Diagnostics.record("SyncModel.run", error)
                problem = .device
            }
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
            Diagnostics.record("SyncModel.interrupt", error)
            problem = .device
        }
        working = nil
    }

    static func problem(_ why: NoAnswer) -> Problem {
        switch why {
        case .offline: .offline
        case .timeout: .timeout
        default: .server
        }
    }

    /// Why sync ended here, for a device that is signed out.
    private static func note(_ trouble: SyncTrouble?) -> Problem? {
        trouble == .signedOut || trouble == .accountDeleted ? problem(trouble) : nil
    }

    private static func problem(_ trouble: SyncTrouble?) -> Problem? {
        guard let trouble else { return nil }
        return switch trouble {
        case .noNetwork: .offline
        case .rateLimited: .rateLimited
        case .snapshotTooLarge: .tooLarge
        case .undecodableEntry: .unreadable
        case .updateNeeded: .updateNeeded
        case .notEntitled: .notPaid
        case .signedOut: .signedOut
        case .accountDeleted: .accountDeleted
        default: .server
        }
    }
}
