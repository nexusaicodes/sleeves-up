import Shared
import XCTest
@testable import SleevesUp

/// First run's sign-in from the naming page, as Android's `JoinAccountTest`: the setup flow runs
/// without the merge preview, and the join holds until the account's record has arrived.
@MainActor
final class JoinAccountTests: XCTestCase {

    // 2026-06-15 09:00 UTC.
    private let nine: Int64 = 1_781_514_000_000
    private var server: FakeSyncServer!

    override func setUp() async throws {
        server = FakeSyncServer()
    }

    private final class Purchases: SyncPurchases {
        var ownedProof: String?
        func price() async -> String? { nil }
        func buy(accountId: String) async -> Bought { .cancelled }
        func owned() async -> String? { ownedProof }
        func finish(_ proof: String) async {}
        func listen(_ onPurchase: @escaping @MainActor (String) async -> Void) {}
    }

    /// Device A, set up with a named habit, has pushed the account's first record.
    private func accountWithRecord() async throws -> String {
        let a = try SyncDevice("a", server: server, nowMs: nine)
        try a.turnOn()
        try a.renameHabit("Morning run")
        let synced = await a.runner.sync()
        XCTAssertEqual(synced, .synced)
        return try a.habitUuid()
    }

    private func fresh() throws -> (SyncDevice, SyncModel, Purchases) {
        let b = try SyncDevice("b", server: server, nowMs: nine)
        let purchases = Purchases()
        return (b, SyncModel(api: server, store: b.store, runner: b.runner, purchases: purchases), purchases)
    }

    private func signIn(_ model: SyncModel) async {
        await model.startJoin()
        await model.submitEmail("a@b.c")
        await model.submitCode(FakeSyncServer.code)
    }

    func testSigningInBringsTheAccountsHabitsAndEndsTheJoin() async throws {
        let habit = try await accountWithRecord()
        let (b, model, _) = try fresh()

        await signIn(model)

        XCTAssertEqual(try b.habitUuids(), [habit])
        XCTAssertEqual(try b.habitName(), "Morning run")
        XCTAssertFalse(model.joining)
        XCTAssertFalse(try b.store.joiningFromFirstRun())
        XCTAssertNil(model.preview)
    }

    func testAnAccountThatHasNotPaidGoesThroughThePurchaseStepFirst() async throws {
        _ = try await accountWithRecord()
        server.entitled = false
        let (b, model, purchases) = try fresh()

        await signIn(model)
        XCTAssertEqual(model.progress.step, .purchase)
        XCTAssertTrue(model.joining)

        purchases.ownedProof = "proof"
        await model.restore()

        XCTAssertEqual(try b.habitName(), "Morning run")
        XCTAssertFalse(model.joining)
    }

    func testADownloadThatKeepsFailingHoldsTheJoinAndCountsEachTry() async throws {
        _ = try await accountWithRecord()
        let (b, model, _) = try fresh()
        server.pullsFail = true

        await signIn(model)
        for _ in 0..<3 { await model.retryDownload() }

        XCTAssertEqual(model.downloadFailures, 4)
        XCTAssertTrue(model.downloading)
        XCTAssertEqual(model.problem, .offline)
        XCTAssertTrue(try b.store.joiningFromFirstRun())

        // No way back once the download has begun.
        await model.leaveJoin()
        XCTAssertTrue(model.downloading)
        XCTAssertNotNil(b.store.token)

        server.pullsFail = false
        await model.retryDownload()
        XCTAssertFalse(model.joining)
        XCTAssertEqual(try b.habitName(), "Morning run")
    }

    func testAJoinCutShortByARelaunchPicksTheDownloadUpAgain() async throws {
        _ = try await accountWithRecord()
        let (b, model, purchases) = try fresh()
        server.pullsFail = true
        await signIn(model)
        server.pullsFail = false

        let relaunched = SyncModel(api: server, store: b.store, runner: b.runner, purchases: purchases)
        XCTAssertTrue(relaunched.joining)
        await relaunched.onAppear()

        XCTAssertFalse(relaunched.joining)
        XCTAssertEqual(try b.habitName(), "Morning run")
    }

    func testBackingOutBeforeTheDownloadSignsOutAndReturnsToNaming() async throws {
        server.entitled = false
        let (b, model, _) = try fresh()

        await signIn(model)
        XCTAssertEqual(model.progress.step, .purchase)
        await model.leaveJoin()

        XCTAssertFalse(model.joining)
        XCTAssertFalse(try b.store.joiningFromFirstRun())
        XCTAssertNil(b.store.token)
        XCTAssertEqual(try b.store.progress().step, .email)
    }

    func testBackingOutWhileACallIsUnderWayStopsItAndSignsOut() async throws {
        let (b, model, _) = try fresh()
        await model.startJoin()
        await model.submitEmail("a@b.c")
        server.holdSignIn = true

        let signingIn = Task { await model.submitCode(FakeSyncServer.code) }
        while !server.signInHeld { await Task.yield() }
        XCTAssertTrue(model.busy)
        let leaving = Task { await model.leaveJoin() }
        while model.working != .cancel { await Task.yield() }
        server.releaseSignIn()
        await leaving.value
        await signingIn.value

        XCTAssertFalse(model.joining)
        XCTAssertFalse(model.busy)
        XCTAssertNil(b.store.token)
        XCTAssertEqual(try b.store.progress().step, .email)
    }

    func testAnAccountWithNoRecordYetEndsTheJoinWithTheHabitStillToName() async throws {
        let (b, model, _) = try fresh()

        await signIn(model)

        XCTAssertFalse(model.joining)
        XCTAssertNil(try b.habitName())
        XCTAssertEqual(server.batches.count, 1)
    }
}
