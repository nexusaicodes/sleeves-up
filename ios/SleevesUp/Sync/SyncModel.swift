import Foundation
import GRDB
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
        case sendCode, resendCode, signIn, buy, restore, refund, merge, sync, cancel, delete, keep, remove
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
    private(set) var email: String?
    private(set) var loaded = false
    /// Whether sync is set up on this install, as Settings observes it.
    private(set) var isOn = false
    private(set) var working: Action?
    private(set) var problem: Problem? {
        didSet {
            message = nil
            if problem == .signedOut { signedOut = true }
        }
    }
    /// The server dropped the sign-in since setup last started; it outlives the problem that said so.
    private(set) var signedOut = false
    private(set) var message: ServerMessage?
    private(set) var note: Problem?
    private(set) var price: String?
    private(set) var preview: JoinPreview?
    private(set) var pending = false
    /// The store holds a purchase no account has taken yet, so none is offered.
    private(set) var held = false
    /// The purchase `held` was made, or came through, while this screen was open: greeted once (`PaidMomentView`).
    private(set) var justPaid = false
    /// The Sync screen is showing; this model outlives it.
    @ObservationIgnored private var isOnScreen = false
    /// Paid here, then signed in to an account that had already paid (`GuestPurchaseStatus.duplicate`).
    private(set) var paidTwice = false
    private var joiningChoice: Bool?
    /// Steps that ended in a problem on first run's download page.
    private(set) var downloadFailures = 0
    private(set) var codeWait = 0
    private(set) var refusedEmail: String?
    private(set) var status: Status?
    private(set) var devices: [DeviceRow]?
    private(set) var removing: String?
    private(set) var deletionDueAt: Int64?

    var joining: Bool { joiningChoice ?? false }

    var busy: Bool { working != nil }

    /// The email step opens past the introduction: a purchase already made leaves nothing to sell, and a
    /// sign-in the server dropped is asked for again on the email page.
    var skipsIntro: Bool { held || signedOut || note != nil }

    /// Paid for, with no account known to take the purchase: the email page sets one up. A dropped sign-in
    /// had an account already, so its page asks for the email alone.
    var paidAwaitingAccount: Bool { held && !signedOut && note != .signedOut }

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

    /// The device is signed in, so the account can be deleted; not while a step runs by itself.
    var offersDeletion: Bool {
        switch step {
        case .email, .code: false
        case .working: problem != nil
        case .purchase, .mergePreview, .done: true
        }
    }

    @ObservationIgnored private let account: SyncAccount
    @ObservationIgnored private let store: DeviceStore
    @ObservationIgnored private let runner: SyncRunner
    private let rounds: SyncRounds
    @ObservationIgnored private let purchases: SyncPurchases
    @ObservationIgnored private let settler: PurchaseSettler
    @ObservationIgnored private let local: LocalRecord
    @ObservationIgnored private var watchingIsOn: AnyDatabaseCancellable?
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
        purchases: SyncPurchases, settler: PurchaseSettler, local: LocalRecord,
        habitOwedName: @escaping () throws -> Bool, now: @escaping () -> Date,
        tick: @escaping () async -> Void = { try? await Task.sleep(for: .seconds(1)) }
    ) {
        self.account = account
        self.store = store
        self.runner = runner
        self.rounds = rounds
        self.purchases = purchases
        self.settler = settler
        self.local = local
        self.habitOwedName = habitOwedName
        self.now = now
        self.tick = tick
        watchingIsOn = local.watchIsOn { [weak self] in self?.isOn = $0 }
        recorded("SyncModel.readJoining") { try readJoining() }
        settler.onSettled = { [weak self] in Task { await self?.purchaseSettled() } }
    }

    // MARK: Where setup stands

    func onAppear() async {
        isOnScreen = true
        await run(nil) { try await self.advance() }
    }

    /// A payment not yet greeted is not greeted on the next visit.
    func onDisappear() {
        isOnScreen = false
        justPaid = false
    }

    /// Whether first run is still joining an account, read from facts once and then kept.
    private func readJoining() throws {
        guard joiningChoice == nil else { return }
        joiningChoice = SyncSetupRules.shared.showsFirstRunJoin(
            habitOwedName: try habitOwedName(), hasToken: store.token != nil, pendingEmail: store.pendingSignInEmail,
            isSetUp: try local.isOn()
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
        if store.guestPurchaseStatus == .duplicate {
            paidTwice = await purchases.owned() != nil
            try Task.checkCancellation()
        } else {
            paidTwice = false
        }
        switch stage {
        case .email:
            if store.guestPurchaseStatus == .paid { held = true }
            show(.email)
            if !joining { Task { await readStore() } }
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
        if next == .done { pending = false }
    }

    private func loadPrice() {
        Task { price = await purchases.price() }
    }

    /// The price, and whether this Apple Account already holds a purchase.
    private func readStore() async {
        let heldBefore = held
        let price = await purchases.price()
        let owned = await purchases.owned() != nil
        self.price = price
        // A store that gave its price has answered, so a purchase it does not list was refunded.
        if heldBefore, !owned, price != nil {
            store.guestPurchaseStatus = nil
            held = false
            justPaid = false
        } else if owned {
            hold(justPaid: justPaid || pending)
        }
    }

    private func hold(justPaid: Bool = false) {
        held = true
        self.justPaid = justPaid && isOnScreen
        pending = false
    }

    private func readAccount() async throws {
        show(.working)
        let read = try await account.ask { try await $0.refresh() }
        if read.isOk {
            if read.answer != nil { try await advance() }
        } else {
            try await fail(read)
        }
    }

    private func purchase() async throws {
        let proof = await purchases.owned()
        try Task.checkCancellation()
        held = proof != nil
        show(.purchase)
        loadPrice()
        // Paid before signing in, or paid earlier and never registered: no need to buy again.
        if let proof {
            working = .restore
            try await register(proof)
        }
    }

    private func upload() async throws {
        show(.working)
        switch try await account.ask({ try await $0.upload() }) {
        // Another device set the account up meanwhile: read it again and join.
        case is UploadResult.AccountHasRecord:
            let read = try await account.ask { try await $0.refresh() }
            if read.isOk { try await advance() } else { try await fail(read) }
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

    /// A problem is about the code as it was, so it goes as the code is edited.
    func codeEdited() {
        if !busy { problem = nil }
    }

    /// Waits for the arrival's read, which a code pasted as the app comes back from the mail meets. Behind
    /// another action it is dropped, as a tap is.
    func submitCode(_ code: String) async {
        guard !busy else { return }
        while let running = current {
            _ = await running.result
            await Task.yield()
        }
        await run(.signIn) {
            let digits = code.trimmingCharacters(in: .whitespacesAndNewlines)
            let signedIn = try await self.account.ask { try await $0.signIn(code: digits) }
            guard signedIn.isOk else { return try await self.fail(signedIn) }
            // Said here alone: on any later read, a paid account may owe that to this very purchase.
            if self.store.guestPurchaseStatus != nil, self.account.account?.entitled == true {
                self.store.guestPurchaseStatus = .duplicate
            }
            try await self.advance()
        }
    }

    /// Signed in, the purchase is registered at once; signed out, it waits for the sign-in that follows, and
    /// nothing is sold to an Apple Account that already holds it.
    func buy() async {
        await run(.buy) {
            let signedIn = self.store.token != nil
            if !signedIn, await self.purchases.owned() != nil { return self.hold() }
            // The links kept while the account was paid for hold none to register a purchase by, so they
            // are read again before any money is taken.
            if self.offersPurchase {
                let read = try await self.account.ask { try await $0.refresh() }
                guard read.isOk else { return try await self.fail(read) }
                if read.answer?.entitled == true { return try await self.settled() }
            }
            switch await self.purchases.buy(accountId: self.store.accountId) {
            case let .purchased(proof) where signedIn, let .alreadyOwned(proof) where signedIn:
                try await self.register(proof)
            case .purchased:
                self.store.guestPurchaseStatus = .paid
                self.hold(justPaid: true)
            case .alreadyOwned: self.hold()
            case .pending:
                if !signedIn { self.store.guestPurchaseStatus = .pending }
                self.pending = true
            case .cancelled: break
            case .failed: self.problem = .purchaseFailed
            }
        }
    }

    /// The moment after paying has played, or was tapped away.
    func endPaidMoment() { justPaid = false }

    /// Leaves the introduction for the email step, whose field shows no problem of the store's.
    func beginSignIn() { problem = nil }

    /// "Request a refund" of the second payment, by Apple's own form; sent, the note has done its work.
    func requestRefund() async {
        await run(.refund) {
            switch await self.purchases.requestRefund() {
            case .sent: self.dismissPaidTwice()
            case .cancelled: break
            case .failed: self.problem = .device
            }
        }
    }

    /// The note that this account had already paid has been read.
    func dismissPaidTwice() {
        store.guestPurchaseStatus = nil
        paidTwice = false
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
        // From here the server may hold it, whatever is heard back, so it is never called a second payment.
        store.guestPurchaseStatus = nil
        let registered = try await account.ask {
            try await $0.registerPurchase(productId: SyncProduct.id, proof: proof)
        }
        guard registered.isOk else {
            try await fail(registered)
            // The store calls it unpaid, so it may be bought again.
            if problem == .purchaseFailed { held = false }
            return
        }
        // Going on would come straight back here, to register it again without end.
        guard registered.answer?.entitled == true else {
            problem = .notPaid
            return
        }
        await purchases.finish(proof)
        held = false
        runner.resume(entitled: true)
        try await settled()
    }

    /// The account holds its purchase: setup goes on, or a paused sync picks up again.
    private func settled() async throws {
        if account.account?.entitled != true { _ = try await account.ask { try await $0.refresh() } }
        if try local.isOn() { await runner.round() }
        try await advance()
    }

    /// A purchase registered outside this flow: taken up when the flow waits on one.
    private func purchaseSettled() async {
        while let current { _ = await current.result }
        if step == .email, !joining { await readStore() }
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
        held = false
        justPaid = false
        signedOut = false
        downloadFailures = 0
        joiningChoice = false
        try await advance()
    }

    // MARK: Devices and deletion

    /// "Delete sync account", called once device unlock passed, or at once with no passcode to ask for. It
    /// waits for a step under way rather than being dropped, since the user has confirmed it.
    func deleteAccount() async {
        while let current { _ = await current.result }
        await run(.delete) {
            // The step it waited for can have ended in the account being forgotten.
            guard self.store.token != nil else { return }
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
            if downloading, problem != nil { downloadFailures += 1 }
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
