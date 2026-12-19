import Shared
import XCTest
@testable import SleevesUp

/// The server's ping: a round through the app's sync, and the device token handed over once.
@MainActor
final class PushPingsTests: XCTestCase {

    private final class NoPurchases: SyncPurchases {
        func price() async -> String? { nil }
        func buy(accountId: String) async -> Bought { .cancelled }
        func owned() async -> String? { nil }
        func finish(_ proof: String) async {}
        func listen(_ onPurchase: @escaping @MainActor (String) async -> Void) {}
    }

    private var server: FakeSyncServer!
    private var device: SyncDevice!
    private var sync: AppSync!

    override func setUp() async throws {
        server = FakeSyncServer()
        device = try SyncDevice("ping", server: server, nowMs: 1_781_514_000_000)
        sync = AppSync(
            api: server, store: device.store, purchases: NoPurchases(), database: device.database,
            sessions: device.sessions, settings: device.settings, rounds: SyncRounds(),
            refusals: SyncRefusals(center: FakeNotificationCenter()), onApplied: {}
        )
        PushPings.live = sync
        PushPings.register = {}
        PushPings.roundEnded(.off)
    }

    override func tearDown() async throws {
        PushPings.live = nil
        PushPings.roundEnded(.off)
    }

    func testAPingIsOneRoundOnceSyncIsOn() async throws {
        let off = await PushPings.ping()
        XCTAssertEqual(off, .noData)

        try device.turnOn()
        let on = await PushPings.ping()

        XCTAssertEqual(on, .newData)
    }

    func testTheDeviceTokenGoesToTheServerOnceAsHex() async throws {
        try device.turnOn()

        await PushPings.received(deviceToken: Data([0x0a, 0xff, 0x01]))
        await PushPings.received(deviceToken: Data([0x0a, 0xff, 0x01]))

        XCTAssertEqual(server.pushTokens, ["0aff01"])
    }

    func testASignOutLetsTheNextSignInHandTheTokenOverAgain() async throws {
        try device.turnOn()
        await PushPings.received(deviceToken: Data([0x01]))

        PushPings.roundEnded(.signedOut)
        await PushPings.received(deviceToken: Data([0x01]))

        XCTAssertEqual(server.pushTokens, ["01", "01"])
    }

    /// A ping's own sync and the scene's share the queue, so their rounds never overlap.
    func testRoundsSharingAQueueRunOneAfterAnother() async {
        let rounds = SyncRounds()
        var log: [String] = []
        let first = Task {
            await rounds.run {
                log.append("a")
                try? await Task.sleep(for: .milliseconds(50))
                log.append("a done")
                return .synced
            }
        }
        await Task.yield()
        let second = Task {
            await rounds.run {
                log.append("b")
                return .synced
            }
        }
        _ = await (first.value, second.value)
        XCTAssertEqual(log, ["a", "a done", "b"])
    }
}
