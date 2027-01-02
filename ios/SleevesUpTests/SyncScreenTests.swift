import Shared
import XCTest
@testable import SleevesUp

/// The Sync screen's state: setup step by step, what a failed call says, and the finished page.
@MainActor
final class SyncScreenTests: XCTestCase {

    private let clock = TestClock(1_781_514_000_000)
    private var server: FakeSyncServer!
    private var device: SyncDevice!
    private var model: SyncModel { device.model }

    override func setUp() async throws {
        server = FakeSyncServer(nowMs: clock.nowMs)
        device = try SyncDevice(server, clock: clock)
        await model.onAppear()
    }

    private func toCode() async {
        await model.submitEmail(" a@example.com ")
        XCTAssertEqual(model.step, .code)
    }

    /// Lets the tasks a step leaves behind (a price, the finished page's status) run.
    private func settle(until done: () -> Bool) async {
        for _ in 0..<200 where !done() { try? await Task.sleep(for: .milliseconds(5)) }
        XCTAssertTrue(done())
    }

    func testACallWithNoAnswerSaysWhyAndLeavesTheStepWhereItWas() async {
        for (why, problem) in [
            (NoAnswer.offline, SyncModel.Problem.offline), (.timeout, .timeout), (.server, .server),
        ] {
            server.goDown(why)
            await model.submitEmail("a@example.com")
            XCTAssertEqual(model.problem, problem)
            XCTAssertEqual(model.step, .email)
        }
    }

    func testAWrongCodeSaysSoAndASentOneHoldsTheNext() async {
        await toCode()
        XCTAssertEqual(model.email, "a@example.com")
        XCTAssertEqual(model.codeWait, Int(CodeWait.shared.DEFAULT_SECONDS))
        let sent = server.requests.count
        await model.resendCode()
        XCTAssertEqual(server.requests.count, sent, "held while the countdown runs")

        await model.submitCode("000000")
        XCTAssertEqual(model.problem, .badCode)
        XCTAssertEqual(model.step, .code)
    }

    func testEditingTheCodeClearsItsProblemButNeverWhileItSignsIn() async {
        await toCode()
        await model.submitCode("000000")
        XCTAssertEqual(model.problem, .badCode)
        model.codeEdited()
        XCTAssertNil(model.problem)

        server.intercept = { [model] _ in
            model.codeEdited()
            return nil
        }
        await model.submitCode("000001")
        XCTAssertEqual(model.problem, .badCode)
    }

    func testACodePastedWhileTheScreensArrivalIsBeingReadIsStillSentOnce() async {
        await toCode()
        let before = server.requests.count
        let arrival = Task { await model.onAppear() }
        await Task.yield()
        await model.submitCode("000000")
        await arrival.value
        XCTAssertEqual(server.requests.count - before, 1)
        XCTAssertEqual(model.problem, .badCode)
    }

    func testACodeTypedWhileANewOneIsAskedForIsNotSentBehindIt() async throws {
        device = try SyncDevice(server, clock: clock, tick: { await Task.yield() })
        await model.onAppear()
        await toCode()
        await settle { self.model.codeWait == 0 }
        let before = server.requests.count
        var typed: Task<Void, Never>?
        server.intercept = { [model] _ in
            if typed == nil { typed = Task { await model.submitCode("000000") } }
            try? await Task.sleep(for: .milliseconds(20))
            return nil
        }
        await model.resendCode()
        await typed?.value
        XCTAssertEqual(server.requests.count - before, 1)
    }

    func testTheServerWordsOnlyACodeThisBuildDoesNotKnow() async {
        await toCode()
        let message = ServerMessage(text: "Ese código no es correcto.", language: "es")
        server.intercept = { _ in FakeSyncServer.problem(400, "bad_code", message: message) }
        await model.submitCode("000000")
        XCTAssertEqual(model.problem, .badCode)
        XCTAssertNil(model.message)

        server.intercept = { _ in FakeSyncServer.problem(400, "a_new_code", message: message) }
        await model.submitCode("000001")
        XCTAssertEqual(model.problem, .server)
        XCTAssertEqual(model.message, message)

        server.goDown()
        await model.submitCode("000002")
        XCTAssertEqual(model.problem, .offline)
        XCTAssertNil(model.message)
    }

    func testTooManyCodesSaysSoAndHoldsTheNext() async {
        server.intercept = { $0.url.contains("sign-in-codes") ? FakeSyncServer.problem(429, "rate_limited") : nil }
        await model.submitEmail("a@example.com")
        XCTAssertEqual(model.problem, .rateLimited)
        XCTAssertEqual(model.codeWait, 60)
    }

    func testTooManyCodesHoldTheRefusedEmailForTheServersTimeAndNoOther() async throws {
        var ticks: [CheckedContinuation<Void, Never>] = []
        device = try SyncDevice(server, clock: clock, tick: { await withCheckedContinuation { ticks.append($0) } })
        await model.onAppear()
        server.intercept = { _ in FakeSyncServer.problem(429, "rate_limited", retryAfter: 720) }
        await model.submitEmail("a@example.com")
        XCTAssertEqual(model.codeWait(for: "A@example.com"), 720)
        XCTAssertEqual(model.codeWait(for: "b@example.com"), 0)

        server.intercept = { _ in nil }
        let asked = server.requests.count
        await model.submitEmail("a@example.com")
        XCTAssertEqual(server.requests.count, asked)

        await settle { !ticks.isEmpty }
        clock.nowMs += 600_000
        ticks.removeFirst().resume()
        await settle { self.model.codeWait != 720 }
        XCTAssertEqual(model.codeWait, 120, "ten minutes asleep are counted")

        await model.submitEmail("b@example.com")
        XCTAssertEqual(model.step, .code)
        XCTAssertEqual(model.codeWait(for: "b@example.com"), Int(CodeWait.shared.DEFAULT_SECONDS))
        await settle { !ticks.isEmpty }
        ticks.forEach { $0.resume() }
        ticks = []
    }

    func testAnUnpaidAccountStopsAtThePurchaseAndPayingTurnsSyncOn() async {
        server.entitled = false
        await toCode()
        await model.submitCode(FakeSyncServer.code)
        XCTAssertEqual(model.step, .purchase)
        XCTAssertEqual(model.email, "a@example.com", "the purchase step names the account it is for")

        await model.restore()
        XCTAssertEqual(model.problem, .notPaid)
        device.purchases.bought = .pending
        await model.buy()
        XCTAssertTrue(model.pending)

        device.purchases.bought = .purchased(proof: "jws")
        await model.buy()
        XCTAssertEqual(model.step, .done)
        XCTAssertEqual(device.purchases.finished, ["jws"])
    }

    // MARK: Paying first

    private func signIn() async {
        await toCode()
        await model.submitCode(FakeSyncServer.code)
    }

    private var purchasesSent: Int {
        server.requests.filter { $0.method == "POST" && $0.url.hasSuffix("/purchases") }.count
    }

    func testPayingBeforeSigningInTurnsSyncOnOnceAnAccountTakesThePurchase() async {
        server.entitled = false
        await settle { self.model.price != nil }
        device.purchases.bought = .purchased(proof: "jws")
        await model.buy()
        XCTAssertEqual(device.purchases.ties, [nil])
        XCTAssertTrue(model.held)
        XCTAssertEqual(model.step, .email)
        XCTAssertEqual(purchasesSent, 0)
        XCTAssertTrue(model.paidAwaitingAccount)
        XCTAssertTrue(model.justPaid)
        model.endPaidMoment()
        XCTAssertFalse(model.justPaid)

        await signIn()
        XCTAssertEqual(model.step, .done)
        XCTAssertEqual(purchasesSent, 1)
        XCTAssertEqual(device.purchases.finished, ["jws"])
        XCTAssertFalse(model.paidTwice)
        XCTAssertNil(device.stores.device.guestPurchaseStatus)
    }

    func testAPurchaseMadeBeforeTheAppClosedIsHeldAndNeverSoldAgain() async {
        device.purchases.ownedProof = "jws"
        await model.onAppear()
        await settle { self.model.held }
        XCTAssertTrue(model.paidAwaitingAccount)
        await model.buy()
        XCTAssertFalse(model.justPaid, "found, not just paid")
        XCTAssertTrue(device.purchases.ties.isEmpty)
        XCTAssertNil(model.problem)
    }

    func testARefundedPurchaseIsOfferedAgainAndOneTheStoreCannotCheckIsNot() async {
        await settle { self.model.price != nil }
        device.stores.device.guestPurchaseStatus = .paid
        device.purchases.priced = nil
        await model.onAppear()
        await settle { self.model.price == nil }
        XCTAssertTrue(model.held)

        device.purchases.priced = "$9.99"
        await model.onAppear()
        await settle { !self.model.held }
        XCTAssertNil(device.stores.device.guestPurchaseStatus)
    }

    func testACancelledPaymentSaysNothingAndAFailedOneSaysSoUntilSignInBegins() async {
        await model.buy()
        XCTAssertNil(model.problem)
        device.purchases.bought = .failed
        await model.buy()
        XCTAssertEqual(model.problem, .purchaseFailed)
        XCTAssertFalse(model.held)
        model.beginSignIn()
        XCTAssertNil(model.problem)
    }

    func testAPendingPaymentMovesThePageOnOnceItCompletes() async {
        device.sync.cameToFront()
        device.purchases.bought = .pending
        await model.buy()
        XCTAssertTrue(model.pending)

        device.purchases.ownedProof = "approved"
        await device.purchases.complete("approved")
        await settle { self.model.held }
        XCTAssertFalse(model.pending)
        XCTAssertEqual(purchasesSent, 0, "signed out, nothing is sent")
        XCTAssertTrue(model.justPaid)
    }

    func testAPaymentIsGreetedOnlyWhileTheScreenIsOpen() async {
        device.sync.cameToFront()
        device.purchases.bought = .pending
        await model.buy()
        model.onDisappear()
        device.purchases.ownedProof = "approved"
        await device.purchases.complete("approved")
        await settle { self.model.held }
        await model.onAppear()
        XCTAssertFalse(model.justPaid, "it came through while the screen was closed")
        XCTAssertTrue(model.paidAwaitingAccount)
    }

    func testACardLeftHalfWayIsNotShownAgain() async {
        await settle { self.model.price != nil }
        device.purchases.bought = .purchased(proof: "jws")
        await model.buy()
        device.purchases.ownedProof = "jws"
        XCTAssertTrue(model.justPaid)
        model.onDisappear()
        await model.onAppear()
        XCTAssertFalse(model.justPaid)
    }

    func testSigningInToAPaidAccountAfterPayingSaysSoAndLeavesTheNewPurchaseUnfinished() async {
        server.entitled = true
        device.purchases.bought = .purchased(proof: "second")
        await model.buy()
        await signIn()
        XCTAssertEqual(model.step, .done)
        XCTAssertTrue(model.paidTwice)
        XCTAssertTrue(device.purchases.finished.isEmpty)

        await model.requestRefund()
        XCTAssertTrue(model.paidTwice, "the form was closed with nothing sent")
        XCTAssertNil(model.problem)
        device.purchases.refund = .failed
        await model.requestRefund()
        XCTAssertTrue(model.paidTwice)
        XCTAssertEqual(model.problem, .device)
        device.purchases.refund = .sent
        await model.requestRefund()
        XCTAssertFalse(model.paidTwice)
        await model.onAppear()
        XCTAssertFalse(model.paidTwice)
    }

    func testAPendingPaymentIsStillSaidWhenTheScreenOpensAgain() async {
        await settle { self.model.price != nil }
        device.purchases.bought = .pending
        await model.buy()
        await model.onAppear()
        XCTAssertTrue(model.pending)
        await model.cancelSetup()
        XCTAssertFalse(model.pending)
    }

    func testASlowPaymentIsCalledASecondOneOnlyOnceItIsPaid() async {
        server.entitled = true
        device.purchases.bought = .pending
        await model.buy()
        await signIn()
        XCTAssertEqual(model.step, .done)
        XCTAssertFalse(model.paidTwice, "nothing is paid yet")
        device.purchases.ownedProof = "approved"
        await model.onAppear()
        XCTAssertTrue(model.paidTwice)
    }

    func testASlowPaymentAnUnpaidAccountTakesIsNoSecondOne() async {
        server.entitled = false
        device.purchases.bought = .pending
        await model.buy()
        device.purchases.ownedProof = "approved"
        await signIn()
        XCTAssertEqual(model.step, .done)
        XCTAssertEqual(device.purchases.finished, ["approved"])
        XCTAssertNil(device.stores.device.guestPurchaseStatus)
    }

    func testARegistrationThatLeavesTheAccountUnpaidIsSaidOnceAndNotFinished() async {
        server.entitled = false
        device.purchases.ownedProof = "jws"
        server.intercept = { [server] request in
            guard request.url.hasSuffix("/purchases") else { return nil }
            return server!.answer(SyncRequest(
                method: "GET", url: FakeSyncServer.root + "account", body: nil, contentType: request.contentType,
                token: request.token, ifMatch: nil
            ))
        }
        await signIn()
        XCTAssertEqual(model.step, .purchase)
        XCTAssertEqual(model.problem, .notPaid)
        XCTAssertEqual(purchasesSent, 1)
        XCTAssertTrue(device.purchases.finished.isEmpty)
    }

    func testAProofNamesItsTransactionWhateverItsSignature() {
        // {"transactionId":"2000000123456789"}, in unpadded base64url.
        let payload = "eyJ0cmFuc2FjdGlvbklkIjoiMjAwMDAwMDEyMzQ1Njc4OSJ9"
        XCTAssertEqual(StorePurchases.transactionId(of: "a.\(payload).b"), 2_000_000_123_456_789)
        XCTAssertEqual(StorePurchases.transactionId(of: "c.\(payload).d"), 2_000_000_123_456_789)
        XCTAssertNil(StorePurchases.transactionId(of: "jws"))
    }

    /// Apple hands an earlier purchase over again without charging, so it is no second payment.
    func testAnEarlierPurchaseHandedOverAgainIsNoSecondPayment() async {
        server.entitled = true
        device.purchases.bought = .alreadyOwned(proof: "old")
        await model.buy()
        XCTAssertTrue(model.held)
        await signIn()
        XCTAssertEqual(model.step, .done)
        XCTAssertFalse(model.paidTwice)
    }

    /// The registration's reply is lost, so the account may already owe its entitlement to this purchase.
    func testAPurchaseOnceSentToAnAccountIsNeverCalledASecondPayment() async {
        server.entitled = false
        device.purchases.bought = .purchased(proof: "jws")
        await model.buy()
        server.intercept = { [server] request in
            guard request.url.hasSuffix("/purchases") else { return nil }
            _ = server!.answer(request)
            return SyncReply.Unanswered(why: .timeout)
        }
        await signIn()
        XCTAssertEqual(model.step, .purchase)
        XCTAssertEqual(model.problem, .timeout)
        XCTAssertTrue(model.held, "Restore alone, never Buy")

        server.comeBack()
        await model.cancelSetup()
        await signIn()
        XCTAssertEqual(model.step, .done)
        XCTAssertFalse(model.paidTwice)
    }

    /// Settings' crown: it stays until sync is on, signing in alone not being enough, and comes back when
    /// the server signs this device out.
    func testWhetherSyncIsOnFollowsSetupAndASignOut() async {
        XCTAssertFalse(model.isOn)
        server.entitled = false
        await toCode()
        await model.submitCode(FakeSyncServer.code)
        XCTAssertEqual(model.step, .purchase)
        XCTAssertFalse(model.isOn)

        device.purchases.bought = .purchased(proof: "jws")
        await model.buy()
        await settle { self.model.isOn }

        server.revokeTokens()
        await device.round()
        await settle { !self.model.isOn }
    }

    /// Approved later (Ask to Buy): registered, finished, and the flow goes on by itself.
    func testAPurchaseApprovedLaterMovesTheFlowOn() async {
        server.entitled = false
        await toCode()
        await model.submitCode(FakeSyncServer.code)
        device.sync.cameToFront()
        await device.purchases.complete("approved")
        await settle { self.model.step == .done }
        XCTAssertEqual(device.purchases.finished, ["approved"])
    }

    func testAPurchaseOfAnotherAccountIsSaidAndNeverFinished() async {
        server.entitled = false
        await toCode()
        await model.submitCode(FakeSyncServer.code)
        server.intercept = { $0.url.contains("purchases") ? FakeSyncServer.problem(409, "purchase_claimed") : nil }
        device.purchases.bought = .purchased(proof: "jws")
        await model.buy()
        XCTAssertEqual(model.problem, .purchaseClaimed)
        XCTAssertTrue(device.purchases.finished.isEmpty)
    }

    func testCancelBeforeSetupFinishesSignsOutAndStartsOver() async {
        server.entitled = false
        await toCode()
        await model.submitCode(FakeSyncServer.code)
        await model.cancelSetup()
        XCTAssertEqual(model.step, .email)
        XCTAssertNil(device.stores.device.token)
        XCTAssertNil(device.stores.device.signedInEmail)
        XCTAssertNil(model.email)
        XCTAssertTrue(server.tokens.isEmpty)
        XCTAssertNil(model.note)
    }

    func testCancelInterruptsACallStillRunning() async throws {
        await toCode()
        server.intercept = { _ in
            try? await Task.sleep(for: .seconds(30))
            return SyncReply.Unanswered(why: .timeout)
        }
        let signingIn = Task { await model.submitCode(FakeSyncServer.code) }
        await settle { self.model.working == .signIn }
        server.comeBack()
        await model.cancelSetup()
        await signingIn.value
        XCTAssertEqual(model.step, .email)
        XCTAssertNil(model.problem)
        XCTAssertFalse(model.busy)
    }

    func testOnceOnThereIsNoWayOutAndThePageShowsWhereSyncStands() async throws {
        await device.turnOn()
        await settle { self.model.devices != nil }
        await model.cancelSetup()
        XCTAssertEqual(model.step, .done)
        XCTAssertEqual(model.email, "a@example.com")
        XCTAssertEqual(model.status, SyncModel.Status(lastSyncedAt: clock.nowMs, problem: nil, owesPush: false))
        XCTAssertEqual(model.devices?.map(\.isThisDevice), [true])
    }

    func testASignInDroppedBeforeSetupFinishedStaysOnTheEmailPageWhileACodeIsAskedFor() async throws {
        device = try SyncDevice(server, clock: clock, tick: {})
        server.entitled = false
        await model.onAppear()
        await toCode()
        await settle { self.model.codeWait == 0 }
        await model.submitCode(FakeSyncServer.code)
        XCTAssertEqual(model.step, .purchase)
        server.intercept = { _ in FakeSyncServer.problem(401, "signed_out") }
        await model.restore()
        XCTAssertEqual(model.step, .email)
        XCTAssertEqual(model.problem, .signedOut)
        XCTAssertTrue(model.skipsIntro)

        server.intercept = { _ in FakeSyncServer.problem(429, "rate_limited") }
        await model.submitEmail("b@example.com")
        XCTAssertEqual(model.problem, .rateLimited)
        XCTAssertTrue(model.skipsIntro)

        await model.cancelSetup()
        XCTAssertFalse(model.skipsIntro)
    }

    func testASignInDroppedWithAPurchaseHeldAsksForTheEmailAloneNotForAnAccountToBeSetUp() async throws {
        await device.turnOn()
        server.intercept = { _ in FakeSyncServer.problem(401, "signed_out") }
        await model.syncNow()
        device.purchases.ownedProof = "jws"
        await model.onAppear()
        await settle { self.model.held }
        XCTAssertEqual(model.step, .email)
        XCTAssertFalse(model.paidAwaitingAccount)
    }

    func testADeletedAccountsPurchaseStillHeldAsksForAnAccountToBeSetUp() async throws {
        await device.turnOn()
        device.stores.device.deletionDueAt = KotlinLong(value: clock.nowMs - 1)
        server.intercept = { _ in FakeSyncServer.problem(401, "signed_out") }
        await model.syncNow()
        device.purchases.ownedProof = "jws"
        await model.onAppear()
        await settle { self.model.held }
        XCTAssertEqual(model.note, .accountDeleted)
        XCTAssertTrue(model.paidAwaitingAccount)
        XCTAssertFalse(model.justPaid)
    }

    func testAnotherDeviceCanBeRemovedAndThenFindsItselfSignedOut() async throws {
        await device.turnOn()
        let other = try SyncDevice(server, clock: clock)
        await other.turnOn()
        await model.syncNow()
        let row = try XCTUnwrap(model.devices?.first { !$0.isThisDevice })
        await model.removeDevice(row)
        XCTAssertEqual(model.devices?.count, 1)

        await other.model.syncNow()
        XCTAssertEqual(other.model.step, .email)
        XCTAssertEqual(other.model.note, .signedOut)
    }

    func testOnlyTheDeviceBeingRemovedSaysSo() async throws {
        await device.turnOn()
        let other = try SyncDevice(server, clock: clock)
        await other.turnOn()
        await model.syncNow()
        let row = try XCTUnwrap(model.devices?.first { !$0.isThisDevice })
        let (held, answer) = AsyncStream.makeStream(of: Void.self)
        server.intercept = { _ in
            for await _ in held {}
            return nil
        }
        let removal = Task { await model.removeDevice(row) }
        await settle { self.model.removing == row.id }
        XCTAssertEqual(model.working, .remove)
        answer.finish()
        await removal.value
        XCTAssertNil(model.removing)
        XCTAssertNil(model.working)
        XCTAssertEqual(model.devices?.count, 1)
    }

    func testARoundThatFailsIsThePagesProblemUntilOneSyncs() async {
        await device.turnOn()
        server.goDown()
        await model.syncNow()
        XCTAssertEqual(model.status?.problem, .offline)
        server.comeBack()
        await model.syncNow()
        XCTAssertNil(model.status?.problem)
    }

    func testARecordOfItsOwnIsPreviewedBeforeItMerges() async throws {
        assertSaved(try device.habits.rename(try device.habits.id(nil), to: "Gym"))
        XCTAssertEqual(try device.sessions.checkIn(), .opened)
        _ = try device.sessions.checkOut()
        await device.turnOn()
        let tablet = try SyncDevice(server, clock: clock)
        assertSaved(try tablet.habits.rename(try tablet.habits.id(nil), to: "Reading"))
        XCTAssertEqual(try tablet.sessions.checkIn(), .opened)
        _ = try tablet.sessions.checkOut()

        await tablet.model.onAppear()
        await tablet.model.submitEmail("a@example.com")
        await tablet.model.submitCode(FakeSyncServer.code)
        XCTAssertEqual(tablet.model.step, .mergePreview)
        XCTAssertEqual(tablet.model.preview, JoinPreview(newSessions: 1, newHabits: 1))
        XCTAssertEqual(try tablet.all().count, 1, "nothing is applied before Merge")

        await tablet.model.confirmMerge()
        XCTAssertEqual(tablet.model.step, .done)
        XCTAssertEqual(Set(tablet.habits.active.map(\.name)), ["Gym", "Reading"])
        XCTAssertEqual(try tablet.all().count, 2)
    }

    /// Refunded: the finished page offers the purchase again, and paying picks sync back up.
    func testARevokedPurchaseIsOfferedAgain() async {
        await device.turnOn()
        server.entitled = false
        await model.syncNow()
        XCTAssertTrue(model.offersPurchase)
        device.purchases.bought = .purchased(proof: "again")
        await model.buy()
        await settle { !self.model.offersPurchase }
        XCTAssertNil(device.stores.device.lastSyncProblem)
    }

    func testDeletingTheAccountCanBeTakenBack() async {
        await device.turnOn()
        await model.deleteAccount()
        XCTAssertEqual(model.deletionDueAt, server.deletionDueAt)
        XCTAssertNotNil(model.deletionDueAt)
        await model.keepAccount()
        XCTAssertNil(model.deletionDueAt)
        XCTAssertNil(server.deletionDueAt)
    }

    func testAnAccountCanBeDeletedAndKeptBeforeThePurchase() async {
        server.entitled = false
        await toCode()
        XCTAssertFalse(model.offersDeletion)
        await model.submitCode(FakeSyncServer.code)
        XCTAssertEqual(model.step, .purchase)
        XCTAssertTrue(model.offersDeletion)

        await model.deleteAccount()
        XCTAssertNotNil(server.deletionDueAt)
        XCTAssertEqual(model.deletionDueAt, server.deletionDueAt)
        await model.keepAccount()
        XCTAssertNil(server.deletionDueAt)
        XCTAssertNil(model.deletionDueAt)
    }

    func testADeletionConfirmedWhileAStepRunsWaitsForIt() async {
        server.entitled = false
        await toCode()
        await model.submitCode(FakeSyncServer.code)
        server.intercept = { request in
            if request.method == "GET" { try? await Task.sleep(for: .milliseconds(200)) }
            return nil
        }
        let restoring = Task { await model.restore() }
        await settle { self.model.working == .restore }
        await model.deleteAccount()
        await restoring.value
        XCTAssertNotNil(server.deletionDueAt)
    }

    func testTheMergePreviewCountsInTheAppsWords() {
        XCTAssertEqual(
            SyncView.mergeLine(JoinPreview(newSessions: 1, newHabits: 1)),
            "Your account adds 1 session and 1 habit to this device. Nothing here is removed."
        )
    }

    func testEveryProblemHasItsWords() {
        XCTAssertEqual(
            Set(SyncModel.Problem.allCases.map(SyncView.text)).count, SyncModel.Problem.allCases.count
        )
    }
}
