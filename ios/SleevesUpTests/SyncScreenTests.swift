import Shared
import XCTest
@testable import SleevesUp

/// The Sync screen's model: what it loads on arrival never holds the screen busy; what each failure
/// says, the wait on a new code, Cancel before setup finishes, and the finished page's status and
/// devices, as Android's `SyncViewModelTest`.
@MainActor
final class SyncScreenTests: XCTestCase {

    // 2026-06-15 09:00 UTC.
    private let nine: Int64 = 1_781_514_000_000

    /// A store whose price answers only when the test says so.
    private final class SlowPrice: SyncPurchases {
        private var waiting: CheckedContinuation<String?, Never>?
        var asked: Bool { waiting != nil }

        func price() async -> String? {
            await withCheckedContinuation { waiting = $0 }
        }

        func answer(_ price: String?) {
            waiting?.resume(returning: price)
            waiting = nil
        }

        func buy(accountId: String) async -> Bought { .cancelled }
        func owned() async -> String? { nil }
        func finish(_ proof: String) async {}
        func listen(_ onPurchase: @escaping @MainActor (String) async -> Void) {}
    }

    func testOpeningSyncWhileTheStoreIsSlowLeavesTheScreenLive() async throws {
        let server = FakeSyncServer()
        let device = try SyncDevice("a", server: server, nowMs: nine)
        let purchases = SlowPrice()
        let model = SyncModel(api: server, store: device.store, runner: device.runner, purchases: purchases)

        let opening = Task { await model.onAppear() }
        while !purchases.asked { await Task.yield() }

        XCTAssertTrue(model.loaded)
        XCTAssertFalse(model.busy)
        XCTAssertEqual(model.progress.step, .email)
        XCTAssertNil(model.price)

        purchases.answer("$4.99")
        await opening.value

        XCTAssertEqual(model.price, "$4.99")
        XCTAssertFalse(model.busy)
    }

    /// A store that answers at once.
    private final class Purchases: SyncPurchases {
        func price() async -> String? { "$4.99" }
        func buy(accountId: String) async -> Bought { .cancelled }
        func owned() async -> String? { nil }
        func finish(_ proof: String) async {}
        func listen(_ onPurchase: @escaping @MainActor (String) async -> Void) {}
    }

    private var server: FakeSyncServer!
    private var device: SyncDevice!

    override func setUp() async throws {
        server = FakeSyncServer()
        device = try SyncDevice("this", server: server, nowMs: nine)
    }

    /// A model whose code wait counts down only as fast as `tick` lets it.
    private func model(tick: @escaping () async -> Void = { try? await Task.sleep(for: .seconds(3600)) }) async -> SyncModel {
        let model = SyncModel(api: server, store: device.store, runner: device.runner, purchases: Purchases(), tick: tick)
        await model.onAppear()
        return model
    }

    private func signIn(_ model: SyncModel) async {
        await model.submitEmail("a@b.c")
        await model.submitCode(FakeSyncServer.code)
    }

    func testACallWithNoAnswerSaysWhyAndLeavesTheStepWhereItWas() async {
        let model = await model()
        server.reachable = false
        for (why, problem) in [(NoAnswer.offline, SyncModel.Problem.offline), (.timeout, .timeout), (.server, .server)] {
            server.unreachableAs = why
            await model.submitEmail("a@b.c")
            XCTAssertEqual(model.problem, problem)
            XCTAssertEqual(model.progress.step, .email)
            XCTAssertNil(model.working)
        }
    }

    func testTooManyCodesSaysSoAndHoldsTheNextForAMinute() async {
        let model = await model()
        server.codeRefusal = APIErrors.rateLimited

        await model.submitEmail("a@b.c")

        XCTAssertEqual(model.problem, .rateLimited)
        XCTAssertEqual(model.codeWait, SyncModel.resendWaitSeconds)
        server.codeRefusal = nil
        await model.submitEmail("a@b.c")
        XCTAssertEqual(server.codesSent, 0)
    }

    func testASentCodeHoldsANewOneUntilTheWaitIsOverThenSendsItOnTheSameStep() async {
        let model = await model(tick: {})
        await model.submitEmail("a@b.c")
        XCTAssertEqual(model.progress.step, .code)
        while model.codeWait > 0 { await Task.yield() }

        await model.resendCode()

        XCTAssertEqual(server.codesSent, 2)
        XCTAssertEqual(model.progress.step, .code)
    }

    func testCancelBeforeSetupFinishesSignsOutAndStartsOver() async throws {
        server.entitled = false
        let model = await model()
        await signIn(model)
        XCTAssertEqual(model.progress.step, .purchase)

        await model.cancelSetup()

        XCTAssertEqual(model.progress.step, .email)
        XCTAssertEqual(try device.store.progress().step, .email)
        XCTAssertNil(device.store.token)
        XCTAssertEqual(server.signOuts, 1)
    }

    func testOnceOnThereIsNoWayOut() async throws {
        let model = await model()
        await signIn(model)
        XCTAssertEqual(model.progress.step, .done)

        await model.cancelSetup()

        XCTAssertEqual(model.progress.step, .done)
        XCTAssertTrue(try device.store.isOn())
        XCTAssertEqual(server.signOuts, 0)
    }

    func testTheFinishedPageShowsTheLastSyncAndTheAccountsDevicesThisOneFirst() async throws {
        server.devices["other"] = SyncWire.Device(deviceId: "other", name: "Pixel", platform: "android", lastSeenAt: 9)
        let model = await model()
        await signIn(model)

        XCTAssertEqual(model.status?.lastSyncedAt, nine)
        XCTAssertNil(model.status?.problem)
        XCTAssertEqual(model.status?.owesPush, false)
        XCTAssertEqual(model.devices?.map(\.isThisDevice), [true, false])
        XCTAssertEqual(model.devices?.last?.name, "Pixel")
    }

    func testARoundThatFailsIsKeptAsThePagesProblemUntilOneSyncs() async {
        let model = await model()
        await signIn(model)

        server.reachable = false
        server.unreachableAs = .timeout
        await model.syncNow()
        XCTAssertEqual(model.status?.problem, .timeout)
        XCTAssertEqual(model.status?.lastSyncedAt, nine)
        XCTAssertNil(model.devices)

        server.reachable = true
        await model.syncNow()
        XCTAssertNil(model.status?.problem)
    }

    func testASignInTheServerDroppedStartsOverAndSaysWhy() async {
        let model = await model()
        await signIn(model)

        server.revoked = true
        await model.syncNow()

        XCTAssertEqual(model.progress.step, .email)
        XCTAssertEqual(model.problem, .signedOut)
        XCTAssertNil(device.store.token)
    }

    func testARoundStartedElsewhereThatFindsTheSignInGoneStartsThePageOver() async {
        let model = await model()
        await signIn(model)

        server.revoked = true
        await device.runner.sync()
        await model.roundEnded()

        XCTAssertEqual(model.progress.step, .email)
        XCTAssertEqual(model.problem, .signedOut)
        XCTAssertNil(model.status)
    }

    func testARoundStartedElsewhereRefreshesTheDevices() async {
        let model = await model()
        await signIn(model)
        server.devices["other"] = SyncWire.Device(deviceId: "other", name: "Pixel", platform: "android", lastSeenAt: 9)

        let before = model.roundsEnded
        await device.runner.sync()
        XCTAssertEqual(model.roundsEnded, before + 1)
        await model.roundEnded()

        XCTAssertEqual(model.devices?.map(\.isThisDevice), [true, false])
    }
}
