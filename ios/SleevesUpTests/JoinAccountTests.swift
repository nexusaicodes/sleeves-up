import Shared
import XCTest
@testable import SleevesUp

/// First run's sign-in: the account's record is brought to a device that holds nothing of its own, with
/// no preview, retried until it is here, and left only before the download begins.
@MainActor
final class JoinAccountTests: XCTestCase {

    private let clock = TestClock(1_781_514_000_000)
    private var server: FakeSyncServer!
    private var fresh: SyncDevice!
    private var model: SyncModel { fresh.model }

    override func setUp() async throws {
        server = FakeSyncServer(nowMs: clock.nowMs)
        let phone = try SyncDevice(server, clock: clock)
        assertSaved(try phone.habits.rename(try phone.habits.id(nil), to: "Gym"))
        XCTAssertEqual(try phone.sessions.checkIn(), .opened)
        clock.nowMs += 3_600_000
        _ = try phone.sessions.checkOut()
        await phone.turnOn()
        fresh = try SyncDevice(server, clock: clock)
        await model.startJoin()
        XCTAssertTrue(model.joining)
    }

    private func signIn() async {
        await model.submitEmail("a@example.com")
        await model.submitCode(FakeSyncServer.code)
    }

    func testSigningInBringsTheAccountsHabitsAndEndsTheJoin() async throws {
        await signIn()
        XCTAssertFalse(model.joining)
        XCTAssertEqual(fresh.habits.active.map(\.name), ["Gym"])
        XCTAssertEqual(fresh.habits.selected?.name, "Gym")
        XCTAssertEqual(try fresh.all().count, 1)
    }

    /// The account's record out of reach, its sign-in and account not.
    private func recordOutOfReach() {
        server.intercept = {
            $0.url.contains("/log") || $0.url.contains("/snapshot") ? SyncReply.Unanswered(why: .offline) : nil
        }
    }

    /// Tries again until four attempts have failed, the first already made, checking the count at each.
    private func failFourTimes(_ model: SyncModel, line: UInt = #line) async {
        for attempt in 1 ... 4 {
            if attempt > 1 { await model.retryDownload() }
            XCTAssertTrue(model.downloading, line: line)
            XCTAssertEqual(model.problem, .offline, line: line)
            XCTAssertEqual(model.downloadFailures, attempt, line: line)
        }
    }

    /// The same install, opened again.
    private func relaunch() -> AppSync {
        let relaunched = AppSync(
            transport: FakeSyncServer.Transport(server: server), rootURL: FakeSyncServer.root, stores: fresh.stores,
            purchases: FakePurchases(), refusals: RefusalNotices(center: FakeNotificationCenter()),
            deviceModel: "Test iPhone",
            now: clock.now
        )
        relaunched.onApplied = {}
        return relaunched
    }

    func testADownloadThatKeepsFailingHoldsTheJoinAndCountsEachTry() async throws {
        recordOutOfReach()
        await signIn()
        await failFourTimes(model)
        await model.leaveJoin()
        XCTAssertTrue(model.downloading, "no way back once the download has begun")

        server.comeBack()
        await model.retryDownload()
        XCTAssertFalse(model.joining)
        XCTAssertEqual(fresh.habits.active.map(\.name), ["Gym"])
    }

    func testAFirstUploadThatKeepsFailingCountsEachTry() async throws {
        server.log = []
        server.snapshot = nil
        recordOutOfReach()
        await signIn()
        await failFourTimes(model)
    }

    func testAnAccountThatCannotBeReadAfterARelaunchCountsEachTry() async throws {
        recordOutOfReach()
        await signIn()
        let relaunched = relaunch()
        server.goDown()
        await relaunched.model.onAppear()
        await failFourTimes(relaunched.model)
    }

    func testAFailedStepOutsideTheJoinCountsNoAttempt() async throws {
        await model.leaveJoin()
        recordOutOfReach()
        await model.onAppear()
        await signIn()
        XCTAssertEqual(model.problem, .offline)
        XCTAssertEqual(model.downloadFailures, 0)
    }

    /// The facts alone say a join is still owed: an app opened again shows it without being told.
    func testAJoinCutShortByARelaunchIsStillOwed() async throws {
        recordOutOfReach()
        await signIn()
        let relaunched = relaunch()
        XCTAssertTrue(relaunched.model.joining)
        server.comeBack()
        await relaunched.model.onAppear()
        XCTAssertFalse(relaunched.model.joining)
        XCTAssertEqual(try fresh.all().count, 1)
    }

    func testBackingOutBeforeTheDownloadSignsOutAndReturnsToNaming() async {
        await model.submitEmail("a@example.com")
        await model.leaveJoin()
        XCTAssertFalse(model.joining)
        XCTAssertNil(fresh.stores.device.pendingSignInEmail)
        XCTAssertNotNil(fresh.habits.needingName)
    }

    func testAnAccountWithNoRecordYetEndsTheJoinWithTheHabitStillToName() async throws {
        server.log = []
        server.snapshot = nil
        await signIn()
        XCTAssertFalse(model.joining)
        XCTAssertNotNil(fresh.habits.needingName)
        XCTAssertNotNil(server.snapshot, "this device's record is the account's first")
    }
}
