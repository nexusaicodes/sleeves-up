import Shared
import XCTest
@testable import SleevesUp

/// The Sync screen opening: what it loads on arrival never holds the screen busy.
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
}
